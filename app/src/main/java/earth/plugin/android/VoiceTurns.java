package earth.plugin.android;

/** Main-thread state machine. Each listen owns exactly one admission and playback. */
final class VoiceTurns {
    private enum Phase { IDLE, LISTENING, WAITING, SPEAKING }
    private long generation;
    private boolean retried;
    private Phase phase = Phase.IDLE;

    long listen() {
        if (phase != Phase.IDLE) throw new IllegalStateException("Voice session is busy");
        retried = false;
        phase = Phase.LISTENING;
        return ++generation;
    }
    long retryListening(long id) {
        if (!listening(id) || retried) return 0;
        retried = true;
        return ++generation;
    }
    boolean listening(long id) { return generation == id && phase == Phase.LISTENING; }
    boolean finalResult(long id, String text) {
        if (!listening(id) || text == null || text.trim().isEmpty()) return false;
        phase = Phase.WAITING;
        return true;
    }
    boolean speak(long id) {
        if (generation != id || phase != Phase.WAITING) return false;
        phase = Phase.SPEAKING;
        return true;
    }
    boolean playing(long id) { return generation == id && phase == Phase.SPEAKING; }
    boolean playbackDone(long id) {
        if (!playing(id)) return false;
        phase = Phase.IDLE;
        return true;
    }
    void stop() { ++generation; phase = Phase.IDLE; }
}
