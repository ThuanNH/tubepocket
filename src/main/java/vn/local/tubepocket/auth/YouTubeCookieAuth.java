package vn.local.tubepocket.auth;

import androidx.annotation.NonNull;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public final class YouTubeCookieAuth {
    public static final class ParsedCookies {
        @NonNull public final String cookieHeader;
        @NonNull public final String sapisid;

        public ParsedCookies(@NonNull String cookieHeader, @NonNull String sapisid) {
            this.cookieHeader = cookieHeader;
            this.sapisid = sapisid;
        }
    }

    private YouTubeCookieAuth() {}

    @NonNull
    public static ParsedCookies parseInput(@NonNull String raw) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Paste your YouTube Cookie header or import cookies.txt.");
        }

        Map<String, String> cookies = new LinkedHashMap<>();
        if (trimmed.contains("\t")) {
            parseNetscapeCookies(trimmed, cookies);
        }
        if (cookies.isEmpty()) {
            parseCookieHeader(trimmed, cookies);
        }

        String sapisid = firstNonEmpty(
                cookies.get("__Secure-3PAPISID"),
                cookies.get("SAPISID"),
                cookies.get("__Secure-1PAPISID"));
        if (sapisid == null) {
            throw new IllegalArgumentException(
                    "Missing SAPISID / __Secure-3PAPISID cookie. Make sure you are signed in to youtube.com.");
        }

        String sid = firstNonEmpty(
                cookies.get("__Secure-3PSID"),
                cookies.get("SID"),
                cookies.get("__Secure-1PSID"));
        if (sid == null) {
            throw new IllegalArgumentException(
                    "Missing SID / __Secure-3PSID cookie. Export cookies while logged in to YouTube.");
        }

        StringBuilder header = new StringBuilder();
        for (Map.Entry<String, String> entry : cookies.entrySet()) {
            if (header.length() > 0) header.append("; ");
            header.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return new ParsedCookies(header.toString(), sapisid);
    }

    @NonNull
    public static String buildSapisidHashHeader(@NonNull String sapisid, @NonNull String origin) {
        long timestampSec = System.currentTimeMillis() / 1000L;
        String payload = timestampSec + " " + sapisid + " " + origin;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] hash = digest.digest(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(String.format(Locale.US, "%02x", b & 0xff));
            }
            return "SAPISIDHASH " + timestampSec + "_" + hex;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 unavailable", e);
        }
    }

    private static void parseNetscapeCookies(
            @NonNull String raw,
            @NonNull Map<String, String> out) {
        String[] lines = raw.split("\\r?\\n");
        for (String line : lines) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            if (t.startsWith("#HttpOnly_")) {
                t = t.substring("#HttpOnly_".length());
            } else if (t.startsWith("#")) {
                continue;
            }
            String[] cols = t.split("\t");
            if (cols.length < 7) continue;
            String domain = cols[0].trim().toLowerCase(Locale.ROOT);
            if (!isYouTubeOrGoogleDomain(domain)) continue;
            String name = cols[5].trim();
            String value = cols[6].trim();
            if (!name.isEmpty() && !value.isEmpty()) {
                out.put(name, value);
            }
        }
    }

    private static void parseCookieHeader(
            @NonNull String raw,
            @NonNull Map<String, String> out) {
        String cleaned = raw.replace("\r", " ").replace("\n", " ").trim();
        if (cleaned.regionMatches(true, 0, "cookie:", 0, 7)) {
            cleaned = cleaned.substring(7).trim();
        }
        String[] parts = cleaned.split(";");
        for (String part : parts) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            String name = part.substring(0, eq).trim();
            String value = part.substring(eq + 1).trim();
            if (!name.isEmpty() && !value.isEmpty()) {
                out.put(name, value);
            }
        }
    }

    private static boolean isYouTubeOrGoogleDomain(@NonNull String domain) {
        return domain.equals("youtube.com") || domain.endsWith(".youtube.com")
                || domain.equals("google.com") || domain.endsWith(".google.com");
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.isEmpty()) return v;
        }
        return null;
    }
}
