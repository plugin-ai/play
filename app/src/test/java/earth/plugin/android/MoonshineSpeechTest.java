package earth.plugin.android;

import java.util.Locale;
import org.junit.Test;
import static org.junit.Assert.*;

public final class MoonshineSpeechTest {
    @Test public void englishCheckpointOnlyAcceptsEnglishRecognitionLocales() {
        assertTrue(MoonshineSpeech.supports(Locale.ENGLISH));
        assertTrue(MoonshineSpeech.supports(Locale.forLanguageTag("en-IN")));
        assertFalse(MoonshineSpeech.supports(Locale.forLanguageTag("hi-IN")));
        assertFalse(MoonshineSpeech.supports(Locale.forLanguageTag("hi-Latn-IN")));
        assertFalse(MoonshineSpeech.supports(Locale.ROOT));
    }
}
