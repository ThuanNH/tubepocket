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

import vn.local.tubepocket.TubePocketApp;
import vn.local.tubepocket.auth.OAuthStore;
import vn.local.tubepocket.data.LocalPlaylistStore;
import vn.local.tubepocket.data.PlaylistItem;
import vn.local.tubepocket.data.VideoItem;
import vn.local.tubepocket.extractor.ExtractedVideo;
import vn.local.tubepocket.extractor.YouTubeAccountApi;
import vn.local.tubepocket.extractor.YouTubeRepository;
import vn.local.tubepocket.playback.PlaybackService;
import vn.local.tubepocket.ui.MainActivity;

public final class CarReceiverServer {
    public static final int DEFAULT_PORT = 8787;
    public static final String NSD_SERVICE_TYPE = "_tubepocket._tcp.";
    private static final String PKG_MOBILE = "vn.local.tubepocket";
    private static final String PKG_TV = "vn.local.tubepocket.tv";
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
            writeText(out, "200 OK", "text/html; charset=utf-8", loadWebRemoteHtml());
            return;
        }

        if ("/tubepocket-mobile.apk".equals(path) && ("GET".equals(method) || "HEAD".equals(method))) {
            serveApkFile(client, out, method, resolveApkFile(PKG_MOBILE), "TubePocket.apk");
            return;
        }

        if ("/tubepocket-tv.apk".equals(path) && ("GET".equals(method) || "HEAD".equals(method))) {
            serveApkFile(client, out, method, resolveApkFile(PKG_TV), "TubePocketTV.apk");
            return;
        }

        if ("/tubepocket.apk".equals(path) && ("GET".equals(method) || "HEAD".equals(method))) {
            String fallbackName = PKG_TV.equals(service.getPackageName())
                    ? "TubePocketTV.apk" : "TubePocket.apk";
            serveApkFile(client, out, method, resolveApkFile(service.getPackageName()), fallbackName);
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
                int limit = Math.min(20, results.size());
                for (int i = 0; i < limit; i++) {
                    items.put(videoToJson(results.get(i)));
                }
                JSONObject resp = new JSONObject();
                resp.put("items", items);
                writeText(out, "200 OK", "application/json; charset=utf-8", resp.toString());
            } catch (Throwable error) {
                writeJsonError(out, "500 Internal Server Error", error.getMessage());
            }
            return;
        }

        if ("/api/home".equals(path) && "GET".equals(method)) {
            try {
                TubePocketApp app = getApp();
                OAuthStore store = app != null ? app.getOAuthStore() : null;
                boolean signedIn = store != null && store.isSignedIn();
                JSONObject resp = new JSONObject();
                resp.put("signedIn", signedIn);
                if (!signedIn) {
                    resp.put("source", "Sign in on receiver for Home Feed");
                    resp.put("items", new JSONArray());
                } else {
                    YouTubeAccountApi.HomeResult res = YouTubeAccountApi.fetchHomeCookieSync(store);
                    resp.put("source", res.sourceLabel);
                    resp.put("items", videosToJsonArray(res.videos, 40));
                }
                writeText(out, "200 OK", "application/json; charset=utf-8", resp.toString());
            } catch (Throwable error) {
                writeJsonError(out, "500 Internal Server Error", error.getMessage());
            }
            return;
        }

        if ("/api/playlists".equals(path) && "GET".equals(method)) {
            try {
                TubePocketApp app = getApp();
                OAuthStore store = app != null ? app.getOAuthStore() : null;
                boolean signedIn = store != null && store.isSignedIn();
                JSONArray items = new JSONArray();
                if (app != null) {
                    for (PlaylistItem pl : app.getLocalPlaylistStore().getPlaylistSummaries()) {
                        items.put(playlistToJson(pl, true));
                    }
                }
                String remoteError = null;
                if (signedIn) {
                    try {
                        for (PlaylistItem pl : YouTubeAccountApi.fetchMyPlaylistsCookieSync(store)) {
                            items.put(playlistToJson(pl, false));
                        }
                    } catch (Throwable err) {
                        remoteError = err.getMessage();
                    }
                }
                JSONObject resp = new JSONObject();
                resp.put("signedIn", signedIn);
                resp.put("items", items);
                if (remoteError != null) resp.put("error", remoteError);
                writeText(out, "200 OK", "application/json; charset=utf-8", resp.toString());
            } catch (Throwable error) {
                writeJsonError(out, "500 Internal Server Error", error.getMessage());
            }
            return;
        }

        if ("/api/playlist".equals(path) && "GET".equals(method)) {
            String id = extractQueryParam(query, "id");
            if (id == null || id.trim().isEmpty()) {
                writeJsonError(out, "400 Bad Request", "Missing playlist id");
                return;
            }
            String cleanId = id.trim();
            try {
                TubePocketApp app = getApp();
                JSONObject resp = new JSONObject();
                resp.put("id", cleanId);
                if (LocalPlaylistStore.isLocalId(cleanId)) {
                    resp.put("isLocal", true);
                    List<VideoItem> list = app != null
                            ? app.getLocalPlaylistStore().getVideos(cleanId) : List.of();
                    resp.put("items", videosToJsonArray(list, 100));
                } else {
                    resp.put("isLocal", false);
                    OAuthStore store = app != null ? app.getOAuthStore() : null;
                    if (store == null || !store.isSignedIn()) {
                        writeJsonError(out, "401 Unauthorized", "Sign in on receiver for YouTube playlists");
                        return;
                    }
                    List<VideoItem> list = YouTubeAccountApi.fetchPlaylistVideosCookieSync(store, cleanId);
                    resp.put("items", videosToJsonArray(list, 100));
                }
                writeText(out, "200 OK", "application/json; charset=utf-8", resp.toString());
            } catch (Throwable error) {
                writeJsonError(out, "500 Internal Server Error", error.getMessage());
            }
            return;
        }

        if ("/api/playlist/create".equals(path) && "POST".equals(method)) {
            try {
                TubePocketApp app = getApp();
                if (app == null) {
                    writeJsonError(out, "500 Internal Server Error", "App unavailable");
                    return;
                }
                JSONObject json = new JSONObject(bodyStr.isEmpty() ? "{}" : bodyStr);
                String title = json.optString("title", "My Playlist");
                VideoItem initial = parseVideoItemJson(json.optJSONObject("video"));
                PlaylistItem created = app.getLocalPlaylistStore().createPlaylist(title, initial);
                JSONObject resp = new JSONObject();
                resp.put("ok", true);
                resp.put("playlist", playlistToJson(created, true));
                writeText(out, "200 OK", "application/json; charset=utf-8", resp.toString());
            } catch (Throwable error) {
                writeJsonError(out, "400 Bad Request", error.getMessage());
            }
            return;
        }

        if ("/api/playlist/add".equals(path) && "POST".equals(method)) {
            try {
                TubePocketApp app = getApp();
                JSONObject json = new JSONObject(bodyStr.isEmpty() ? "{}" : bodyStr);
                String playlistId = json.optString("playlistId", "").trim();
                VideoItem item = parseVideoItemJson(json.optJSONObject("video"));
                if (playlistId.isEmpty() || item == null) {
                    writeJsonError(out, "400 Bad Request", "Missing playlistId or video");
                    return;
                }
                JSONObject resp = new JSONObject();
                if (LocalPlaylistStore.isLocalId(playlistId) || json.optBoolean("isLocal", false)) {
                    boolean added = app != null
                            && app.getLocalPlaylistStore().addVideo(playlistId, item);
                    resp.put("ok", true);
                    resp.put("added", added);
                } else {
                    String vid = item.extractVideoId();
                    OAuthStore store = app != null ? app.getOAuthStore() : null;
                    if (vid == null || vid.isEmpty()) {
                        writeJsonError(out, "400 Bad Request", "Invalid YouTube video ID");
                        return;
                    }
                    if (store == null || !store.isSignedIn()) {
                        writeJsonError(out, "401 Unauthorized", "Sign in on receiver for YouTube playlists");
                        return;
                    }
                    YouTubeAccountApi.addVideoToCookiePlaylistSync(store, playlistId, vid);
                    resp.put("ok", true);
                    resp.put("added", true);
                }
                writeText(out, "200 OK", "application/json; charset=utf-8", resp.toString());
            } catch (Throwable error) {
                writeJsonError(out, "500 Internal Server Error", error.getMessage());
            }
            return;
        }

        if ("/api/playlist/remove".equals(path) && "POST".equals(method)) {
            try {
                TubePocketApp app = getApp();
                JSONObject json = new JSONObject(bodyStr.isEmpty() ? "{}" : bodyStr);
                String playlistId = json.optString("playlistId", "").trim();
                String videoUrl = json.optString("url", "").trim();
                if (playlistId.isEmpty() || videoUrl.isEmpty() || app == null) {
                    writeJsonError(out, "400 Bad Request", "Missing playlistId or url");
                    return;
                }
                boolean removed = app.getLocalPlaylistStore().removeVideo(
                        playlistId, new VideoItem(videoUrl, "", "", null, 0L));
                writeText(out, "200 OK", "application/json", "{\"ok\":" + removed + "}");
            } catch (Throwable error) {
                writeJsonError(out, "400 Bad Request", error.getMessage());
            }
            return;
        }

        if ("/api/playlist/delete".equals(path) && "POST".equals(method)) {
            try {
                TubePocketApp app = getApp();
                JSONObject json = new JSONObject(bodyStr.isEmpty() ? "{}" : bodyStr);
                String playlistId = json.optString("playlistId", "").trim();
                if (playlistId.isEmpty() || app == null) {
                    writeJsonError(out, "400 Bad Request", "Missing playlistId");
                    return;
                }
                boolean deleted = app.getLocalPlaylistStore().deletePlaylist(playlistId);
                writeText(out, "200 OK", "application/json", "{\"ok\":" + deleted + "}");
            } catch (Throwable error) {
                writeJsonError(out, "400 Bad Request", error.getMessage());
            }
            return;
        }

        if ("/api/history".equals(path) && "GET".equals(method)) {
            try {
                TubePocketApp app = getApp();
                List<VideoItem> list = app != null ? app.getHistoryStore().getAll() : List.of();
                JSONObject resp = new JSONObject();
                resp.put("items", videosToJsonArray(list, 50));
                writeText(out, "200 OK", "application/json; charset=utf-8", resp.toString());
            } catch (Throwable error) {
                writeJsonError(out, "500 Internal Server Error", error.getMessage());
            }
            return;
        }

        if ("/api/history/clear".equals(path) && "POST".equals(method)) {
            TubePocketApp app = getApp();
            if (app != null) app.getHistoryStore().clear();
            writeText(out, "200 OK", "application/json", "{\"ok\":true}");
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
            case "refresh": {
                ExtractedVideo current = service.getCurrentVideo();
                if (current == null) return false;
                long posMs = player != null ? Math.max(0L, player.getCurrentPosition()) : 0L;
                boolean wasPlaying = player != null && player.isPlaying();
                service.loadAndPlayWithState(
                        current.item.url, posMs, wasPlaying, null, null, null);
                return true;
            }
            case "queue_move":
                return service.moveQueueItem(
                        body.optInt("from", -1), body.optInt("to", -1));
            case "play_all": {
                JSONArray arr = body.optJSONArray("items");
                if (arr == null || arr.length() == 0) return false;
                List<VideoItem> items = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    VideoItem vi = parseVideoItemJson(arr.optJSONObject(i));
                    if (vi != null) items.add(vi);
                }
                if (items.isEmpty()) return false;
                service.playPlaylist(items);
                if (!service.isAudioOnly()) {
                    Intent bringUp = new Intent(service, MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                    service.startActivity(bringUp);
                }
                return true;
            }
            default:
                return false;
        }
    }

    @Nullable
    private TubePocketApp getApp() {
        return service.getApplication() instanceof TubePocketApp app ? app : null;
    }

    @Nullable
    private static VideoItem parseVideoItemJson(@Nullable JSONObject json) {
        if (json == null) return null;
        String validUrl = YouTubeRepository.extractYouTubeUrl(json.optString("url", ""));
        if (validUrl == null) return null;
        String title = json.optString("title", "YouTube video").trim();
        String uploader = json.optString("uploader", "YouTube").trim();
        String thumb = json.optString("thumbnail", json.optString("thumbnailUrl", "")).trim();
        long dur = Math.max(0L, json.optLong("duration", json.optLong("durationSeconds", 0L)));
        String date = json.optString("uploadDateText", "").trim();
        return new VideoItem(
                validUrl,
                title.isEmpty() ? "YouTube video" : title,
                uploader.isEmpty() ? "YouTube" : uploader,
                thumb.isEmpty() ? null : thumb,
                dur,
                date.isEmpty() ? null : date);
    }

    @NonNull
    private static JSONObject videoToJson(@NonNull VideoItem v) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("url", v.url);
            String vid = v.extractVideoId();
            obj.put("videoId", vid != null ? vid : "");
            obj.put("title", v.title);
            obj.put("uploader", v.uploader);
            obj.put("duration", v.durationSeconds);
            obj.put("durationText", v.formattedDuration());
            obj.put("thumbnail", v.thumbnailUrl != null ? v.thumbnailUrl : "");
            obj.put("uploadDateText", v.uploadDateText != null ? v.uploadDateText : "");
        } catch (Throwable ignored) {
        }
        return obj;
    }

    @NonNull
    private static JSONArray videosToJsonArray(@NonNull List<VideoItem> list, int max) {
        JSONArray arr = new JSONArray();
        int limit = Math.min(max, list.size());
        for (int i = 0; i < limit; i++) {
            arr.put(videoToJson(list.get(i)));
        }
        return arr;
    }

    @NonNull
    private static JSONObject playlistToJson(@NonNull PlaylistItem pl, boolean isLocal) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("id", pl.id);
            obj.put("title", pl.title);
            obj.put("subtitle", pl.subtitle);
            obj.put("thumbnail", pl.thumbnailUrl != null ? pl.thumbnailUrl : "");
            obj.put("itemCount", pl.itemCount);
            obj.put("isLocal", isLocal);
        } catch (Throwable ignored) {
        }
        return obj;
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
            obj.put("playingVideoId", current != null ? current.videoId : "");
            obj.put("ageRestricted", current != null && current.ageRestricted);
            obj.put("thumbnailUrl", current != null && current.item.thumbnailUrl != null ? current.item.thumbnailUrl : "");

            TubePocketApp app = getApp();
            OAuthStore store = app != null ? app.getOAuthStore() : null;
            boolean signedIn = store != null && store.isSignedIn();
            obj.put("isSignedIn", signedIn);
            String accName = store != null ? store.getAccountName() : null;
            String accEmail = store != null ? store.getAccountEmail() : null;
            obj.put("accountName", accName != null ? accName : "");
            obj.put("accountEmail", accEmail != null ? accEmail : "");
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
                JSONObject qo = videoToJson(qList.get(i));
                qo.put("index", i);
                qArr.put(qo);
            }
            obj.put("queue", qArr);
            obj.put("related", current != null
                    ? videosToJsonArray(current.relatedVideos, 20)
                    : new JSONArray());

            obj.put("version", resolveVersionName());
            File selfApk = resolveApkFile(service.getPackageName());
            double sizeMb = selfApk != null ? selfApk.length() / (1024.0 * 1024.0) : 0.0;
            obj.put("apkSizeMb", Math.round(sizeMb * 10.0) / 10.0);

            File mobileApk = resolveApkFile(PKG_MOBILE);
            File tvApk = resolveApkFile(PKG_TV);
            obj.put("hostVariant", PKG_TV.equals(service.getPackageName()) ? "tv" : "mobile");
            obj.put("mobileApkAvailable", mobileApk != null);
            obj.put("mobileApkSizeMb", mobileApk != null
                    ? Math.round((mobileApk.length() / (1024.0 * 1024.0)) * 10.0) / 10.0 : 0.0);
            obj.put("mobileApkVersion", mobileApk != null ? resolveVersionName(PKG_MOBILE) : "");
            obj.put("tvApkAvailable", tvApk != null);
            obj.put("tvApkSizeMb", tvApk != null
                    ? Math.round((tvApk.length() / (1024.0 * 1024.0)) * 10.0) / 10.0 : 0.0);
            obj.put("tvApkVersion", tvApk != null ? resolveVersionName(PKG_TV) : "");
            return obj;
        }, new JSONObject());
    }

    private void serveApkFile(
            @NonNull Socket client,
            @NonNull OutputStream out,
            @NonNull String method,
            @Nullable File apkFile,
            @NonNull String filename) throws IOException {
        if (apkFile == null || !apkFile.isFile() || !apkFile.canRead()) {
            writeText(out, "404 Not Found", "text/plain; charset=utf-8", "APK not found");
            return;
        }
        client.setSoTimeout(30000);
        long len = apkFile.length();
        String headers = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: application/vnd.android.package-archive\r\n"
                + "Content-Disposition: attachment; filename=\"" + filename + "\"\r\n"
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
    }

    @Nullable
    private File resolveApkFile(@NonNull String pkgName) {
        try {
            String src = pkgName.equals(service.getPackageName())
                    ? service.getApplicationInfo().sourceDir
                    : service.getPackageManager().getApplicationInfo(pkgName, 0).sourceDir;
            File f = src != null ? new File(src) : null;
            return (f != null && f.isFile() && f.canRead()) ? f : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @NonNull
    private String resolveVersionName() {
        return resolveVersionName(service.getPackageName());
    }

    @NonNull
    private String resolveVersionName(@NonNull String pkgName) {
        try {
            PackageInfo info = service.getPackageManager().getPackageInfo(pkgName, 0);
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
    private String loadWebRemoteHtml() {
        try (InputStream is = service.getAssets().open("web_remote.html")) {
            byte[] buf = new byte[4096];
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            int n;
            while ((n = is.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            return baos.toString(StandardCharsets.UTF_8.name());
        } catch (IOException e) {
            Log.e(TAG, "Failed to load web_remote.html asset", e);
            return "<!doctype html><html><body style='background:#0F1115;color:#F3F4F6;font-family:sans-serif;padding:24px'>"
                    + "<h2>TubePocket Remote</h2><p>Unable to load remote UI.</p></body></html>";
        }
    }
}
