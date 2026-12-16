package earth.plugin.android

import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import earth.plugin.portal.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceEnrollmentPanelTest {
    @Test fun retryAndReopenUseCurrentGrantWithoutRequestingAccessOnRender() {
        val runner = InstrumentationRegistry.getInstrumentation()
        runner.runOnMainSync {
            val context = ContextThemeWrapper(runner.targetContext, R.style.Theme_Plugin)
            var granted = false
            var launches = 0
            val step = EnrollmentStep(R.string.setup_screen_description, R.string.setup_screen_action,
                granted = { granted }, request = { launches++ })
            fun open(): View {
                val view = LayoutInflater.from(context).inflate(R.layout.device_enrollment, null)
                val panel = DeviceEnrollmentPanel(view, listOf(step), Runnable {})
                panel.refresh()
                return view
            }
            val first = open()
            assertEquals(View.VISIBLE, first.visibility)
            assertEquals(0, launches)
            assertTrue(first.findViewById<Button>(R.id.setup_action).performClick())
            val reopened = open()
            assertEquals(View.VISIBLE, reopened.visibility)
            assertEquals(1, launches)
            assertTrue(reopened.findViewById<Button>(R.id.setup_action).performClick())
            granted = true
            assertEquals(View.GONE, open().visibility)
            assertEquals(2, launches)
        }
    }
}
