package vn.local.tubepocket.ui;

/** Deadline policy independent of Android's speech service and clock. */
final class VoiceEndpoint {
    private static final long WAIT_FOR_SPEECH_MS = 5_500L;
    private static final long QUIET_AFTER_SPEECH_MS = 1_450L;
    private static final long MAX_LISTEN_MS = 16_000L;
    private static final long FINAL_RESULT_MS = 2_000L;
    private final long start;
    private long lastSpeech;
    private long finishAt = -1L;
    private boolean heardSpeech;
    private boolean sawLevel;
    private float noiseFloor = Float.NaN;
    private String partial = "";

    VoiceEndpoint(long now) { start = lastSpeech = now; }

    void speechBegan(long now) {
        if (!finishing()) {
            heardSpeech = true;
            lastSpeech = now;
        }
    }

    void level(float rms, long now) {
        if (finishing() || !Float.isFinite(rms)) return;
        sawLevel = true;
        if (!heardSpeech) {
            noiseFloor = Float.isNaN(noiseFloor) ? rms : Math.min(noiseFloor, rms);
        } else {
            // Use the recognizer's utterance callbacks as the primary signal, plus RMS when
            // a provider keeps the mic open despite a quiet tail. RMS scales vary by provider.
            float threshold = Float.isNaN(noiseFloor) ? 2.0f
                    : Math.max(-2.0f, Math.min(4.0f, noiseFloor + 3.0f));
            if (rms >= threshold) lastSpeech = now;
        }
    }

    void partial(String text, long now) {
        if (text == null || text.trim().isEmpty() || text.trim().equals(partial)) return;
        partial = text.trim();
        speechBegan(now);
    }

    boolean finishing() { return finishAt >= 0L; }
    String partial() { return partial; }
    boolean finish(long now) {
        if (finishing()) return false;
        finishAt = now + FINAL_RESULT_MS;
        return true;
    }

    long deadline() {
        if (finishing()) return finishAt;
        if (!heardSpeech) return start + WAIT_FOR_SPEECH_MS;
        long cap = start + MAX_LISTEN_MS;
        if (!sawLevel && partial.isEmpty()) return cap;
        return Math.min(cap, lastSpeech + QUIET_AFTER_SPEECH_MS);
    }
}
