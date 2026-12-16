package earth.plugin.android;

import java.util.concurrent.Executor;

/** Retained on configuration change. Only the currently attached screen receives the outcome. */
final class GoogleSignInFlow {
    interface Identity { String exchangeGoogle(String idToken) throws Exception; }
    interface Host { void googleFinished(String token); void googleFailed(boolean cancelled); }

    private final Identity identity;
    private final Executor io;
    private final Executor main;
    private Host host;
    private Runnable dismissPicker;
    private boolean settled;
    private boolean cancelled;
    private boolean dismissed;
    private boolean finished;
    private String session;

    GoogleSignInFlow(Identity identity, Executor io, Executor main) {
        this.identity = identity;
        this.io = io;
        this.main = main;
    }

    void attach(Host value) { host = value; deliver(); }
    void detach() { host = null; }
    void onCancel(Runnable dismiss) { dismissPicker = dismiss; }
    void cancel() {
        cancelled = true;
        host = null;
        session = null;
        if (dismissPicker != null) dismissPicker.run();
        dismissPicker = null;
    }
    void credential(String idToken) {
        if (cancelled || settled) return;
        settled = true;
        dismissPicker = null;
        io.execute(() -> {
            String value;
            try { value = identity.exchangeGoogle(idToken); }
            catch (Exception e) { main.execute(() -> finish(null, false)); return; }
            main.execute(() -> finish(value, false));
        });
    }
    void pickerFailed(boolean userDismissed) {
        if (cancelled || settled) return;
        settled = true;
        dismissPicker = null;
        finish(null, userDismissed);
    }
    private void finish(String value, boolean userDismissed) {
        if (cancelled) return;
        finished = true;
        session = value;
        dismissed = userDismissed;
        deliver();
    }
    private void deliver() {
        if (!finished || host == null || cancelled) return;
        finished = false;
        String value = session;
        session = null;
        if (value == null) host.googleFailed(dismissed);
        else host.googleFinished(value);
    }
}
