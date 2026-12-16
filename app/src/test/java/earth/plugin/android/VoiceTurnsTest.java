package earth.plugin.android;

import org.junit.Test;
import static org.junit.Assert.*;

public final class VoiceTurnsTest {
    @Test public void oneFinalPerListenAndNoMicDuringPlayback() {
        VoiceTurns turns=new VoiceTurns();
        long first=turns.listen();
        assertTrue(turns.finalResult(first,"hello"));
        assertFalse(turns.finalResult(first,"late duplicate"));
        assertFalse(turns.playing(first));
        assertTrue(turns.speak(first));
        assertTrue(turns.playing(first));
        assertFalse(turns.finalResult(first,"agent echo"));
        assertTrue(turns.playbackDone(first));
        assertFalse(turns.playing(first));
        long second=turns.listen();
        assertFalse(turns.finalResult(first,"stale"));
        assertTrue(turns.finalResult(second,"follow up"));
    }
    @Test public void emptyRecognitionAllowsOneFreshCaptureAndFencesTheOldListener() {
        VoiceTurns turns=new VoiceTurns();
        long initial=turns.listen();
        long retry=turns.retryListening(initial);
        assertTrue(retry>initial);
        assertFalse(turns.finalResult(initial,"stale result"));
        assertEquals(0,turns.retryListening(initial));
        assertEquals(0,turns.retryListening(retry));
        assertTrue(turns.finalResult(retry,"first command"));
        assertTrue(turns.speak(retry));
        assertTrue(turns.playbackDone(retry));
        long followUp=turns.listen();
        assertTrue(turns.retryListening(followUp)>followUp);
        turns.stop();
        assertEquals(0,turns.retryListening(followUp));
    }

    @Test public void cancellationFencesLatePermissionResultsAndPlayback() {
        VoiceTurns turns=new VoiceTurns();
        long attempt=turns.listen();
        assertFalse(turns.finalResult(attempt," "));
        turns.stop();
        assertFalse(turns.finalResult(attempt,"discard this"));
        assertFalse(turns.speak(attempt));
        assertFalse(turns.playbackDone(attempt));
    }
}
