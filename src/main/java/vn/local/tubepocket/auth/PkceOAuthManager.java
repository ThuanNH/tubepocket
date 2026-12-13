package vn.local.tubepocket.auth;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import vn.local.tubepocket.extractor.OkHttpDownloader;

public final class PkceOAuthManager {
    private static final String AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth";
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String SCOPE_YOUTUBE_READONLY =
            "https://www.googleapis.com/auth/youtube.readonly https://www.googleapis.com/auth/userinfo.email";
    private static final int TIMEOUT_MS = 165_000;

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public interface Callback {
        void onAuthUrlReady(@NonNull String authUrl);
        void onSuccess(@NonNull DeviceOAuthManager.TokenResponse token);
        void onError(@NonNull Throwable error);
    }

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    @Nullable private volatile ServerSocket activeSocket;

    public void startAuth(
            @NonNull String clientId,
            @NonNull String clientSecret,
            @NonNull Callback callback) {
        EXECUTOR.execute(() -> {
            ServerSocket server = null;
            try {
                String codeVerifier = generateRandomUrlSafe(48);
                String codeChallenge = sha256UrlSafe(codeVerifier);
                String state = generateRandomUrlSafe(24);

                server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
                server.setSoTimeout(TIMEOUT_MS);
                activeSocket = server;

                String redirectUri = "http://127.0.0.1:" + server.getLocalPort() + "/callback";
                String authUrl = Uri.parse(AUTH_URL).buildUpon()
                        .appendQueryParameter("client_id", clientId.trim())
                        .appendQueryParameter("redirect_uri", redirectUri)
                        .appendQueryParameter("response_type", "code")
                        .appendQueryParameter("scope", SCOPE_YOUTUBE_READONLY)
                        .appendQueryParameter("access_type", "offline")
                        .appendQueryParameter("prompt", "consent")
                        .appendQueryParameter("code_challenge", codeChallenge)
                        .appendQueryParameter("code_challenge_method", "S256")
                        .appendQueryParameter("state", state)
                        .build()
                        .toString();

                if (cancelled.get()) return;
                MAIN.post(() -> callback.onAuthUrlReady(authUrl));

                String code = awaitCallbackCode(server, state, cancelled);
                closeQuietly(server);
                activeSocket = null;
                if (cancelled.get()) return;

                DeviceOAuthManager.TokenResponse token = exchangeCodeForToken(
                        clientId.trim(),
                        clientSecret.trim(),
                        code,
                        codeVerifier,
                        redirectUri);
                if (!cancelled.get()) {
                    MAIN.post(() -> callback.onSuccess(token));
                }
            } catch (Throwable error) {
                closeQuietly(server);
                activeSocket = null;
                if (!cancelled.get()) {
                    MAIN.post(() -> callback.onError(error));
                }
            }
        });
    }

    public void cancel() {
        cancelled.set(true);
        closeQuietly(activeSocket);
        activeSocket = null;
    }

    @NonNull
    private static String awaitCallbackCode(
            @NonNull ServerSocket server,
            @NonNull String expectedState,
            @NonNull AtomicBoolean cancelled) throws IOException {
        long deadlineMs = System.currentTimeMillis() + TIMEOUT_MS;
        while (!cancelled.get()) {
            long remainingMs = deadlineMs - System.currentTimeMillis();
            if (remainingMs <= 0L) {
                throw new IOException("Sign-in timed out. Please try again.");
            }
            server.setSoTimeout((int) Math.min(Integer.MAX_VALUE, remainingMs));
            try (Socket socket = server.accept()) {
                socket.setSoTimeout(5_000);
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                String requestLine = reader.readLine();
                if (requestLine == null || requestLine.isEmpty()) {
                    continue;
                }
                for (int i = 0; i < 64; i++) {
                    String line = reader.readLine();
                    if (line == null || line.isEmpty()) break;
                }

                String[] parts = requestLine.split(" ");
                String target = parts.length >= 2 ? parts[1] : "/";
                if (!target.startsWith("/callback")) {
                    writeHtml(socket, "404 Not Found", "Not found", false);
                    continue;
                }

                Uri callbackUri = Uri.parse("http://127.0.0.1" + target);
                String error = callbackUri.getQueryParameter("error");
                if (error != null && !error.isEmpty()) {
                    writeHtml(socket, "200 OK",
                            "Sign-in was cancelled or denied (" + error + "). You can return to TubePocket.",
                            true);
                    throw new IOException("Authorization cancelled or denied (" + error + ")");
                }

                String returnedState = callbackUri.getQueryParameter("state");
                String code = callbackUri.getQueryParameter("code");
                if (!expectedState.equals(returnedState) || code == null || code.isEmpty()) {
                    writeHtml(socket, "400 Bad Request",
                            "Invalid OAuth state or missing authorization code.", false);
                    throw new IOException("Invalid OAuth callback state/code");
                }

                writeHtml(socket, "200 OK",
                        "Signed in to TubePocket — returning to the app…", true);
                return code;
            }
        }
        throw new IOException("Sign-in cancelled");
    }

    @NonNull
    private static DeviceOAuthManager.TokenResponse exchangeCodeForToken(
            @NonNull String clientId,
            @NonNull String clientSecret,
            @NonNull String code,
            @NonNull String codeVerifier,
            @NonNull String redirectUri) throws Exception {
        FormBody.Builder form = new FormBody.Builder()
                .add("client_id", clientId)
                .add("code", code)
                .add("code_verifier", codeVerifier)
                .add("redirect_uri", redirectUri)
                .add("grant_type", "authorization_code");
        if (!clientSecret.isEmpty()) {
            form.add("client_secret", clientSecret);
        }
        Request req = new Request.Builder()
                .url(TOKEN_URL)
                .post(form.build())
                .build();
        OkHttpClient client = OkHttpDownloader.getInstance().getClient();
        try (Response resp = client.newCall(req).execute()) {
            ResponseBody body = resp.body();
            String raw = body != null ? body.string() : "{}";
            JSONObject json = new JSONObject(raw);
            if (!resp.isSuccessful() || !json.has("access_token")) {
                String desc = json.optString("error_description",
                        json.optString("error", "Token exchange failed (HTTP " + resp.code() + ")"));
                throw new IOException(desc);
            }
            return new DeviceOAuthManager.TokenResponse(
                    json.getString("access_token"),
                    json.optString("refresh_token", null),
                    json.optLong("expires_in", 3600L));
        }
    }

    private static void writeHtml(
            @NonNull Socket socket,
            @NonNull String status,
            @NonNull String message,
            boolean includeReturnLink) throws IOException {
        String redirectMeta = includeReturnLink
                ? "<meta http-equiv=\"refresh\" content=\"0;url=tubepocket://auth-done\">"
                : "";
        String buttonHtml = includeReturnLink
                ? "<p style=\"margin-top:24px\"><a href=\"tubepocket://auth-done\" "
                + "style=\"display:inline-block;padding:12px 24px;background:#ef4444;color:#ffffff;"
                + "text-decoration:none;border-radius:8px;font-weight:600\">Return to TubePocket</a></p>"
                : "";
        String html = "<!doctype html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + redirectMeta
                + "</head><body style=\"font-family:sans-serif;background:#0f1115;color:#f3f4f6;padding:32px;text-align:center\">"
                + "<h2>TubePocket</h2><p>" + message + "</p>" + buttonHtml + "</body></html>";
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: text/html; charset=utf-8\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        OutputStream out = socket.getOutputStream();
        out.write(headers.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private static void closeQuietly(@Nullable ServerSocket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    @NonNull
    private static String generateRandomUrlSafe(int numBytes) {
        byte[] bytes = new byte[numBytes];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    @NonNull
    private static String sha256UrlSafe(@NonNull String input) throws NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hash = digest.digest(input.getBytes(StandardCharsets.US_ASCII));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
    }
}
