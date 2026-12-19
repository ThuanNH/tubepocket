package vn.local.tubepocket.playback;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.core.content.ContextCompat;

import java.util.function.Consumer;

/** One initial snapshot, then event-driven default-route and Data Saver updates. */
final class NetworkBufferMonitor implements AutoCloseable {
    private static final String TAG = "TPBuffer";
    private final Context app;
    private final ConnectivityManager manager;
    private final Consumer<Boolean> changed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean limited = true;
    private Network defaultNetwork;
    private boolean metered = true;
    private boolean hadPolicy;
    private boolean callbackRegistered;
    private boolean receiverRegistered;
    private boolean closed;

    private final ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network network) {
            if (!closed) defaultNetwork = network;
        }

        @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
            if (closed || !network.equals(defaultNetwork)) return;
            metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
            updateTier();
        }

        @Override public void onLost(Network network) {
            if (closed || !network.equals(defaultNetwork)) return;
            defaultNetwork = null;
            metered = true;
            updateTier();
        }
    };

    private final BroadcastReceiver dataSaver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            updateTier();
        }
    };

    NetworkBufferMonitor(Context context, Consumer<Boolean> changed) {
        app = context.getApplicationContext();
        manager = app.getSystemService(ConnectivityManager.class);
        this.changed = changed;
        if (manager != null) {
            try {
                defaultNetwork = manager.getActiveNetwork();
                NetworkCapabilities caps = defaultNetwork == null ? null : manager.getNetworkCapabilities(defaultNetwork);
                metered = caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
                manager.registerDefaultNetworkCallback(callback, main);
                callbackRegistered = true;
            } catch (RuntimeException ignored) {
                // Leave the optional preloader off if the transport cannot be followed.
                metered = true;
            }
            try {
                ContextCompat.registerReceiver(app, dataSaver, new IntentFilter(
                        ConnectivityManager.ACTION_RESTRICT_BACKGROUND_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED);
                receiverRegistered = true;
            } catch (RuntimeException ignored) {
                // Also refresh the restriction on every default-route capability update.
            }
        }
        updateTier();
    }

    boolean isLimited() { return limited; }

    private void updateTier() {
        if (closed) return;
        boolean restricted = false;
        if (manager != null) {
            try {
                restricted = manager.getRestrictBackgroundStatus()
                        == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED;
            } catch (SecurityException ignored) { }
        }
        boolean next = metered || restricted;
        boolean changedTier = hadPolicy && limited != next;
        if (!hadPolicy || changedTier) {
            Log.d(TAG, next ? "Limited forward buffer (metered or Data Saver)" : "Standard forward buffer (unmetered)");
        }
        limited = next;
        hadPolicy = true;
        if (changedTier) changed.accept(next);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        if (callbackRegistered) manager.unregisterNetworkCallback(callback);
        if (receiverRegistered) app.unregisterReceiver(dataSaver);
    }
}
