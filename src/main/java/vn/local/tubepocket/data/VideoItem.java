package vn.local.tubepocket.data;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class VideoItem {
    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile(
            "(?:[?&]v=|/shorts/|/live/|/embed/|youtu\\.be/)([A-Za-z0-9_-]{11})");

    @NonNull public final String url;
    @NonNull public final String title;
    @NonNull public final String uploader;
    @Nullable public final String thumbnailUrl;
    public final long durationSeconds;
    @Nullable public final String uploadDateText;

    public VideoItem(
            @NonNull String url,
            @NonNull String title,
            @NonNull String uploader,
            @Nullable String thumbnailUrl,
            long durationSeconds) {
        this(url, title, uploader, thumbnailUrl, durationSeconds, null);
    }

    public VideoItem(
            @NonNull String url,
            @NonNull String title,
            @NonNull String uploader,
            @Nullable String thumbnailUrl,
            long durationSeconds,
            @Nullable String uploadDateText) {
        this.url = url;
        this.title = title;
        this.uploader = uploader;
        this.thumbnailUrl = thumbnailUrl;
        this.durationSeconds = durationSeconds;
        this.uploadDateText = (uploadDateText != null && !uploadDateText.trim().isEmpty())
                ? uploadDateText.trim() : null;
    }

    // The immutable URL is queried repeatedly by votes, rows, and Shorts paging.
    @Nullable private volatile String cachedVideoId;

    @Nullable
    public String extractVideoId() {
        String id = cachedVideoId;
        if (id == null) {
            Matcher matcher = VIDEO_ID_PATTERN.matcher(url);
            id = matcher.find() ? matcher.group(1) : "";
            cachedVideoId = id;
        }
        return id.isEmpty() ? null : id;
    }

    @Nullable
    public static String extractVideoId(@NonNull String url) {
        Matcher m = VIDEO_ID_PATTERN.matcher(url);
        return m.find() ? m.group(1) : null;
    }

    @NonNull
    public String formattedDuration() {
        if (url.contains("/shorts/")) return "SHORTS";
        if (durationSeconds == -2) return "UPCOMING";
        if (durationSeconds < 0) return "";
        if (durationSeconds == 0) return "LIVE";
        long hours = durationSeconds / 3600;
        long minutes = (durationSeconds % 3600) / 60;
        long seconds = durationSeconds % 60;
        if (hours > 0) {
            return String.format("%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format("%d:%02d", minutes, seconds);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof VideoItem that)) return false;
        return Objects.equals(url, that.url);
    }

    @Override
    public int hashCode() {
        return Objects.hash(url);
    }
}
