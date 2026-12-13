package vn.local.tubepocket.data;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

public final class QueueStore {
    private static final String PREFS_NAME = "tubepocket_queue";
    private static final String KEY_ITEMS = "items";
    private static final int MAX_ITEMS = 200;

    private final SharedPreferences prefs;

    public QueueStore(@NonNull Context context) {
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
                VideoItem item = HistoryStore.videoFromJson(array.optJSONObject(i));
                if (item != null && !list.contains(item)) {
                    list.add(item);
                }
            }
        } catch (JSONException ignored) {
        }
        return list;
    }

    public synchronized void saveAll(@NonNull List<VideoItem> items) {
        JSONArray array = new JSONArray();
        int count = 0;
        for (VideoItem item : items) {
            if (item == null || item.url.isEmpty()) continue;
            array.put(HistoryStore.videoToJson(item));
            count++;
            if (count >= MAX_ITEMS) break;
        }
        prefs.edit().putString(KEY_ITEMS, array.toString()).apply();
    }

    public synchronized void remove(@NonNull VideoItem item) {
        List<VideoItem> current = getAll();
        if (current.remove(item)) {
            saveAll(current);
        }
    }

    public synchronized void clear() {
        prefs.edit().remove(KEY_ITEMS).apply();
    }
}
