package vn.local.tubepocket.extractor;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import vn.local.tubepocket.auth.OAuthStore;
import vn.local.tubepocket.auth.YouTubeCookieAuth;
import vn.local.tubepocket.data.PlaylistItem;
import vn.local.tubepocket.data.VideoItem;

public final class YouTubeAccountApi {
    private static final String TAG = "TubePocket";
    private static final String ORIGIN_YOUTUBE = "https://www.youtube.com";
    private static final String INNERTUBE_BROWSE = ORIGIN_YOUTUBE + "/youtubei/v1/browse?prettyPrint=false";
    private static final String INNERTUBE_SEARCH = ORIGIN_YOUTUBE + "/youtubei/v1/search?prettyPrint=false";
    private static final String INNERTUBE_ACCOUNT_MENU = ORIGIN_YOUTUBE + "/youtubei/v1/account/account_menu?prettyPrint=false";
    private static final String INNERTUBE_EDIT_PLAYLIST = ORIGIN_YOUTUBE + "/youtubei/v1/browse/edit_playlist?prettyPrint=false";
    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String MWEB_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private static final String FALLBACK_WEB_CLIENT_VERSION = "2.20260401.00.00";
    private static final long CLIENT_VERSION_TTL_MS = 6L * 60L * 60L * 1000L;
    private static final long CLIENT_VERSION_FAIL_COOLDOWN_MS = 10L * 60L * 1000L;
    private static final Pattern INNERTUBE_VER_PATTERN =
            Pattern.compile("\"INNERTUBE_CLIENT_VERSION\"\\s*:\\s*\"([0-9.]+)\"");
    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ClientVersionCache WEB_VERSION_CACHE =
            new ClientVersionCache("WEB", "https://www.youtube.com/?hl=en", WEB_UA);
    private static final ClientVersionCache MWEB_VERSION_CACHE =
            new ClientVersionCache("MWEB", "https://m.youtube.com/?hl=en", MWEB_UA);

    private static final class ClientVersionCache {
        final String label;
        final String url;
        final String userAgent;
        String cachedVersion;
        long checkedAtMs;

        ClientVersionCache(@NonNull String label, @NonNull String url, @NonNull String userAgent) {
            this.label = label;
            this.url = url;
            this.userAgent = userAgent;
        }

        synchronized String getOrFetch(@NonNull String fallback) {
            long now = System.currentTimeMillis();
            if (cachedVersion != null && now - checkedAtMs < CLIENT_VERSION_TTL_MS) {
                return cachedVersion;
            }
            if (cachedVersion == null && checkedAtMs > 0L
                    && now - checkedAtMs < CLIENT_VERSION_FAIL_COOLDOWN_MS) {
                return fallback;
            }
            checkedAtMs = now;
            String resolved = fetchClientVersionFromPage(url, userAgent);
            if (resolved != null && !resolved.isEmpty()) {
                cachedVersion = resolved;
                Log.i(TAG, "Resolved dynamic " + label + " clientVersion=" + resolved);
                return resolved;
            }
            return cachedVersion != null ? cachedVersion : fallback;
        }
    }

    @NonNull
    public static String getWebClientVersion() {
        return WEB_VERSION_CACHE.getOrFetch(FALLBACK_WEB_CLIENT_VERSION);
    }

    @NonNull
    public static String getMwebClientVersion() {
        String webFallback = WEB_VERSION_CACHE.cachedVersion != null
                ? WEB_VERSION_CACHE.cachedVersion : FALLBACK_WEB_CLIENT_VERSION;
        return MWEB_VERSION_CACHE.getOrFetch(webFallback);
    }

    @Nullable
    private static String fetchClientVersionFromPage(@NonNull String url, @NonNull String userAgent) {
        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "text/html")
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build();
        OkHttpClient http = OkHttpDownloader.getInstance().getClient();
        try (Response resp = http.newCall(req).execute()) {
            ResponseBody body = resp.body();
            if (!resp.isSuccessful() || body == null) return null;
            InputStream in = body.byteStream();
            byte[] buf = new byte[8192];
            int total = 0;
            String tail = "";
            int read;
            while (total < 262_144 && (read = in.read(buf)) != -1) {
                total += read;
                String chunk = new String(buf, 0, read, StandardCharsets.UTF_8);
                String combined = tail + chunk;
                Matcher m = INNERTUBE_VER_PATTERN.matcher(combined);
                if (m.find()) {
                    return m.group(1);
                }
                tail = combined.length() > 64 ? combined.substring(combined.length() - 64) : combined;
            }
        } catch (Throwable error) {
            Log.w(TAG, "Dynamic clientVersion fetch failed for " + url + ": " + error.getMessage());
        }
        return null;
    }

    public static final class HomeResult {
        @NonNull public final String sourceLabel;
        @NonNull public final List<VideoItem> videos;

        public HomeResult(@NonNull String sourceLabel, @NonNull List<VideoItem> videos) {
            this.sourceLabel = sourceLabel;
            this.videos = Collections.unmodifiableList(videos);
        }
    }

    public interface Callback<T> {
        void onSuccess(@NonNull T result);
        void onError(@NonNull Throwable error);
    }

    private YouTubeAccountApi() {}

    public static void fetchAccountProfile(
            @NonNull OAuthStore store,
            @NonNull Callback<String> callback) {
        EXECUTOR.execute(() -> {
            try {
                String name = fetchAccountProfileCookieSync(store);
                MAIN.post(() -> callback.onSuccess(name));
            } catch (Throwable error) {
                MAIN.post(() -> callback.onError(error));
            }
        });
    }

    public static void fetchMyPlaylists(
            @NonNull OAuthStore store,
            @NonNull Callback<List<PlaylistItem>> callback) {
        EXECUTOR.execute(() -> {
            try {
                List<PlaylistItem> list = fetchMyPlaylistsCookieSync(store);
                MAIN.post(() -> callback.onSuccess(list));
            } catch (Throwable error) {
                MAIN.post(() -> callback.onError(error));
            }
        });
    }

    public static void fetchPlaylistVideos(
            @NonNull OAuthStore store,
            @NonNull String playlistId,
            @NonNull Callback<List<VideoItem>> callback) {
        EXECUTOR.execute(() -> {
            try {
                List<VideoItem> videos = fetchPlaylistVideosCookieSync(store, playlistId);
                MAIN.post(() -> callback.onSuccess(videos));
            } catch (Throwable error) {
                MAIN.post(() -> callback.onError(error));
            }
        });
    }

    public static void fetchHomeRecommendations(
            @NonNull OAuthStore store,
            @NonNull Callback<HomeResult> callback) {
        EXECUTOR.execute(() -> {
            try {
                HomeResult result = fetchHomeCookieSync(store);
                MAIN.post(() -> callback.onSuccess(result));
            } catch (Throwable error) {
                MAIN.post(() -> callback.onError(error));
            }
        });
    }

    static void collectInnerTubeVideos(
            @Nullable Object node,
            @NonNull Map<String, VideoItem> out) {
        if (node == null || out.size() >= 50) return;
        if (node instanceof JSONObject obj) {
            for (String key : new String[]{
                    "videoRenderer", "gridVideoRenderer", "tileRenderer",
                    "compactVideoRenderer", "playlistVideoRenderer"}) {
                JSONObject renderer = obj.optJSONObject(key);
                if (renderer != null) {
                    VideoItem item = parseRenderer(renderer);
                    if (item != null && !out.containsKey(item.url)) {
                        out.put(item.url, item);
                    }
                }
            }
            JSONObject lockup = obj.optJSONObject("lockupViewModel");
            if (lockup != null) {
                VideoItem item = parseLockupVideo(lockup);
                if (item != null && !out.containsKey(item.url)) {
                    out.put(item.url, item);
                }
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String name = names.optString(i);
                    if ("adSlotRenderer".equals(name)
                            || "promotedSparklesWebRenderer".equals(name)
                            || "inFeedAdLayoutRenderer".equals(name)
                            || "searchPyvRenderer".equals(name)) {
                        continue;
                    }
                    collectInnerTubeVideos(obj.opt(name), out);
                }
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                collectInnerTubeVideos(arr.opt(i), out);
            }
        }
    }

    @Nullable
    private static VideoItem parseLockupVideo(@NonNull JSONObject lockup) {
        String contentType = lockup.optString("contentType", "");
        String contentId = lockup.optString("contentId", "");
        if (contentId.isEmpty()) return null;
        if (!contentType.isEmpty() && !"LOCKUP_CONTENT_TYPE_VIDEO".equals(contentType)) {
            return null;
        }
        // Skip playlist IDs if contentType wasn't populated
        if (contentId.startsWith("PL") || contentId.startsWith("VL") || contentId.startsWith("OL")) {
            return null;
        }

        String title = "";
        String uploader = "YouTube";
        String uploadDate = null;
        JSONObject metadata = lockup.optJSONObject("metadata");
        if (metadata != null) {
            JSONObject lvm = metadata.optJSONObject("lockupMetadataViewModel");
            if (lvm != null) {
                JSONObject titleObj = lvm.optJSONObject("title");
                if (titleObj != null) {
                    title = titleObj.optString("content", "");
                }
                JSONObject metaRoot = lvm.optJSONObject("metadata");
                JSONObject cvm = metaRoot != null ? metaRoot.optJSONObject("contentMetadataViewModel") : null;
                if (cvm != null) {
                    JSONArray rows = cvm.optJSONArray("metadataRows");
                    if (rows != null && rows.length() > 0) {
                        JSONObject row0 = rows.optJSONObject(0);
                        JSONArray parts0 = row0 != null ? row0.optJSONArray("metadataParts") : null;
                        if (parts0 != null && parts0.length() > 0) {
                            JSONObject p0 = parts0.optJSONObject(0);
                            JSONObject text = p0 != null ? p0.optJSONObject("text") : null;
                            String u = text != null ? text.optString("content", "") : "";
                            if (!u.isEmpty()) uploader = u;
                        }
                        if (rows.length() > 1) {
                            JSONObject row1 = rows.optJSONObject(1);
                            JSONArray parts1 = row1 != null ? row1.optJSONArray("metadataParts") : null;
                            if (parts1 != null && parts1.length() > 0) {
                                String lastText = null;
                                for (int k = 0; k < parts1.length(); k++) {
                                    JSONObject pk = parts1.optJSONObject(k);
                                    JSONObject tk = pk != null ? pk.optJSONObject("text") : null;
                                    String content = tk != null ? tk.optString("content", "") : "";
                                    if (content.isEmpty()) continue;
                                    lastText = content;
                                    String lower = content.toLowerCase(java.util.Locale.ROOT);
                                    if (lower.contains("ago") || lower.contains("streamed") || lower.contains("premiered")) {
                                        uploadDate = content;
                                    }
                                }
                                if (uploadDate == null && parts1.length() >= 2) {
                                    uploadDate = lastText;
                                }
                            }
                        }
                    }
                }
            }
        }
        if (title.isEmpty()) return null;

        String thumb = null;
        JSONObject contentImage = lockup.optJSONObject("contentImage");
        if (contentImage != null) {
            JSONObject thumbVm = contentImage.optJSONObject("thumbnailViewModel");
            JSONObject image = thumbVm != null ? thumbVm.optJSONObject("image") : null;
            JSONArray sources = image != null ? image.optJSONArray("sources") : null;
            if (sources != null && sources.length() > 0) {
                JSONObject last = sources.optJSONObject(sources.length() - 1);
                if (last != null) {
                    String u = last.optString("url", "");
                    if (!u.isEmpty()) thumb = u.startsWith("//") ? "https:" + u : u;
                }
            }
        }

        return new VideoItem(
                "https://www.youtube.com/watch?v=" + contentId,
                title,
                uploader,
                thumb,
                1L,
                uploadDate);
    }

    @Nullable
    private static VideoItem parseRenderer(@NonNull JSONObject r) {
        String videoId = r.optString("videoId", "");
        if (videoId.isEmpty()) {
            videoId = r.optString("contentId", "");
        }
        if (videoId.isEmpty()) return null;

        String title = readTextField(r.optJSONObject("title"));
        if (title.isEmpty()) {
            JSONObject header = r.optJSONObject("header");
            if (header != null) {
                JSONObject tileHeader = header.optJSONObject("tileHeaderRenderer");
                if (tileHeader != null) {
                    title = readTextField(tileHeader.optJSONObject("title"));
                }
            }
        }
        if (title.isEmpty()) title = "YouTube video";

        String uploader = readTextField(r.optJSONObject("longBylineText"));
        if (uploader.isEmpty()) uploader = readTextField(r.optJSONObject("shortBylineText"));
        if (uploader.isEmpty()) uploader = readTextField(r.optJSONObject("ownerText"));
        if (uploader.isEmpty()) uploader = "YouTube";

        String thumb = pickBestInnerTubeThumb(r.optJSONObject("thumbnail"));
        if (thumb == null) {
            JSONObject header = r.optJSONObject("header");
            if (header != null) {
                JSONObject tileHeader = header.optJSONObject("tileHeaderRenderer");
                if (tileHeader != null) {
                    thumb = pickBestInnerTubeThumb(tileHeader.optJSONObject("thumbnail"));
                }
            }
        }

        long durationSec = parseDurationText(readTextField(r.optJSONObject("lengthText")));
        String publishedTime = readTextField(r.optJSONObject("publishedTimeText"));
        return new VideoItem(
                "https://www.youtube.com/watch?v=" + videoId,
                title,
                uploader,
                thumb,
                durationSec,
                publishedTime.isEmpty() ? null : publishedTime);
    }

    @Nullable
    private static String pickBestInnerTubeThumb(@Nullable JSONObject thumbObj) {
        if (thumbObj == null) return null;
        JSONArray arr = thumbObj.optJSONArray("thumbnails");
        if (arr == null || arr.length() == 0) return null;
        JSONObject last = arr.optJSONObject(arr.length() - 1);
        String url = last != null ? last.optString("url", "") : "";
        if (url.startsWith("//")) url = "https:" + url;
        return url.isEmpty() ? null : url;
    }

    @NonNull
    private static String readTextField(@Nullable JSONObject obj) {
        if (obj == null) return "";
        String simple = obj.optString("simpleText", "");
        if (!simple.isEmpty()) return simple;
        JSONArray runs = obj.optJSONArray("runs");
        if (runs != null && runs.length() > 0) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < runs.length(); i++) {
                JSONObject run = runs.optJSONObject(i);
                if (run != null) sb.append(run.optString("text", ""));
            }
            return sb.toString();
        }
        return "";
    }

    @NonNull
    private static String fetchAccountProfileCookieSync(@NonNull OAuthStore store)
            throws IOException, JSONException {
        JSONObject root = postWebInnerTube(store, INNERTUBE_ACCOUNT_MENU, new JSONObject());
        String name = findActiveAccountName(root);
        if (name == null || name.isEmpty()) {
            name = "YouTube Account";
        }
        String email = findActiveAccountEmail(root);
        store.saveAccountProfile(name, email, "LL");
        return name;
    }

    @NonNull
    public static HomeResult fetchHomeCookieSync(@NonNull OAuthStore store)
            throws IOException, JSONException {
        JSONObject homeJson = postWebInnerTube(
                store,
                INNERTUBE_BROWSE,
                new JSONObject().put("browseId", "FEwhat_to_watch"));
        Map<String, VideoItem> byUrl = new LinkedHashMap<>();
        collectInnerTubeVideos(homeJson, byUrl);
        if (!byUrl.isEmpty()) {
            return new HomeResult("Home Recommendations", new ArrayList<>(byUrl.values()));
        }

        JSONObject subsJson = postWebInnerTube(
                store,
                INNERTUBE_BROWSE,
                new JSONObject().put("browseId", "FEsubscriptions"));
        collectInnerTubeVideos(subsJson, byUrl);
        return new HomeResult("Subscriptions Feed", new ArrayList<>(byUrl.values()));
    }

    @NonNull
    public static List<PlaylistItem> fetchMyPlaylistsCookieSync(@NonNull OAuthStore store)
            throws IOException, JSONException {
        Map<String, PlaylistItem> byId = new LinkedHashMap<>();
        byId.put("WL", new PlaylistItem("WL", "Watch Later", "Saved videos", null, -1L));
        byId.put("LL", new PlaylistItem("LL", "Liked Videos", "Your liked videos", null, -1L));

        JSONObject aggJson = postWebInnerTube(
                store,
                INNERTUBE_BROWSE,
                new JSONObject().put("browseId", "FEplaylist_aggregation"));
        collectInnerTubePlaylists(aggJson, byId);
        if (byId.size() <= 2) {
            JSONObject libJson = postWebInnerTube(
                    store,
                    INNERTUBE_BROWSE,
                    new JSONObject().put("browseId", "FElibrary"));
            collectInnerTubePlaylists(libJson, byId);
        }
        return new ArrayList<>(byId.values());
    }

    @NonNull
    public static List<VideoItem> fetchPlaylistVideosCookieSync(
            @NonNull OAuthStore store,
            @NonNull String playlistId) throws IOException, JSONException {
        String browseId = playlistId.startsWith("VL") ? playlistId : "VL" + playlistId;
        JSONObject root = postWebInnerTube(
                store,
                INNERTUBE_BROWSE,
                new JSONObject().put("browseId", browseId));
        Map<String, VideoItem> byUrl = new LinkedHashMap<>();
        collectInnerTubeVideos(root, byUrl);
        return new ArrayList<>(byUrl.values());
    }

    @NonNull
    public static List<VideoItem> searchInnerTubeSync(@NonNull String query)
            throws IOException, JSONException {
        java.util.Locale locale = java.util.Locale.getDefault();
        String hl = locale.getLanguage() != null && !locale.getLanguage().isEmpty()
                ? locale.getLanguage() : "en";
        String gl = locale.getCountry() != null && !locale.getCountry().isEmpty()
                ? locale.getCountry() : "US";

        JSONObject client = new JSONObject()
                .put("clientName", "WEB")
                .put("clientVersion", getWebClientVersion())
                .put("hl", hl)
                .put("gl", gl);
        JSONObject body = new JSONObject()
                .put("context", new JSONObject().put("client", client))
                .put("query", query);

        Request req = new Request.Builder()
                .url(INNERTUBE_SEARCH)
                .header("Origin", ORIGIN_YOUTUBE)
                .header("Referer", ORIGIN_YOUTUBE + "/")
                .header("User-Agent", WEB_UA)
                .post(RequestBody.create(body.toString(), JSON_MEDIA))
                .build();

        OkHttpClient http = OkHttpDownloader.getInstance().getClient();
        try (Response resp = http.newCall(req).execute()) {
            ResponseBody respBody = resp.body();
            String raw = respBody != null ? respBody.string() : "{}";
            if (!resp.isSuccessful()) {
                throw new IOException("YouTube search returned HTTP " + resp.code());
            }
            Map<String, VideoItem> byUrl = new LinkedHashMap<>();
            collectInnerTubeVideos(new JSONObject(raw), byUrl);
            return new ArrayList<>(byUrl.values());
        }
    }

    @NonNull
    private static JSONObject postWebInnerTube(
            @NonNull OAuthStore store,
            @NonNull String url,
            @NonNull JSONObject extraBody) throws IOException, JSONException {
        String cookie = store.getCookieHeader();
        String sapisid = store.getSapisid();
        if (cookie == null || cookie.isEmpty() || sapisid == null || sapisid.isEmpty()) {
            throw new IOException("Cookie session missing. Please sign in again.");
        }

        JSONObject client = new JSONObject()
                .put("clientName", "WEB")
                .put("clientVersion", getWebClientVersion())
                .put("hl", "en")
                .put("gl", "US");
        JSONObject body = new JSONObject()
                .put("context", new JSONObject().put("client", client));
        JSONArray extraNames = extraBody.names();
        if (extraNames != null) {
            for (int i = 0; i < extraNames.length(); i++) {
                String k = extraNames.optString(i);
                body.put(k, extraBody.opt(k));
            }
        }

        String authHeader = YouTubeCookieAuth.buildSapisidHashHeader(sapisid, ORIGIN_YOUTUBE);
        Request req = new Request.Builder()
                .url(url)
                .header("Cookie", cookie)
                .header("Authorization", authHeader)
                .header("X-Origin", ORIGIN_YOUTUBE)
                .header("Origin", ORIGIN_YOUTUBE)
                .header("Referer", ORIGIN_YOUTUBE + "/")
                .header("X-Goog-AuthUser", "0")
                .header("User-Agent", WEB_UA)
                .post(RequestBody.create(body.toString(), JSON_MEDIA))
                .build();

        OkHttpClient http = OkHttpDownloader.getInstance().getClient();
        try (Response resp = http.newCall(req).execute()) {
            ResponseBody respBody = resp.body();
            String raw = respBody != null ? respBody.string() : "{}";
            if (!resp.isSuccessful()) {
                throw new IOException("YouTube rejected cookie session (HTTP " + resp.code() + ")");
            }
            return new JSONObject(raw);
        }
    }

    @Nullable
    private static String findActiveAccountName(@Nullable Object node) {
        if (node instanceof JSONObject obj) {
            JSONObject active = obj.optJSONObject("activeAccountHeaderRenderer");
            if (active != null) {
                String name = readTextField(active.optJSONObject("accountName"));
                if (!name.isEmpty()) return name;
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = findActiveAccountName(obj.opt(names.optString(i)));
                    if (found != null) return found;
                }
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                String found = findActiveAccountName(arr.opt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    @Nullable
    private static String findActiveAccountEmail(@Nullable Object node) {
        if (node instanceof JSONObject obj) {
            for (String key : new String[]{
                    "activeAccountHeaderRenderer", "googleAccountHeaderRenderer"}) {
                JSONObject renderer = obj.optJSONObject(key);
                if (renderer != null) {
                    String email = readTextField(renderer.optJSONObject("email")).trim();
                    if (email.contains("@")) return email;
                }
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = findActiveAccountEmail(obj.opt(names.optString(i)));
                    if (found != null) return found;
                }
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                String found = findActiveAccountEmail(arr.opt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void collectInnerTubePlaylists(
            @Nullable Object node,
            @NonNull Map<String, PlaylistItem> out) {
        if (node == null || out.size() >= 60) return;
        if (node instanceof JSONObject obj) {
            for (String key : new String[]{"playlistRenderer", "gridPlaylistRenderer"}) {
                JSONObject renderer = obj.optJSONObject(key);
                if (renderer != null) {
                    String id = renderer.optString("playlistId", "");
                    if (!id.isEmpty() && !out.containsKey(id)) {
                        String title = readTextField(renderer.optJSONObject("title"));
                        if (title.isEmpty()) title = "Playlist";
                        String countText = readTextField(renderer.optJSONObject("videoCountText"));
                        if (countText.isEmpty()) countText = "Playlist";
                        String thumb = pickBestInnerTubeThumb(renderer.optJSONObject("thumbnail"));
                        if (thumb == null) {
                            JSONArray thumbs = renderer.optJSONArray("thumbnails");
                            if (thumbs != null && thumbs.length() > 0) {
                                thumb = pickBestInnerTubeThumb(thumbs.optJSONObject(0));
                            }
                        }
                        out.put(id, new PlaylistItem(id, title, countText, thumb, -1L));
                    }
                }
            }
            JSONObject lockup = obj.optJSONObject("lockupViewModel");
            if (lockup != null) {
                String contentType = lockup.optString("contentType", "");
                String id = lockup.optString("contentId", "");
                if (!id.isEmpty() && !out.containsKey(id)
                        && ("LOCKUP_CONTENT_TYPE_PLAYLIST".equals(contentType)
                                || id.startsWith("PL") || id.startsWith("RD") || id.startsWith("OL"))) {
                    String title = "Playlist";
                    JSONObject metadata = lockup.optJSONObject("metadata");
                    JSONObject lvm = metadata != null ? metadata.optJSONObject("lockupMetadataViewModel") : null;
                    if (lvm != null) {
                        JSONObject titleObj = lvm.optJSONObject("title");
                        String t = titleObj != null ? titleObj.optString("content", "") : "";
                        if (!t.isEmpty()) title = t;
                    }
                    String thumb = null;
                    JSONObject contentImage = lockup.optJSONObject("contentImage");
                    JSONObject cpvm = contentImage != null
                            ? contentImage.optJSONObject("collectionThumbnailViewModel") : null;
                    JSONObject pt = cpvm != null ? cpvm.optJSONObject("primaryThumbnail") : null;
                    JSONObject tvm = pt != null ? pt.optJSONObject("thumbnailViewModel") : null;
                    JSONObject img = tvm != null ? tvm.optJSONObject("image") : null;
                    JSONArray sources = img != null ? img.optJSONArray("sources") : null;
                    if (sources != null && sources.length() > 0) {
                        JSONObject last = sources.optJSONObject(sources.length() - 1);
                        if (last != null) {
                            String u = last.optString("url", "");
                            if (!u.isEmpty()) thumb = u.startsWith("//") ? "https:" + u : u;
                        }
                    }
                    out.put(id, new PlaylistItem(id, title, "Playlist", thumb, -1L));
                }
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectInnerTubePlaylists(obj.opt(names.optString(i)), out);
                }
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                collectInnerTubePlaylists(arr.opt(i), out);
            }
        }
    }

    public static boolean addVideoToCookiePlaylistSync(
            @NonNull OAuthStore store,
            @NonNull String playlistId,
            @NonNull String videoId) throws IOException, JSONException {
        if (!store.isSignedIn()) {
            throw new IOException("Adding to remote YouTube playlists requires Browser Sign-In.");
        }
        JSONArray actions = new JSONArray().put(new JSONObject()
                .put("action", "ACTION_ADD_VIDEO")
                .put("addedVideoId", videoId));
        JSONObject extra = new JSONObject()
                .put("playlistId", playlistId)
                .put("actions", actions);
        JSONObject resp = postWebInnerTube(store, INNERTUBE_EDIT_PLAYLIST, extra);
        String status = resp.optString("status", "");
        if (!status.isEmpty() && !"STATUS_SUCCEEDED".equalsIgnoreCase(status)) {
            throw new IOException("YouTube rejected playlist update (" + status + ")");
        }
        return true;
    }

    public static void addVideoToCookiePlaylist(
            @NonNull OAuthStore store,
            @NonNull String playlistId,
            @NonNull String videoId,
            @NonNull Callback<Boolean> callback) {
        EXECUTOR.execute(() -> {
            try {
                boolean ok = addVideoToCookiePlaylistSync(store, playlistId, videoId);
                MAIN.post(() -> callback.onSuccess(ok));
            } catch (Throwable error) {
                MAIN.post(() -> callback.onError(error));
            }
        });
    }

    private static long parseDurationText(@NonNull String text) {
        if (text.isEmpty() || !text.contains(":")) return 0L;
        try {
            String[] parts = text.trim().split(":");
            long total = 0L;
            for (String part : parts) {
                total = total * 60L + Long.parseLong(part.trim());
            }
            return total;
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }
}
