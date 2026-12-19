package vn.local.tubepocket.playback;

/** Standalone JVM probe; compile with MeteredForwardBuffer.java, without Android. */
final class MeteredForwardBufferProbe {
    private static void check(boolean actual, boolean expected, String name) {
        if (actual != expected) throw new AssertionError(name + ": expected " + expected + " got " + actual);
    }

    public static void main(String[] args) {
        MeteredForwardBuffer control = new MeteredForwardBuffer();
        check(control.shouldLoad(false, true, true, 40_000_000, 1), true, "standard Media3 resilience");
        check(control.shouldLoad(false, true, false, 50_000_000, 1), false, "standard delegate stop");
        check(control.shouldLoad(true, true, true, 40_000_000, 1), false, "metered switch retains but stops filling");
        check(control.shouldLoad(true, true, true, 8_000_000, 1), false, "do not churn between refill and target");
        check(control.shouldLoad(true, true, true, 5_000_000, 1), false, "at refill edge");
        check(control.shouldLoad(true, true, true, 4_999_999, 1), true, "refill below 5 seconds");
        check(control.shouldLoad(true, true, true, 8_000_000, 1), true, "refill continues past lower threshold");
        check(control.shouldLoad(true, true, true, 12_000_000, 1), false, "stop at 12-second target");
        check(control.shouldLoad(true, true, true, 9_999_999, 2), true, "scaled refill threshold at 2x");
        check(control.shouldLoad(true, true, false, 1_000_000, 2), false, "honour native memory veto");
        check(control.shouldLoad(true, false, true, 20_000_000, 1), true, "local file on metered route");
        check(control.shouldLoad(false, true, true, 14_000_000, 1), true, "unmetered restores ordinary loading");
        check(control.shouldLoad(true, true, true, 0, 1), true, "metered startup can immediately fill");
        System.out.println("PASS: 13 controlled metered/unmetered/local buffer decisions");
    }
}
