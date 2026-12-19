package vn.local.tubepocket.ui;

public final class RemotePollPolicyQa {
    public static void main(String[] args) {
        check(RemotePollPolicy.statusDelay(true, false) == 3_000L, "playing");
        check(RemotePollPolicy.statusDelay(false, true) == 3_000L, "buffering");
        check(RemotePollPolicy.statusDelay(true, true) == 3_000L, "transition");
        check(RemotePollPolicy.statusDelay(false, false) == 12_000L, "paused/idle");
        check(RemotePollPolicy.RETRY_MS == 15_000L, "after error");
        System.out.println("Remote status cadence passed all five cases.");
    }

    private static void check(boolean condition, String state) {
        if (!condition) throw new AssertionError(state);
    }
}
