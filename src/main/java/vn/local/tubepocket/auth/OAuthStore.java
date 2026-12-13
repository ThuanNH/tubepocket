package vn.local.tubepocket.auth;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import vn.local.tubepocket.BuildConfig;

public final class OAuthStore {
    public enum AuthMode {
        NONE,
        OAUTH,
        COOKIE
    }

    private static final String PREFS = "tubepocket_oauth";
    private static final String KEY_AUTH_MODE = "auth_mode";
    private static final String KEY_CLIENT_ID = "client_id";
    private static final String KEY_CLIENT_SECRET = "client_secret";
    private static final String KEY_ACCESS_TOKEN = "access_token";
    private static final String KEY_REFRESH_TOKEN = "refresh_token";
    private static final String KEY_EXPIRES_AT_MS = "expires_at_ms";
    private static final String KEY_COOKIE_HEADER = "cookie_header";
    private static final String KEY_SAPISID = "sapisid";
    private static final String KEY_ACCOUNT_NAME = "account_name";
    private static final String KEY_ACCOUNT_EMAIL = "account_email";
    private static final String KEY_LIKES_PLAYLIST_ID = "likes_playlist_id";

    private static final long SAFETY_MARGIN_MS = 60_000L;

    private final SharedPreferences prefs;

    public OAuthStore(@NonNull Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public synchronized void saveClientConfig(@NonNull String clientId, @NonNull String clientSecret) {
        prefs.edit()
                .putString(KEY_CLIENT_ID, clientId.trim())
                .putString(KEY_CLIENT_SECRET, clientSecret.trim())
                .apply();
    }

    public synchronized void clearCustomClientConfig() {
        prefs.edit()
                .remove(KEY_CLIENT_ID)
                .remove(KEY_CLIENT_SECRET)
                .apply();
    }

    public static boolean hasBuiltInClient() {
        return !BuildConfig.DEFAULT_OAUTH_CLIENT_ID.isEmpty();
    }

    public synchronized void saveTokens(
            @NonNull String accessToken,
            @Nullable String refreshToken,
            long expiresInSec) {
        long expiresAt = System.currentTimeMillis() + Math.max(60L, expiresInSec) * 1000L;
        SharedPreferences.Editor editor = prefs.edit()
                .putString(KEY_AUTH_MODE, AuthMode.OAUTH.name())
                .putString(KEY_ACCESS_TOKEN, accessToken)
                .putLong(KEY_EXPIRES_AT_MS, expiresAt)
                .remove(KEY_COOKIE_HEADER)
                .remove(KEY_SAPISID);
        if (refreshToken != null && !refreshToken.isEmpty()) {
            editor.putString(KEY_REFRESH_TOKEN, refreshToken);
        }
        editor.apply();
    }

    public synchronized void saveCookieSession(
            @NonNull String cookieHeader,
            @NonNull String sapisid) {
        prefs.edit()
                .putString(KEY_AUTH_MODE, AuthMode.COOKIE.name())
                .putString(KEY_COOKIE_HEADER, cookieHeader)
                .putString(KEY_SAPISID, sapisid)
                .remove(KEY_ACCESS_TOKEN)
                .remove(KEY_REFRESH_TOKEN)
                .remove(KEY_EXPIRES_AT_MS)
                .remove(KEY_ACCOUNT_NAME)
                .remove(KEY_ACCOUNT_EMAIL)
                .apply();
    }

    public synchronized void saveAccountProfile(
            @Nullable String accountName,
            @Nullable String likesPlaylistId) {
        saveAccountProfile(accountName, null, likesPlaylistId);
    }

    public synchronized void saveAccountProfile(
            @Nullable String accountName,
            @Nullable String accountEmail,
            @Nullable String likesPlaylistId) {
        SharedPreferences.Editor editor = prefs.edit();
        if (accountName != null && !accountName.isEmpty()) {
            editor.putString(KEY_ACCOUNT_NAME, accountName);
        }
        if (accountEmail != null && !accountEmail.isEmpty()) {
            editor.putString(KEY_ACCOUNT_EMAIL, accountEmail);
        }
        if (likesPlaylistId != null && !likesPlaylistId.isEmpty()) {
            editor.putString(KEY_LIKES_PLAYLIST_ID, likesPlaylistId);
        }
        editor.apply();
    }

    public synchronized void clearTokens() {
        prefs.edit()
                .remove(KEY_AUTH_MODE)
                .remove(KEY_ACCESS_TOKEN)
                .remove(KEY_REFRESH_TOKEN)
                .remove(KEY_EXPIRES_AT_MS)
                .remove(KEY_COOKIE_HEADER)
                .remove(KEY_SAPISID)
                .remove(KEY_ACCOUNT_NAME)
                .remove(KEY_ACCOUNT_EMAIL)
                .remove(KEY_LIKES_PLAYLIST_ID)
                .apply();
    }

    public synchronized void signOut() {
        clearTokens();
    }

    @NonNull
    public synchronized AuthMode getAuthMode() {
        String raw = prefs.getString(KEY_AUTH_MODE, null);
        if (raw != null) {
            try {
                return AuthMode.valueOf(raw);
            } catch (IllegalArgumentException ignored) {
            }
        }
        String cookie = prefs.getString(KEY_COOKIE_HEADER, null);
        String sapisid = prefs.getString(KEY_SAPISID, null);
        if (cookie != null && !cookie.isEmpty() && sapisid != null && !sapisid.isEmpty()) {
            return AuthMode.COOKIE;
        }
        String access = getAccessToken();
        String refresh = getRefreshToken();
        if ((access != null && !access.isEmpty()) || (refresh != null && !refresh.isEmpty())) {
            return AuthMode.OAUTH;
        }
        return AuthMode.NONE;
    }

    @Nullable
    public synchronized String getCookieHeader() {
        return prefs.getString(KEY_COOKIE_HEADER, null);
    }

    @Nullable
    public synchronized String getSapisid() {
        return prefs.getString(KEY_SAPISID, null);
    }

    @NonNull
    public synchronized String getClientId() {
        String custom = prefs.getString(KEY_CLIENT_ID, "");
        return !custom.isEmpty() ? custom : BuildConfig.DEFAULT_OAUTH_CLIENT_ID;
    }

    @NonNull
    public synchronized String getClientSecret() {
        String customId = prefs.getString(KEY_CLIENT_ID, "");
        if (!customId.isEmpty()) {
            return prefs.getString(KEY_CLIENT_SECRET, "");
        }
        return BuildConfig.DEFAULT_OAUTH_CLIENT_SECRET;
    }

    @NonNull
    public synchronized String getCustomClientId() {
        return prefs.getString(KEY_CLIENT_ID, "");
    }

    @NonNull
    public synchronized String getCustomClientSecret() {
        return prefs.getString(KEY_CLIENT_SECRET, "");
    }

    @Nullable
    public synchronized String getAccessToken() {
        return prefs.getString(KEY_ACCESS_TOKEN, null);
    }

    @Nullable
    public synchronized String getRefreshToken() {
        return prefs.getString(KEY_REFRESH_TOKEN, null);
    }

    @Nullable
    public synchronized String getAccountName() {
        return prefs.getString(KEY_ACCOUNT_NAME, null);
    }

    @Nullable
    public synchronized String getAccountEmail() {
        return prefs.getString(KEY_ACCOUNT_EMAIL, null);
    }

    @Nullable
    public synchronized String getLikesPlaylistId() {
        return prefs.getString(KEY_LIKES_PLAYLIST_ID, null);
    }

    public synchronized boolean isSignedIn() {
        AuthMode mode = getAuthMode();
        if (mode == AuthMode.COOKIE) {
            String cookie = getCookieHeader();
            String sapisid = getSapisid();
            return cookie != null && !cookie.isEmpty() && sapisid != null && !sapisid.isEmpty();
        }
        if (mode == AuthMode.OAUTH) {
            String access = getAccessToken();
            String refresh = getRefreshToken();
            return (access != null && !access.isEmpty()) || (refresh != null && !refresh.isEmpty());
        }
        return false;
    }

    public synchronized boolean isAccessTokenValid() {
        String access = getAccessToken();
        if (access == null || access.isEmpty()) return false;
        long expiresAt = prefs.getLong(KEY_EXPIRES_AT_MS, 0L);
        return System.currentTimeMillis() + SAFETY_MARGIN_MS < expiresAt;
    }
}
