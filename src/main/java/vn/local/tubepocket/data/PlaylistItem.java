package vn.local.tubepocket.data;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public final class PlaylistItem {
    @NonNull public final String id;
    @NonNull public final String title;
    @NonNull public final String subtitle;
    @Nullable public final String thumbnailUrl;
    public final long itemCount;

    public PlaylistItem(
            @NonNull String id,
            @NonNull String title,
            @NonNull String subtitle,
            @Nullable String thumbnailUrl,
            long itemCount) {
        this.id = id;
        this.title = title;
        this.subtitle = subtitle;
        this.thumbnailUrl = thumbnailUrl;
        this.itemCount = itemCount;
    }
}
