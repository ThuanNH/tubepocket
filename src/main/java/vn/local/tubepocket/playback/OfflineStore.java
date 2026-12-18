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
    private static volatile long bytesRead;
    private static volatile long totalBytes = -1L;

    public static int percent() {
        long total = totalBytes;
        return total <= 0 ? -1 : (int) Math.min(100, bytesRead * 100L / total);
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
    @Nullable private static Call running;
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
        synchronized (LOCK) { if (running != null) running.cancel(); }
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
        if (!supportsUrl(source)) return false;
        File dir = directory(context);
        Request request = new Request.Builder().url(source).get()
                .header("Accept-Encoding", "identity")
                .header("User-Agent", org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
                        .getVisionOsUserAgent(org.schabi.newpipe.extractor.localization.Localization.DEFAULT))
                .build();
        Call call = HTTP.newCall(request);
        synchronized (LOCK) {
            if (busy) return false;
            busy = true;
            running = call;
            bytesRead = 0L;
            totalBytes = -1L;
        }
        WORK.execute(() -> download(dir, item, quality, audioOnly, call, listener));
        return true;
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
                                 Call call, Listener listener) {
        String id = UUID.randomUUID().toString();
        File partial = new File(dir, id + ".part");
        File media = new File(dir, id + ".media");
        File meta = new File(dir, id + ".json");
        File pendingMeta = new File(dir, id + ".index");
        boolean success = false;
        String message;
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot open offline storage.");
            if (alreadySaved(dir, item, quality, audioOnly)) throw new IOException("Already in Offline downloads.");
            if (dir.getUsableSpace() < FREE_RESERVE) throw new IOException("Not enough storage.");
            try (Response response = call.execute()) {
                ResponseBody body = response.body();
                if (response.code() != 200 || body == null)
                    throw new IOException("Download source unavailable (HTTP " + response.code() + ").");
                String type = response.header("Content-Type", "").toLowerCase(Locale.ROOT);
                if (!(type.startsWith(audioOnly ? "audio/" : "video/")
                        || type.startsWith("application/octet-stream")))
                    throw new IOException("The source did not return a media file.");
                long expected = body.contentLength();
                totalBytes = expected;
                if (expected > MAX_BYTES || (expected > 0 && expected > dir.getUsableSpace() - FREE_RESERVE))
                    throw new IOException("Not enough space or the source exceeds 512 MB.");
                long total = 0;
                long nextSpaceCheck = 4L * 1024L * 1024L;
                try (FileOutputStream out = new FileOutputStream(partial);
                     InputStream in = body.byteStream()) {
                    byte[] buffer = new byte[64 * 1024];
                    for (int count; (count = in.read(buffer)) != -1;) {
                        if (call.isCanceled()) throw new IOException("Cancelled.");
                        total += count;
                        if (total > MAX_BYTES) throw new IOException("The source exceeds 512 MB.");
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
            }
            if (call.isCanceled()) throw new IOException("Cancelled.");
            JSONObject rec = new JSONObject().put("id", id).put("title", item.title)
                    .put("uploader", item.uploader).put("url", item.url)
                    .put("duration", item.durationSeconds).put("quality", quality)
                    .put("audioOnly", audioOnly);
            try (FileOutputStream out = new FileOutputStream(pendingMeta)) {
                out.write(rec.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (!partial.renameTo(media) || !pendingMeta.renameTo(meta))
                throw new IOException("Could not save the finished download.");
            success = true;
            message = "Saved to Offline downloads.";
        } catch (Exception error) {
            message = call.isCanceled() ? "Download cancelled."
                    : error instanceof IOException && error.getMessage() != null
                        && !error.getMessage().contains("http") ? error.getMessage() : "Download did not finish.";
        } finally {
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
