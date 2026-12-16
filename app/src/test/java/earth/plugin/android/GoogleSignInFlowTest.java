package earth.plugin.android;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class GoogleSignInFlowTest {
    private static class Screen implements GoogleSignInFlow.Host {
        final List<String> outcomes = new ArrayList<>();
        public void googleFinished(String token) { outcomes.add(token); }
        public void googleFailed(boolean cancelled) { outcomes.add(cancelled ? "dismissed" : "failed"); }
    }

    @Test public void oneProofProducesOneSessionOnTheRecreatedScreen() {
        ArrayDeque<Runnable> worker = new ArrayDeque<>();
        Screen old = new Screen(), reopened = new Screen();
        GoogleSignInFlow flow = new GoogleSignInFlow(token -> {
            assertEquals("provider-proof", token);
            return "plugin-session";
        }, worker::add, Runnable::run);
        flow.attach(old);
        flow.credential("provider-proof");
        flow.credential("duplicate");
        flow.detach();
        worker.remove().run();
        flow.attach(reopened);
        flow.attach(reopened);
        assertTrue(worker.isEmpty());
        assertTrue(old.outcomes.isEmpty());
        assertEquals(java.util.Collections.singletonList("plugin-session"), reopened.outcomes);
    }

    @Test public void cancelledExchangeCannotInstallSessionAndPickerDismissalMakesNoRequest() {
        ArrayDeque<Runnable> worker = new ArrayDeque<>();
        Screen screen = new Screen();
        GoogleSignInFlow flow = new GoogleSignInFlow(token -> "session", worker::add, Runnable::run);
        flow.attach(screen);
        flow.credential("proof");
        flow.cancel();
        worker.remove().run();
        assertTrue(screen.outcomes.isEmpty());
        GoogleSignInFlow second = new GoogleSignInFlow(token -> "session", worker::add, Runnable::run);
        second.attach(screen);
        second.pickerFailed(true);
        second.credential("stale");
        assertTrue(worker.isEmpty());
        assertEquals(java.util.Collections.singletonList("dismissed"), screen.outcomes);
    }
}
