package vn.local.tubepocket.share;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import vn.local.tubepocket.data.VideoItem;

public final class CarRemoteClient {
    public interface Callback<T> {
        void onSuccess(@NonNull T result);
        void onError(@NonNull String message);
    }

    public static final class OptionItem {
        public final int index;
        @NonNull public final String label;
        @NonNull public final String shortLabel;
        public final boolean isDefault;

        public OptionItem(
                int index,
                @NonNull String label,
                @NonNull String shortLabel,
                boolean isDefault) {
            this.index = index;
            this.label = label;
            this.shortLabel = shortLabel;
            this.isDefault = isDefault;
        }
    }

    public static final class StatusInfo {
        @NonNull public final String device;
        @NonNull public final String playingTitle;
        @NonNull public final String playingUploader;
        @NonNull public final String playingUrl;
        @NonNull public final String thumbnailUrl;
        @NonNull public final String videoStatsText;
        public final boolean isPlaying;
        public final boolean isLoading;
        public final int playbackState;
        public final boolean audioOnly;
        public final boolean repeatOne;
        public final boolean subtitlesOn;
        @NonNull public final String subtitleLabel;
        @NonNull public final String subtitleLangTag;
        public final boolean canAutoTranslateCc;
        @NonNull public final List<OptionItem> subtitles;
        public final long positionMs;
        public final long durationMs;
        public final float speed;
        @NonNull public final String qualityLabel;
        public final int qualityIndex;
        @NonNull public final List<OptionItem> qualities;
        public final int dubIndex;
        @NonNull public final String dubLabel;
        public final boolean dubIsOriginal;
        @NonNull public final List<OptionItem> dubs;
        public final boolean isFullscreen;
        public final boolean isMiniPlayer;
        public final int volume;
        public final int maxVolume;
        public final int queueSize;

        public StatusInfo(
                @NonNull String device,
                @NonNull String playingTitle,
                @NonNull String playingUploader,
                @NonNull String playingUrl,
                @NonNull String thumbnailUrl,
                @NonNull String videoStatsText,
                boolean isPlaying,
                boolean isLoading,
                int playbackState,
                boolean audioOnly,
                boolean repeatOne,
                boolean subtitlesOn,
                @NonNull String subtitleLabel,
                @NonNull String subtitleLangTag,
                boolean canAutoTranslateCc,
                @NonNull List<OptionItem> subtitles,
                long positionMs,
                long durationMs,
                float speed,
                @NonNull String qualityLabel,
                int qualityIndex,
                @NonNull List<OptionItem> qualities,
                int dubIndex,
                @NonNull String dubLabel,
                boolean dubIsOriginal,
                @NonNull List<OptionItem> dubs,
                boolean isFullscreen,
                boolean isMiniPlayer,
                int volume,
                int maxVolume,
                int queueSize) {
            this.device = device;
            this.playingTitle = playingTitle;
            this.playingUploader = playingUploader;
            this.playingUrl = playingUrl;
            this.thumbnailUrl = thumbnailUrl;
            this.videoStatsText = videoStatsText;
            this.isPlaying = isPlaying;
            this.isLoading = isLoading;
            this.playbackState = playbackState;
            this.audioOnly = audioOnly;
            this.repeatOne = repeatOne;
            this.subtitlesOn = subtitlesOn;
            this.subtitleLabel = subtitleLabel;
            this.subtitleLangTag = subtitleLangTag;
            this.canAutoTranslateCc = canAutoTranslateCc;
            this.subtitles = subtitles;
            this.positionMs = positionMs;
            this.durationMs = durationMs;
            this.speed = speed;
            this.qualityLabel = qualityLabel;
            this.qualityIndex = qualityIndex;
            this.qualities = qualities;
            this.dubIndex = dubIndex;
            this.dubLabel = dubLabel;
            this.dubIsOriginal = dubIsOriginal;
            this.dubs = dubs;
            this.isFullscreen = isFullscreen;
            this.isMiniPlayer = isMiniPlayer;
            this.volume = volume;
            this.maxVolume = maxVolume;
            this.queueSize = queueSize;
        }

        @NonNull
        private static List<OptionItem> parseOptions(@Nullable JSONArray arr) {
            if (arr == null || arr.length() == 0) return Collections.emptyList();
            List<OptionItem> out = new ArrayList<>(arr.length());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                int idx = o.optInt("index", i);
                String label = o.optString("label", "");
                String shortLabel = o.optString("shortLabel", label);
                boolean isDefault = o.optBoolean("isOriginal", o.optBoolean("isDefault", false));
                out.add(new OptionItem(idx, label, shortLabel, isDefault));
            }
            return Collections.unmodifiableList(out);
        }

        @NonNull
        public static StatusInfo fromJson(@NonNull JSONObject json, @NonNull String fallbackDevice) {
            long posMs = json.has("positionMs")
                    ? json.optLong("positionMs", 0L)
                    : Math.max(0L, json.optLong("positionSec", 0L)) * 1000L;
            long durMs = json.has("durationMs")
                    ? json.optLong("durationMs", 0L)
                    : Math.max(0L, json.optLong("durationSec", 0L)) * 1000L;
            return new StatusInfo(
                    json.optString("device", fallbackDevice),
                    json.optString("playingTitle", ""),
                    json.optString("playingUploader", ""),
                    json.optString("playingUrl", ""),
                    json.optString("thumbnailUrl", ""),
                    json.optString("videoStatsText", ""),
                    json.optBoolean("isPlaying", false),
                    json.optBoolean("isLoading", false),
                    json.optInt("playbackState", 1),
                    json.optBoolean("audioOnly", false),
                    json.optBoolean("repeatOne", false),
                    json.optBoolean("subtitlesOn", false),
                    json.optString("subtitleLabel", ""),
                    json.optString("subtitleLangTag", ""),
                    json.optBoolean("canAutoTranslateCc", false),
                    parseOptions(json.optJSONArray("subtitles")),
                    Math.max(0L, posMs),
                    Math.max(0L, durMs),
                    (float) json.optDouble("speed", 1.0),
                    json.optString("qualityLabel", ""),
                    json.optInt("qualityIndex", 0),
                    parseOptions(json.optJSONArray("qualities")),
                    json.optInt("dubIndex", 0),
                    json.optString("dubLabel", "Orig"),
                    json.optBoolean("dubIsOriginal", true),
                    parseOptions(json.optJSONArray("dubs")),
                    json.optBoolean("isFullscreen", false),
                    json.optBoolean("isMiniPlayer", false),
                    Math.max(0, json.optInt("volume", 0)),
                    Math.max(1, json.optInt("maxVolume", 15)),
                    Math.max(0, json.optInt("queueSize", 0)));
        }
    }

    public static final class HostPort {
        @NonNull public final String host;
        public final int port;

        public HostPort(@NonNull String host, int port) {
            this.host = host;
            this.port = port;
        }
    }

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tp-car-client");
        t.setDaemon(true);
        return t;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private CarRemoteClient() {}

    @Nullable
    public static HostPort parseHostPort(@Nullable String raw, int defaultPort) {
        if (raw == null) return null;
        String cleaned = raw.trim();
        if (cleaned.isEmpty()) return null;
        if (cleaned.startsWith("http://")) cleaned = cleaned.substring(7);
        else if (cleaned.startsWith("https://")) cleaned = cleaned.substring(8);
        int slash = cleaned.indexOf('/');
        if (slash >= 0) cleaned = cleaned.substring(0, slash);
        cleaned = cleaned.trim();
        if (cleaned.isEmpty()) return null;

        int colon = cleaned.lastIndexOf(':');
        if (colon > 0 && colon < cleaned.length() - 1) {
            String h = cleaned.substring(0, colon).trim();
            try {
                int p = Integer.parseInt(cleaned.substring(colon + 1).trim());
                if (p > 0 && p <= 65535 && !h.isEmpty()) {
                    return new HostPort(h, p);
                }
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return new HostPort(cleaned, defaultPort);
    }

    public static void ping(@NonNull String host, int port, @NonNull Callback<StatusInfo> callback) {
        fetchStatus(host, port, callback);
    }

    public static void fetchStatus(@NonNull String host, int port, @NonNull Callback<StatusInfo> callback) {
        EXECUTOR.execute(() -> {
            try {
                String body = requestSync(host, port, "GET", "/api/status", null);
                JSONObject json = new JSONObject(body);
                StatusInfo info = StatusInfo.fromJson(json, host);
                MAIN.post(() -> callback.onSuccess(info));
            } catch (Throwable e) {
                String msg = e.getMessage() != null ? e.getMessage() : "Connection failed";
                MAIN.post(() -> callback.onError(msg));
            }
        });
    }

    public static void sendPlay(
            @NonNull String host,
            int port,
            @NonNull String videoUrl,
            @NonNull Callback<Boolean> callback) {
        sendPlay(host, port, videoUrl, false, callback);
    }

    public static void sendPlay(@NonNull String host, int port, @NonNull String videoUrl,
            boolean queueOnly, @NonNull Callback<Boolean> callback) {
        try {
            String json = new JSONObject().put("url", videoUrl).put("queueOnly", queueOnly).toString();
            postJsonAsync(host, port, "/api/play", json, callback);
        } catch (Throwable e) {
            MAIN.post(() -> callback.onError("Invalid URL"));
        }
    }

    public static void sendPlayWithState(
            @NonNull String host,
            int port,
            @NonNull String videoUrl,
            long positionMs,
            boolean playWhenReady,
            boolean audioOnly,
            boolean repeatOne,
            float speed,
            @NonNull Callback<Boolean> callback) {
        try {
            JSONObject obj = new JSONObject()
                    .put("url", videoUrl)
                    .put("positionMs", Math.max(0L, positionMs))
                    .put("playWhenReady", playWhenReady)
                    .put("audioOnly", audioOnly)
                    .put("repeatOne", repeatOne)
                    .put("speed", speed);
            postJsonAsync(host, port, "/api/play", obj.toString(), callback);
        } catch (Throwable e) {
            MAIN.post(() -> callback.onError("Invalid state payload"));
        }
    }

    public static void sendQueue(
            @NonNull String host,
            int port,
            @NonNull VideoItem item,
            @NonNull Callback<Boolean> callback) {
        try {
            JSONObject obj = new JSONObject()
                    .put("url", item.url)
                    .put("title", item.title)
                    .put("uploader", item.uploader)
                    .put("durationSeconds", item.durationSeconds);
            if (item.thumbnailUrl != null) obj.put("thumbnailUrl", item.thumbnailUrl);
            postJsonAsync(host, port, "/api/queue", obj.toString(), callback);
        } catch (Throwable e) {
            MAIN.post(() -> callback.onError("Queue encode error"));
        }
    }

    public static void sendControl(
            @NonNull String host,
            int port,
            @NonNull String cmd,
            @NonNull Callback<Boolean> callback) {
        try {
            String json = new JSONObject().put("cmd", cmd).toString();
            postJsonAsync(host, port, "/api/control", json, callback);
        } catch (Throwable e) {
            MAIN.post(() -> callback.onError("Control encode error"));
        }
    }

    public static void sendCommand(
            @NonNull String host,
            int port,
            @NonNull String cmd,
            @NonNull Callback<StatusInfo> callback) {
        try {
            sendControlStatus(host, port, new JSONObject().put("cmd", cmd), callback);
        } catch (Throwable e) {
            MAIN.post(() -> callback.onError("Control encode error"));
        }
    }

    public static void sendSeek(
            @NonNull String host,
            int port,
            long positionMs,
            @NonNull Callback<StatusInfo> callback) {
        try {
            JSONObject obj = new JSONObject()
                    .put("cmd", "seek")
                    .put("positionMs", Math.max(0L, positionMs));
            sendControlStatus(host, port, obj, callback);
        } catch (Throwable e) {
            MAIN.post(() -> callback.onError("Seek encode error"));
        }
    }

    public static void sendSpeed(
            @NonNull String host,
            int port,
            float speed,
            @NonNull Callback<StatusInfo> callback) {
        try {
            JSONObject obj = new JSONObject()
                    .put("cmd", "speed")
                    .put("speed", speed);
            sendControlStatus(host, port, obj, callback);
        } catch (Throwable e) {
            MAIN.post(() -> callback.onError("Speed encode error"));
        }
    }

    public static void sendVolume(
            @NonNull String host,
            int port,
            int volume,
            @NonNull Callback<StatusInfo> callback) {
        try {
            JSONObject obj = new JSONObject()
                    .put("cmd", "volume")
                    .put("volume", Math.max(0, volume));
            sendControlStatus(host, port, obj, callback);
        } catch (Throwable e) {
            MAIN.post(() -> callback.onError("Volume encode error"));
        }
    }

    public static void sendQuality(
            @NonNull String host,
            int port,
            int index,
            @NonNull Callback<StatusInfo> callback) {
        try {
            JSONObject obj = new JSONObject()
                    .put("cmd", "quality")
                    .put("index", index);
            sendControlStatus(host, port, obj, callback);
        } catch (Throwable e) {
            MAIN.post(() -> callback.onError("Quality encode error"));
        }
    }

    public static void sendDub(
            @NonNull String host,
            int port,
            int index,
            @NonNull Callback<StatusInfo> callback) {
        try {
            JSONObject obj = new JSONObject()
                    .put("cmd", "dub")
                    .put("index", index);
            sendControlStatus(host, port, obj, callback);
        } catch (Throwable e) {
            MAIN.post(() -> callback.onError("Dub encode error"));
        }
    }

    public static void sendSubtitleOff(
            @NonNull String host,
            int port,
            @NonNull Callback<StatusInfo> callback) {
        sendCommand(host, port, "cc_off", callback);
    }

    public static void sendSubtitleTrack(
            @NonNull String host,
            int port,
            int index,
            @NonNull Callback<StatusInfo> callback) {
        try {
            JSONObject obj = new JSONObject()
                    .put("cmd", "cc_track")
                    .put("index", index);
            sendControlStatus(host, port, obj, callback);
        } catch (Throwable e) {
            MAIN.post(() -> callback.onError("Subtitle encode error"));
        }
    }

    public static void sendSubtitleTranslate(
            @NonNull String host,
            int port,
            @NonNull String langCode,
            @NonNull Callback<StatusInfo> callback) {
        try {
            JSONObject obj = new JSONObject()
                    .put("cmd", "cc_translate")
                    .put("lang", langCode);
            sendControlStatus(host, port, obj, callback);
        } catch (Throwable e) {
            MAIN.post(() -> callback.onError("Translate encode error"));
        }
    }

    public static void sendControlStatus(
            @NonNull String host,
            int port,
            @NonNull JSONObject payload,
            @NonNull Callback<StatusInfo> callback) {
        final String jsonBody = payload.toString();
        EXECUTOR.execute(() -> {
            try {
                String body = requestSync(host, port, "POST", "/api/control", jsonBody);
                JSONObject json = new JSONObject(body);
                if (!json.optBoolean("ok", true)) {
                    String err = json.optString("error", "Receiver rejected command");
                    MAIN.post(() -> callback.onError(err));
                    return;
                }
                StatusInfo info = StatusInfo.fromJson(json, host);
                MAIN.post(() -> callback.onSuccess(info));
            } catch (Throwable e) {
                String msg = e.getMessage() != null ? e.getMessage() : "Receiver unreachable";
                MAIN.post(() -> callback.onError(msg));
            }
        });
    }

    private static void postJsonAsync(
            @NonNull String host,
            int port,
            @NonNull String path,
            @NonNull String jsonBody,
            @NonNull Callback<Boolean> callback) {
        EXECUTOR.execute(() -> {
            try {
                String body = requestSync(host, port, "POST", path, jsonBody);
                JSONObject json = new JSONObject(body);
                boolean ok = json.optBoolean("ok", true);
                if (ok) {
                    MAIN.post(() -> callback.onSuccess(Boolean.TRUE));
                } else {
                    String err = json.optString("error", "Car rejected command");
                    MAIN.post(() -> callback.onError(err));
                }
            } catch (Throwable e) {
                String msg = e.getMessage() != null ? e.getMessage() : "Car unreachable";
                MAIN.post(() -> callback.onError(msg));
            }
        });
    }

    @NonNull
    private static String requestSync(
            @NonNull String host,
            int port,
            @NonNull String method,
            @NonNull String path,
            @Nullable String jsonBody) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 3000);
            socket.setSoTimeout(4000);

            byte[] payload = jsonBody != null
                    ? jsonBody.getBytes(StandardCharsets.UTF_8) : new byte[0];
            StringBuilder req = new StringBuilder();
            req.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
            req.append("Host: ").append(host).append(':').append(port).append("\r\n");
            req.append("Connection: close\r\n");
            if (jsonBody != null) {
                req.append("Content-Type: application/json; charset=utf-8\r\n");
                req.append("Content-Length: ").append(payload.length).append("\r\n");
            }
            req.append("\r\n");

            OutputStream out = socket.getOutputStream();
            out.write(req.toString().getBytes(StandardCharsets.US_ASCII));
            if (payload.length > 0) {
                out.write(payload);
            }
            out.flush();

            InputStream in = socket.getInputStream();
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                raw.write(buf, 0, n);
            }
            String full = raw.toString(StandardCharsets.UTF_8.name());
            int split = full.indexOf("\r\n\r\n");
            if (split < 0) {
                throw new IOException("Malformed HTTP response");
            }
            String head = full.substring(0, split);
            String body = full.substring(split + 4);
            String statusLine = head.split("\r\n")[0];
            if (!statusLine.contains(" 200 ") && !statusLine.contains(" 204 ")) {
                throw new IOException(statusLine);
            }
            return body;
        }
    }
}
