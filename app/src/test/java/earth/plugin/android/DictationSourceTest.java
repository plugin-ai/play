package earth.plugin.android;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class DictationSourceTest {
    @Test public void platformSpeechOrBundledModelCanSupplyTheSameDraft() {
        assertEquals(DictationSource.SYSTEM, DictationSource.available(true, true));
        assertEquals(DictationSource.BUNDLED, DictationSource.available(false, true));
        assertEquals(DictationSource.UNAVAILABLE, DictationSource.available(false, false));
    }
}
