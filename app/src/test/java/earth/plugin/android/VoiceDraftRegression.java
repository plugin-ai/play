package earth.plugin.android;

/** Same draft and cancellation vectors as the web and desktop composer regressions. */
public final class VoiceDraftRegression {
    public static void main(String[] args) {
        VoiceDraft voice = new VoiceDraft();
        long old = voice.start("Research this market.", 8, 8);
        voice.cancel();
        long current = voice.start("Research this market.", 8, 8);
        assert voice.finish(old, "discard this") == null;
        VoiceDraft.Edit result = voice.finish(current, "the Indian EV charging");
        assert result.text.equals("Research the Indian EV charging this market.");
        assert voice.finish(current, "duplicate") == null;
        current = voice.start("Keep this", 4, 4);
        result = voice.finish(current, "exact draft");
        assert result.text.equals("Keep exact draft this") && result.caret == 16;
        current = voice.start("Make tea.", 5, 8);
        assert voice.finish(current, "coffee").text.equals("Make coffee.");
        current = voice.start("Keep exactly", 1, 4);
        voice.cancel();
        assert voice.finish(current, "late") == null;
    }
}
