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

public final class HistoryStore {
    private static final String PREFS_NAME = "tubepocket_history";
    private static final String KEY_ITEMS = "items";
    private static final int MAX_ITEMS = 50;

    private final SharedPreferences prefs;

    public HistoryStore(@NonNull Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    @NonNull
    public synchronized List<VideoItem> getAll() {
        String raw = prefs.getString(KEY_ITEMS, "[]");
        List<VideoItem> list = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                VideoItem item = videoFromJson(array.optJSONObject(i));
                if (item != null) {
                    list.add(item);
                }
            }
        } catch (JSONException ignored) {
        }
        return list;
    }

    public synchronized void record(@NonNull VideoItem item) {
        List<VideoItem> current = getAll();
        current.remove(item);
        current.add(0, item);
        if (current.size() > MAX_ITEMS) {
            current = current.subList(0, MAX_ITEMS);
        }
        save(current);
    }

    public synchronized void remove(@NonNull VideoItem item) {
        List<VideoItem> current = getAll();
        if (current.remove(item)) {
            save(current);
        }
    }

    public synchronized void clear() {
        prefs.edit().remove(KEY_ITEMS).apply();
    }

    private void save(@NonNull List<VideoItem> items) {
        JSONArray array = new JSONArray();
        for (VideoItem item : items) {
            array.put(videoToJson(item));
        }
        prefs.edit().putString(KEY_ITEMS, array.toString()).apply();
    }

    @NonNull
    static JSONObject videoToJson(@NonNull VideoItem item) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("url", item.url);
            obj.put("title", item.title);
            obj.put("uploader", item.uploader);
            obj.put("thumbnailUrl", item.thumbnailUrl);
            obj.put("durationSeconds", item.durationSeconds);
            if (item.uploadDateText != null) {
                obj.put("uploadDateText", item.uploadDateText);
            }
        } catch (JSONException ignored) {
        }
        return obj;
    }

    @Nullable
    static VideoItem videoFromJson(@Nullable JSONObject obj) {
        if (obj == null) return null;
        String url = obj.optString("url", "");
        if (url.isEmpty()) return null;
        return new VideoItem(
                url,
                obj.optString("title", "YouTube video"),
                obj.optString("uploader", ""),
                obj.has("thumbnailUrl") && !obj.isNull("thumbnailUrl")
                        ? obj.optString("thumbnailUrl") : null,
                obj.optLong("durationSeconds", 0L),
                obj.has("uploadDateText") && !obj.isNull("uploadDateText")
                        ? obj.optString("uploadDateText") : null);
    }
}
