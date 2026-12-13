package vn.local.tubepocket.auth;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import vn.local.tubepocket.extractor.OkHttpDownloader;

public final class DeviceOAuthManager {
    private static final String DEVICE_CODE_URL = "https://oauth2.googleapis.com/device/code";
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String SCOPE_YOUTUBE_READONLY =
            "https://www.googleapis.com/auth/youtube.readonly email";
    private static final String GRANT_DEVICE_CODE = "urn:ietf:params:oauth:grant-type:device_code";

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static final class DeviceCodeResponse {
        @NonNull public final String deviceCode;
        @NonNull public final String userCode;
        @NonNull public final String verificationUrl;
        public final int expiresInSec;
        public final int intervalSec;

        public DeviceCodeResponse(
                @NonNull String deviceCode,
                @NonNull String userCode,
                @NonNull String verificationUrl,
                int expiresInSec,
                int intervalSec) {
            this.deviceCode = deviceCode;
            this.userCode = userCode;
            this.verificationUrl = verificationUrl;
            this.expiresInSec = expiresInSec;
            this.intervalSec = intervalSec;
        }
    }

    public static final class TokenResponse {
        @NonNull public final String accessToken;
        @Nullable public final String refreshToken;
        public final long expiresInSec;

        public TokenResponse(
                @NonNull String accessToken,
                @Nullable String refreshToken,
                long expiresInSec) {
            this.accessToken = accessToken;
            this.refreshToken = refreshToken;
            this.expiresInSec = expiresInSec;
        }
    }

    public interface Callback<T> {
        void onSuccess(@NonNull T result);
        void onError(@NonNull Throwable error);
    }

    private DeviceOAuthManager() {}

    public static void requestDeviceCode(
            @NonNull String clientId,
            @NonNull Callback<DeviceCodeResponse> callback) {
        EXECUTOR.execute(() -> {
            try {
                FormBody body = new FormBody.Builder()
                        .add("client_id", clientId.trim())
                        .add("scope", SCOPE_YOUTUBE_READONLY)
                        .build();
                Request req = new Request.Builder()
                        .url(DEVICE_CODE_URL)
                        .post(body)
                        .build();
                OkHttpClient client = OkHttpDownloader.getInstance().getClient();
                try (Response resp = client.newCall(req).execute()) {
                    String text = readBody(resp);
                    JSONObject json = new JSONObject(text);
                    if (!resp.isSuccessful()) {
                        String msg = json.optString("error_description",
                                json.optString("error", "HTTP " + resp.code()));
                        throw new IOException(msg);
                    }
                    String deviceCode = json.getString("device_code");
                    String userCode = json.getString("user_code");
                    String verificationUrl = json.optString(
                            "verification_url",
                            json.optString("verification_uri", "https://www.google.com/device"));
                    int expiresIn = json.optInt("expires_in", 1800);
                    int interval = Math.max(5, json.optInt("interval", 5));
                    DeviceCodeResponse result = new DeviceCodeResponse(
                            deviceCode, userCode, verificationUrl, expiresIn, interval);
                    MAIN.post(() -> callback.onSuccess(result));
                }
            } catch (Throwable error) {
                MAIN.post(() -> callback.onError(error));
            }
        });
    }

    public static void pollForToken(
            @NonNull String clientId,
            @NonNull String clientSecret,
            @NonNull String deviceCode,
            int intervalSec,
            int expiresInSec,
            @NonNull AtomicBoolean cancelFlag,
            @NonNull Callback<TokenResponse> callback) {
        EXECUTOR.execute(() -> {
            long deadlineMs = System.currentTimeMillis() + Math.max(60L, expiresInSec) * 1000L;
            int waitSec = Math.max(5, intervalSec);
            OkHttpClient client = OkHttpDownloader.getInstance().getClient();

            while (!cancelFlag.get() && System.currentTimeMillis() < deadlineMs) {
                try {
                    Thread.sleep(waitSec * 1000L);
                } catch (InterruptedException ignored) {
                    return;
                }
                if (cancelFlag.get()) return;

                try {
                    FormBody.Builder form = new FormBody.Builder()
                            .add("client_id", clientId.trim())
                            .add("device_code", deviceCode)
                            .add("grant_type", GRANT_DEVICE_CODE);
                    if (!clientSecret.trim().isEmpty()) {
                        form.add("client_secret", clientSecret.trim());
                    }
                    Request req = new Request.Builder()
                            .url(TOKEN_URL)
                            .post(form.build())
                            .build();
                    try (Response resp = client.newCall(req).execute()) {
                        String text = readBody(resp);
                        JSONObject json = new JSONObject(text);
                        if (resp.isSuccessful() && json.has("access_token")) {
                            TokenResponse token = new TokenResponse(
                                    json.getString("access_token"),
                                    json.optString("refresh_token", null),
                                    json.optLong("expires_in", 3600L));
                            MAIN.post(() -> callback.onSuccess(token));
                            return;
                        }
                        String err = json.optString("error", "");
                        if ("authorization_pending".equals(err)) {
                            continue;
                        }
                        if ("slow_down".equals(err)) {
                            waitSec += 5;
                            continue;
                        }
                        String desc = json.optString("error_description",
                                err.isEmpty() ? "HTTP " + resp.code() : err);
                        MAIN.post(() -> callback.onError(new IOException(desc)));
                        return;
                    }
                } catch (Throwable error) {
                    if (cancelFlag.get()) return;
                    MAIN.post(() -> callback.onError(error));
                    return;
                }
            }

            if (!cancelFlag.get()) {
                MAIN.post(() -> callback.onError(new IOException("Sign-in code expired. Try again.")));
            }
        });
    }

    @NonNull
    public static String getValidAccessToken(@NonNull OAuthStore store) throws IOException {
        if (store.isAccessTokenValid()) {
            String token = store.getAccessToken();
            if (token != null) return token;
        }
        String refreshToken = store.getRefreshToken();
        String clientId = store.getClientId();
        String clientSecret = store.getClientSecret();
        if (refreshToken == null || refreshToken.isEmpty() || clientId.isEmpty()) {
            throw new IOException("Please sign in again.");
        }

        FormBody.Builder form = new FormBody.Builder()
                .add("client_id", clientId)
                .add("refresh_token", refreshToken)
                .add("grant_type", "refresh_token");
        if (!clientSecret.isEmpty()) {
            form.add("client_secret", clientSecret);
        }
        Request req = new Request.Builder()
                .url(TOKEN_URL)
                .post(form.build())
                .build();

        OkHttpClient client = OkHttpDownloader.getInstance().getClient();
        try (Response resp = client.newCall(req).execute()) {
            String text = readBody(resp);
            try {
                JSONObject json = new JSONObject(text);
                if (!resp.isSuccessful() || !json.has("access_token")) {
                    String err = json.optString("error", "");
                    if ("invalid_grant".equals(err)) {
                        store.clearTokens();
                    }
                    String desc = json.optString("error_description",
                            err.isEmpty() ? "Token refresh failed (HTTP " + resp.code() + ")" : err);
                    throw new IOException(desc);
                }
                String accessToken = json.getString("access_token");
                String nextRefresh = json.optString("refresh_token", null);
                long expiresIn = json.optLong("expires_in", 3600L);
                store.saveTokens(accessToken, nextRefresh, expiresIn);
                return accessToken;
            } catch (JSONException e) {
                throw new IOException("Invalid OAuth token response", e);
            }
        }
    }

    @NonNull
    private static String readBody(@NonNull Response response) throws IOException {
        ResponseBody body = response.body();
        return body != null ? body.string() : "{}";
    }
}
