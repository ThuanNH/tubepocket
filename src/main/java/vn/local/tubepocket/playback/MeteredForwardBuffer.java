package vn.local.tubepocket.playback;

/** Hysteresis in units of media duration; operating on load decisions never seeks or evicts samples. */
final class MeteredForwardBuffer {
    static final long REFILL_US = 5_000_000L;
    static final long TARGET_US = 12_000_000L;
    private boolean wasLimited;
    private boolean filling;

    boolean shouldLoad(boolean limitedNetwork, boolean remoteMedia, boolean nativeWantsLoading,
            long bufferedUs, float speed) {
        if (!limitedNetwork || !remoteMedia) {
            wasLimited = false;
            return nativeWantsLoading;
        }
        if (!wasLimited) filling = nativeWantsLoading;
        wasLimited = true;
        long refill = Math.min(TARGET_US, Math.round(REFILL_US * (double) Math.max(1f, speed)));
        if (bufferedUs >= TARGET_US) filling = false;
        else if (bufferedUs < refill) filling = true;
        return filling && nativeWantsLoading;
    }
}
