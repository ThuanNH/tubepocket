package vn.local.tubepocket.share;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.media.AudioManager;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.Player;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import vn.local.tubepocket.data.VideoItem;
import vn.local.tubepocket.extractor.ExtractedVideo;
import vn.local.tubepocket.extractor.YouTubeAccountApi;
import vn.local.tubepocket.extractor.YouTubeRepository;
import vn.local.tubepocket.playback.PlaybackService;
import vn.local.tubepocket.ui.MainActivity;

public final class CarReceiverServer {
    public static final int DEFAULT_PORT = 8787;
    public static final String NSD_SERVICE_TYPE = "_tubepocket._tcp.";
    private static final String TAG = "TubePocket";

    private final PlaybackService service;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile boolean running;
    private ServerSocket serverSocket;
    private ThreadPoolExecutor requestPool;
    private int boundPort = -1;

    @Nullable private NsdManager nsdManager;
    @Nullable private NsdManager.RegistrationListener nsdListener;

    public CarReceiverServer(@NonNull PlaybackService service) {
        this.service = service;
    }

    public synchronized int start() throws IOException {
        if (running && boundPort > 0) {
            return boundPort;
        }
        final ServerSocket socket = LocalNetworkUtil.openServerSocket(DEFAULT_PORT);
        this.serverSocket = socket;
        this.boundPort = socket.getLocalPort();
        this.running = true;

        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                2,
                4,
                30L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(32),
                r -> {
                    Thread t = new Thread(r, "tp-car-req");
                    t.setDaemon(true);
                    return t;
                });
        pool.allowCoreThreadTimeOut(true);
        this.requestPool = pool;

        Thread acceptThread = new Thread(() -> runAcceptLoop(socket), "tp-car-receiver");
        acceptThread.setDaemon(true);
        acceptThread.start();

        registerNsdService(this.boundPort);
        Log.i(TAG, "CarReceiverServer started on port " + this.boundPort);
        return this.boundPort;
    }

    public synchronized void stop() {
        running = false;
        boundPort = -1;
        unregisterNsdService();
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
        if (requestPool != null) {
            requestPool.shutdownNow();
            requestPool = null;
        }
        Log.i(TAG, "CarReceiverServer stopped");
    }

    public boolean isRunning() {
        return running && boundPort > 0;
    }

    public int getPort() {
        return boundPort;
    }

    private void runAcceptLoop(@NonNull ServerSocket socket) {
        while (running && !socket.isClosed()) {
            try {
                Socket client = socket.accept();
                ThreadPoolExecutor pool = this.requestPool;
                if (pool == null || pool.isShutdown()) {
                    try {
                        client.close();
                    } catch (IOException ignored) {
                    }
                    continue;
                }
                pool.execute(() -> {
                    try (Socket c = client) {
                        c.setSoTimeout(8000);
                        handleClient(c);
                    } catch (Throwable e) {
                        if (running) {
                            Log.w(TAG, "CarReceiver client error: " + e.getMessage());
                        }
                    }
                });
            } catch (IOException e) {
                if (running) {
                    Log.w(TAG, "CarReceiver accept error: " + e.getMessage());
                }
            }
        }
    }

    private void handleClient(@NonNull Socket client) throws IOException {
        InputStream in = client.getInputStream();
        String requestLine = readAsciiLine(in);
        if (requestLine == null || requestLine.isEmpty()) return;

        int contentLength = 0;
        String headerLine;
        while ((headerLine = readAsciiLine(in)) != null && !headerLine.isEmpty()) {
            int colon = headerLine.indexOf(':');
            if (colon > 0) {
                String name = headerLine.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String val = headerLine.substring(colon + 1).trim();
                if ("content-length".equals(name)) {
                    try {
                        contentLength = Math.max(0, Math.min(1024 * 64, Integer.parseInt(val)));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }

        byte[] bodyBytes = new byte[contentLength];
        int totalRead = 0;
        while (totalRead < contentLength) {
            int n = in.read(bodyBytes, totalRead, contentLength - totalRead);
            if (n < 0) break;
            totalRead += n;
        }
        String bodyStr = new String(bodyBytes, 0, totalRead, StandardCharsets.UTF_8);

        String[] parts = requestLine.split(" ");
        String method = parts.length > 0 ? parts[0].toUpperCase(Locale.ROOT) : "GET";
        String fullTarget = parts.length > 1 ? parts[1] : "/";
        String path = fullTarget;
        String query = "";
        int qIdx = fullTarget.indexOf('?');
        if (qIdx >= 0) {
            path = fullTarget.substring(0, qIdx);
            query = fullTarget.substring(qIdx + 1);
        }

        OutputStream out = new BufferedOutputStream(client.getOutputStream());
        if ("OPTIONS".equals(method)) {
            writeText(out, "204 No Content", "text/plain", "");
            return;
        }

        if ("/".equals(path) && "GET".equals(method)) {
            writeText(out, "200 OK", "text/html; charset=utf-8", buildWebRemoteHtml());
            return;
        }

        if ("/tubepocket.apk".equals(path) && ("GET".equals(method) || "HEAD".equals(method))) {
            File apkFile = new File(service.getApplicationInfo().sourceDir);
            if (!apkFile.isFile()) {
                writeText(out, "404 Not Found", "text/plain; charset=utf-8", "APK not found");
                return;
            }
            client.setSoTimeout(30000);
            long len = apkFile.length();
            String headers = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/vnd.android.package-archive\r\n"
                    + "Content-Disposition: attachment; filename=\"TubePocket.apk\"\r\n"
                    + "Content-Length: " + len + "\r\n"
                    + "Access-Control-Allow-Origin: *\r\n"
                    + "Cache-Control: no-store\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(headers.getBytes(StandardCharsets.US_ASCII));
            if ("GET".equals(method)) {
                try (BufferedInputStream bis = new BufferedInputStream(new FileInputStream(apkFile), 65536)) {
                    byte[] buf = new byte[65536];
                    int read;
                    while ((read = bis.read(buf)) != -1) {
                        out.write(buf, 0, read);
                    }
                }
            }
            out.flush();
            return;
        }

        if ("/api/status".equals(path) && "GET".equals(method)) {
            JSONObject status = buildStatusJson();
            writeText(out, "200 OK", "application/json; charset=utf-8", status.toString());
            return;
        }

        if ("/api/search".equals(path) && "GET".equals(method)) {
            String q = extractQueryParam(query, "q");
            if (q == null || q.trim().isEmpty()) {
                writeText(out, "400 Bad Request", "application/json", "{\"error\":\"Missing q\"}");
                return;
            }
            try {
                List<VideoItem> results = YouTubeAccountApi.searchInnerTubeSync(q.trim());
                JSONArray items = new JSONArray();
                int limit = Math.min(15, results.size());
                for (int i = 0; i < limit; i++) {
                    VideoItem v = results.get(i);
                    JSONObject obj = new JSONObject();
                    obj.put("url", v.url);
                    obj.put("title", v.title);
                    obj.put("uploader", v.uploader);
                    obj.put("duration", v.durationSeconds);
                    obj.put("durationText", v.formattedDuration());
                    if (v.thumbnailUrl != null) obj.put("thumbnail", v.thumbnailUrl);
                    items.put(obj);
                }
                JSONObject resp = new JSONObject();
                resp.put("items", items);
                writeText(out, "200 OK", "application/json; charset=utf-8", resp.toString());
            } catch (Throwable error) {
                writeJsonError(out, "500 Internal Server Error", error.getMessage());
            }
            return;
        }

        if ("/api/play".equals(path) && "POST".equals(method)) {
            JSONObject bodyJson = new JSONObject();
            if (!bodyStr.isEmpty()) {
                try {
                    bodyJson = new JSONObject(bodyStr);
                } catch (Throwable ignored) {
                }
            }
            String rawUrl = extractQueryParam(query, "url");
            if (rawUrl == null || rawUrl.isEmpty()) {
                rawUrl = bodyJson.optString("url", "");
            }
            String validUrl = YouTubeRepository.extractYouTubeUrl(rawUrl);
            if (validUrl == null) {
                writeJsonError(out, "400 Bad Request", "Invalid YouTube URL");
                return;
            }
            final long startPosMs = Math.max(0L, bodyJson.optLong("positionMs", 0L));
            final boolean playWhenReady = bodyJson.optBoolean("playWhenReady", true);
            final Boolean audioOnlyOverride = bodyJson.has("audioOnly")
                    ? bodyJson.optBoolean("audioOnly") : null;
            final Boolean repeatOneOverride = bodyJson.has("repeatOne")
                    ? bodyJson.optBoolean("repeatOne") : null;
            final Float speedOverride = bodyJson.has("speed")
                    ? (float) bodyJson.optDouble("speed", 1.0) : null;

            boolean ok = runOnMainSync(() -> {
                service.loadAndPlayWithState(
                        validUrl,
                        startPosMs,
                        playWhenReady,
                        audioOnlyOverride,
                        repeatOneOverride,
                        speedOverride);
                if (!service.isAudioOnly()) {
                    Intent bringUp = new Intent(service, MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                    service.startActivity(bringUp);
                }
                return Boolean.TRUE;
            }, Boolean.FALSE);
            writeText(out, ok ? "200 OK" : "500 Internal Server Error",
                    "application/json", "{\"ok\":" + ok + "}");
            return;
        }

        if ("/api/queue".equals(path) && "POST".equals(method)) {
            try {
                JSONObject json = new JSONObject(bodyStr);
                String validUrl = YouTubeRepository.extractYouTubeUrl(json.optString("url", ""));
                if (validUrl == null) {
                    writeJsonError(out, "400 Bad Request", "Invalid YouTube URL");
                    return;
                }
                String title = json.optString("title", "Queued YouTube video");
                String uploader = json.optString("uploader", "YouTube");
                String thumb = json.optString("thumbnailUrl", "");
                long dur = Math.max(0L, json.optLong("durationSeconds", 0L));
                VideoItem item = new VideoItem(
                        validUrl,
                        title.isEmpty() ? "Queued YouTube video" : title,
                        uploader.isEmpty() ? "YouTube" : uploader,
                        thumb.isEmpty() ? null : thumb,
                        dur);
                boolean ok = runOnMainSync(() -> {
                    service.enqueue(item);
                    return Boolean.TRUE;
                }, Boolean.FALSE);
                writeText(out, ok ? "200 OK" : "500 Internal Server Error",
                        "application/json", "{\"ok\":" + ok + "}");
            } catch (Throwable error) {
                writeJsonError(out, "400 Bad Request", "Invalid JSON body");
            }
            return;
        }

        if ("/api/control".equals(path) && "POST".equals(method)) {
            JSONObject bodyJson = new JSONObject();
            if (!bodyStr.isEmpty()) {
                try {
                    bodyJson = new JSONObject(bodyStr);
                } catch (Throwable ignored) {
                }
            }
            String cmd = extractQueryParam(query, "cmd");
            if (cmd == null || cmd.isEmpty()) {
                cmd = bodyJson.optString("cmd", "");
            }
            final String finalCmd = cmd != null ? cmd : "";
            final JSONObject finalBody = bodyJson;
            boolean ok = runOnMainSync(() -> handleControlOnMain(finalCmd, finalBody), Boolean.FALSE);
            JSONObject resp = buildStatusJson();
            try {
                resp.put("ok", ok);
            } catch (Throwable ignored) {
            }
            writeText(out, ok ? "200 OK" : "400 Bad Request",
                    "application/json; charset=utf-8", resp.toString());
            return;
        }

        writeJsonError(out, "404 Not Found", "Not found");
    }

    private boolean handleControlOnMain(@NonNull String cmd, @NonNull JSONObject body) {
        Player player = service.getPlayer();
        switch (cmd) {
            case "play_pause":
                if (player == null) return false;
                if (player.isPlaying()) player.pause();
                else player.play();
                return true;
            case "play":
                if (player == null) return false;
                player.play();
                return true;
            case "pause":
                if (player == null) return false;
                player.pause();
                return true;
            case "next":
                service.skipToNext();
                return true;
            case "prev":
                service.skipToPrevious();
                return true;
            case "seek_fwd": {
                if (player == null) return false;
                long dur = player.getDuration();
                long targetFwd = player.getCurrentPosition() + 10_000L;
                if (dur > 0L) targetFwd = Math.min(dur, targetFwd);
                player.seekTo(targetFwd);
                return true;
            }
            case "seek_back":
                if (player == null) return false;
                player.seekTo(Math.max(0L, player.getCurrentPosition() - 10_000L));
                return true;
            case "seek": {
                if (player == null) return false;
                long posMs = body.has("positionMs")
                        ? body.optLong("positionMs", 0L)
                        : body.optLong("positionSec", 0L) * 1000L;
                long dur = player.getDuration();
                long target = Math.max(0L, posMs);
                if (dur > 0L) target = Math.min(dur, target);
                player.seekTo(target);
                return true;
            }
            case "audio_only":
                service.setAudioOnlyMode(!service.isAudioOnly());
                return true;
            case "repeat":
                service.setRepeatOne(!service.isRepeatOne());
                return true;
            case "speed": {
                float speed = (float) body.optDouble("speed", 1.0);
                speed = Math.max(0.5f, Math.min(2.0f, speed));
                service.setPlaybackSpeed(speed);
                return true;
            }
            case "volume": {
                AudioManager am = (AudioManager) service.getSystemService(Context.AUDIO_SERVICE);
                if (am == null) return false;
                int maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int target = Math.max(0, Math.min(maxVol, body.optInt("volume", 0)));
                try {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
                    return true;
                } catch (Throwable error) {
                    Log.w(TAG, "setStreamVolume failed: " + error.getMessage());
                    return false;
                }
            }
            case "queue_remove": {
                int idx = body.optInt("index", -1);
                List<VideoItem> q = service.getQueue();
                if (idx < 0 || idx >= q.size()) return false;
                service.removeFromQueue(q.get(idx));
                return true;
            }
            case "queue_play": {
                int idx = body.optInt("index", -1);
                List<VideoItem> q = service.getQueue();
                if (idx < 0 || idx >= q.size()) return false;
                VideoItem chosen = q.get(idx);
                service.removeFromQueue(chosen);
                service.loadAndPlay(chosen.url);
                return true;
            }
            case "queue_clear":
                service.clearQueue();
                return true;
            case "quality": {
                ExtractedVideo current = service.getCurrentVideo();
                int idx = body.optInt("index", -1);
                if (current == null || idx < 0 || idx >= current.videoQualities.size()) return false;
                service.setQualityIndex(idx);
                return true;
            }
            case "dub": {
                ExtractedVideo current = service.getCurrentVideo();
                int idx = body.optInt("index", -1);
                if (current == null || idx < 0 || idx >= current.audioTracks.size()) return false;
                service.setAudioTrackIndex(idx);
                return true;
            }
            case "cc_off":
                service.setSubtitleTrack(null, null, null, false, "");
                return true;
            case "cc_track": {
                ExtractedVideo current = service.getCurrentVideo();
                int idx = body.optInt("index", -1);
                if (current == null || idx < 0 || idx >= current.subtitles.size()) return false;
                ExtractedVideo.SubtitleOption chosen = current.subtitles.get(idx);
                service.setSubtitleTrack(
                        chosen.buildVttUrl(null),
                        chosen.label,
                        chosen.languageTag,
                        true,
                        chosen.languageTag);
                return true;
            }
            case "cc_translate": {
                ExtractedVideo current = service.getCurrentVideo();
                String lang = body.optString("lang", "").trim();
                if (current == null || lang.isEmpty()) return false;
                ExtractedVideo.SubtitleOption bestBase = current.pickBestCaptionSource();
                if (bestBase == null) return false;
                service.setSubtitleTrack(
                        bestBase.buildVttUrl(lang),
                        "Translated: " + lang,
                        lang,
                        true,
                        lang);
                return true;
            }
            case "fullscreen":
                return service.toggleReceiverFullscreen();
            case "mini_player":
                return service.toggleReceiverMiniPlayer();
            default:
                return false;
        }
    }

    @NonNull
    private JSONObject buildStatusJson() {
        return runOnMainSync(() -> {
            JSONObject obj = new JSONObject();
            obj.put("app", "TubePocket");
            obj.put("device", Build.MODEL != null ? Build.MODEL : "Android");
            obj.put("port", boundPort);

            ExtractedVideo current = service.getCurrentVideo();
            Player player = service.getPlayer();
            long posMs = player != null ? Math.max(0L, player.getCurrentPosition()) : 0L;
            long durMs = player != null && player.getDuration() > 0L ? player.getDuration() : 0L;

            obj.put("playingTitle", current != null ? current.item.title : "");
            obj.put("playingUploader", current != null ? current.item.uploader : "");
            obj.put("playingUrl", current != null ? current.item.url : "");
            obj.put("thumbnailUrl", current != null && current.item.thumbnailUrl != null ? current.item.thumbnailUrl : "");
            obj.put("isPlaying", player != null && player.isPlaying());
            obj.put("isLoading", service.isLoading());
            obj.put("playbackState", player != null ? player.getPlaybackState() : Player.STATE_IDLE);
            obj.put("audioOnly", service.isAudioOnly());
            obj.put("repeatOne", service.isRepeatOne());
            obj.put("speed", service.getPlaybackSpeed());
            obj.put("subtitlesOn", service.isSubtitlesEnabled());

            String qualityLabel = "";
            if (service.isAudioOnly()) {
                qualityLabel = "Audio Only";
            } else if (current != null && !current.videoQualities.isEmpty()) {
                int qIdx = service.getCurrentQualityIndex();
                if (qIdx >= 0 && qIdx < current.videoQualities.size()) {
                    qualityLabel = current.videoQualities.get(qIdx).label;
                }
            }
            obj.put("qualityLabel", qualityLabel);
            obj.put("qualityIndex", service.getCurrentQualityIndex());
            obj.put("isFullscreen", service.isReceiverFullscreen());
            obj.put("isMiniPlayer", service.isFloatingMiniPlayerActive());

            String statsText = "";
            if (current != null) {
                List<String> parts = new ArrayList<>(3);
                if (current.uploadDateTimeText != null && !current.uploadDateTimeText.isEmpty()) {
                    parts.add(current.uploadDateTimeText);
                }
                parts.add("👍 " + ExtractedVideo.formatCompactCount(current.getLikeCount()));
                long dislikes = current.getDislikeCount();
                String dislikeStr = dislikes >= 0
                        ? ExtractedVideo.formatCompactCount(dislikes)
                        : (current.isVotesLoaded() ? "—" : "…");
                parts.add("👎 " + dislikeStr);
                statsText = String.join("  •  ", parts);
            }
            obj.put("videoStatsText", statsText);

            JSONArray qualArr = new JSONArray();
            if (current != null) {
                for (int i = 0; i < current.videoQualities.size(); i++) {
                    JSONObject qo = new JSONObject();
                    qo.put("index", i);
                    qo.put("label", current.videoQualities.get(i).label);
                    qualArr.put(qo);
                }
            }
            obj.put("qualities", qualArr);

            ExtractedVideo.AudioTrackOption activeAudio = service.getActiveAudioTrack();
            obj.put("dubIndex", service.getCurrentAudioTrackIndex());
            obj.put("dubLabel", activeAudio != null ? activeAudio.shortLabel : "Orig");
            obj.put("dubIsOriginal", activeAudio == null || activeAudio.isOriginal);
            JSONArray dubArr = new JSONArray();
            if (current != null) {
                for (int i = 0; i < current.audioTracks.size(); i++) {
                    ExtractedVideo.AudioTrackOption at = current.audioTracks.get(i);
                    JSONObject dob = new JSONObject();
                    dob.put("index", i);
                    dob.put("label", at.label);
                    dob.put("shortLabel", at.shortLabel);
                    dob.put("isOriginal", at.isOriginal);
                    dubArr.put(dob);
                }
            }
            obj.put("dubs", dubArr);

            String subLabel = service.getActiveSubtitleLabel();
            String subTag = service.getActiveSubtitleLangTag();
            obj.put("subtitleLabel", subLabel != null ? subLabel : "");
            obj.put("subtitleLangTag", subTag != null ? subTag : "");
            obj.put("canAutoTranslateCc", current != null && current.pickBestCaptionSource() != null);
            JSONArray subArr = new JSONArray();
            if (current != null) {
                for (int i = 0; i < current.subtitles.size(); i++) {
                    ExtractedVideo.SubtitleOption so = current.subtitles.get(i);
                    JSONObject sob = new JSONObject();
                    sob.put("index", i);
                    sob.put("label", so.label);
                    sob.put("shortLabel", so.languageTag);
                    subArr.put(sob);
                }
            }
            obj.put("subtitles", subArr);

            obj.put("positionMs", posMs);
            obj.put("durationMs", durMs);
            obj.put("positionSec", posMs / 1000L);
            obj.put("durationSec", durMs / 1000L);

            AudioManager am = (AudioManager) service.getSystemService(Context.AUDIO_SERVICE);
            obj.put("volume", am != null ? am.getStreamVolume(AudioManager.STREAM_MUSIC) : 0);
            obj.put("maxVolume", am != null ? am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) : 15);

            List<VideoItem> qList = service.getQueue();
            obj.put("queueSize", qList.size());
            JSONArray qArr = new JSONArray();
            int qLimit = Math.min(20, qList.size());
            for (int i = 0; i < qLimit; i++) {
                VideoItem qi = qList.get(i);
                JSONObject qo = new JSONObject();
                qo.put("index", i);
                qo.put("title", qi.title);
                qo.put("uploader", qi.uploader);
                qo.put("url", qi.url);
                qo.put("durationText", qi.formattedDuration());
                qArr.put(qo);
            }
            obj.put("queue", qArr);

            obj.put("version", resolveVersionName());
            File apkFile = new File(service.getApplicationInfo().sourceDir);
            double sizeMb = apkFile.isFile() ? apkFile.length() / (1024.0 * 1024.0) : 0.0;
            obj.put("apkSizeMb", Math.round(sizeMb * 10.0) / 10.0);
            return obj;
        }, new JSONObject());
    }

    @NonNull
    private String resolveVersionName() {
        try {
            PackageInfo info = service.getPackageManager().getPackageInfo(service.getPackageName(), 0);
            if (info.versionName != null && !info.versionName.isEmpty()) {
                return info.versionName;
            }
        } catch (Throwable ignored) {
        }
        return "0.1.0";
    }

    private <T> T runOnMainSync(@NonNull Callable<T> task, T fallback) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try {
                return task.call();
            } catch (Throwable ignored) {
                return fallback;
            }
        }
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<T> result = new AtomicReference<>(fallback);
        mainHandler.post(() -> {
            try {
                result.set(task.call());
            } catch (Throwable ignored) {
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(1500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        return result.get();
    }

    private void registerNsdService(int port) {
        try {
            NsdManager mgr = (NsdManager) service.getSystemService(Context.NSD_SERVICE);
            if (mgr == null) return;
            NsdServiceInfo info = new NsdServiceInfo();
            String rawModel = Build.MODEL != null ? Build.MODEL.replaceAll("[^A-Za-z0-9_-]", "") : "Car";
            info.setServiceName("TubePocket-" + (rawModel.isEmpty() ? "Car" : rawModel));
            info.setServiceType(NSD_SERVICE_TYPE);
            info.setPort(port);

            NsdManager.RegistrationListener listener = new NsdManager.RegistrationListener() {
                @Override public void onRegistrationFailed(NsdServiceInfo s, int err) {}
                @Override public void onUnregistrationFailed(NsdServiceInfo s, int err) {}
                @Override public void onServiceRegistered(NsdServiceInfo s) {}
                @Override public void onServiceUnregistered(NsdServiceInfo s) {}
            };
            this.nsdManager = mgr;
            this.nsdListener = listener;
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener);
        } catch (Throwable e) {
            Log.w(TAG, "NSD register failed: " + e.getMessage());
        }
    }

    private void unregisterNsdService() {
        NsdManager mgr = this.nsdManager;
        NsdManager.RegistrationListener listener = this.nsdListener;
        this.nsdManager = null;
        this.nsdListener = null;
        if (mgr != null && listener != null) {
            try {
                mgr.unregisterService(listener);
            } catch (Throwable ignored) {
            }
        }
    }

    @Nullable
    private static String readAsciiLine(@NonNull InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
        }
        if (c == -1 && sb.length() == 0) return null;
        return sb.toString();
    }

    @Nullable
    private static String extractQueryParam(@NonNull String query, @NonNull String key) {
        if (query.isEmpty()) return null;
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String k = eq > 0 ? pair.substring(0, eq) : pair;
            if (key.equals(k)) {
                String v = eq > 0 ? pair.substring(eq + 1) : "";
                try {
                    return URLDecoder.decode(v, "UTF-8");
                } catch (Exception e) {
                    return v;
                }
            }
        }
        return null;
    }

    private static void writeJsonError(@NonNull OutputStream out, @NonNull String status, @Nullable String msg)
            throws IOException {
        JSONObject err = new JSONObject();
        try {
            err.put("ok", false);
            err.put("error", msg != null ? msg : status);
        } catch (Throwable ignored) {
        }
        writeText(out, status, "application/json; charset=utf-8", err.toString());
    }

    private static void writeText(
            @NonNull OutputStream out,
            @NonNull String status,
            @NonNull String contentType,
            @NonNull String bodyText) throws IOException {
        byte[] bytes = bodyText.getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(headers.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    @NonNull
    private static String buildWebRemoteHtml() {
        return "<!doctype html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1'>"
                + "<meta name='apple-mobile-web-app-capable' content='yes'>"
                + "<title>TubePocket Remote</title>"
                + "<style>"
                + "*{box-sizing:border-box}body{margin:0;background:#0F1115;color:#F3F4F6;"
                + "font-family:system-ui,-apple-system,sans-serif;padding:14px}"
                + ".box{background:#181B22;border-radius:14px;padding:14px;margin-bottom:12px}"
                + ".apk{border:1px solid #FF4E45;display:none}"
                + ".hdr{display:flex;align-items:center;justify-content:space-between;gap:8px}"
                + ".badge{background:#222631;color:#A1A7B3;border-radius:999px;padding:3px 10px;font-size:11px;font-weight:700}"
                + ".badge.on{background:#3B151B;color:#FF4E45}"
                + ".np{display:flex;gap:12px;align-items:center}"
                + ".np img{width:88px;height:50px;object-fit:cover;border-radius:8px;background:#222631;display:none}"
                + "h1{margin:0 0 4px;font-size:17px;line-height:1.25}.sub{color:#A1A7B3;font-size:12px;margin:0}"
                + ".seekwrap{margin-top:12px}"
                + ".times{display:flex;justify-content:space-between;font-size:12px;color:#A1A7B3;margin-top:4px;font-variant-numeric:tabular-nums}"
                + "input[type=range]{width:100%;accent-color:#FF4E45;height:6px;cursor:pointer}"
                + ".row{display:flex;gap:8px;margin-top:10px;flex-wrap:wrap;align-items:center}"
                + "input.txt{flex:1;min-width:0;padding:11px 12px;border-radius:10px;border:1px solid #2B303D;"
                + "background:#222631;color:#F3F4F6;font-size:15px}"
                + "button,a.btn{padding:10px 12px;border-radius:10px;border:1px solid #2B303D;background:#222631;"
                + "color:#F3F4F6;font-weight:600;font-size:13px;cursor:pointer;text-decoration:none;text-align:center}"
                + "button.pri,a.pri{background:#FF4E45;border-color:#FF4E45;color:#fff}"
                + "button.active{border-color:#FF4E45;color:#FF4E45;background:#2D181B}"
                + ".ctrl button{flex:1;min-width:56px}"
                + ".item{display:flex;gap:10px;align-items:center;padding:10px 0;border-top:1px solid #2B303D}"
                + ".item:first-child{border-top:none}.meta{flex:1;min-width:0}"
                + ".it{font-size:14px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}"
                + ".iu{font-size:12px;color:#A1A7B3;margin-top:2px}"
                + ".foot{text-align:center;margin:8px 0 4px;font-size:12px;color:#A1A7B3}"
                + ".foot a{color:#FF4E45;text-decoration:none;font-weight:600}"
                + "</style></head><body>"
                + "<div class='box apk' id='apkCard'>"
                + "<div class='hdr'><div><h1>Install TubePocket APK</h1>"
                + "<p class='sub' id='apkMeta'>Android app available to install or cast</p></div>"
                + "<button onclick='hideApk()' style='padding:6px 10px'>✕</button></div>"
                + "<div class='row'><a class='btn pri' style='flex:1' href='/tubepocket.apk'>Download TubePocket.apk</a></div>"
                + "</div>"
                + "<div class='box'>"
                + "<div class='hdr' style='margin-bottom:8px'><span class='badge' id='npBadge'>Connecting…</span>"
                + "<span class='badge' id='npQual'></span></div>"
                + "<div class='np'><img id='npThumb' alt=''>"
                + "<div class='meta'><h1 id='npTitle'>TubePocket Headless Remote</h1>"
                + "<p class='sub' id='npMeta'>Connecting…</p>"
                + "<p class='sub' id='npStats' style='margin-top:3px;display:none'></p></div></div>"
                + "<div class='seekwrap'>"
                + "<input type='range' id='seekBar' min='0' max='1000' value='0'>"
                + "<div class='times'><span id='tCur'>0:00</span><span id='tDur'>0:00</span></div>"
                + "</div>"
                + "<div class='row ctrl'>"
                + "<button onclick=\"ctrl({cmd:'prev'})\">Prev</button>"
                + "<button onclick=\"ctrl({cmd:'seek_back'})\">-10s</button>"
                + "<button class='pri' id='ppBtn' onclick=\"ctrl({cmd:'play_pause'})\">Play</button>"
                + "<button onclick=\"ctrl({cmd:'seek_fwd'})\">+10s</button>"
                + "<button onclick=\"ctrl({cmd:'next'})\">Next</button>"
                + "</div>"
                + "<div class='row ctrl'>"
                + "<select id='qualSel' onchange='pickQual(this.value)' style='flex:1;min-width:85px;padding:9px;border-radius:10px;border:1px solid #2B303D;background:#222631;color:#F3F4F6;font-weight:600;font-size:12px'></select>"
                + "<select id='dubSel' onchange='pickDub(this.value)' style='flex:1;min-width:85px;padding:9px;border-radius:10px;border:1px solid #2B303D;background:#222631;color:#F3F4F6;font-weight:600;font-size:12px'></select>"
                + "<select id='ccSel' onchange='pickCc(this.value)' style='flex:1;min-width:85px;padding:9px;border-radius:10px;border:1px solid #2B303D;background:#222631;color:#F3F4F6;font-weight:600;font-size:12px'></select>"
                + "</div>"
                + "<div class='row ctrl'>"
                + "<button id='spdBtn' onclick='cycleSpeed()'>1.0x</button>"
                + "<button id='loopBtn' onclick=\"ctrl({cmd:'repeat'})\">Loop</button>"
                + "<button id='aoBtn' onclick=\"ctrl({cmd:'audio_only'})\">Audio Only</button>"
                + "<button id='miniBtn' onclick=\"ctrl({cmd:'mini_player'})\">Mini</button>"
                + "<button id='fsBtn' onclick=\"ctrl({cmd:'fullscreen'})\">Full</button>"
                + "</div>"
                + "<div class='row' style='margin-top:10px'>"
                + "<span class='sub' style='min-width:54px' id='volLbl'>Vol</span>"
                + "<input type='range' id='volBar' min='0' max='15' value='0' style='flex:1'>"
                + "</div></div>"
                + "<div class='box'><div class='row' style='margin-top:0'>"
                + "<input class='txt' id='q' placeholder='Search YouTube or paste URL...' "
                + "onkeydown=\"if(event.key==='Enter')goSearch()\">"
                + "<button class='pri' onclick='goSearch()'>Search</button>"
                + "<button onclick='playUrlInput()'>Play URL</button>"
                + "</div></div>"
                + "<div class='box' id='resBox' style='display:none'></div>"
                + "<div class='box' id='queueBox' style='display:none'>"
                + "<div class='hdr' style='margin-bottom:6px'><h1>Up Next Queue</h1>"
                + "<button onclick=\"ctrl({cmd:'queue_clear'})\" style='padding:5px 10px;font-size:12px'>Clear</button></div>"
                + "<div id='queueList'></div></div>"
                + "<div class='foot'>TubePocket • <a href='/tubepocket.apk'>Android APK</a></div>"
                + "<script>"
                + "var st={isPlaying:false,positionMs:0,durationMs:0,speed:1.0,maxVolume:15,volume:0};"
                + "var localPosMs=0,scrubbing=false,volScrubbing=false,apkDismissed=false;"
                + "var isAndroid=/Android/i.test(navigator.userAgent||'');"
                + "function fmt(ms){var s=Math.max(0,(ms/1000)|0);var h=(s/3600)|0,m=((s%3600)/60)|0,r=s%60;"
                + "if(h>0)return h+':'+(m<10?'0':'')+m+':'+(r<10?'0':'')+r;return m+':'+(r<10?'0':'')+r;}"
                + "function hideApk(){apkDismissed=true;document.getElementById('apkCard').style.display='none';}"
                + "function updateSeekUi(posMs,durMs){"
                + "document.getElementById('tCur').textContent=fmt(posMs);"
                + "document.getElementById('tDur').textContent=fmt(durMs);"
                + "document.getElementById('seekBar').value=durMs>0?Math.min(1000,Math.max(0,Math.round(posMs*1000/durMs))):0;"
                + "}"
                + "function applyStatus(d){if(!d||!d.device)return;st=d;"
                + "if(isAndroid&&!apkDismissed){document.getElementById('apkCard').style.display='block';"
                + "document.getElementById('apkMeta').textContent='v'+(d.version||'0.1.0')+' • '+(d.apkSizeMb||0)+' MB (Android 8.0+)';}"
                + "var img=document.getElementById('npThumb');"
                + "if(d.thumbnailUrl){img.src=d.thumbnailUrl;img.style.display='block';}else{img.style.display='none';}"
                + "document.getElementById('npTitle').textContent=d.playingTitle||('Idle on '+d.device);"
                + "document.getElementById('npMeta').textContent=(d.playingUploader||d.device)+(d.queueSize?' • Queue: '+d.queueSize:'');"
                + "var nps=document.getElementById('npStats');nps.textContent=d.videoStatsText||'';nps.style.display=d.videoStatsText?'block':'none';"
                + "var b=document.getElementById('npBadge');"
                + "var stateTxt=d.isLoading?'Loading…':(d.playbackState===2?'Buffering…':(d.isPlaying?'Playing':(d.playingTitle?'Paused':'Idle')));"
                + "b.textContent=stateTxt;b.className=d.isPlaying?'badge on':'badge';"
                + "var q=document.getElementById('npQual');q.textContent=d.qualityLabel||'';q.style.display=d.qualityLabel?'inline-block':'none';"
                + "document.getElementById('ppBtn').textContent=d.isPlaying?'Pause':'Play';"
                + "document.getElementById('aoBtn').className=d.audioOnly?'active':'';"
                + "document.getElementById('loopBtn').className=d.repeatOne?'active':'';"
                + "document.getElementById('miniBtn').className=d.isMiniPlayer?'active':'';"
                + "document.getElementById('fsBtn').className=d.isFullscreen?'active':'';"
                + "document.getElementById('spdBtn').textContent=(Number(d.speed||1).toFixed(2).replace(/\\.00$/,'').replace(/(\\.\\d)0$/,'$1'))+'x';"
                + "syncSelectors(d);"
                + "if(!scrubbing){localPosMs=d.positionMs||0;updateSeekUi(localPosMs,d.durationMs||0);}"
                + "if(!volScrubbing){var vb=document.getElementById('volBar');vb.max=d.maxVolume||15;vb.value=d.volume||0;"
                + "document.getElementById('volLbl').textContent='Vol '+(d.volume||0)+'/'+(d.maxVolume||15);}"
                + "renderQueue(d.queue||[]);"
                + "}"
                + "function syncSelectors(d){"
                + "var qs=document.getElementById('qualSel');qs.innerHTML='';"
                + "if(d.qualities&&d.qualities.length){qs.disabled=false;d.qualities.forEach(x=>{var o=document.createElement('option');o.value=x.index;o.textContent=x.label;o.selected=(!d.audioOnly&&x.index===d.qualityIndex);qs.appendChild(o);});}else{qs.disabled=true;var o=document.createElement('option');o.textContent=d.qualityLabel||'HD';qs.appendChild(o);}"
                + "var ds=document.getElementById('dubSel');ds.innerHTML='';"
                + "if(d.dubs&&d.dubs.length){ds.disabled=false;d.dubs.forEach(x=>{var o=document.createElement('option');o.value=x.index;o.textContent='Dub: '+(x.shortLabel||x.label);o.selected=(x.index===d.dubIndex);ds.appendChild(o);});}else{ds.disabled=true;var o=document.createElement('option');o.textContent='Dub: Orig';ds.appendChild(o);}"
                + "var cs=document.getElementById('ccSel');cs.innerHTML='';"
                + "var off=document.createElement('option');off.value='off';off.textContent='CC: Off';off.selected=!d.subtitlesOn;cs.appendChild(off);"
                + "(d.subtitles||[]).forEach(x=>{var o=document.createElement('option');o.value='t:'+x.index;o.textContent='CC: '+x.label;o.selected=(d.subtitlesOn&&d.subtitleLabel===x.label);cs.appendChild(o);});"
                + "if(d.canAutoTranslateCc){[['vi','CC: Translate VI'],['en','CC: Translate EN']].forEach(p=>{var o=document.createElement('option');o.value='tr:'+p[0];o.textContent=p[1];o.selected=(d.subtitlesOn&&d.subtitleLangTag===p[0]&&(d.subtitleLabel||'').indexOf('Translated')===0);cs.appendChild(o);});}"
                + "}"
                + "function pickQual(v){if(v!==''&&!isNaN(Number(v)))ctrl({cmd:'quality',index:Number(v)});}"
                + "function pickDub(v){if(v!==''&&!isNaN(Number(v)))ctrl({cmd:'dub',index:Number(v)});}"
                + "function pickCc(v){if(v==='off')ctrl({cmd:'cc_off'});else if(v.indexOf('t:')===0)ctrl({cmd:'cc_track',index:Number(v.slice(2))});else if(v.indexOf('tr:')===0)ctrl({cmd:'cc_translate',lang:v.slice(3)});}"
                + "function renderQueue(list){var qb=document.getElementById('queueBox'),ql=document.getElementById('queueList');"
                + "if(!list.length){qb.style.display='none';ql.innerHTML='';return;}"
                + "qb.style.display='block';ql.innerHTML='';"
                + "list.forEach(it=>{var row=document.createElement('div');row.className='item';"
                + "var m=document.createElement('div');m.className='meta';"
                + "var t=document.createElement('div');t.className='it';t.textContent=it.title;"
                + "var u=document.createElement('div');u.className='iu';u.textContent=it.uploader+(it.durationText?' • '+it.durationText:'');"
                + "m.appendChild(t);m.appendChild(u);row.appendChild(m);"
                + "var bp=document.createElement('button');bp.className='pri';bp.textContent='Play';bp.onclick=()=>ctrl({cmd:'queue_play',index:it.index});"
                + "var br=document.createElement('button');br.textContent='✕';br.onclick=()=>ctrl({cmd:'queue_remove',index:it.index});"
                + "row.appendChild(bp);row.appendChild(br);ql.appendChild(row);});"
                + "}"
                + "async function refresh(){if(document.hidden)return;try{"
                + "const r=await fetch('/api/status');applyStatus(await r.json());"
                + "}catch(e){document.getElementById('npBadge').textContent='Offline';}}"
                + "async function ctrl(payload){try{const r=await fetch('/api/control',{method:'POST',headers:{'Content-Type':'application/json'},"
                + "body:JSON.stringify(payload)});applyStatus(await r.json());}catch(e){}}"
                + "function cycleSpeed(){var opts=[1.0,1.25,1.5,2.0,0.75];var cur=Number(st.speed||1.0);"
                + "var idx=opts.findIndex(x=>Math.abs(x-cur)<0.05);var nxt=opts[(idx+1)%opts.length];ctrl({cmd:'speed',speed:nxt});}"
                + "var sb=document.getElementById('seekBar');"
                + "sb.oninput=function(){scrubbing=true;var dur=st.durationMs||0;var p=Math.round(dur*(Number(sb.value)/1000));"
                + "localPosMs=p;updateSeekUi(p,dur);};"
                + "sb.onchange=function(){scrubbing=false;var dur=st.durationMs||0;var p=Math.round(dur*(Number(sb.value)/1000));"
                + "localPosMs=p;ctrl({cmd:'seek',positionMs:p});};"
                + "var vb=document.getElementById('volBar');"
                + "vb.oninput=function(){volScrubbing=true;document.getElementById('volLbl').textContent='Vol '+vb.value+'/'+(st.maxVolume||15);};"
                + "vb.onchange=function(){volScrubbing=false;ctrl({cmd:'volume',volume:Number(vb.value)});};"
                + "async function playUrl(u){await fetch('/api/play',{method:'POST',headers:{'Content-Type':'application/json'},"
                + "body:JSON.stringify({url:u})});setTimeout(refresh,450);}"
                + "async function qAdd(it){await fetch('/api/queue',{method:'POST',headers:{'Content-Type':'application/json'},"
                + "body:JSON.stringify({url:it.url,title:it.title,uploader:it.uploader,durationSeconds:it.duration,thumbnailUrl:it.thumbnail||''})});refresh();}"
                + "function playUrlInput(){const v=document.getElementById('q').value.trim();if(v)playUrl(v);}"
                + "async function goSearch(){const v=document.getElementById('q').value.trim();if(!v)return;"
                + "if(v.startsWith('http://')||v.startsWith('https://')){playUrl(v);return;}"
                + "const box=document.getElementById('resBox');box.style.display='block';box.innerHTML='<p class=sub>Searching...</p>';"
                + "try{const r=await fetch('/api/search?q='+encodeURIComponent(v));const d=await r.json();"
                + "box.innerHTML='';(d.items||[]).forEach(it=>{"
                + "const row=document.createElement('div');row.className='item';"
                + "const m=document.createElement('div');m.className='meta';"
                + "const t=document.createElement('div');t.className='it';t.textContent=it.title;"
                + "const u=document.createElement('div');u.className='iu';u.textContent=it.uploader+' • '+(it.durationText||'');"
                + "m.appendChild(t);m.appendChild(u);row.appendChild(m);"
                + "const bp=document.createElement('button');bp.className='pri';bp.textContent='Play';bp.onclick=()=>playUrl(it.url);"
                + "const bq=document.createElement('button');bq.textContent='+Q';bq.onclick=()=>qAdd(it);"
                + "row.appendChild(bp);row.appendChild(bq);box.appendChild(row);});"
                + "if(!(d.items||[]).length)box.innerHTML='<p class=sub>No videos found.</p>';"
                + "}catch(e){box.innerHTML='<p class=sub>Search error.</p>';}}"
                + "setInterval(function(){if(!document.hidden&&st.isPlaying&&!scrubbing){"
                + "localPosMs=Math.min(st.durationMs||localPosMs+1000,localPosMs+1000);"
                + "updateSeekUi(localPosMs,st.durationMs||0);}},1000);"
                + "refresh();setInterval(refresh,3000);"
                + "</script></body></html>";
    }
}
