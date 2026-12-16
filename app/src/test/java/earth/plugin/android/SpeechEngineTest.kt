package earth.plugin.android

import android.content.ComponentName
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SpeechEngineTest {
    private fun service(owner: String) = mockk<ComponentName> {
        every { packageName } returns owner
    }

    @Test
    fun followsCurrentIndependentProviderAndNeverRecursesIntoTheAssistant() {
        val own = "example.assistant"
        val self = service(own)
        val previous = service("example.previous")
        val current = service("example.selected")

        assertSame(current, SpeechEngine.chooseProvider(own, current, previous) { true })
        assertSame(previous, SpeechEngine.chooseProvider(own, self, previous) { true })
        assertSame(previous, SpeechEngine.chooseProvider(own, current, previous) { it === previous })
        assertNull(SpeechEngine.chooseProvider(own, self, self) { true })
        assertNull(SpeechEngine.chooseProvider(own, current, previous) { false })
    }
}
