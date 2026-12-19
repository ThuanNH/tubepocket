package vn.local.tubepocket.playback;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import vn.local.tubepocket.R;
import vn.local.tubepocket.data.VideoItem;
import vn.local.tubepocket.ui.MainActivity;

/** A foreground, user-started, sequential queue. All queue state is on the main thread. */
public final class OfflineQueueService extends Service {
    private static final String CHANNEL = "offline_downloads";
    private static final int NOTIFICATION_ID = 3313;
    private static final int MAX_JOBS = 8;
    private static final String PAUSE = "tp.downloads.pause";
    private static final String RESUME = "tp.downloads.resume";
    private static final String CANCEL = "tp.downloads.cancel";
    private static final ArrayDeque<Job> WAITING = new ArrayDeque<>();
    @Nullable private static Job current;
    private static boolean paused;

    public static final class Job {
        public final String id = UUID.randomUUID().toString();
        public final VideoItem item;
        public final String quality;
        private final String source;
        @Nullable private final String mateAudio;
        private final boolean audio;

        Job(VideoItem item, String source, @Nullable String mateAudio, String quality, boolean audio) {
            this.item = item;
            this.source = source;
            this.mateAudio = mateAudio;
            this.quality = quality;
            this.audio = audio;
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean foreground;
    private boolean stopped;
    private int publishedProgress = Integer.MIN_VALUE;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (stopped || current == null) return;
            if (OfflineStore.percent() != publishedProgress) publish();
            main.postDelayed(this, 1200L);
        }
    };

    public static int pendingCount() { return WAITING.size(); }
    public static boolean isPaused() { return paused; }
    @Nullable public static Job active() { return current; }
    public static List<Job> snapshot() {
        ArrayList<Job> jobs = new ArrayList<>();
        if (current != null) jobs.add(current);
        jobs.addAll(WAITING);
        return jobs;
    }

    public static boolean enqueue(Context context, VideoItem item, String source, String quality, boolean audio) {
        return enqueue(context, item, source, null, quality, audio);
    }

    public static boolean enqueue(Context context, VideoItem item, String source, @Nullable String mateAudio,
                                  String quality, boolean audio) {
        if (!OfflineStore.supportsUrl(source) || (mateAudio != null && (audio || !OfflineStore.supportsUrl(mateAudio)))
                || WAITING.size() + (current != null ? 1 : 0) >= MAX_JOBS)
            return false;
        for (Job job : snapshot()) {
            if (job.item.url.equals(item.url) && job.quality.equals(quality)) return false;
        }
        Job job = new Job(item, source, mateAudio, quality, audio);
        WAITING.addLast(job);
        try {
            context.startForegroundService(new Intent(context, OfflineQueueService.class));
            return true;
        } catch (RuntimeException error) {
            WAITING.remove(job);
            return false;
        }
    }

    public static void setPaused(Context context, boolean value) {
        if (current == null && WAITING.isEmpty()) {
            paused = false;
            return;
        }
        paused = value;
        signal(context, value ? PAUSE : RESUME);
    }

    public static void removeOrCancel(Context context, String id) {
        if (current != null && current.id.equals(id)) {
            OfflineStore.cancel();
        } else {
            WAITING.removeIf(job -> job.id.equals(id));
        }
        if (current == null && WAITING.isEmpty()) {
            context.stopService(new Intent(context, OfflineQueueService.class));
        } else {
            signal(context, null);
        }
    }

    private static void signal(Context context, @Nullable String action) {
        Intent intent = new Intent(context, OfflineQueueService.class).setAction(action);
        try {
            context.startForegroundService(intent);
        } catch (RuntimeException ignored) {
            // Android can deny a background service launch; leave pending items visible in the app.
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, text(R.string.tp_offline_downloads),
                    NotificationManager.IMPORTANCE_LOW);
            channel.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
            manager.createNotificationChannel(channel);
        }
    }

    @Override public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        if (!foreground) {
            startForeground(NOTIFICATION_ID, build());
            foreground = true;
        }
        String action = intent != null ? intent.getAction() : null;
        if (PAUSE.equals(action)) paused = true;
        else if (RESUME.equals(action)) paused = false;
        else if (CANCEL.equals(action) && current != null) OfflineStore.cancel();
        advance();
        return START_NOT_STICKY;
    }

    @Override @Nullable public IBinder onBind(Intent intent) { return null; }

    @Override public void onTimeout(int startId, int foregroundServiceType) {
        stopped = true;
        OfflineStore.cancel();
        stopSelf(startId);
    }

    @Override public void onDestroy() {
        stopped = true;
        main.removeCallbacks(ticker);
        if (current != null) OfflineStore.cancel();
        current = null;
        super.onDestroy();
    }

    private void advance() {
        if (stopped) return;
        if (current != null) {
            publish();
            return;
        }
        main.removeCallbacks(ticker);
        if (WAITING.isEmpty()) {
            paused = false;
            stopForeground(STOP_FOREGROUND_REMOVE);
            foreground = false;
            stopSelf();
            return;
        }
        if (paused) {
            publish();
            return;
        }
        Job job = WAITING.removeFirst();
        current = job;
        if (OfflineStore.start(this, job.item, job.source, job.mateAudio, job.quality, job.audio, (success, message) -> {
            if (stopped || current != job) return;
            current = null;
            Toast.makeText(getApplicationContext(), localizedResult(success, message), Toast.LENGTH_SHORT).show();
            advance();
        })) {
            publish();
            main.postDelayed(ticker, 1200L);
        } else {
            current = null;
            Toast.makeText(this, "Couldn’t start that download.", Toast.LENGTH_SHORT).show();
            main.post(this::advance);
        }
    }

    private void publish() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (foreground && manager != null) {
            publishedProgress = OfflineStore.percent();
            manager.notify(NOTIFICATION_ID, build());
        }
    }

    private String text(int id, Object... args) {
        return ContextCompat.getContextForLanguage(this).getString(id, args);
    }

    private String localizedResult(boolean success, String message) {
        if (success) return text(R.string.tp_download_saved);
        return switch (message) {
            case "Already in Offline downloads." -> text(R.string.tp_download_exists);
            case "Download cancelled." -> text(R.string.tp_download_cancelled);
            case "Download redirected outside supported media hosts." -> text(R.string.tp_download_redirect);
            case "Too many download redirects or missing destination." -> text(R.string.tp_download_redirect_limit);
            case "Download redirect did not resolve." -> text(R.string.tp_download_redirect_failed);
            case "Cannot open offline storage." -> text(R.string.tp_download_open_storage);
            case "Not enough storage." -> text(R.string.tp_download_insufficient_storage);
            case "Not enough space." -> text(R.string.tp_download_insufficient_space);
            case "The source did not return a media file." -> text(R.string.tp_download_no_media);
            case "Not enough space or the source exceeds 512 MB." -> text(R.string.tp_download_space_or_limit);
            case "The source exceeds 512 MB." -> text(R.string.tp_download_size_limit);
            case "The media transfer did not complete." -> text(R.string.tp_download_incomplete);
            case "Could not save the finished download." -> text(R.string.tp_download_save_failed);
            case OfflineMp4.INCOMPATIBLE -> text(R.string.tp_remux_incompatible);
            case OfflineMp4.PROTECTED -> text(R.string.tp_remux_protected);
            case "Download did not finish." -> text(R.string.tp_download_failed);
            default -> {
                java.util.regex.Matcher http = java.util.regex.Pattern
                        .compile("^Download source unavailable \\(HTTP (\\d{3})\\)\\.$").matcher(message);
                yield http.matches() ? text(R.string.tp_download_http, http.group(1)) : message;
            }
        };
    }

    private Notification build() {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        open.setAction("vn.local.tubepocket.OPEN_DOWNLOADS");
        PendingIntent launch = PendingIntent.getActivity(this, 31, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(current == null ? text(R.string.tp_offline_downloads) : current.item.title)
                .setOnlyAlertOnce(true).setOngoing(true)
                .setVisibility(Notification.VISIBILITY_SECRET).setContentIntent(launch);
        if (current != null) {
            int percent = OfflineStore.percent();
            String format = current.audio ? text(R.string.tp_audio_only) : current.quality;
            if (!current.audio && format.endsWith(" video")) {
                format = text(R.string.tp_download_video_format, format.substring(0, format.length() - 6));
            }
            n.setContentText((paused ? text(R.string.tp_download_pause_state) : format)
                    + " · " + text(R.string.tp_waiting_count, WAITING.size()));
            n.setProgress(100, Math.max(0, percent), percent < 0)
                    .addAction(new Notification.Action.Builder(null, text(R.string.tp_cancel_current), command(CANCEL, 32)).build());
        } else {
            n.setContentText(paused
                    ? text(R.string.tp_paused_queue_state) + " · " + text(R.string.tp_waiting_count, WAITING.size())
                    : text(R.string.tp_starting_download));
        }
        n.addAction(new Notification.Action.Builder(null, text(paused ? R.string.tp_resume_queue : R.string.tp_pause_after_current),
                command(paused ? RESUME : PAUSE, 33)).build());
        return n.build();
    }

    private PendingIntent command(String action, int code) {
        return PendingIntent.getService(this, code, new Intent(this, OfflineQueueService.class).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
