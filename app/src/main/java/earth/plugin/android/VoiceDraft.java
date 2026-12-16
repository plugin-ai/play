package earth.plugin.android;

final class VoiceDraft {
    static final class Edit {
        final String text;
        final int caret;
        Edit(String text, int caret) { this.text = text; this.caret = caret; }
    }

    private long generation;
    private String draft;
    private int start, end;

    long start(String text, int from, int to) {
        draft = text;
        start = Math.max(0, Math.min(text.length(), Math.min(from, to)));
        end = Math.max(start, Math.min(text.length(), Math.max(from, to)));
        return ++generation;
    }

    boolean current(long id) { return draft != null && generation == id; }
    void cancel() { ++generation; draft = null; }

    Edit finish(long id, String transcript) {
        if (!current(id)) return null;
        String before = draft.substring(0, start), after = draft.substring(end);
        cancel();
        String words = transcript.trim();
        if (words.isEmpty()) return null;
        if (!before.isEmpty() && !Character.isWhitespace(before.charAt(before.length()-1))) words = " " + words;
        if (!after.isEmpty() && !Character.isWhitespace(after.charAt(0)) && ",.;:!?)".indexOf(after.charAt(0)) < 0) words += " ";
        return new Edit(before + words + after, before.length() + words.length());
    }
}
