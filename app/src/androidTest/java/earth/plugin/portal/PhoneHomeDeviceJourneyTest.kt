package earth.plugin.portal

import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import android.app.UiAutomation
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilerun.portal.ui.MainActivity
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** On-device, read-only saved-thread fixture. No global input and no model submission. */
@RunWith(AndroidJUnit4::class)
class PhoneHomeDeviceJourneyTest {
    @Test fun savedConversationAndDraftSurviveKeyboardToolsAndBack() {
        val args = InstrumentationRegistry.getArguments()
        val titleHash = args.getString("fixtureTitleSha")
        val answerHash = args.getString("fixtureAnswerSha")
        assumeTrue(BuildConfig.APPLICATION_ID.endsWith(".localqa") && titleHash != null && answerHash != null)

        // MIUI can refuse the instrumentation process's background activity launch.
        // Start the real package launcher as the test shell, then target only its owned Activity views.
        val instrument = InstrumentationRegistry.getInstrumentation()
        val automation = instrument.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val launch = "am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
            "-n " + BuildConfig.APPLICATION_ID + "/com.mobilerun.portal.ui.MainActivity"
        android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(launch)).use { it.readBytes() }

        fun onHome(action: (MainActivity) -> Unit) {
            instrument.runOnMainSync {
                val resumed = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                val home = resumed.filterIsInstance<MainActivity>().lastOrNull()
                if (home != null) action(home)
            }
        }
        run {
            fun await(description: String, condition: (MainActivity) -> Boolean) {
                val until = SystemClock.elapsedRealtime() + 18_000L
                do {
                    var ready = false
                    onHome { ready = condition(it) }
                    if (ready) return
                    SystemClock.sleep(100)
                } while (SystemClock.elapsedRealtime() < until)
                fail(description)
            }

            fun fixtureRow(home: MainActivity): Pair<ListView, Int>? {
                val list = home.findViewById<ListView>(R.id.agent_list)
                for (index in 0 until list.childCount) {
                    if (texts(list.getChildAt(index)).any { hash(it) == titleHash }) return list to index
                }
                return null
            }
            await("Expected authorized fixture missing from the account catalog") { fixtureRow(it) != null }
            var restingTop = 0
            onHome { home ->
                val composer = home.findViewById<View>(R.id.home_composer)
                restingTop = composer.top
                val input = home.findViewById<EditText>(R.id.task_prompt_input)
                input.requestFocus()
                val ime = home.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                ime.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }
            await("Composer must rise with the IME") { home ->
                val composer = home.findViewById<View>(R.id.home_composer)
                val rect = Rect()
                composer.getWindowVisibleDisplayFrame(rect)
                val xy = IntArray(2)
                composer.getLocationOnScreen(xy)
                composer.top < restingTop && xy[1] + composer.height <= rect.bottom + 1
            }
            if (args.getString("captureKeyboard") == "true") {
                // Permit the operator's foreground-guarded redacted screenshot during a visual walk.
                android.util.Log.i("PluginHomeQualification", "keyboard_visible")
                SystemClock.sleep(3500)
            }
            onHome { home ->
                val input = home.findViewById<EditText>(R.id.task_prompt_input)
                input.setText("Unsent home fixture")
                val ime = home.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                ime.hideSoftInputFromWindow(input.windowToken, 0)
            }
            await("Composer must return above the navigation bar") { it.findViewById<View>(R.id.home_composer).top == restingTop }
            onHome { home ->
                val (list, index) = requireNotNull(fixtureRow(home))
                list.performItemClick(list.getChildAt(index), list.firstVisiblePosition + index, 0)
            }
            await("Original complete saved answer was not rendered") { home ->
                texts(home.findViewById(R.id.home_messages)).any { hash(it) == answerHash }
            }
            onHome { home ->
                val input = home.findViewById<EditText>(R.id.task_prompt_input)
                assertEquals("", input.text.toString())
                input.setText("Unsent thread fixture")
                home.findViewById<View>(R.id.home_back).performClick()
                assertEquals("Unsent home fixture", input.text.toString())
                home.findViewById<View>(R.id.home_tools).performClick()
                assertTrue(home.findViewById<View>(R.id.portal_tools).isShown)
                home.findViewById<View>(R.id.home_back).performClick()
                assertEquals("Unsent home fixture", input.text.toString())
            }
            lateinit var prior: MainActivity
            onHome { home -> prior = home; home.recreate() }
            await("Activity did not recreate") { it !== prior }
            await("Catalog was not restored on reopen") { fixtureRow(it) != null }
            onHome { home ->
                val input = home.findViewById<EditText>(R.id.task_prompt_input)
                assertEquals("Unsent home fixture", input.text.toString())
                input.setText("")
                val (list, index) = requireNotNull(fixtureRow(home))
                list.performItemClick(list.getChildAt(index), list.firstVisiblePosition + index, 0)
                assertEquals("Unsent thread fixture", input.text.toString())
                input.setText("")
            }
            await("Restored thread changed") { home -> texts(home.findViewById(R.id.home_messages)).any { hash(it) == answerHash } }
        }
    }

    private fun texts(view: View): Sequence<String> = sequence {
        when (view) {
            is TextView -> yield(view.text.toString())
            is ViewGroup -> for (i in 0 until view.childCount) yieldAll(texts(view.getChildAt(i)))
        }
    }

    private fun hash(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
