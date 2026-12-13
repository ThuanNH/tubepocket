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
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.AudioTrackType;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.SubtitlesStream;
import org.schabi.newpipe.extractor.stream.VideoStream;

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

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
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

        public VideoStats(
                @Nullable String uploadDateTime,
                boolean isExactDateTime,
                long likes,
                long dislikes,
                boolean dislikesChecked) {
            this.uploadDateTime = uploadDateTime;
            this.isExactDateTime = isExactDateTime;
            this.likes = likes;
            this.dislikes = dislikes;
            this.dislikesChecked = dislikesChecked;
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

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2);
    private static final ThreadPoolExecutor RYD_LIST_EXECUTOR =
            newSingleDaemonExecutor("tp-ryd-list");
    private static final ThreadPoolExecutor TITLE_TRANS_EXECUTOR =
            newSingleDaemonExecutor("tp-title-trans");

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
    private static final Set<String> IN_FLIGHT_VOTES = new HashSet<>();
    private static final Map<String, String> TITLE_TRANS_CACHE =
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > 400;
                }
            };
    private static final Set<String> IN_FLIGHT_TITLES = new HashSet<>();
    private static volatile long rydCooldownUntilMs = 0L;
    private static final OkHttpClient RYD_CLIENT = OkHttpDownloader.getInstance().getClient()
            .newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .build();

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
        EXECUTOR.execute(() -> {
            try {
                StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, url);
                ExtractedVideo extracted = mapStreamInfo(info, url);
                MAIN.post(() -> callback.onSuccess(extracted));
            } catch (Throwable error) {
                MAIN.post(() -> callback.onError(error));
            }
        });
    }

    public static void search(@NonNull String query, @NonNull Callback<List<VideoItem>> callback) {
        EXECUTOR.execute(() -> {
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
        EXECUTOR.execute(() -> {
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

        for (VideoStream vs : candidates) {
            if (vs == null || vs.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP) continue;
            String videoUrl = vs.getContent();
            if (videoUrl == null || videoUrl.isEmpty()) continue;

            boolean needsAudio = vs.isVideoOnly();
            if (needsAudio && bestAudioUrl == null) continue;

            int height = vs.getHeight();
            int width = vs.getWidth();
            String res = nonEmpty(vs.getResolution(), height > 0 ? height + "p" : "Video");
            String label = vs.getFps() > 30 ? res + vs.getFps() : res;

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
        if (videoId != null && !videoId.isEmpty()) {
            mergeCachedMeta(videoId, uploadDateTimeText, uploadDateTimeText != null, likeCount);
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
                audioTracks);
    }

    @Nullable
    public static VideoStats getCachedStats(@Nullable String videoId) {
        if (videoId == null || videoId.isEmpty()) return null;
        synchronized (STATS_CACHE) {
            return STATS_CACHE.get(videoId);
        }
    }

    public static void mergeCachedMeta(
            @NonNull String videoId,
            @Nullable String uploadDateTime,
            boolean isExactDateTime,
            long likes) {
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
            STATS_CACHE.put(videoId, new VideoStats(
                    mergedDate, mergedExact, mergedLikes, prevDislikes, prevChecked));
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
            STATS_CACHE.put(videoId, new VideoStats(
                    prevDate, prevExact, mergedLikes, mergedDislikes, mergedChecked));
        }
    }

    public static void clearPendingListVotes() {
        RYD_LIST_EXECUTOR.getQueue().clear();
        synchronized (STATS_CACHE) {
            IN_FLIGHT_VOTES.clear();
        }
        clearPendingTitleTranslations();
    }

    public static void clearPendingTitleTranslations() {
        TITLE_TRANS_EXECUTOR.getQueue().clear();
        synchronized (TITLE_TRANS_CACHE) {
            IN_FLIGHT_TITLES.clear();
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
            if (TITLE_TRANS_CACHE.containsKey(key) || IN_FLIGHT_TITLES.contains(key)) {
                return;
            }
            IN_FLIGHT_TITLES.add(key);
        }
        TITLE_TRANS_EXECUTOR.execute(() -> {
            String result = null;
            try {
                String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl="
                        + Uri.encode(lang) + "&dt=t&q=" + Uri.encode(originalTitle);
                Request req = new Request.Builder()
                        .url(url)
                        .header("Accept", "application/json")
                        .get()
                        .build();
                try (Response resp = RYD_CLIENT.newCall(req).execute()) {
                    ResponseBody body = resp.body();
                    if (resp.isSuccessful() && body != null) {
                        JSONArray root = new JSONArray(body.string());
                        JSONArray chunks = root.optJSONArray(0);
                        if (chunks != null) {
                            StringBuilder sb = new StringBuilder();
                            for (int i = 0; i < chunks.length(); i++) {
                                JSONArray seg = chunks.optJSONArray(i);
                                if (seg != null) {
                                    sb.append(seg.optString(0, ""));
                                }
                            }
                            String translated = sb.toString().trim();
                            if (!translated.isEmpty()) {
                                result = translated;
                            }
                        }
                    }
                }
            } catch (Throwable e) {
                Log.w("TubePocket", "Title translation failed: " + e.getMessage());
            } finally {
                synchronized (TITLE_TRANS_CACHE) {
                    IN_FLIGHT_TITLES.remove(key);
                    TITLE_TRANS_CACHE.put(key, result != null ? result : originalTitle);
                }
                if (result != null) {
                    MAIN.post(onTranslated);
                }
            }
        });
    }

    public static void fetchVotes(@NonNull String videoId, @NonNull Callback<long[]> callback) {
        VideoStats cached = getCachedStats(videoId);
        if (cached != null && cached.dislikesChecked) {
            long[] result = new long[]{cached.likes, cached.dislikes};
            MAIN.post(() -> callback.onSuccess(result));
            return;
        }
        EXECUTOR.execute(() -> {
            try {
                long[] result = fetchRydVotesSync(videoId);
                mergeCachedVotes(videoId, result[0], result[1], true);
                MAIN.post(() -> callback.onSuccess(result));
            } catch (Throwable e) {
                Log.w("TubePocket", "RYD fetch failed for " + videoId + ": " + e.getMessage());
                MAIN.post(() -> callback.onError(e));
            }
        });
    }

    public static void fetchVotesForList(@NonNull String videoId, @NonNull Runnable onUpdated) {
        if (videoId.isEmpty() || System.currentTimeMillis() < rydCooldownUntilMs) return;
        synchronized (STATS_CACHE) {
            VideoStats existing = STATS_CACHE.get(videoId);
            if ((existing != null && existing.dislikesChecked) || IN_FLIGHT_VOTES.contains(videoId)) {
                return;
            }
            IN_FLIGHT_VOTES.add(videoId);
        }
        RYD_LIST_EXECUTOR.execute(() -> {
            boolean notifiedNeeded = false;
            try {
                if (System.currentTimeMillis() < rydCooldownUntilMs) {
                    return;
                }
                long[] result = fetchRydVotesSync(videoId);
                mergeCachedVotes(videoId, result[0], result[1], true);
                notifiedNeeded = true;
            } catch (RydHttpException e) {
                if (e.httpCode != 429) {
                    mergeCachedVotes(videoId, -1L, -1L, true);
                    notifiedNeeded = true;
                }
                Log.w("TubePocket", "RYD list fetch failed for " + videoId + ": " + e.getMessage());
            } catch (Throwable e) {
                mergeCachedVotes(videoId, -1L, -1L, true);
                notifiedNeeded = true;
                Log.w("TubePocket", "RYD list fetch failed for " + videoId + ": " + e.getMessage());
            } finally {
                synchronized (STATS_CACHE) {
                    IN_FLIGHT_VOTES.remove(videoId);
                }
                if (notifiedNeeded) {
                    MAIN.post(onUpdated);
                }
            }
        });
    }

    @NonNull
    private static long[] fetchRydVotesSync(@NonNull String videoId) throws Exception {
        Request req = new Request.Builder()
                .url("https://returnyoutubedislikeapi.com/votes?videoId=" + videoId)
                .header("Accept", "application/json")
                .get()
                .build();
        try (Response resp = RYD_CLIENT.newCall(req).execute()) {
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
    private static String extractVideoId(@Nullable String infoId, @NonNull String url) {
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
        String codec = vs.getCodec() != null ? vs.getCodec().toLowerCase(Locale.ROOT) : "";
        boolean isAv1 = codec.startsWith("av01");
        boolean isVp9 = codec.startsWith("vp9") || codec.startsWith("vp09")
                || vs.getFormat() == MediaFormat.WEBM;
        boolean isAvc = codec.startsWith("avc");

        if (hwAv1) {
            if (isAv1) return 4;
            if (isVp9) return 3;
            if (isAvc) return 2;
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
                        .comparingInt((AudioStream s) -> {
                            MediaFormat f = s.getFormat();
                            String codec = s.getCodec() != null ? s.getCodec().toLowerCase(Locale.ROOT) : "";
                            if (f == MediaFormat.M4A || codec.startsWith("mp4a")) return 3;
                            if (f == MediaFormat.WEBMA_OPUS || codec.contains("opus")) return 2;
                            return 1;
                        })
                        .thenComparingInt(s -> s.getAverageBitrate() <= 192 ? 1 : 0)
                        .thenComparingInt(AudioStream::getAverageBitrate))
                .orElse(null);
    }

    @NonNull
    private static VideoItem mapStreamInfoItem(@NonNull StreamInfoItem item) {
        String dateText = formatUploadDateTime(item.getUploadDate(), item.getTextualUploadDate());
        return new VideoItem(
                nonEmpty(item.getUrl(), ""),
                nonEmpty(item.getName(), "YouTube video"),
                nonEmpty(item.getUploaderName(), ""),
                bestThumbnail(item.getThumbnails()),
                Math.max(0L, item.getDuration()),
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

    @NonNull
    private static String nonEmpty(@Nullable String value, @NonNull String fallback) {
        return value != null && !value.trim().isEmpty() ? value : fallback;
    }
}
