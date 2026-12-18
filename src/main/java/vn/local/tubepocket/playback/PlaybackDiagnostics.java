package vn.local.tubepocket.playback;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import androidx.annotation.NonNull;
import java.text.DateFormat;
import java.util.Date;

/** Private, bounded playback transitions. Never stores media titles, URLs, or account data. */
public final class PlaybackDiagnostics {
    private static final String PREFS = "local_playback_diagnostics";
    private static final int MAX_ENTRIES = 18;
    private PlaybackDiagnostics() { }

    private static SharedPreferences storage(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static synchronized void record(@NonNull Context context, @NonNull String event) {
        SharedPreferences preferences = storage(context);
        String previous = preferences.getString("events", "");
        String time = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(new Date());
        String[] old = previous.isEmpty() ? new String[0] : previous.split("\n");
        StringBuilder next = new StringBuilder(time).append("  ").append(event);
        for (int i = 0; i < Math.min(MAX_ENTRIES - 1, old.length); i++) next.append('\n').append(old[i]);
        preferences.edit().putString("events", next.toString()).apply();
        Log.i("TPPlaybackState", event);
    }

    public static String summary(@NonNull Context context) {
        String entries = storage(context).getString("events", "");
        String androidExit = lastAndroidExit(context);
        String events = entries.isEmpty() ? "No playback events yet." : entries;
        return androidExit.isEmpty() ? events : androidExit + "\n\n" + events;
    }

    private static String lastAndroidExit(Context context) {
        if (android.os.Build.VERSION.SDK_INT < 30) return "";
        try {
            android.app.ActivityManager manager = context.getSystemService(android.app.ActivityManager.class);
            if (manager == null) return "";
            java.util.List<android.app.ApplicationExitInfo> previous =
                    manager.getHistoricalProcessExitReasons(context.getPackageName(), 0, 1);
            if (previous.isEmpty()) return "";
            android.app.ApplicationExitInfo item = previous.get(0);
            if (!context.getPackageName().equals(item.getProcessName())) return "";
            String description = item.getDescription();
            String label;
            if (description != null && description.contains("OneKeyClean")) {
                label = "Xiaomi cleanup force-stopped this app";
            } else if (item.getReason() == android.app.ApplicationExitInfo.REASON_USER_REQUESTED) {
                label = "Android recorded a force-stop or app removal from Recents";
            } else if (item.getReason() == android.app.ApplicationExitInfo.REASON_LOW_MEMORY) {
                label = "Android closed this app because of low memory";
            } else {
                return "";
            }
            String time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
                    .format(new Date(item.getTimestamp()));
            return "Last matching Android app exit: " + time + "  " + label;
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    public static void clear(@NonNull Context context) {
        storage(context).edit().remove("events").apply();
    }
}
