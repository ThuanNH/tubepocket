package vn.local.tubepocket;

import android.app.Application;
import android.content.Intent;

import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;

import org.schabi.newpipe.extractor.NewPipe;

import java.util.Set;

import vn.local.tubepocket.auth.OAuthStore;
import vn.local.tubepocket.data.HistoryStore;
import vn.local.tubepocket.extractor.OkHttpDownloader;
import vn.local.tubepocket.ui.MainActivity;

public final class TubePocketApp extends Application {
    public static final String SHORTCUT_PLAY = "share_play";
    public static final String SHORTCUT_AUDIO = "share_audio";
    public static final String SHORTCUT_MINI = "share_mini";

    private HistoryStore historyStore;
    private OAuthStore oAuthStore;

    @Override
    public void onCreate() {
        super.onCreate();
        NewPipe.init(OkHttpDownloader.getInstance());
        historyStore = new HistoryStore(this);
        oAuthStore = new OAuthStore(this);
        publishShareShortcuts();
    }

    public HistoryStore getHistoryStore() {
        return historyStore;
    }

    public OAuthStore getOAuthStore() {
        return oAuthStore;
    }

    private void publishShareShortcuts() {
        pushShareShortcut(
                SHORTCUT_PLAY,
                "Play in TubePocket",
                "vn.local.tubepocket.category.PLAY",
                android.R.drawable.ic_media_play,
                0);
        pushShareShortcut(
                SHORTCUT_AUDIO,
                "Audio Only",
                "vn.local.tubepocket.category.AUDIO",
                android.R.drawable.ic_lock_silent_mode_off,
                1);
        pushShareShortcut(
                SHORTCUT_MINI,
                "Mini Player",
                "vn.local.tubepocket.category.MINI",
                android.R.drawable.ic_menu_crop,
                2);
    }

    private void pushShareShortcut(
            String id,
            String label,
            String category,
            int iconRes,
            int rank) {
        Intent intent = new Intent(this, MainActivity.class)
                .setAction(Intent.ACTION_SEND)
                .setType("text/plain");
        ShortcutInfoCompat shortcut = new ShortcutInfoCompat.Builder(this, id)
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(IconCompat.createWithResource(this, iconRes))
                .setIntent(intent)
                .setCategories(Set.of(category))
                .setLongLived(true)
                .setRank(rank)
                .build();
        ShortcutManagerCompat.pushDynamicShortcut(this, shortcut);
    }
}
