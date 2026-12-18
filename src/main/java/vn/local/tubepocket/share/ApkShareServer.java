package vn.local.tubepocket.share;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;
import java.io.*;
import java.util.ArrayList;

/** Exports only the same sealed installers offered on the local Car & Share page. */
public final class ApkShareServer {
    private ApkShareServer() { }

    public static void shareApkViaSystemSheet(@NonNull Activity activity) {
        BundledApks bundle = new BundledApks(activity);
        ArrayList<BundledApks.Kind> available = new ArrayList<>();
        if (bundle.has(BundledApks.Kind.PHONE)) available.add(BundledApks.Kind.PHONE);
        if (bundle.has(BundledApks.Kind.TV)) available.add(BundledApks.Kind.TV);
        if (available.isEmpty()) {
            Toast.makeText(activity, "This standalone build does not include installers.", Toast.LENGTH_LONG).show();
            return;
        }
        String[] labels = new String[available.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = available.get(i).fileName;
        new AlertDialog.Builder(activity).setTitle("Share a bundled installer")
                .setItems(labels, (dialog, pos) -> prepare(activity, bundle, available.get(pos)))
                .setNegativeButton("Cancel", null).show();
    }

    private static void prepare(Activity activity, BundledApks bundle, BundledApks.Kind kind) {
        Thread worker = new Thread(() -> {
            File partial = null;
            try {
                File dir = new File(activity.getCacheDir(), "share");
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Share storage is unavailable.");
                File exported = new File(dir, kind.fileName);
                partial = File.createTempFile("installer-", ".part", dir);
                try (InputStream in = bundle.open(kind); OutputStream out = new FileOutputStream(partial)) {
                    byte[] buf = new byte[65536];
                    for (int n; (n = in.read(buf)) != -1;) out.write(buf, 0, n);
                }
                if (partial.length() != bundle.length(kind) || !partial.renameTo(exported))
                    throw new IOException("Could not save the complete installer.");
                Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".fileprovider", exported);
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    Intent send = new Intent(Intent.ACTION_SEND)
                        .setType("application/vnd.android.package-archive")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    send.setClipData(ClipData.newRawUri(kind.fileName, uri));
                    activity.startActivity(Intent.createChooser(send, "Share " + kind.fileName));
                });
            } catch (IOException | IllegalArgumentException e) {
                activity.runOnUiThread(() -> Toast.makeText(activity, "Could not prepare bundled installer.", Toast.LENGTH_LONG).show());
            } finally {
                if (partial != null && partial.exists()) partial.delete();
            }
        }, "tp-bundled-apk");
        worker.setDaemon(true);
        worker.start();
    }
}
