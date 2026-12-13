package vn.local.tubepocket.auth;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import vn.local.tubepocket.R;
import vn.local.tubepocket.ui.MainActivity;

/**
 * Keeps the process in foreground service state while Chrome completes the loopback OAuth
 * callback so Android background network restrictions do not drop 127.0.0.1 connections.
 */
public final class AuthKeepAliveService extends Service {
    private static final String TAG = "TubePocket";
    private static final String CHANNEL_ID = "tubepocket_auth";
    private static final int NOTIFICATION_ID = 4201;
    private static final String ACTION_START = "vn.local.tubepocket.auth.START";
    private static final String ACTION_STOP = "vn.local.tubepocket.auth.STOP";

    public static void start(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        try {
            Intent intent = new Intent(appCtx, AuthKeepAliveService.class).setAction(ACTION_START);
            ContextCompat.startForegroundService(appCtx, intent);
        } catch (Throwable error) {
            Log.w(TAG, "Unable to start AuthKeepAliveService", error);
        }
    }

    public static void stop(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        try {
            appCtx.stopService(new Intent(appCtx, AuthKeepAliveService.class));
        } catch (Throwable error) {
            Log.w(TAG, "Unable to stop AuthKeepAliveService", error);
        }
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        ensureNotificationChannel();
        PendingIntent contentIntent = PendingIntent.getActivity(
                this,
                0,
                new Intent(this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("TubePocket")
                .setContentText("Waiting for Google sign-in…")
                .setOngoing(true)
                .setSilent(true)
                .setContentIntent(contentIntent)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onTimeout(int startId) {
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(@Nullable Intent intent) {
        return null;
    }

    private void ensureNotificationChannel() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null || manager.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Sign-in status",
                NotificationManager.IMPORTANCE_LOW);
        channel.enableVibration(false);
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
    }
}
