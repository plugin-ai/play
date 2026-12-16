package earth.plugin.android

import android.app.Activity
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import com.mobilerun.portal.ui.MainActivity
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Two invocations: the second starts in a fresh process with the provider offline. */
@RunWith(AndroidJUnit4::class)
class PersonalModelDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val ctx = instrumentation.targetContext
    private val args = InstrumentationRegistry.getArguments()
    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup)
        (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    private fun onUi(block: () -> Unit) {
        var failure: Throwable? = null
        instrumentation.runOnMainSync { try { block() } catch (e: Throwable) { failure = e } }
        failure?.let { throw it }
    }
    private fun waitFor(label: String, ready: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + 180_000
        while (SystemClock.elapsedRealtime() < until) { if (ready()) return; SystemClock.sleep(150) }
        fail(label)
    }
    // Signal the host only after the monitor is installed. adb invokes the real
    // launcher without claiming Android's singleton Accessibility test session.
    private fun openFromLauncher() {
        File(ctx.cacheDir, "personal-eval-launch").writeText("ready")
    }

    @Test fun submitFromSignedOutHome() {
        val token = args.getString("relayKey")
        assumeTrue("Dedicated clean install and scoped QA relay required", ctx.packageName.endsWith(".personalqa") && token != null)
        assertFalse(PersonalTasks.enabled(ctx))
        assertTrue("Unexpected managed session", PluginJobClient.accountToken(ctx).isEmpty())
        val personal = instrumentation.addMonitor(PersonalModelActivity::class.java.name,null,false)
        val launch = instrumentation.addMonitor(MainActivity::class.java.name,null,false)
        openFromLauncher()
        instrumentation.waitForMonitorWithTimeout(launch,10_000) ?: error("Launcher did not open Home")
        instrumentation.removeMonitor(launch)
        waitFor("Account-free entry missing from signed-out Home") {
            var clicked = false
            onUi {
                val home = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().singleOrNull()
                clicked = home?.let { views(it.window.decorView) }.orEmpty().filterIsInstance<Button>()
                    .firstOrNull { it.isShown && it.text.toString() == "Use my own model" }?.performClick() == true
            }
            clicked
        }
        val screen = instrumentation.waitForMonitorWithTimeout(personal,10_000) ?: error("No personal model setup")
        instrumentation.removeMonitor(personal)
        onUi {
            val all = views(screen.window.decorView)
            val fields = all.filterIsInstance<EditText>()
            fields[0].setText("https://localhost:28769/v1")
            fields[1].setText(args.getString("model"))
            fields[2].setText(token)
            all.filterIsInstance<Button>().single { it.text.toString() == "Use this model" }.performClick()
            val workspace = views(screen.window.decorView)
            workspace.filterIsInstance<EditText>().single().setText("Read this phone's installed device executor version using the version tool, then tell me the exact version you observed.")
            workspace.filterIsInstance<Button>().single { it.text.toString() == "Send" }.performClick()
        }
        waitFor("No terminal device result") { !PersonalTasks.running() }
        val result = PersonalTasks.snapshot(ctx)
        assertEquals(result.optString("notice"),"answer",result.optString("phase"))
        val version = ctx.packageManager.getPackageInfo(ctx.packageName,0).versionName!!
        assertTrue("Missing observed version",result.getString("answer").contains(version))
        assertTrue("Unexpected managed session", PluginJobClient.accountToken(ctx).isEmpty())
        inspectAnswer(screen,result.getString("answer"))
    }

    @Test fun reopenWithProviderOffline() {
        assumeTrue(ctx.packageName.endsWith(".personalqa") && args.getString("offline") == "true")
        val saved = PersonalTasks.snapshot(ctx).getString("answer")
        val personal = instrumentation.addMonitor(PersonalModelActivity::class.java.name,null,false)
        openFromLauncher()
        val screen = instrumentation.waitForMonitorWithTimeout(personal,10_000) ?: error("Reopen lost personal mode")
        instrumentation.removeMonitor(personal)
        inspectAnswer(screen,saved)
        assertFalse(PersonalTasks.running())
        assertTrue("Unexpected managed session", PluginJobClient.accountToken(ctx).isEmpty())
    }

    private fun inspectAnswer(screen: Activity, saved: String) {
        waitFor("Saved answer missing from rendered workspace") {
            var found = false
            onUi { found = views(screen.window.decorView).filterIsInstance<TextView>().any { it.text.contains(saved) } }
            found
        }
    }
}
