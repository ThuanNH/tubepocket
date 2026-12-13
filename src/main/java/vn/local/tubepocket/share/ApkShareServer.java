package vn.local.tubepocket.share;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.content.FileProvider;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class ApkShareServer {
    public static final int DEFAULT_PORT = 8765;
    private static final String TAG = "TubePocket";

    private volatile boolean running;
    private ServerSocket serverSocket;
    private int boundPort = -1;

    public synchronized int start(@NonNull Context context) throws IOException {
        if (running && boundPort > 0) {
            return boundPort;
        }
        Context appContext = context.getApplicationContext();
        final ServerSocket socket = LocalNetworkUtil.openServerSocket(DEFAULT_PORT);
        this.serverSocket = socket;
        this.boundPort = socket.getLocalPort();
        this.running = true;

        Thread acceptThread = new Thread(() -> runAcceptLoop(appContext, socket), "tp-apk-share");
        acceptThread.setDaemon(true);
        acceptThread.start();
        Log.i(TAG, "ApkShareServer started on port " + this.boundPort);
        return this.boundPort;
    }

    public synchronized void stop() {
        running = false;
        boundPort = -1;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
        Log.i(TAG, "ApkShareServer stopped");
    }

    public int getPort() {
        return boundPort;
    }

    private void runAcceptLoop(@NonNull Context appContext, @NonNull ServerSocket socket) {
        while (running && !socket.isClosed()) {
            try (Socket client = socket.accept()) {
                client.setSoTimeout(5000);
                handleClient(appContext, client);
            } catch (IOException e) {
                if (running) {
                    Log.w(TAG, "ApkShareServer client error: " + e.getMessage());
                }
            }
        }
    }

    private void handleClient(@NonNull Context appContext, @NonNull Socket client) throws IOException {
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
        String requestLine = reader.readLine();
        if (requestLine == null || requestLine.isEmpty()) return;

        String line;
        while ((line = reader.readLine()) != null && !line.isEmpty()) {
            // Drain HTTP headers
        }

        String[] parts = requestLine.split(" ");
        String method = parts.length > 0 ? parts[0].toUpperCase(Locale.ROOT) : "GET";
        String path = parts.length > 1 ? parts[1] : "/";
        int qIdx = path.indexOf('?');
        if (qIdx >= 0) path = path.substring(0, qIdx);

        OutputStream out = new BufferedOutputStream(client.getOutputStream());
        File apkFile = new File(appContext.getApplicationInfo().sourceDir);

        if ("/tubepocket.apk".equals(path) && apkFile.isFile()) {
            long len = apkFile.length();
            String headers = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/vnd.android.package-archive\r\n"
                    + "Content-Disposition: attachment; filename=\"TubePocket.apk\"\r\n"
                    + "Content-Length: " + len + "\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(headers.getBytes(StandardCharsets.US_ASCII));
            if (!"HEAD".equals(method)) {
                try (BufferedInputStream in = new BufferedInputStream(new FileInputStream(apkFile), 65536)) {
                    byte[] buf = new byte[65536];
                    int read;
                    while ((read = in.read(buf)) != -1) {
                        out.write(buf, 0, read);
                    }
                }
            }
            out.flush();
            return;
        }

        String version = resolveVersionName(appContext);
        double sizeMb = apkFile.isFile() ? apkFile.length() / (1024.0 * 1024.0) : 0.0;
        String html = buildInstallerHtml(version, sizeMb);
        writeResponse(out, "200 OK", "text/html; charset=utf-8", html.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeResponse(
            @NonNull OutputStream out,
            @NonNull String status,
            @NonNull String contentType,
            @NonNull byte[] body) throws IOException {
        String headers = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(headers.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    @NonNull
    private static String buildInstallerHtml(@NonNull String version, double sizeMb) {
        return "<!doctype html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>Install TubePocket</title>"
                + "<style>body{margin:0;background:#0F1115;color:#F3F4F6;font-family:system-ui,sans-serif;"
                + "display:flex;min-height:100vh;align-items:center;justify-content:center;padding:20px}"
                + ".card{max-width:420px;width:100%;background:#181B22;border-radius:16px;padding:24px;text-align:center;"
                + "box-shadow:0 10px 30px rgba(0,0,0,.45)}"
                + "h1{margin:0 0 8px;font-size:24px}p{color:#9CA3AF;font-size:14px;line-height:1.5}"
                + ".btn{display:block;margin-top:20px;padding:14px 18px;border-radius:12px;background:#FF3D4A;"
                + "color:#fff;font-weight:700;text-decoration:none;font-size:16px}"
                + "</style></head><body><div class='card'>"
                + "<h1>TubePocket</h1>"
                + "<p>Version " + escapeHtml(version) + String.format(Locale.US, " • %.1f MB", sizeMb) + "</p>"
                + "<p>Ad-free YouTube player for phone &amp; Android car tablets (Android 8.0+).</p>"
                + "<a class='btn' href='/tubepocket.apk'>Download TubePocket.apk</a>"
                + "<p style='margin-top:16px;font-size:12px'>After download finishes, tap the APK and allow "
                + "\"Install unknown apps\" if prompted.</p>"
                + "</div></body></html>";
    }

    @NonNull
    private static String resolveVersionName(@NonNull Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (info.versionName != null && !info.versionName.isEmpty()) {
                return info.versionName;
            }
        } catch (Throwable ignored) {
        }
        return "0.1.0";
    }

    @NonNull
    private static String escapeHtml(@NonNull String raw) {
        return raw.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    public static void shareApkViaSystemSheet(@NonNull Context context) {
        Context appContext = context.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        Thread worker = new Thread(() -> {
            try {
                File src = new File(appContext.getApplicationInfo().sourceDir);
                File shareDir = new File(appContext.getCacheDir(), "share");
                if (!shareDir.exists() && !shareDir.mkdirs()) {
                    throw new IOException("Cannot create share cache dir");
                }
                File dst = new File(shareDir, "TubePocket.apk");
                try (BufferedInputStream in = new BufferedInputStream(new FileInputStream(src), 65536);
                     BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(dst), 65536)) {
                    byte[] buf = new byte[65536];
                    int read;
                    while ((read = in.read(buf)) != -1) {
                        out.write(buf, 0, read);
                    }
                }
                Uri uri = FileProvider.getUriForFile(
                        appContext,
                        appContext.getPackageName() + ".fileprovider",
                        dst);
                main.post(() -> {
                    Intent sendIntent = new Intent(Intent.ACTION_SEND);
                    sendIntent.setType("application/vnd.android.package-archive");
                    sendIntent.putExtra(Intent.EXTRA_STREAM, uri);
                    sendIntent.putExtra(Intent.EXTRA_SUBJECT, "TubePocket.apk");
                    sendIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    Intent chooser = Intent.createChooser(sendIntent, "Share TubePocket APK");
                    chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(chooser);
                });
            } catch (Throwable error) {
                main.post(() -> Toast.makeText(
                        appContext,
                        "Unable to prepare APK share: " + error.getMessage(),
                        Toast.LENGTH_LONG).show());
            }
        }, "tp-apk-export");
        worker.setDaemon(true);
        worker.start();
    }
}
