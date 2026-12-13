package vn.local.tubepocket.extractor;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;
import android.util.Log;

import java.util.Locale;

public final class HardwareCodecSupport {
    private static final String TAG = "TubePocket";
    private static final String MIME_AV1 = "video/av01";
    private static final String MIME_VP9 = "video/x-vnd.on2.vp9";

    private static volatile boolean initialized;
    private static boolean hwAv1;
    private static boolean hwVp9;

    private HardwareCodecSupport() {}

    public static boolean hasHardwareAv1() {
        ensureScanned();
        return hwAv1;
    }

    public static boolean hasHardwareVp9() {
        ensureScanned();
        return hwVp9;
    }

    private static void ensureScanned() {
        if (initialized) return;
        synchronized (HardwareCodecSupport.class) {
            if (initialized) return;
            boolean foundAv1 = false;
            boolean foundVp9 = false;
            try {
                MediaCodecInfo[] infos = new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
                for (MediaCodecInfo info : infos) {
                    if (info.isEncoder()) continue;
                    if (!isHardwareAccelerated(info)) continue;
                    for (String type : info.getSupportedTypes()) {
                        if (MIME_AV1.equalsIgnoreCase(type)) {
                            foundAv1 = true;
                        } else if (MIME_VP9.equalsIgnoreCase(type)) {
                            foundVp9 = true;
                        }
                    }
                }
            } catch (Throwable error) {
                Log.w(TAG, "Codec scan failed", error);
            }
            hwAv1 = foundAv1;
            hwVp9 = foundVp9;
            initialized = true;
            Log.i(TAG, "Hardware decoders: AV1=" + hwAv1 + ", VP9=" + hwVp9);
        }
    }

    private static boolean isHardwareAccelerated(MediaCodecInfo info) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return info.isHardwareAccelerated() && !info.isAlias();
        }
        String name = info.getName().toLowerCase(Locale.ROOT);
        return !name.startsWith("omx.google.")
                && !name.startsWith("c2.android.")
                && !name.contains(".sw.");
    }
}
