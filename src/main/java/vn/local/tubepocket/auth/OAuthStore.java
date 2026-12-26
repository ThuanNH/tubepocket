package vn.local.tubepocket.auth;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public final class OAuthStore {
    private static final String PREFS = "tubepocket_oauth";
    private static final String KEY_COOKIE_HEADER = "cookie_header";
    private static final String KEY_SAPISID = "sapisid";
    private static final String KEY_ACCOUNT_NAME = "account_name";
    private static final String KEY_ACCOUNT_EMAIL = "account_email";
    private static final String KEY_LIKES_PLAYLIST_ID = "likes_playlist_id";

    // Legacy OAuth preference keys cleaned up on session save / sign-out.
    private static final String LEGACY_AUTH_MODE = "auth_mode";
    private static final String LEGACY_CLIENT_ID = "client_id";
    private static final String LEGACY_CLIENT_SECRET = "client_secret";
    private static final String LEGACY_ACCESS_TOKEN = "access_token";
    private static final String LEGACY_REFRESH_TOKEN = "refresh_token";
    private static final String LEGACY_EXPIRES_AT_MS = "expires_at_ms";

    private final SharedPreferences prefs;

    public OAuthStore(@NonNull Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public synchronized void saveCookieSession(
            @NonNull String cookieHeader,
            @NonNull String sapisid) {
        prefs.edit()
                .putString(KEY_COOKIE_HEADER, cookieHeader)
                .putString(KEY_SAPISID, sapisid)
                .remove(LEGACY_AUTH_MODE)
                .remove(LEGACY_ACCESS_TOKEN)
                .remove(LEGACY_REFRESH_TOKEN)
                .remove(LEGACY_EXPIRES_AT_MS)
                .remove(LEGACY_CLIENT_ID)
                .remove(LEGACY_CLIENT_SECRET)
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

    public synchronized boolean saveAccountProfileForSession(
            @NonNull String cookieHeader,
            @NonNull String sapisid,
            @Nullable String accountName,
            @Nullable String accountEmail,
            @Nullable String likesPlaylistId) {
        if (!isSignedIn()
                || !cookieHeader.equals(getCookieHeader())
                || !sapisid.equals(getSapisid())) {
            return false;
        }
        saveAccountProfile(accountName, accountEmail, likesPlaylistId);
        return true;
    }

    public synchronized void clearTokens() {
        prefs.edit()
                .remove(LEGACY_AUTH_MODE)
                .remove(LEGACY_ACCESS_TOKEN)
                .remove(LEGACY_REFRESH_TOKEN)
                .remove(LEGACY_EXPIRES_AT_MS)
                .remove(LEGACY_CLIENT_ID)
                .remove(LEGACY_CLIENT_SECRET)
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

    @Nullable
    public synchronized String getCookieHeader() {
        return prefs.getString(KEY_COOKIE_HEADER, null);
    }

    @Nullable
    public synchronized String getSapisid() {
        return prefs.getString(KEY_SAPISID, null);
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
        String cookie = getCookieHeader();
        String sapisid = getSapisid();
        return cookie != null && !cookie.isEmpty() && sapisid != null && !sapisid.isEmpty();
    }
}
