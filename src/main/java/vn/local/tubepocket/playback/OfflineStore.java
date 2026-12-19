package vn.local.tubepocket.playback;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import vn.local.tubepocket.data.VideoItem;

public final class OfflineStore {
    private static final long MAX_BYTES = 512L * 1024L * 1024L;
    private static final long FREE_RESERVE = 64L * 1024L * 1024L;
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(task -> {
        Thread t = new Thread(task, "tp-offline-download");
        t.setDaemon(true);
        return t;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService INDEX = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "tp-offline-index");
        thread.setDaemon(true);
        return thread;
    });
    private static final Pattern FULL_RANGE = Pattern.compile("bytes 0-(\\d+)/(\\d+)");
    private static volatile long bytesRead;
    private static volatile long totalBytes = -1L;
    private static volatile int phaseBase;
    private static volatile int phaseSpan = 100;

    public static int percent() {
        long total = totalBytes;
        return total <= 0 ? (phaseBase == 0 ? -1 : phaseBase)
                : phaseBase + (int) Math.min(phaseSpan, bytesRead * phaseSpan / total);
    }
    private static final Object LOCK = new Object();
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.MINUTES).followRedirects(false)
            .addInterceptor(chain -> {
                Request request = chain.request();
                for (int redirects = 0; redirects <= 4; redirects++) {
                    if (!supportsUrl(request.url().toString()))
                        throw new IOException("Download redirected outside supported media hosts.");
                    Response response = chain.proceed(request);
                    if (!response.isRedirect()) return response;
                    String location = response.header("Location");
                    HttpUrl to = location == null ? null : request.url().resolve(location);
                    response.close();
                    if (to == null || redirects == 4)
                        throw new IOException("Too many download redirects or missing destination.");
                    request = request.newBuilder().url(to).build();
                }
                throw new IOException("Download redirect did not resolve.");
            }).build();
    @Nullable private static DownloadSession running;

    private static final class DownloadSession {
        volatile boolean cancelled;
        @Nullable Call call; // Guarded by LOCK.

        void check() throws IOException {
            if (cancelled) throw new IOException("Download cancelled.");
        }
    }
    private static boolean busy;

    public static final class Entry {
        public final File file;
        public final VideoItem item;
        public final String quality;
        public final boolean audioOnly;
        final File metadata;

        Entry(File file, File metadata, VideoItem item, String quality, boolean audioOnly) {
            this.file = file;
            this.metadata = metadata;
            this.item = item;
            this.quality = quality;
            this.audioOnly = audioOnly;
        }
    }

    public interface Listener { void onComplete(boolean success, String message); }

    private OfflineStore() {}
    private static File directory(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), "offline");
    }

    public static boolean isBusy() {
        synchronized (LOCK) { return busy; }
    }

    public static void cancel() {
        synchronized (LOCK) {
            if (running == null) return;
            running.cancelled = true;
            if (running.call != null) running.call.cancel();
        }
    }

    public static boolean supportsUrl(@Nullable String raw) {
        if (raw == null) return false;
        HttpUrl url = HttpUrl.parse(raw);
        if (url == null || !url.isHttps() || !url.username().isEmpty() || !url.password().isEmpty()
                || url.port() != 443) return false;
        // Accept the media delivery hosts already produced by the extractor, not arbitrary input.
        return url.host().equals("googlevideo.com") || url.host().endsWith(".googlevideo.com");
    }

    public static boolean start(@NonNull Context context, @NonNull VideoItem item,
            @NonNull String source, @NonNull String quality, boolean audioOnly,
            @NonNull Listener listener) {
        return start(context, item, source, null, quality, audioOnly, listener);
    }

    public static boolean start(@NonNull Context context, @NonNull VideoItem item,
            @NonNull String source, @Nullable String mateAudio, @NonNull String quality,
            boolean audioOnly, @NonNull Listener listener) {
        if (!supportsUrl(source) || (mateAudio != null && (audioOnly || !supportsUrl(mateAudio)))) return false;
        File dir = directory(context);
        DownloadSession session = new DownloadSession();
        synchronized (LOCK) {
            if (busy) return false;
            busy = true;
            running = session;
            setPhase(0, mateAudio == null ? 100 : 45);
        }
        WORK.execute(() -> download(dir, item, quality, audioOnly, source, mateAudio, session, listener));
        return true;
    }

    private static void setPhase(int base, int span) {
        totalBytes = -1L;
        bytesRead = 0L;
        phaseBase = base;
        phaseSpan = span;
    }

    private static long completeBodyLength(Response response, ResponseBody body) throws IOException {
        long length = body.contentLength();
        if (response.code() == 200) return length;
        // A 206 is complete only when the server explicitly supplied every byte in one response.
        if (response.code() == 206) {
            Matcher match = FULL_RANGE.matcher(response.header("Content-Range", ""));
            if (match.matches()) {
                try {
                    long last = Long.parseLong(match.group(1));
                    long total = Long.parseLong(match.group(2));
                    if (total > 0 && last == total - 1 && (length < 0 || length == total)) return total;
                } catch (NumberFormatException ignored) { }
            }
        }
        throw new IOException("Download source unavailable (HTTP " + response.code() + ").");
    }

    private static long transfer(File dir, File path, String source, boolean audio, boolean strictMp4,
                                 long limit, DownloadSession session) throws IOException {
        if (limit <= 0) throw new IOException("The source exceeds 512 MB.");
        Request request = new Request.Builder().url(source).get()
                .header("Accept-Encoding", "identity")
                .header("User-Agent", org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
                        .getVisionOsUserAgent(org.schabi.newpipe.extractor.localization.Localization.DEFAULT))
                .build();
        Call call = HTTP.newCall(request);
        synchronized (LOCK) {
            session.check();
            session.call = call;
        }
        try (Response response = call.execute()) {
            ResponseBody body = response.body();
            if (body == null) throw new IOException("Download source unavailable (HTTP " + response.code() + ").");
            long expected = completeBodyLength(response, body);
            String type = response.header("Content-Type", "").toLowerCase(Locale.ROOT);
            boolean binary = type.startsWith("application/octet-stream");
            boolean media = strictMp4
                    ? (audio ? type.startsWith("audio/mp4") || type.startsWith("audio/m4a")
                              || type.startsWith("audio/x-m4a")
                             : type.startsWith("video/mp4"))
                    : type.startsWith(audio ? "audio/" : "video/");
            if (!(binary || media)) throw new IOException("The source did not return a media file.");
            totalBytes = expected;
            if (expected > limit || (expected > 0 && expected > dir.getUsableSpace() - FREE_RESERVE))
                throw new IOException("Not enough space or the source exceeds 512 MB.");
            long total = 0L;
            long nextSpaceCheck = 4L * 1024L * 1024L;
            try (FileOutputStream out = new FileOutputStream(path); InputStream in = body.byteStream()) {
                byte[] buffer = new byte[64 * 1024];
                for (int count; (count = in.read(buffer)) != -1;) {
                    session.check();
                    total += count;
                    if (total > limit) throw new IOException("The source exceeds 512 MB.");
                    if (total >= nextSpaceCheck) {
                        if (dir.getUsableSpace() < FREE_RESERVE) throw new IOException("Not enough space.");
                        nextSpaceCheck = total + 4L * 1024L * 1024L;
                    }
                    out.write(buffer, 0, count);
                    bytesRead = total;
                }
                out.getFD().sync();
            }
            if (total < 1 || (expected >= 0 && total != expected))
                throw new IOException("The media transfer did not complete.");
            return total;
        } finally {
            synchronized (LOCK) { if (session.call == call) session.call = null; }
        }
    }

    private static String entryKey(VideoItem item, String quality, boolean audioOnly) {
        return item.url + "\n" + quality + "\n" + audioOnly;
    }

    private static boolean alreadySaved(File dir, VideoItem item, String quality, boolean audioOnly) {
        File[] files = dir.listFiles((folder, name) -> name.matches("[0-9a-f-]{36}\\.json"));
        if (files == null) return false;
        for (File index : files) {
            if (index.length() > 64 * 1024) continue;
            try {
                JSONObject record = new JSONObject(new String(java.nio.file.Files.readAllBytes(index.toPath()),
                        StandardCharsets.UTF_8));
                if (item.url.equals(record.optString("url")) && quality.equals(record.optString("quality"))
                        && audioOnly == record.optBoolean("audioOnly")) {
                    File file = new File(dir, index.getName().substring(0, 36) + ".media");
                    if (file.isFile() && file.length() > 0) return true;
                }
            } catch (Exception ignored) { }
        }
        return false;
    }

    private static void download(File dir, VideoItem item, String quality, boolean audioOnly,
                                 String source, @Nullable String mateAudio, DownloadSession session, Listener listener) {
        String id = UUID.randomUUID().toString();
        File partial = new File(dir, id + ".part");
        File videoTmp = new File(dir, id + ".vpart");
        File audioTmp = new File(dir, id + ".apart");
        File media = new File(dir, id + ".media");
        File meta = new File(dir, id + ".json");
        File pendingMeta = new File(dir, id + ".index");
        boolean success = false;
        String message;
        try {
            session.check();
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot open offline storage.");
            if (alreadySaved(dir, item, quality, audioOnly)) throw new IOException("Already in Offline downloads.");
            if (dir.getUsableSpace() < FREE_RESERVE) throw new IOException("Not enough storage.");
            if (mateAudio == null) {
                transfer(dir, partial, source, audioOnly, false, MAX_BYTES, session);
            } else {
                long videoLength = transfer(dir, videoTmp, source, false, true, MAX_BYTES, session);
                setPhase(45, 45);
                long audioLength = transfer(dir, audioTmp, mateAudio, true, true, MAX_BYTES - videoLength, session);
                long sourceLength = videoLength + audioLength;
                if (dir.getUsableSpace() - FREE_RESERVE < sourceLength + 1024L * 1024L)
                    throw new IOException("Not enough space.");
                setPhase(90, 9);
                totalBytes = sourceLength;
                final long[] nextSpaceCheck = {4L * 1024L * 1024L};
                OfflineMp4.mux(videoTmp, audioTmp, partial, written -> {
                    session.check();
                    if (written > MAX_BYTES) throw new IOException("The source exceeds 512 MB.");
                    if (written >= nextSpaceCheck[0]) {
                        if (dir.getUsableSpace() < FREE_RESERVE) throw new IOException("Not enough space.");
                        nextSpaceCheck[0] = written + 4L * 1024L * 1024L;
                    }
                    bytesRead = written;
                });
                if (partial.length() <= 0) throw new IOException(OfflineMp4.INCOMPATIBLE);
                if (partial.length() > MAX_BYTES) throw new IOException("The source exceeds 512 MB.");
                try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(partial, "rw")) {
                    file.getFD().sync();
                }
            }
            session.check();
            JSONObject rec = new JSONObject().put("id", id).put("title", item.title)
                    .put("uploader", item.uploader).put("url", item.url)
                    .put("duration", item.durationSeconds).put("quality", quality)
                    .put("audioOnly", audioOnly);
            try (FileOutputStream out = new FileOutputStream(pendingMeta)) {
                out.write(rec.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            // Commit the completed file and index together from the reader's point of view.
            synchronized (LOCK) {
                session.check();
                if (!partial.renameTo(media) || !pendingMeta.renameTo(meta))
                    throw new IOException("Could not save the finished download.");
            }
            success = true;
            message = "Saved to Offline downloads.";
        } catch (Exception error) {
            message = session.cancelled ? "Download cancelled."
                    : error instanceof IOException && error.getMessage() != null
                        && !error.getMessage().contains("http") ? error.getMessage() : "Download did not finish.";
        } finally {
            videoTmp.delete();
            audioTmp.delete();
            if (!success) {
                partial.delete();
                media.delete();
                meta.delete();
                pendingMeta.delete();
            }
            synchronized (LOCK) { running = null; busy = false; }
        }
        boolean completed = success;
        android.util.Log.i("TubePocketOffline", "Offline transfer finished: " + (success ? "saved" : message));
        String result = message;
        MAIN.post(() -> listener.onComplete(completed, result));
    }

    public static void list(@NonNull Context context, @NonNull java.util.function.Consumer<List<Entry>> done) {
        File dir = directory(context);
        INDEX.execute(() -> {
            List<Entry> result = new ArrayList<>();
            File[] files = dir.listFiles((folder, name) -> name.matches("[0-9a-f-]{36}\\.json"));
            if (files != null) for (File meta : files) {
                if (meta.length() > 64 * 1024) continue;
                try (FileInputStream input = new FileInputStream(meta)) {
                    java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                    byte[] block = new byte[4096];
                    for (int count; (count = input.read(block)) != -1;) {
                        if (bytes.size() + count > 64 * 1024) throw new IOException("Index too large");
                        bytes.write(block, 0, count);
                    }
                    JSONObject rec = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
                    String id = meta.getName().substring(0, 36);
                    File media = new File(dir, id + ".media");
                    if (!media.isFile() || media.length() == 0) continue;
                    boolean audio = rec.optBoolean("audioOnly");
                    VideoItem item = new VideoItem(rec.getString("url"), rec.getString("title"),
                            rec.optString("uploader"), null, rec.optLong("duration", -1L));
                    result.add(new Entry(media, meta, item, rec.optString("quality"), audio));
                } catch (Exception ignored) { }
            }
            result.sort((a, b) -> Long.compare(b.metadata.lastModified(), a.metadata.lastModified()));
            Map<String, Entry> unique = new LinkedHashMap<>();
            for (Entry entry : result) unique.putIfAbsent(entryKey(entry.item, entry.quality, entry.audioOnly), entry);
            MAIN.post(() -> done.accept(new ArrayList<>(unique.values())));
        });
    }

    public static void remove(@NonNull Entry entry, @NonNull Runnable done) {
        INDEX.execute(() -> {
            File dir = entry.metadata.getParentFile();
            File[] matches = dir == null ? null : dir.listFiles((folder, name) -> name.matches("[0-9a-f-]{36}\\.json"));
            if (matches != null) for (File index : matches) {
                if (index.length() > 64 * 1024) continue;
                try {
                    JSONObject record = new JSONObject(new String(java.nio.file.Files.readAllBytes(index.toPath()),
                            StandardCharsets.UTF_8));
                    if (!entry.item.url.equals(record.optString("url"))
                            || !entry.quality.equals(record.optString("quality"))
                            || entry.audioOnly != record.optBoolean("audioOnly")) continue;
                    File file = new File(dir, index.getName().substring(0, 36) + ".media");
                    if (file.delete() || !file.exists()) index.delete();
                } catch (Exception ignored) { }
            }
            MAIN.post(done);
        });
    }
}
