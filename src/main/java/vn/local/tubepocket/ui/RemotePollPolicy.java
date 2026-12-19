package vn.local.tubepocket.ui;

/** Background status cadence, not the local progress clock or explicit remote commands. */
final class RemotePollPolicy {
    private static final long ACTIVE_MS = 3_000L;
    private static final long IDLE_MS = 12_000L;
    static final long RETRY_MS = 15_000L;

    private RemotePollPolicy() {}

    static long statusDelay(boolean playing, boolean loading) {
        return playing || loading ? ACTIVE_MS : IDLE_MS;
    }
}
