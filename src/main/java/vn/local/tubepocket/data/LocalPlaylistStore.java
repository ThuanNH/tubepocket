package vn.local.tubepocket.data;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class LocalPlaylistStore {
    public static final String LOCAL_PREFIX = "local_";
    private static final String PREFS_NAME = "tubepocket_local_playlists";
    private static final String KEY_PLAYLISTS = "playlists";

    private final SharedPreferences prefs;

    public LocalPlaylistStore(@NonNull Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isLocalId(@Nullable String id) {
        return id != null && id.startsWith(LOCAL_PREFIX);
    }

    @NonNull
    public synchronized List<PlaylistItem> getPlaylistSummaries() {
        JSONArray playlists = readRawArray();
        List<PlaylistItem> list = new ArrayList<>(playlists.length());
        for (int i = 0; i < playlists.length(); i++) {
            JSONObject pl = playlists.optJSONObject(i);
            if (pl == null) continue;
            String id = pl.optString("id", "");
            if (id.isEmpty()) continue;
            String title = pl.optString("title", "Playlist");
            JSONArray items = pl.optJSONArray("items");
            int count = 0;
            String thumb = null;
            if (items != null) {
                for (int j = 0; j < items.length(); j++) {
                    VideoItem vi = HistoryStore.videoFromJson(items.optJSONObject(j));
                    if (vi != null) {
                        count++;
                        if (thumb == null && vi.thumbnailUrl != null && !vi.thumbnailUrl.isEmpty()) {
                            thumb = vi.thumbnailUrl;
                        }
                    }
                }
            }
            String subtitle = "Local • " + count + (count == 1 ? " video" : " videos");
            list.add(new PlaylistItem(id, title, subtitle, thumb, count));
        }
        return list;
    }

    @NonNull
    public synchronized List<VideoItem> getVideos(@NonNull String playlistId) {
        JSONArray playlists = readRawArray();
        List<VideoItem> list = new ArrayList<>();
        for (int i = 0; i < playlists.length(); i++) {
            JSONObject pl = playlists.optJSONObject(i);
            if (pl == null || !playlistId.equals(pl.optString("id", ""))) continue;
            JSONArray items = pl.optJSONArray("items");
            if (items != null) {
                for (int j = 0; j < items.length(); j++) {
                    VideoItem vi = HistoryStore.videoFromJson(items.optJSONObject(j));
                    if (vi != null) {
                        list.add(vi);
                    }
                }
            }
            break;
        }
        return list;
    }

    @NonNull
    public synchronized PlaylistItem createPlaylist(
            @NonNull String title,
            @Nullable VideoItem initialVideo) {
        String cleanTitle = title.trim();
        if (cleanTitle.isEmpty()) cleanTitle = "My Playlist";
        String id = LOCAL_PREFIX + UUID.randomUUID().toString().replace("-", "").substring(0, 12);

        JSONArray playlists = readRawArray();
        JSONObject pl = new JSONObject();
        JSONArray items = new JSONArray();
        int count = 0;
        String thumb = null;
        if (initialVideo != null && !initialVideo.url.isEmpty()) {
            items.put(HistoryStore.videoToJson(initialVideo));
            count = 1;
            thumb = initialVideo.thumbnailUrl;
        }
        try {
            pl.put("id", id);
            pl.put("title", cleanTitle);
            pl.put("items", items);
            JSONArray updated = new JSONArray();
            updated.put(pl);
            for (int i = 0; i < playlists.length(); i++) {
                updated.put(playlists.optJSONObject(i));
            }
            prefs.edit().putString(KEY_PLAYLISTS, updated.toString()).apply();
        } catch (JSONException ignored) {
        }
        String subtitle = "Local • " + count + (count == 1 ? " video" : " videos");
        return new PlaylistItem(id, cleanTitle, subtitle, thumb, count);
    }

    public synchronized boolean addVideo(@NonNull String playlistId, @NonNull VideoItem video) {
        if (video.url.isEmpty()) return false;
        JSONArray playlists = readRawArray();
        for (int i = 0; i < playlists.length(); i++) {
            JSONObject pl = playlists.optJSONObject(i);
            if (pl == null || !playlistId.equals(pl.optString("id", ""))) continue;
            JSONArray items = pl.optJSONArray("items");
            if (items == null) items = new JSONArray();
            for (int j = 0; j < items.length(); j++) {
                VideoItem existing = HistoryStore.videoFromJson(items.optJSONObject(j));
                if (video.equals(existing)) {
                    return false;
                }
            }
            items.put(HistoryStore.videoToJson(video));
            try {
                pl.put("items", items);
            } catch (JSONException ignored) {
            }
            prefs.edit().putString(KEY_PLAYLISTS, playlists.toString()).apply();
            return true;
        }
        return false;
    }

    public synchronized boolean removeVideo(@NonNull String playlistId, @NonNull VideoItem video) {
        JSONArray playlists = readRawArray();
        for (int i = 0; i < playlists.length(); i++) {
            JSONObject pl = playlists.optJSONObject(i);
            if (pl == null || !playlistId.equals(pl.optString("id", ""))) continue;
            JSONArray items = pl.optJSONArray("items");
            if (items == null) return false;
            JSONArray next = new JSONArray();
            boolean removed = false;
            for (int j = 0; j < items.length(); j++) {
                VideoItem existing = HistoryStore.videoFromJson(items.optJSONObject(j));
                if (existing == null) continue;
                if (!removed && video.equals(existing)) {
                    removed = true;
                    continue;
                }
                next.put(HistoryStore.videoToJson(existing));
            }
            if (removed) {
                try {
                    pl.put("items", next);
                } catch (JSONException ignored) {
                }
                prefs.edit().putString(KEY_PLAYLISTS, playlists.toString()).apply();
            }
            return removed;
        }
        return false;
    }

    public synchronized boolean deletePlaylist(@NonNull String playlistId) {
        JSONArray playlists = readRawArray();
        JSONArray next = new JSONArray();
        boolean removed = false;
        for (int i = 0; i < playlists.length(); i++) {
            JSONObject pl = playlists.optJSONObject(i);
            if (pl == null) continue;
            if (!removed && playlistId.equals(pl.optString("id", ""))) {
                removed = true;
                continue;
            }
            next.put(pl);
        }
        if (removed) {
            prefs.edit().putString(KEY_PLAYLISTS, next.toString()).apply();
        }
        return removed;
    }

    @NonNull
    private JSONArray readRawArray() {
        String raw = prefs.getString(KEY_PLAYLISTS, "[]");
        try {
            return new JSONArray(raw);
        } catch (JSONException ignored) {
            return new JSONArray();
        }
    }
}
