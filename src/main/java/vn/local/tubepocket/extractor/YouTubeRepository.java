package vn.local.tubepocket.extractor;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;
import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.localization.DateWrapper;
import org.schabi.newpipe.extractor.playlist.PlaylistInfo;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.services.youtube.ItagItem;
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.AudioTrackType;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.SubtitlesStream;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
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
import vn.local.tubepocket.data.VideoItem;

public final class YouTubeRepository {
    public interface Callback<T> {
        void onSuccess(@NonNull T result);
        void onError(@NonNull Throwable error);
    }

    public static final class PublicPlaylistResult {
        @NonNull public final String title;
        @NonNull public final List<VideoItem> videos;

        public PublicPlaylistResult(@NonNull String title, @NonNull List<VideoItem> videos) {
            this.title = title;
            this.videos = Collections.unmodifiableList(videos);
        }
    }

    public static final class VideoStats {
        @Nullable public final String uploadDateTime;
        public final boolean isExactDateTime;
        public final long likes;
        public final long dislikes;
        public final boolean dislikesChecked;
        public final boolean ageRestricted;

        public VideoStats(
                @Nullable String uploadDateTime,
                boolean isExactDateTime,
                long likes,
                long dislikes,
                boolean dislikesChecked) {
            this(uploadDateTime, isExactDateTime, likes, dislikes, dislikesChecked, false);
        }

        public VideoStats(
                @Nullable String uploadDateTime,
                boolean isExactDateTime,
                long likes,
                long dislikes,
                boolean dislikesChecked,
                boolean ageRestricted) {
            this.uploadDateTime = uploadDateTime;
            this.isExactDateTime = isExactDateTime;
            this.likes = likes;
            this.dislikes = dislikes;
            this.dislikesChecked = dislikesChecked;
            this.ageRestricted = ageRestricted;
        }
    }

    private static final class RydHttpException extends IllegalStateException {
        final int httpCode;

        RydHttpException(int httpCode) {
            super("HTTP " + httpCode);
            this.httpCode = httpCode;
        }
    }

    private static final Pattern YOUTUBE_URL_PATTERN = Pattern.compile(
            "https?://(?:(?:www|m|music)\\.)?(?:youtube\\.com/(?:watch\\?[^\\s]*v=[\\w-]+[^\\s]*|shorts/[\\w-]+[^\\s]*|live/[\\w-]+[^\\s]*|embed/[\\w-]+[^\\s]*)|youtu\\.be/[\\w-]+[^\\s]*)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PLAYLIST_URL_PATTERN = Pattern.compile(
            "https?://(?:(?:www|m|music)\\.)?youtube\\.com/playlist\\?[^\\s]*list=[\\w-]+[^\\s]*",
            Pattern.CASE_INSENSITIVE);

    private static final ExecutorService PLAYLIST_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final ThreadPoolExecutor VIDEO_EXECUTOR = newLatestContentWorker("tp-video", 2);
    private static final ThreadPoolExecutor SEARCH_EXECUTOR = newLatestContentWorker("tp-search", 1);

    private static ThreadPoolExecutor newLatestContentWorker(String name, int parallelism) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(parallelism, parallelism,
                30L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(1), task -> {
                    Thread thread = new Thread(task, name);
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.DiscardOldestPolicy());
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }
    private static final ThreadPoolExecutor RYD_PLAYER_EXECUTOR = VoteWork.currentVideo();
    private static final ThreadPoolExecutor TITLE_TRANS_EXECUTOR =
            newSingleDaemonExecutor("tp-title-player");

    private static ThreadPoolExecutor newSingleDaemonExecutor(@NonNull String threadName) {
        ThreadPoolExecutor exec = new ThreadPoolExecutor(
                1,
                1,
                30L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                r -> {
                    Thread t = new Thread(r, threadName);
                    t.setDaemon(true);
                    return t;
                });
        exec.allowCoreThreadTimeOut(true);
        return exec;
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ListMetadataWork LIST_VOTES =
            new ListMetadataWork(VoteWork.list(), callback -> MAIN.post(callback));
    private static final ListMetadataWork LIST_TITLES =
            new ListMetadataWork(VoteWork.listTranslations(), callback -> MAIN.post(callback));
    private static final long LIST_RETRY_COOLDOWN_MS = 45_000L;
    private static final android.util.LruCache<String, Long> LIST_TITLE_RETRY = new android.util.LruCache<>(128);
    private static final android.util.LruCache<String, Long> LIST_VOTE_RETRY = new android.util.LruCache<>(128);

    private static boolean canRetryListMetadata(android.util.LruCache<String, Long> retries, String key) {
        Long retryAt = retries.get(key);
        return retryAt == null || android.os.SystemClock.elapsedRealtime() >= retryAt;
    }

    private static void deferListRetry(android.util.LruCache<String, Long> retries, String key) {
        retries.put(key, android.os.SystemClock.elapsedRealtime() + LIST_RETRY_COOLDOWN_MS);
    }
    private static final DateTimeFormatter DATE_TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US);
    private static final DateTimeFormatter DATE_ONLY_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US);
    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile(
            "(?:[?&]v=|/shorts/|/live/|/embed/|youtu\\.be/)([A-Za-z0-9_-]{11})");
    private static final Map<String, VideoStats> STATS_CACHE =
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, VideoStats> eldest) {
                    return size() > 300;
                }
            };
    private static final Map<String, String> TITLE_TRANS_CACHE =
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > 400;
                }
            };
    private static final Set<String> IN_FLIGHT_TITLES = new HashSet<>();
    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");
    private static final String PLAYER_ENDPOINT =
            "https://www.youtube.com/youtubei/v1/player?prettyPrint=false";
    private static final String YOUTUBE_ORIGIN = "https://www.youtube.com";
    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    @Nullable
    private static volatile OAuthStore authStore;

    private static volatile long rydCooldownUntilMs = 0L;
    private static final OkHttpClient RYD_CLIENT = OkHttpDownloader.getInstance().getClient()
            .newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build();

    public static void initAuth(@Nullable OAuthStore store) {
        authStore = store;
    }

    @Nullable
    public static String extractPlaylistUrl(@Nullable String rawText) {
        if (rawText == null) return null;
        Matcher matcher = PLAYLIST_URL_PATTERN.matcher(rawText.trim());
        if (!matcher.find()) return null;
        String url = matcher.group();
        if (url.startsWith("http://")) {
            url = "https://" + url.substring("http://".length());
        }
        return url;
    }

    @Nullable
    public static String extractYouTubeUrl(@Nullable String rawText) {
        if (rawText == null) return null;
        Matcher matcher = YOUTUBE_URL_PATTERN.matcher(rawText.trim());
        if (!matcher.find()) return null;
        String url = matcher.group();
        if (url.startsWith("http://")) {
            url = "https://" + url.substring("http://".length());
        }
        return url;
    }

    public static void loadVideo(@NonNull String url, @NonNull Callback<ExtractedVideo> callback) {
        loadVideo(url, false, callback);
    }

    public static void loadVideo(@NonNull String url, boolean overlapRelated,
                                 @NonNull Callback<ExtractedVideo> callback) {
        VIDEO_EXECUTOR.execute(() -> {
            try {
                long start = android.os.SystemClock.elapsedRealtime();
                var source = ServiceList.YouTube.getStreamExtractor(url);
                if (overlapRelated) {
                    OkHttpDownloader.beginPageFetchTiming();
                    try {
                        OkHttpDownloader.startRelated(source);
                        source.fetchPage();
                    } finally {
                        OkHttpDownloader.endPageFetchTiming();
                    }
                }
                long page = android.os.SystemClock.elapsedRealtime();
                StreamInfo info = StreamInfo.getInfo(source);
                if (overlapRelated) Log.i("TubePocket", "Phone extraction page=" + (page - start)
                        + " info=" + (android.os.SystemClock.elapsedRealtime() - page));
                ExtractedVideo extracted = mapStreamInfo(info, url);
                MAIN.post(() -> callback.onSuccess(extracted));
            } catch (Throwable error) {
                OAuthStore store = authStore;
                if (store != null && store.isSignedIn()) {
                    try {
                        ExtractedVideo authVideo =
                                tryExtractViaAuthenticatedInnerTube(url, store, error);
                        if (authVideo != null) {
                            MAIN.post(() -> callback.onSuccess(authVideo));
                            return;
                        }
                    } catch (Throwable authError) {
                        Log.w("TubePocket", "Auth InnerTube fallback failed: "
                                + authError.getMessage());
                        if (isAgeOrLoginErrorMessage(authError.getMessage())
                                || isAgeOrLoginErrorMessage(error.getMessage())) {
                            markAgeRestricted(extractVideoId(null, url));
                        }
                        MAIN.post(() -> callback.onError(authError));
                        return;
                    }
                }
                if (isAgeOrLoginErrorMessage(error.getMessage())) {
                    markAgeRestricted(extractVideoId(null, url));
                }
                MAIN.post(() -> callback.onError(error));
            }
        });
    }

    private static boolean isAgeOrLoginErrorMessage(@Nullable String msg) {
        return containsIgnoreCase(msg, "LOGIN_REQUIRED")
                || containsIgnoreCase(msg, "confirm your age")
                || containsIgnoreCase(msg, "age confirmation")
                || containsIgnoreCase(msg, "age-restricted");
    }

    public static void search(@NonNull String query, @NonNull Callback<List<VideoItem>> callback) {
        SEARCH_EXECUTOR.execute(() -> {
            Throwable primaryError = null;
            try {
                List<VideoItem> direct = YouTubeAccountApi.searchInnerTubeSync(query);
                if (!direct.isEmpty()) {
                    MAIN.post(() -> callback.onSuccess(direct));
                    return;
                }
            } catch (Throwable error) {
                primaryError = error;
                Log.w("TubePocket", "InnerTube search failed, trying NewPipe fallback", error);
            }

            try {
                SearchInfo searchInfo = SearchInfo.getInfo(
                        ServiceList.YouTube.getSearchExtractor(query));
                List<VideoItem> results = new ArrayList<>();
                for (InfoItem item : searchInfo.getRelatedItems()) {
                    if (item instanceof StreamInfoItem streamItem) {
                        results.add(mapStreamInfoItem(streamItem));
                    }
                }
                MAIN.post(() -> callback.onSuccess(results));
            } catch (Throwable fallbackError) {
                Log.w("TubePocket", "NewPipe search fallback failed", fallbackError);
                Throwable toReport = primaryError != null ? primaryError : fallbackError;
                MAIN.post(() -> callback.onError(toReport));
            }
        });
    }

    public static void loadPlaylist(
            @NonNull String url,
            @NonNull Callback<PublicPlaylistResult> callback) {
        PLAYLIST_EXECUTOR.execute(() -> {
            try {
                PlaylistInfo info = PlaylistInfo.getInfo(ServiceList.YouTube, url);
                String title = nonEmpty(info.getName(), "YouTube Playlist");
                List<VideoItem> videos = new ArrayList<>();
                if (info.getRelatedItems() != null) {
                    for (StreamInfoItem item : info.getRelatedItems()) {
                        if (item != null) {
                            videos.add(mapStreamInfoItem(item));
                        }
                    }
                }
                PublicPlaylistResult result = new PublicPlaylistResult(title, videos);
                MAIN.post(() -> callback.onSuccess(result));
            } catch (Throwable error) {
                MAIN.post(() -> callback.onError(error));
            }
        });
    }

    @NonNull
    private static ExtractedVideo mapStreamInfo(@NonNull StreamInfo info, @NonNull String fallbackUrl) {
        String canonicalUrl = nonEmpty(info.getUrl(), fallbackUrl);
        String thumb = bestThumbnail(info.getThumbnails());
        String videoId = extractVideoId(info.getId(), canonicalUrl);
        String requestedPath = android.net.Uri.parse(fallbackUrl).getPath();
        if (requestedPath != null && requestedPath.startsWith("/shorts/")
                && videoId != null && videoId.matches("[A-Za-z0-9_-]{11}")) {
            canonicalUrl = "https://www.youtube.com/shorts/" + videoId;
        }
        String uploadDateTimeText = formatUploadDateTime(
                info.getUploadDate(), info.getTextualUploadDate());
        VideoItem item = new VideoItem(
                canonicalUrl,
                nonEmpty(info.getName(), "YouTube video"),
                nonEmpty(info.getUploaderName(), "YouTube"),
                thumb,
                Math.max(0L, info.getDuration()),
                uploadDateTimeText);

        List<ExtractedVideo.AudioTrackOption> audioTracks = extractAudioTracks(info.getAudioStreams());
        ExtractedVideo.AudioTrackOption defaultAudio = audioTracks.isEmpty() ? null : audioTracks.get(0);
        String bestAudioUrl = defaultAudio != null ? defaultAudio.audioUrl : null;
        String bestAudioCodec = defaultAudio != null ? defaultAudio.codec : null;
        ItagItem bestAudioItagItem = defaultAudio != null ? defaultAudio.itagItem : null;
        Map<String, ExtractedVideo.QualityOption> byLabel = new LinkedHashMap<>();

        List<VideoStream> candidates = new ArrayList<>();
        if (info.getVideoOnlyStreams() != null) {
            candidates.addAll(info.getVideoOnlyStreams());
        }
        if (info.getVideoStreams() != null) {
            candidates.addAll(info.getVideoStreams());
        }

        boolean hwAv1 = HardwareCodecSupport.hasHardwareAv1();
        boolean hwVp9 = HardwareCodecSupport.hasHardwareVp9();

        candidates.sort((a, b) -> {
            int cmp = Integer.compare(b.getHeight(), a.getHeight());
            if (cmp != 0) return cmp;
            int fpsCmp = Integer.compare(b.getFps(), a.getFps());
            if (fpsCmp != 0) return fpsCmp;
            int codecCmp = Integer.compare(
                    videoCodecRank(b, hwAv1, hwVp9),
                    videoCodecRank(a, hwAv1, hwVp9));
            if (codecCmp != 0) return codecCmp;
            int aBr = a.getBitrate() > 0 ? a.getBitrate() : Integer.MAX_VALUE;
            int bBr = b.getBitrate() > 0 ? b.getBitrate() : Integer.MAX_VALUE;
            return Integer.compare(aBr, bBr);
        });

        // Only already-issued ordinary progressive files, not manifests or protected transports.
        String offlineAacUrl = findOriginalOfflineAac(info.getAudioStreams());
        Map<String, ExtractedVideo.QualityOption> offlineMuxed = new LinkedHashMap<>();
        for (VideoStream vs : candidates) {
            if (vs == null || vs.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP) continue;
            String videoUrl = vs.getContent();
            if (videoUrl == null || videoUrl.isEmpty()) continue;

            boolean needsAudio = vs.isVideoOnly();
            if (needsAudio && bestAudioUrl == null) continue;

            int height = vs.getHeight();
            int width = vs.getWidth();
            String res = nonEmpty(vs.getResolution(), height > 0 ? height + "p" : "Video");
            String label = vs.getFps() > 30 && res.matches("\\d+p") ? res + vs.getFps() : res;

            if (vs.isUrl() && vs.getFormat() == MediaFormat.MPEG_4) {
                ExtractedVideo.QualityOption existing = offlineMuxed.get(label);
                boolean canReplace = needsAudio
                        ? existing == null && offlineAacUrl != null
                                && describeVideoCodec(vs).toLowerCase(Locale.ROOT).startsWith("avc")
                        : existing == null || existing.audioUrl != null;
                if (canReplace && vn.local.tubepocket.playback.OfflineStore.supportsUrl(videoUrl)) {
                    offlineMuxed.put(label, new ExtractedVideo.QualityOption(
                            label, describeVideoCodec(vs), videoUrl, needsAudio ? offlineAacUrl : null,
                            vs.getItagItem(), false, height, width));
                }
            }
            if (!byLabel.containsKey(label)) {
                byLabel.put(label, new ExtractedVideo.QualityOption(
                        label,
                        describeVideoCodec(vs),
                        videoUrl,
                        needsAudio ? bestAudioUrl : null,
                        vs.getItagItem(),
                        false,
                        height,
                        width));
            }
        }

        String hlsUrl = info.getHlsUrl();
        if (hlsUrl != null && !hlsUrl.isEmpty() && byLabel.isEmpty()) {
            byLabel.put("Auto (HLS)", new ExtractedVideo.QualityOption(
                    "Auto (HLS)", "hls", hlsUrl, null, null, true, 720, 1280));
        }

        List<VideoItem> related = new ArrayList<>();
        if (info.getRelatedItems() != null) {
            for (InfoItem rel : info.getRelatedItems()) {
                if (rel instanceof StreamInfoItem streamItem) {
                    related.add(mapStreamInfoItem(streamItem));
                }
            }
        }

        List<ExtractedVideo.SubtitleOption> subtitles = extractSubtitles(info.getSubtitles());
        long likeCount = info.getLikeCount();
        long dislikeCount = info.getDislikeCount();
        boolean ageRestricted = info.getAgeLimit() >= 18;
        if (videoId != null && !videoId.isEmpty()) {
            mergeCachedMeta(videoId, uploadDateTimeText, uploadDateTimeText != null, likeCount, ageRestricted);
            if (dislikeCount >= 0) {
                mergeCachedVotes(videoId, likeCount, dislikeCount, true);
            }
        }

        return new ExtractedVideo(
                item,
                videoId,
                uploadDateTimeText,
                info.getViewCount(),
                likeCount,
                dislikeCount,
                new ArrayList<>(byLabel.values()),
                bestAudioUrl,
                bestAudioCodec,
                bestAudioItagItem,
                hlsUrl != null && !hlsUrl.isEmpty() ? hlsUrl : null,
                related,
                subtitles,
                audioTracks,
                ageRestricted).withOfflineVideoChoices(new ArrayList<>(offlineMuxed.values()));
    }

    @Nullable
    public static VideoStats getCachedStats(@Nullable String videoId) {
        if (videoId == null || videoId.isEmpty()) return null;
        synchronized (STATS_CACHE) {
            return STATS_CACHE.get(videoId);
        }
    }

    public static void markAgeRestricted(@Nullable String videoId) {
        if (videoId == null || videoId.trim().isEmpty()) return;
        mergeCachedMeta(videoId.trim(), null, false, -1L, true);
    }

    public static void mergeCachedMeta(
            @NonNull String videoId,
            @Nullable String uploadDateTime,
            boolean isExactDateTime,
            long likes) {
        mergeCachedMeta(videoId, uploadDateTime, isExactDateTime, likes, false);
    }

    public static void mergeCachedMeta(
            @NonNull String videoId,
            @Nullable String uploadDateTime,
            boolean isExactDateTime,
            long likes,
            boolean ageRestricted) {
        if (videoId.isEmpty()) return;
        synchronized (STATS_CACHE) {
            VideoStats prev = STATS_CACHE.get(videoId);
            String mergedDate = prev != null ? prev.uploadDateTime : null;
            boolean mergedExact = prev != null && prev.isExactDateTime;
            if (uploadDateTime != null && !uploadDateTime.trim().isEmpty()) {
                if (isExactDateTime || mergedDate == null || !mergedExact) {
                    mergedDate = uploadDateTime.trim();
                    mergedExact = isExactDateTime;
                }
            }
            long prevLikes = prev != null ? prev.likes : -1L;
            long mergedLikes = likes >= 0 ? likes : prevLikes;
            long prevDislikes = prev != null ? prev.dislikes : -1L;
            boolean prevChecked = prev != null && prev.dislikesChecked;
            boolean mergedAge = ageRestricted || (prev != null && prev.ageRestricted);
            STATS_CACHE.put(videoId, new VideoStats(
                    mergedDate, mergedExact, mergedLikes, prevDislikes, prevChecked, mergedAge));
        }
    }

    public static void mergeCachedVotes(
            @NonNull String videoId,
            long likes,
            long dislikes,
            boolean dislikesChecked) {
        if (videoId.isEmpty()) return;
        synchronized (STATS_CACHE) {
            VideoStats prev = STATS_CACHE.get(videoId);
            String prevDate = prev != null ? prev.uploadDateTime : null;
            boolean prevExact = prev != null && prev.isExactDateTime;
            long prevLikes = prev != null ? prev.likes : -1L;
            long mergedLikes = (prevLikes < 0 && likes >= 0) ? likes : prevLikes;
            long prevDislikes = prev != null ? prev.dislikes : -1L;
            long mergedDislikes = dislikes >= 0 ? dislikes : prevDislikes;
            boolean mergedChecked = dislikesChecked || (prev != null && prev.dislikesChecked);
            boolean prevAge = prev != null && prev.ageRestricted;
            STATS_CACHE.put(videoId, new VideoStats(
                    prevDate, prevExact, mergedLikes, mergedDislikes, mergedChecked, prevAge));
        }
    }


    @Nullable
    public static String getCachedTitleTranslation(
            @Nullable String originalTitle,
            @Nullable String targetLang) {
        if (originalTitle == null || originalTitle.isEmpty()
                || targetLang == null || targetLang.trim().isEmpty()) {
            return null;
        }
        String key = targetLang.trim() + "|" + originalTitle;
        synchronized (TITLE_TRANS_CACHE) {
            return TITLE_TRANS_CACHE.get(key);
        }
    }

    public static void fetchTitleTranslation(
            @NonNull String originalTitle,
            @NonNull String targetLang,
            @NonNull Runnable onTranslated) {
        String lang = targetLang.trim();
        if (originalTitle.trim().isEmpty() || lang.isEmpty()) return;
        String key = lang + "|" + originalTitle;
        synchronized (TITLE_TRANS_CACHE) {
            if (TITLE_TRANS_CACHE.containsKey(key) || !IN_FLIGHT_TITLES.add(key)) return;
        }
        TITLE_TRANS_EXECUTOR.execute(() -> {
            String result = null;
            try {
                result = translateTitleSync(originalTitle, lang, null);
            } catch (Exception e) {
                Log.d("TubePocket", "Player title translation unavailable");
            } finally {
                synchronized (TITLE_TRANS_CACHE) {
                    IN_FLIGHT_TITLES.remove(key);
                    if (result != null) TITLE_TRANS_CACHE.put(key, result);
                    else TITLE_TRANS_CACHE.putIfAbsent(key, originalTitle);
                }
                if (result != null) MAIN.post(onTranslated);
            }
        });
    }

    public static ListMetadataWork.Ticket fetchListTitleTranslation(
            @NonNull String originalTitle, @NonNull String targetLang, @NonNull Runnable onTranslated) {
        String lang = targetLang.trim();
        if (originalTitle.trim().isEmpty() || lang.isEmpty()) return ListMetadataWork.NONE;
        String key = lang + "|" + originalTitle;
        if (!canRetryListMetadata(LIST_TITLE_RETRY, key)) return ListMetadataWork.NONE;
        return LIST_TITLES.submit(key, scope -> {
            if (getCachedTitleTranslation(originalTitle, lang) != null) return true;
            String result;
            try {
                result = translateTitleSync(originalTitle, lang, scope);
            } catch (Exception ignored) {
                result = null;
            }
            if (!scope.isActive()) return false;
            if (result == null) {
                // Do not make a transient list error a negative cache for the current player.
                deferListRetry(LIST_TITLE_RETRY, key);
                return false;
            }
            synchronized (TITLE_TRANS_CACHE) {
                TITLE_TRANS_CACHE.put(key, result);
            }
            return true;
        }, onTranslated);
    }

    @Nullable
    private static String translateTitleSync(String originalTitle, String lang,
            @Nullable ListMetadataWork.Scope scope) throws Exception {
        String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl="
                + Uri.encode(lang) + "&dt=t&q=" + Uri.encode(originalTitle);
        Request request = new Request.Builder().url(url).header("Accept", "application/json").get().build();
        okhttp3.Call call = RYD_CLIENT.newCall(request);
        if (scope != null) {
            scope.onCancel(call::cancel);
            if (!scope.isActive()) return null;
        }
        try (Response resp = call.execute()) {
            ResponseBody body = resp.body();
            if (!resp.isSuccessful() || body == null) return null;
            JSONArray chunks = new JSONArray(body.string()).optJSONArray(0);
            if (chunks == null) return null;
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < chunks.length(); i++) {
                JSONArray segment = chunks.optJSONArray(i);
                if (segment != null) text.append(segment.optString(0, ""));
            }
            String translated = text.toString().trim();
            return translated.isEmpty() ? null : translated;
        }
    }

    public static void fetchVotes(@NonNull String videoId, @NonNull Callback<long[]> callback) {
        VideoStats cached = getCachedStats(videoId);
        if (cached != null && cached.dislikesChecked) {
            long[] result = new long[]{cached.likes, cached.dislikes};
            MAIN.post(() -> callback.onSuccess(result));
            return;
        }
        RYD_PLAYER_EXECUTOR.execute(() -> {
            try {
                VideoStats now = getCachedStats(videoId);
                if (now != null && now.dislikesChecked) {
                    long[] result = new long[]{now.likes, now.dislikes};
                    MAIN.post(() -> callback.onSuccess(result));
                    return;
                }
                if (System.currentTimeMillis() < rydCooldownUntilMs) {
                    MAIN.post(() -> callback.onError(new RydHttpException(429)));
                    return;
                }
                long[] result = fetchRydVotesSync(videoId);
                mergeCachedVotes(videoId, result[0], result[1], true);
                MAIN.post(() -> callback.onSuccess(result));
            } catch (Throwable e) {
                Log.w("TubePocket", "RYD fetch failed for " + videoId + ": " + e.getMessage());
                MAIN.post(() -> callback.onError(e));
            }
        });
    }

    public static ListMetadataWork.Ticket fetchVotesForList(
            @NonNull String videoId, @NonNull Runnable onUpdated) {
        if (videoId.isEmpty() || System.currentTimeMillis() < rydCooldownUntilMs) return ListMetadataWork.NONE;
        if (!canRetryListMetadata(LIST_VOTE_RETRY, videoId)) return ListMetadataWork.NONE;
        return LIST_VOTES.submit(videoId, scope -> {
            if (System.currentTimeMillis() < rydCooldownUntilMs) return false;
            VideoStats current = getCachedStats(videoId);
            if (current != null && current.dislikesChecked) return true;
            try {
                long[] result = fetchRydVotesSync(videoId, scope);
                if (!scope.isActive()) return false;
                mergeCachedVotes(videoId, result[0], result[1], true);
                return true;
            } catch (RydHttpException error) {
                if (!scope.isActive() || error.httpCode == 429) return false;
                Log.d("TubePocketVotes", "List count unavailable: HTTP " + error.httpCode);
            } catch (Exception error) {
                if (!scope.isActive()) return false;
                Log.d("TubePocketVotes", "List count unavailable");
            }
            deferListRetry(LIST_VOTE_RETRY, videoId);
            return false;
        }, onUpdated);
    }

    @NonNull
    private static long[] fetchRydVotesSync(@NonNull String videoId) throws Exception {
        return fetchRydVotesSync(videoId, null);
    }

    @NonNull
    private static long[] fetchRydVotesSync(@NonNull String videoId,
            @Nullable ListMetadataWork.Scope scope) throws Exception {
        Request req = new Request.Builder()
                .url("https://returnyoutubedislikeapi.com/votes?videoId=" + videoId)
                .header("Accept", "application/json")
                .get()
                .build();
        okhttp3.Call call = RYD_CLIENT.newCall(req);
        if (scope != null) {
            scope.onCancel(call::cancel);
            if (!scope.isActive()) throw new java.io.IOException("List vote cancelled");
        }
        try (Response resp = call.execute()) {
            ResponseBody body = resp.body();
            if (resp.code() == 429) {
                rydCooldownUntilMs = System.currentTimeMillis() + 60_000L;
                throw new RydHttpException(429);
            }
            if (!resp.isSuccessful() || body == null) {
                throw new RydHttpException(resp.code());
            }
            JSONObject json = new JSONObject(body.string());
            long likes = json.optLong("likes", -1L);
            long dislikes = json.optLong("dislikes", -1L);
            if (likes < 0 && dislikes < 0) {
                throw new IllegalStateException("No vote fields in response");
            }
            return new long[]{likes, dislikes};
        }
    }

    @Nullable
    public static String formatIsoDateTime(@Nullable String isoString) {
        if (isoString == null || isoString.trim().isEmpty()) return null;
        try {
            LocalDateTime ldt = OffsetDateTime.parse(isoString.trim())
                    .atZoneSameInstant(ZoneId.systemDefault())
                    .toLocalDateTime();
            return DATE_TIME_FMT.format(ldt);
        } catch (Exception ignored) {
            return null;
        }
    }

    @Nullable
    private static String formatUploadDateTime(
            @Nullable DateWrapper uploadDate,
            @Nullable String textualUploadDate) {
        if (uploadDate != null) {
            LocalDateTime ldt = uploadDate.getLocalDateTime(ZoneId.systemDefault());
            if (uploadDate.isApproximation()
                    && ldt.getHour() == 0
                    && ldt.getMinute() == 0
                    && ldt.getSecond() == 0) {
                return DATE_ONLY_FMT.format(ldt);
            }
            return DATE_TIME_FMT.format(ldt);
        }
        if (textualUploadDate != null && !textualUploadDate.trim().isEmpty()) {
            String trimmed = textualUploadDate.trim();
            String formattedIso = formatIsoDateTime(trimmed);
            return formattedIso != null ? formattedIso : trimmed;
        }
        return null;
    }

    @Nullable
    public static String extractVideoId(@Nullable String infoId, @NonNull String url) {
        if (infoId != null && !infoId.trim().isEmpty()) {
            return infoId.trim();
        }
        Matcher m = VIDEO_ID_PATTERN.matcher(url);
        return m.find() ? m.group(1) : null;
    }

    @NonNull
    private static List<ExtractedVideo.SubtitleOption> extractSubtitles(
            @Nullable List<SubtitlesStream> rawStreams) {
        if (rawStreams == null || rawStreams.isEmpty()) return List.of();
        Map<String, SubtitlesStream> chosen = new LinkedHashMap<>();
        for (SubtitlesStream sub : rawStreams) {
            if (sub == null || sub.getContent() == null || sub.getContent().isEmpty()) continue;
            String tag = nonEmpty(sub.getLanguageTag(), "und");
            String key = tag.toLowerCase(Locale.ROOT) + "|" + sub.isAutoGenerated();
            SubtitlesStream existing = chosen.get(key);
            if (existing == null || (!"vtt".equalsIgnoreCase(existing.getExtension())
                    && "vtt".equalsIgnoreCase(sub.getExtension()))) {
                chosen.put(key, sub);
            }
        }
        List<ExtractedVideo.SubtitleOption> list = new ArrayList<>(chosen.size());
        for (SubtitlesStream sub : chosen.values()) {
            String tag = nonEmpty(sub.getLanguageTag(), "und");
            String display = nonEmpty(sub.getDisplayLanguageName(), tag);
            String label = sub.isAutoGenerated() ? display + " (auto)" : display;
            list.add(new ExtractedVideo.SubtitleOption(
                    label, tag, sub.getContent(), sub.isAutoGenerated()));
        }
        list.sort((a, b) -> {
            int autoCmp = Boolean.compare(a.autoGenerated, b.autoGenerated);
            if (autoCmp != 0) return autoCmp;
            return a.label.compareToIgnoreCase(b.label);
        });
        return list;
    }

    private static int videoCodecRank(@NonNull VideoStream vs, boolean hwAv1, boolean hwVp9) {
        return videoCodecRankForString(
                vs.getCodec(),
                vs.getFormat() == MediaFormat.WEBM,
                hwAv1,
                hwVp9);
    }

    private static int videoCodecRankForString(
            @Nullable String rawCodec,
            boolean isWebm,
            boolean hwAv1,
            boolean hwVp9) {
        String codec = rawCodec != null ? rawCodec.toLowerCase(Locale.ROOT) : "";
        boolean isAv1 = codec.startsWith("av01");
        boolean isVp9 = codec.startsWith("vp9") || codec.startsWith("vp09") || isWebm;
        boolean isAvc = codec.startsWith("avc");

        if (hwAv1) {
            if (isAv1) return 4;
            // AV1 acceleration does not imply VP9 acceleration.
            if (isVp9) return hwVp9 ? 3 : 2;
            if (isAvc) return hwVp9 ? 2 : 3;
            return 1;
        }
        if (hwVp9) {
            if (isVp9) return 4;
            if (isAvc) return 3;
            if (isAv1) return 1;
            return 2;
        }
        if (isAvc) return 4;
        if (isVp9) return 3;
        if (isAv1) return 1;
        return 2;
    }

    @NonNull
    private static String describeVideoCodec(@NonNull VideoStream vs) {
        if (vs.getCodec() != null && !vs.getCodec().isEmpty()) {
            return vs.getCodec();
        }
        return vs.getFormat() != null ? vs.getFormat().name() : "unknown";
    }

    @NonNull
    private static String describeAudioCodec(@NonNull AudioStream as) {
        if (as.getCodec() != null && !as.getCodec().isEmpty()) {
            return as.getCodec();
        }
        return as.getFormat() != null ? as.getFormat().name() : "unknown";
    }

    @Nullable
    private static String findOriginalOfflineAac(@Nullable List<AudioStream> streams) {
        if (streams == null) return null;
        AudioStream best = null;
        for (AudioStream candidate : streams) {
            if (candidate == null || !candidate.isUrl()
                    || candidate.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP
                    || candidate.getFormat() != MediaFormat.M4A) continue;
            String codec = candidate.getCodec();
            if (codec != null && !codec.isEmpty() && !codec.toLowerCase(Locale.ROOT).startsWith("mp4a.40"))
                continue;
            AudioTrackType type = candidate.getAudioTrackType();
            if (type != null && type != AudioTrackType.ORIGINAL) continue;
            boolean original = type == AudioTrackType.ORIGINAL;
            boolean previousOriginal = best != null && best.getAudioTrackType() == AudioTrackType.ORIGINAL;
            if (best == null || (original && !previousOriginal)
                    || (original == previousOriginal && candidate.getAverageBitrate() > best.getAverageBitrate())) {
                // Parse long signed URLs only for candidates that could replace the winner.
                if (vn.local.tubepocket.playback.OfflineStore.supportsUrl(candidate.getContent())) {
                    best = candidate;
                }
            }
        }
        return best == null ? null : best.getContent();
    }

    @NonNull
    private static List<ExtractedVideo.AudioTrackOption> extractAudioTracks(
            @Nullable List<AudioStream> streams) {
        if (streams == null || streams.isEmpty()) return List.of();
        Map<String, List<AudioStream>> grouped = new LinkedHashMap<>();
        for (AudioStream s : streams) {
            if (s == null
                    || s.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP
                    || s.getContent() == null
                    || s.getContent().isEmpty()) {
                continue;
            }
            AudioTrackType type = s.getAudioTrackType();
            Locale locale = s.getAudioLocale();
            String trackId = s.getAudioTrackId();
            String key;
            if (trackId != null && !trackId.trim().isEmpty()) {
                key = trackId.trim();
            } else {
                key = (type != null ? type.name() : "DEFAULT")
                        + "|" + (locale != null ? locale.toLanguageTag() : "und")
                        + "|" + nonEmpty(s.getAudioTrackName(), "");
            }
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(s);
        }

        List<ExtractedVideo.AudioTrackOption> tracks = new ArrayList<>(grouped.size());
        for (Map.Entry<String, List<AudioStream>> entry : grouped.entrySet()) {
            AudioStream best = pickBestAudioStreamFromList(entry.getValue());
            if (best == null) continue;
            AudioTrackType type = best.getAudioTrackType();
            Locale locale = best.getAudioLocale();
            boolean isOriginal = (type == AudioTrackType.ORIGINAL);
            int sortOrder;
            if (type == AudioTrackType.ORIGINAL) {
                sortOrder = 0;
            } else if (type == null) {
                sortOrder = 1;
            } else if (type == AudioTrackType.DUBBED) {
                sortOrder = 2;
            } else {
                sortOrder = 3;
            }

            String localeLang = (locale != null && !locale.getDisplayLanguage(Locale.ENGLISH).isEmpty())
                    ? locale.getDisplayLanguage(Locale.ENGLISH)
                    : null;
            String baseName = nonEmpty(best.getAudioTrackName(),
                    localeLang != null ? localeLang : "Original");
            String lowerBase = baseName.toLowerCase(Locale.ROOT);
            String langTagUpper = (locale != null && !locale.getLanguage().isEmpty())
                    ? locale.getLanguage().toUpperCase(Locale.ROOT)
                    : null;

            String label;
            String shortLabel;
            if (type == AudioTrackType.ORIGINAL) {
                label = lowerBase.contains("original") ? baseName : baseName + " (Original)";
                shortLabel = "Orig";
            } else if (type == null) {
                label = baseName;
                shortLabel = "Orig";
            } else if (type == AudioTrackType.DUBBED) {
                label = lowerBase.contains("dub") ? baseName : baseName + " (Dub)";
                shortLabel = langTagUpper != null ? langTagUpper : "Dub";
            } else {
                label = baseName + " (" + type.name().toLowerCase(Locale.ROOT) + ")";
                shortLabel = langTagUpper != null ? langTagUpper : "Alt";
            }

            tracks.add(new ExtractedVideo.AudioTrackOption(
                    entry.getKey(),
                    label,
                    shortLabel,
                    best.getContent(),
                    describeAudioCodec(best),
                    best.getItagItem(),
                    isOriginal,
                    sortOrder));
        }

        tracks.sort((a, b) -> {
            int orderCmp = Integer.compare(a.sortOrder, b.sortOrder);
            if (orderCmp != 0) return orderCmp;
            return a.label.compareToIgnoreCase(b.label);
        });
        return tracks;
    }

    @Nullable
    private static AudioStream pickBestAudioStreamFromList(@NonNull List<AudioStream> streams) {
        if (streams.isEmpty()) return null;
        return streams.stream()
                .max(Comparator
                        .comparingInt((AudioStream s) -> audioCodecRank(
                                s.getCodec(),
                                s.getFormat() == MediaFormat.M4A,
                                s.getFormat() == MediaFormat.WEBMA_OPUS))
                        .thenComparingInt(s -> s.getAverageBitrate() <= 192 ? 1 : 0)
                        .thenComparingInt(AudioStream::getAverageBitrate))
                .orElse(null);
    }

    private static int audioCodecRank(
            @Nullable String rawCodec,
            boolean isM4aHint,
            boolean isOpusHint) {
        String codec = rawCodec != null ? rawCodec.toLowerCase(Locale.ROOT) : "";
        if (isM4aHint || codec.startsWith("mp4a")) return 3;
        if (isOpusHint || codec.contains("opus")) return 2;
        return 1;
    }

    @NonNull
    private static VideoItem mapStreamInfoItem(@NonNull StreamInfoItem item) {
        String dateText = formatUploadDateTime(item.getUploadDate(), item.getTextualUploadDate());
        return new VideoItem(
                nonEmpty(item.getUrl(), ""),
                nonEmpty(item.getName(), "YouTube video"),
                nonEmpty(item.getUploaderName(), ""),
                bestThumbnail(item.getThumbnails()),
                "LIVE_STREAM".equals(item.getStreamType().name()) ? 0L
                        : (item.getDuration() > 0L ? item.getDuration() : -1L),
                dateText);
    }

    @Nullable
    private static String bestThumbnail(@Nullable List<Image> images) {
        if (images == null || images.isEmpty()) return null;
        Image best = null;
        for (Image img : images) {
            if (img == null || img.getUrl() == null || img.getUrl().isEmpty()) continue;
            if (best == null || img.getWidth() > best.getWidth()) {
                best = img;
            }
        }
        return best != null ? best.getUrl() : null;
    }

    private static final class PlayerClientProfile {
        @NonNull final String clientName;
        @NonNull final String clientVersion;
        @NonNull final String clientIdHeader;
        @NonNull final String userAgent;
        @Nullable final String osName;
        @Nullable final String osVersion;
        @Nullable final String deviceMake;
        @Nullable final String deviceModel;
        final int androidSdkVersion;

        PlayerClientProfile(
                @NonNull String clientName,
                @NonNull String clientVersion,
                @NonNull String clientIdHeader,
                @NonNull String userAgent,
                @Nullable String osName,
                @Nullable String osVersion,
                @Nullable String deviceMake,
                @Nullable String deviceModel,
                int androidSdkVersion) {
            this.clientName = clientName;
            this.clientVersion = clientVersion;
            this.clientIdHeader = clientIdHeader;
            this.userAgent = userAgent;
            this.osName = osName;
            this.osVersion = osVersion;
            this.deviceMake = deviceMake;
            this.deviceModel = deviceModel;
            this.androidSdkVersion = androidSdkVersion;
        }
    }

    private static final PlayerClientProfile CLIENT_TV = new PlayerClientProfile(
            "TVHTML5",
            "1.20250312.01.00",
            "7",
            "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            null,
            null,
            null,
            null,
            0);
    private static final PlayerClientProfile CLIENT_MWEB = new PlayerClientProfile(
            "MWEB",
            "2.20250312.01.00",
            "2",
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            "Android",
            "14",
            null,
            null,
            0);
    private static final PlayerClientProfile CLIENT_WEB = new PlayerClientProfile(
            "WEB",
            "2.20250312.01.00",
            "1",
            WEB_UA,
            null,
            null,
            null,
            null,
            0);
    private static final PlayerClientProfile CLIENT_WEB_EMBEDDED = new PlayerClientProfile(
            "WEB_EMBEDDED_PLAYER",
            "1.20250312.01.00",
            "56",
            WEB_UA,
            null,
            null,
            null,
            null,
            0);

    @Nullable
    private static ExtractedVideo tryExtractViaAuthenticatedInnerTube(
            @NonNull String url,
            @NonNull OAuthStore store,
            @NonNull Throwable originalError) throws Exception {
        String videoId = extractVideoId(null, url);
        if (videoId == null || videoId.isEmpty() || !store.isSignedIn()) return null;

        String cookieHeader = store.getCookieHeader();
        String sapisid = store.getSapisid();
        if (cookieHeader == null || cookieHeader.isEmpty()
                || sapisid == null || sapisid.isEmpty()) {
            return null;
        }
        PlayerClientProfile[] profiles = new PlayerClientProfile[]{
                CLIENT_MWEB, CLIENT_WEB, CLIENT_TV, CLIENT_WEB_EMBEDDED
        };

        Integer signatureTimestamp = null;
        try {
            signatureTimestamp = YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId);
        } catch (Throwable e) {
            Log.w("TubePocket", "Could not fetch signatureTimestamp for " + videoId
                    + ": " + e.getMessage());
        }

        OkHttpClient client = OkHttpDownloader.getInstance().getClient();
        String lastStatus = "";
        String lastReason = "";

        for (PlayerClientProfile profile : profiles) {
            String effectiveVersion = profile.clientVersion;
            if ("WEB".equals(profile.clientName)
                    || "WEB_EMBEDDED_PLAYER".equals(profile.clientName)) {
                effectiveVersion = YouTubeAccountApi.getWebClientVersion();
            } else if ("MWEB".equals(profile.clientName)) {
                effectiveVersion = YouTubeAccountApi.getMwebClientVersion();
            }

            JSONObject clientObj = new JSONObject()
                    .put("clientName", profile.clientName)
                    .put("clientVersion", effectiveVersion)
                    .put("hl", "en")
                    .put("gl", "US");
            if (profile.osName != null) clientObj.put("osName", profile.osName);
            if (profile.osVersion != null) clientObj.put("osVersion", profile.osVersion);
            if (profile.deviceMake != null) clientObj.put("deviceMake", profile.deviceMake);
            if (profile.deviceModel != null) clientObj.put("deviceModel", profile.deviceModel);
            if (profile.androidSdkVersion > 0) {
                clientObj.put("androidSdkVersion", profile.androidSdkVersion);
            }

            JSONObject contentPlaybackCtx = new JSONObject()
                    .put("html5Preference", "HTML5_PREF_WANTS");
            if (signatureTimestamp != null) {
                contentPlaybackCtx.put("signatureTimestamp", signatureTimestamp);
            }

            JSONObject payload = new JSONObject()
                    .put("context", new JSONObject().put("client", clientObj))
                    .put("videoId", videoId)
                    .put("playbackContext", new JSONObject()
                            .put("contentPlaybackContext", contentPlaybackCtx))
                    .put("contentCheckOk", true)
                    .put("racyCheckOk", true);

            Request.Builder reqBuilder = new Request.Builder()
                    .url(PLAYER_ENDPOINT)
                    .post(RequestBody.create(payload.toString(), JSON_MEDIA))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("Origin", YOUTUBE_ORIGIN)
                    .header("X-Origin", YOUTUBE_ORIGIN)
                    .header("Referer", YOUTUBE_ORIGIN + "/watch?v=" + videoId)
                    .header("X-Youtube-Client-Name", profile.clientIdHeader)
                    .header("X-Youtube-Client-Version", effectiveVersion)
                    .header("X-Goog-AuthUser", "0")
                    .header("User-Agent", profile.userAgent)
                    .header("Cookie", cookieHeader)
                    .header("Authorization",
                            YouTubeCookieAuth.buildSapisidHashHeader(sapisid, YOUTUBE_ORIGIN))
                    .header("X-Youtube-Bootstrap-Logged-In", "true");

            try (Response resp = client.newCall(reqBuilder.build()).execute()) {
                ResponseBody body = resp.body();
                String bodyStr = body != null ? body.string() : "";
                if (!resp.isSuccessful() || bodyStr.isEmpty()) {
                    Log.d("TubePocket", "Auth InnerTube player (" + profile.clientName
                            + ") for " + videoId + ": http=" + resp.code());
                    continue;
                }
                JSONObject root = new JSONObject(bodyStr);
                JSONObject playability = root.optJSONObject("playabilityStatus");
                String status = playability != null ? playability.optString("status", "") : "";
                String reason = playability != null ? playability.optString("reason", "") : "";
                Log.d("TubePocket", "Auth InnerTube player (" + profile.clientName
                        + ") for " + videoId + ": http=" + resp.code()
                        + " status=" + status + " reason=" + reason);
                if (!status.isEmpty()) lastStatus = status;
                if (!reason.isEmpty()) lastReason = reason;
                if ("OK".equalsIgnoreCase(status)) {
                    ExtractedVideo parsed = parseInnerTubePlayerResponse(root, url, videoId);
                    if (parsed != null) {
                        return parsed;
                    }
                }
            } catch (Exception e) {
                Log.w("TubePocket", "Auth InnerTube player (" + profile.clientName
                        + ") error for " + videoId + ": " + e.getMessage());
            }
        }

        String origMsg = originalError.getMessage() != null ? originalError.getMessage() : "";
        boolean isAgeOrLogin = "LOGIN_REQUIRED".equalsIgnoreCase(lastStatus)
                || containsIgnoreCase(lastReason, "confirm your age")
                || containsIgnoreCase(lastReason, "sign in")
                || containsIgnoreCase(origMsg, "LOGIN_REQUIRED")
                || containsIgnoreCase(origMsg, "confirm your age");

        if (isAgeOrLogin) {
            String detail = !lastReason.isEmpty() ? lastReason : origMsg;
            throw new IllegalStateException(
                    "YouTube rejected playback (" + (!lastStatus.isEmpty() ? lastStatus : "LOGIN_REQUIRED")
                            + "): " + detail + ". Try signing in again via Account → Browser Sign-In.");
        }
        if (!lastReason.isEmpty()) {
            throw new IllegalStateException(
                    (!lastStatus.isEmpty() ? lastStatus + ": " : "") + lastReason);
        }
        return null;
    }

    private static final class ResolvedFormat {
        @NonNull final JSONObject fmt;
        @NonNull final String url;

        ResolvedFormat(@NonNull JSONObject fmt, @NonNull String url) {
            this.fmt = fmt;
            this.url = url;
        }
    }

    @Nullable
    private static String resolveFormatUrl(@NonNull JSONObject fmt, @NonNull String videoId) {
        String rawUrl = fmt.optString("url", "").trim();
        if (rawUrl.isEmpty()) {
            String cipher = fmt.optString("signatureCipher", fmt.optString("cipher", "")).trim();
            if (!cipher.isEmpty()) {
                String baseUrl = null;
                String sParam = null;
                String spParam = "sig";
                for (String pair : cipher.split("&")) {
                    int eq = pair.indexOf('=');
                    if (eq <= 0) continue;
                    try {
                        String key = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8.name());
                        String val = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8.name());
                        if ("url".equals(key)) {
                            baseUrl = val;
                        } else if ("s".equals(key)) {
                            sParam = val;
                        } else if ("sp".equals(key) && !val.isEmpty()) {
                            spParam = val;
                        }
                    } catch (Exception ignored) {
                    }
                }
                if (baseUrl != null && !baseUrl.isEmpty()) {
                    if (sParam != null && !sParam.isEmpty()) {
                        try {
                            String deciphered = YoutubeJavaScriptPlayerManager.deobfuscateSignature(
                                    videoId, sParam);
                            if (deciphered != null && !deciphered.isEmpty()) {
                                String sep = baseUrl.contains("?") ? "&" : "?";
                                rawUrl = baseUrl + sep + spParam + "=" + Uri.encode(deciphered);
                            }
                        } catch (Throwable e) {
                            Log.w("TubePocket", "Signature decipher failed for " + videoId
                                    + ": " + e.getMessage());
                        }
                    } else {
                        rawUrl = baseUrl;
                    }
                }
            }
        }
        if (rawUrl.isEmpty()) return null;
        try {
            String nFixed = YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(
                    videoId, rawUrl);
            if (nFixed != null && !nFixed.isEmpty()) {
                return nFixed;
            }
        } catch (Throwable e) {
            Log.w("TubePocket", "Throttling n-param deobfuscation skipped for " + videoId
                    + ": " + e.getMessage());
        }
        return rawUrl;
    }

    @Nullable
    private static ExtractedVideo parseInnerTubePlayerResponse(
            @NonNull JSONObject root,
            @NonNull String url,
            @NonNull String videoId) {
        JSONObject streamingData = root.optJSONObject("streamingData");
        if (streamingData == null) return null;

        String rawHls = streamingData.optString("hlsManifestUrl", "");
        String hlsUrl = !rawHls.trim().isEmpty() ? rawHls.trim() : null;

        JSONArray adaptive = streamingData.optJSONArray("adaptiveFormats");
        JSONArray progressive = streamingData.optJSONArray("formats");

        List<ResolvedFormat> audioFormats = new ArrayList<>();
        List<ResolvedFormat> videoFormats = new ArrayList<>();
        if (adaptive != null) {
            for (int i = 0; i < adaptive.length(); i++) {
                JSONObject fmt = adaptive.optJSONObject(i);
                if (fmt == null) continue;
                String streamUrl = resolveFormatUrl(fmt, videoId);
                if (streamUrl == null || streamUrl.isEmpty()) continue;
                String mime = fmt.optString("mimeType", "").toLowerCase(Locale.ROOT);
                if (mime.startsWith("audio/")) {
                    audioFormats.add(new ResolvedFormat(fmt, streamUrl));
                } else if (mime.startsWith("video/")) {
                    videoFormats.add(new ResolvedFormat(fmt, streamUrl));
                }
            }
        }

        Map<String, List<ResolvedFormat>> groupedAudio = new LinkedHashMap<>();
        for (ResolvedFormat rf : audioFormats) {
            JSONObject trackObj = rf.fmt.optJSONObject("audioTrack");
            String trackId = trackObj != null ? trackObj.optString("id", "").trim() : "";
            String key = !trackId.isEmpty() ? trackId : "default";
            groupedAudio.computeIfAbsent(key, k -> new ArrayList<>()).add(rf);
        }

        List<ExtractedVideo.AudioTrackOption> audioTracks = new ArrayList<>(groupedAudio.size());
        ResolvedFormat defaultBestAudio = null;
        for (Map.Entry<String, List<ResolvedFormat>> entry : groupedAudio.entrySet()) {
            ResolvedFormat best = pickBestInnerTubeAudio(entry.getValue());
            if (best == null) continue;
            JSONObject trackObj = best.fmt.optJSONObject("audioTrack");
            String displayName = trackObj != null ? trackObj.optString("displayName", "").trim() : "";
            boolean isDefault = trackObj != null && trackObj.optBoolean("audioIsDefault", false);
            boolean isOrig = isDefault || containsIgnoreCase(displayName, "original");
            int sortOrder = isOrig ? 0 : (trackObj == null ? 1 : 2);
            if (defaultBestAudio == null || isOrig) {
                defaultBestAudio = best;
            }
            String baseName = !displayName.isEmpty() ? displayName : "Original";
            String label = isOrig && !containsIgnoreCase(baseName, "original")
                    ? baseName + " (Original)" : baseName;
            String shortLabel = isOrig || trackObj == null ? "Orig"
                    : baseName.substring(0, Math.min(4, baseName.length())).toUpperCase(Locale.ROOT);
            String codec = extractCodecOrContainer(best.fmt.optString("mimeType", ""), "audio");
            audioTracks.add(new ExtractedVideo.AudioTrackOption(
                    entry.getKey(),
                    label,
                    shortLabel,
                    best.url,
                    codec,
                    null,
                    isOrig || trackObj == null,
                    sortOrder));
        }
        audioTracks.sort((a, b) -> {
            int cmp = Integer.compare(a.sortOrder, b.sortOrder);
            return cmp != 0 ? cmp : a.label.compareToIgnoreCase(b.label);
        });
        if (defaultBestAudio == null && !audioFormats.isEmpty()) {
            defaultBestAudio = pickBestInnerTubeAudio(audioFormats);
        }

        String bestAudioUrl = defaultBestAudio != null ? defaultBestAudio.url : null;
        String bestAudioCodec = defaultBestAudio != null
                ? extractCodecOrContainer(defaultBestAudio.fmt.optString("mimeType", ""), "audio") : null;

        boolean hwAv1 = HardwareCodecSupport.hasHardwareAv1();
        boolean hwVp9 = HardwareCodecSupport.hasHardwareVp9();
        Map<String, ExtractedVideo.QualityOption> byLabel = new LinkedHashMap<>();

        if (bestAudioUrl != null) {
            Map<String, Integer> rankByLabel = new LinkedHashMap<>();
            List<ResolvedFormat> sortedVideos = new ArrayList<>(videoFormats);
            sortedVideos.sort((a, b) -> Integer.compare(
                    b.fmt.optInt("height", 0), a.fmt.optInt("height", 0)));
            for (ResolvedFormat rf : sortedVideos) {
                int height = rf.fmt.optInt("height", 0);
                int width = rf.fmt.optInt("width", 0);
                int fps = rf.fmt.optInt("fps", 30);
                String mime = rf.fmt.optString("mimeType", "");
                String codec = extractCodecOrContainer(mime, "video");
                String label = rf.fmt.optString("qualityLabel", "").trim();
                if (label.isEmpty()) {
                    label = height > 0 ? (fps > 30 ? height + "p" + fps : height + "p") : "Video";
                }
                int rank = videoCodecRankForString(
                        codec,
                        mime.toLowerCase(Locale.ROOT).contains("webm"),
                        hwAv1,
                        hwVp9);
                Integer prevRank = rankByLabel.get(label);
                if (prevRank == null || rank > prevRank) {
                    rankByLabel.put(label, rank);
                    byLabel.put(label, new ExtractedVideo.QualityOption(
                            label, codec, rf.url, bestAudioUrl, null, false, height, width));
                }
            }
        }

        if (byLabel.isEmpty() && progressive != null) {
            for (int i = progressive.length() - 1; i >= 0; i--) {
                JSONObject fmt = progressive.optJSONObject(i);
                if (fmt == null) continue;
                String mime = fmt.optString("mimeType", "");
                if (!mime.toLowerCase(Locale.ROOT).startsWith("video/")) continue;
                String streamUrl = resolveFormatUrl(fmt, videoId);
                if (streamUrl == null || streamUrl.isEmpty()) continue;
                int height = fmt.optInt("height", 0);
                int width = fmt.optInt("width", 0);
                String label = fmt.optString("qualityLabel", "").trim();
                if (label.isEmpty()) label = height > 0 ? (height + "p") : "MP4";
                if (!byLabel.containsKey(label)) {
                    byLabel.put(label, new ExtractedVideo.QualityOption(
                            label,
                            extractCodecOrContainer(mime, "mp4"),
                            streamUrl,
                            null,
                            null,
                            false,
                            height,
                            width));
                }
            }
        }

        if (byLabel.isEmpty() && hlsUrl != null) {
            byLabel.put("Auto (HLS)", new ExtractedVideo.QualityOption(
                    "Auto (HLS)", "HLS", hlsUrl, null, null, true, 0, 0));
        }

        if (byLabel.isEmpty() && bestAudioUrl == null) {
            return null;
        }

        JSONObject details = root.optJSONObject("videoDetails");
        String title = nonEmpty(details != null ? details.optString("title", "") : null, "YouTube video");
        String uploader = nonEmpty(details != null ? details.optString("author", "") : null, "");
        long duration = parseLongSafe(details != null ? details.optString("lengthSeconds", "0") : "0", 0L);
        long viewCount = parseLongSafe(details != null ? details.optString("viewCount", "-1") : "-1", -1L);
        String thumb = pickBestInnerTubeThumb(details != null ? details.optJSONObject("thumbnail") : null);

        JSONObject micro = root.optJSONObject("microformat");
        JSONObject pmr = micro != null ? micro.optJSONObject("playerMicroformatRenderer") : null;
        String rawDate = pmr != null
                ? nonEmpty(pmr.optString("publishDate", ""), pmr.optString("uploadDate", ""))
                : "";
        String uploadDateTime = null;
        if (!rawDate.isEmpty()) {
            String formatted = formatIsoDateTime(rawDate);
            uploadDateTime = formatted != null ? formatted : rawDate;
        }

        JSONObject playability = root.optJSONObject("playabilityStatus");
        boolean ageRestricted = (pmr != null && pmr.has("isFamilySafe")
                && !pmr.optBoolean("isFamilySafe", true))
                || (playability != null && playability.optInt("desktopLegacyAgeGateReason", 0) > 0);
        if (ageRestricted) {
            markAgeRestricted(videoId);
        }

        List<ExtractedVideo.SubtitleOption> subtitles = extractInnerTubeSubtitles(root);
        VideoItem item = new VideoItem(url, title, uploader, thumb, Math.max(0L, duration), uploadDateTime);
        return new ExtractedVideo(
                item,
                videoId,
                uploadDateTime,
                viewCount,
                -1L,
                -1L,
                new ArrayList<>(byLabel.values()),
                bestAudioUrl,
                bestAudioCodec,
                null,
                hlsUrl,
                List.of(),
                subtitles,
                audioTracks,
                ageRestricted);
    }

    @Nullable
    private static ResolvedFormat pickBestInnerTubeAudio(@NonNull List<ResolvedFormat> list) {
        ResolvedFormat best = null;
        int bestCodec = -1;
        int bestCap = -1;
        int bestBr = -1;
        for (ResolvedFormat rf : list) {
            String mime = rf.fmt.optString("mimeType", "").toLowerCase(Locale.ROOT);
            String codec = extractCodecOrContainer(mime, "audio");
            int codecRank = audioCodecRank(codec, mime.contains("mp4"), mime.contains("opus"));
            int br = rf.fmt.optInt("averageBitrate", rf.fmt.optInt("bitrate", 0));
            int cap = br <= 192_000 ? 1 : 0;
            if (best == null
                    || codecRank > bestCodec
                    || (codecRank == bestCodec && cap > bestCap)
                    || (codecRank == bestCodec && cap == bestCap && br > bestBr)) {
                best = rf;
                bestCodec = codecRank;
                bestCap = cap;
                bestBr = br;
            }
        }
        return best;
    }

    @NonNull
    private static List<ExtractedVideo.SubtitleOption> extractInnerTubeSubtitles(@NonNull JSONObject root) {
        JSONObject captions = root.optJSONObject("captions");
        JSONObject renderer = captions != null
                ? captions.optJSONObject("playerCaptionsTracklistRenderer") : null;
        JSONArray tracks = renderer != null ? renderer.optJSONArray("captionTracks") : null;
        if (tracks == null || tracks.length() == 0) return List.of();

        Map<String, ExtractedVideo.SubtitleOption> map = new LinkedHashMap<>();
        for (int i = 0; i < tracks.length(); i++) {
            JSONObject tr = tracks.optJSONObject(i);
            if (tr == null) continue;
            String baseUrl = tr.optString("baseUrl", "").trim();
            if (baseUrl.isEmpty()) continue;
            String lang = nonEmpty(tr.optString("languageCode", ""), "und");
            boolean auto = "asr".equalsIgnoreCase(tr.optString("kind", ""));
            JSONObject nameObj = tr.optJSONObject("name");
            String display = "";
            if (nameObj != null) {
                display = nameObj.optString("simpleText", "").trim();
                if (display.isEmpty()) {
                    JSONArray runs = nameObj.optJSONArray("runs");
                    if (runs != null && runs.length() > 0 && runs.optJSONObject(0) != null) {
                        display = runs.optJSONObject(0).optString("text", "").trim();
                    }
                }
            }
            if (display.isEmpty()) display = lang;
            String label = auto && !containsIgnoreCase(display, "auto")
                    ? display + " (auto)" : display;
            String key = lang.toLowerCase(Locale.ROOT) + "|" + auto;
            map.putIfAbsent(key, new ExtractedVideo.SubtitleOption(label, lang, baseUrl, auto));
        }
        List<ExtractedVideo.SubtitleOption> result = new ArrayList<>(map.values());
        result.sort((a, b) -> {
            int autoCmp = Boolean.compare(a.autoGenerated, b.autoGenerated);
            return autoCmp != 0 ? autoCmp : a.label.compareToIgnoreCase(b.label);
        });
        return result;
    }

    @NonNull
    private static String extractCodecOrContainer(@NonNull String mimeType, @NonNull String fallback) {
        int idx = mimeType.indexOf("codecs=\"");
        if (idx >= 0) {
            int start = idx + 8;
            int end = mimeType.indexOf('"', start);
            if (end > start) {
                return mimeType.substring(start, end).trim();
            }
        }
        String lower = mimeType.toLowerCase(Locale.ROOT);
        if (lower.contains("webm")) return "webm";
        if (lower.contains("mp4")) return "mp4";
        return fallback;
    }

    @Nullable
    private static String pickBestInnerTubeThumb(@Nullable JSONObject thumbObj) {
        if (thumbObj == null) return null;
        JSONArray arr = thumbObj.optJSONArray("thumbnails");
        if (arr == null || arr.length() == 0) return null;
        String bestUrl = null;
        int bestWidth = -1;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            String u = item.optString("url", "").trim();
            if (u.isEmpty()) continue;
            int w = item.optInt("width", 0);
            if (bestUrl == null || w >= bestWidth) {
                bestUrl = u.startsWith("//") ? "https:" + u : u;
                bestWidth = w;
            }
        }
        return bestUrl;
    }

    private static boolean containsIgnoreCase(@Nullable String haystack, @NonNull String needle) {
        return haystack != null && haystack.toLowerCase(Locale.ROOT)
                .contains(needle.toLowerCase(Locale.ROOT));
    }

    private static long parseLongSafe(@Nullable String raw, long fallback) {
        if (raw == null || raw.trim().isEmpty()) return fallback;
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    @NonNull
    private static String nonEmpty(@Nullable String value, @NonNull String fallback) {
        return value != null && !value.trim().isEmpty() ? value : fallback;
    }
}
