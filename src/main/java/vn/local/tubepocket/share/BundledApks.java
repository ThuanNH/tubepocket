package vn.local.tubepocket.share;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import androidx.annotation.NonNull;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/** Only assets sealed in this build. Never reads another installed application or the web. */
public final class BundledApks {
    public enum Kind {
        PHONE("TubePocket.apk", "mobileVersion"),
        TV("TubePocketTV.apk", "tvVersion");
        public final String fileName;
        final String versionKey;
        Kind(String fileName, String versionKey) {
            this.fileName = fileName;
            this.versionKey = versionKey;
        }
        String path() { return "installers/" + fileName; }
    }

    private final AssetManager assets;
    private final long phoneLength;
    private final long tvLength;
    private final Properties versions = new Properties();

    public BundledApks(@NonNull Context context) {
        assets = context.getAssets();
        phoneLength = findLength(Kind.PHONE);
        tvLength = findLength(Kind.TV);
        if (hasAny()) {
            try (InputStream stream = assets.open("installers/release.properties")) {
                versions.load(stream);
            } catch (IOException ignored) { }
        }
    }

    private long findLength(Kind kind) {
        try (AssetFileDescriptor fd = assets.openFd(kind.path())) {
            return Math.max(0L, fd.getLength());
        } catch (IOException ignored) {
            return 0L;
        }
    }

    public long length(@NonNull Kind kind) { return kind == Kind.PHONE ? phoneLength : tvLength; }
    public boolean hasAny() { return phoneLength > 0L || tvLength > 0L; }
    public boolean has(@NonNull Kind kind) { return length(kind) > 0L; }
    public String version(@NonNull Kind kind) {
        if (!has(kind)) return "";
        String value = versions.getProperty(kind.versionKey, "").trim();
        return value.matches("[0-9A-Za-z.+-]{1,32}") ? value : "";
    }
    public InputStream open(@NonNull Kind kind) throws IOException {
        if (!has(kind)) throw new IOException("Installer is not bundled.");
        return assets.open(kind.path(), AssetManager.ACCESS_STREAMING);
    }
}
