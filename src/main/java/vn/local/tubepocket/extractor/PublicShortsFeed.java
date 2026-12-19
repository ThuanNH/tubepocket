package vn.local.tubepocket.extractor;

import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import androidx.annotation.Nullable;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import vn.local.tubepocket.data.VideoItem;

/** Public, clip-seeded Shorts recommendations, independent of the finite Home shelf. */
public final class PublicShortsFeed {
    private static final String ENDPOINT =
            "https://www.youtube.com/youtubei/v1/reel/reel_watch_sequence?prettyPrint=false";
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .callTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(false).build();
    private static final ExecutorService FETCH = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "tp-shorts-feed");
        thread.setDaemon(true);
        return thread;
    });

    public static final class Page {
        public final List<VideoItem> items;
        @Nullable public final String token;
        @Nullable private final String visitor;

        Page(List<VideoItem> items, @Nullable String token, @Nullable String visitor) {
            this.items = List.copyOf(items);
            this.token = token;
            this.visitor = visitor;
        }
    }

    private PublicShortsFeed() {}

    public static void fetch(String seedId, @Nullable Page cursor,
                             YouTubeAccountApi.Callback<Page> callback) {
        FETCH.execute(() -> {
            try {
                if (cursor != null && cursor.token == null) {
                    MAIN.post(() -> callback.onSuccess(new Page(List.of(), null, null)));
                    return;
                }
                String params = cursor != null ? cursor.token : seedParams(seedId);
                Locale locale = Locale.getDefault();
                JSONObject client = new JSONObject().put("clientName", "WEB")
                        .put("clientVersion", YouTubeAccountApi.getWebClientVersion())
                        .put("hl", locale.getLanguage().isEmpty() ? "en" : locale.getLanguage())
                        .put("gl", locale.getCountry().isEmpty() ? "VN" : locale.getCountry());
                if (cursor != null && cursor.visitor != null) client.put("visitorData", cursor.visitor);
                JSONObject body = new JSONObject().put("context", new JSONObject().put("client", client))
                        .put("sequenceParams", params);
                Request request = new Request.Builder().url(ENDPOINT)
                        .post(RequestBody.create(body.toString(), JSON)).build();
                Page result;
                try (Response response = HTTP.newCall(request).execute()) {
                    if (!response.isSuccessful() || response.body() == null) {
                        throw new IOException("Shorts feed HTTP " + response.code());
                    }
                    result = parse(new JSONObject(response.body().string()),
                            cursor == null ? null : cursor.visitor);
                }
                MAIN.post(() -> callback.onSuccess(result));
            } catch (IOException | org.json.JSONException | IllegalArgumentException error) {
                MAIN.post(() -> callback.onError(error));
            }
        });
    }

    private static String seedParams(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{11}")) {
            throw new IllegalArgumentException("Invalid public Shorts video ID");
        }
        // ReelSequence public request fields: short_id (1), params (5), feature_2 (10), feature_3 (13).
        // Schema: github.com/LuanRT/YouTube.js/blob/main/protos/misc/params.proto
        byte[] protobuf = {10, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 42, 2, 24, 5, 80, 25, 104, 0};
        System.arraycopy(id.getBytes(StandardCharsets.US_ASCII), 0, protobuf, 2, 11);
        return android.net.Uri.encode(Base64.encodeToString(protobuf, Base64.NO_WRAP));
    }

    private static Page parse(JSONObject root, @Nullable String priorVisitor) {
        JSONArray entries = root.optJSONArray("entries");
        LinkedHashMap<String, VideoItem> unique = new LinkedHashMap<>();
        if (entries != null) for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            JSONObject command = entry.optJSONObject("command");
            JSONObject endpoint = (command != null ? command : entry).optJSONObject("reelWatchEndpoint");
            if (endpoint == null) continue;
            String id = endpoint.optString("videoId");
            if (!id.matches("[A-Za-z0-9_-]{11}")) continue;
            unique.putIfAbsent(id, new VideoItem("https://www.youtube.com/shorts/" + id,
                    "YouTube Short", "Shorts", "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg", -1L));
        }
        JSONObject cont = root.optJSONObject("continuationEndpoint");
        JSONObject command = cont != null ? cont.optJSONObject("continuationCommand") : null;
        String token = command == null ? "" : command.optString("token", "");
        JSONObject context = root.optJSONObject("responseContext");
        String visitor = context == null ? "" : context.optString("visitorData", "");
        return new Page(new ArrayList<>(unique.values()), token.isEmpty() ? null : token,
                visitor.isEmpty() ? priorVisitor : visitor);
    }
}
