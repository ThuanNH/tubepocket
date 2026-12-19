package vn.local.tubepocket.ui;

public final class VoiceEndpointQa {
    public static void main(String[] args) {
        VoiceEndpoint silence = new VoiceEndpoint(1);
        check(silence.deadline() == 5_501, "no speech");
        VoiceEndpoint speech = new VoiceEndpoint(1);
        speech.level(-6, 100);
        speech.speechBegan(400);
        speech.level(7, 750);
        speech.level(-5, 1000);
        check(speech.deadline() == 2200, "quiet tail after active speech");
        speech.partial("Sintel", 1200);
        speech.partial("Sintel", 1300);
        check(speech.deadline() == 2650, "duplicate partial must not prolong silence");
        check(speech.finish(2650) && speech.finishing(), "enter finalization");
        check(!speech.finish(2700) && speech.deadline() == 4650, "bounded wait; no repeated stop");
        speech.partial("Sintel Blender", 3400);
        speech.level(20, 4500);
        check(speech.partial().equals("Sintel Blender") && speech.deadline() == 4650,
                "late better candidate does not prolong finishing");
        VoiceEndpoint noAudioLevels = new VoiceEndpoint(10);
        noAudioLevels.speechBegan(100);
        check(noAudioLevels.deadline() == 16_010, "provider without RMS or partials uses hard cap");
        VoiceEndpoint busy = new VoiceEndpoint(100);
        busy.speechBegan(200);
        busy.level(9, 15_980);
        check(busy.deadline() == 16_100, "continuous activity still caps");
        check(silence.partial().isEmpty(), "no speech can't submit a stale query");
        System.out.println("Voice deadline checks passed");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
