package earth.plugin.android

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidAccountEntryTest {
    @Test fun twoSignInChoicesAndLabelledPhoneFieldsSurviveRecreation() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        // Exercise a clean test installation; never sign out an existing user to arrange a test.
        assumeTrue("Requires a signed-out test install", SessionStore(ctx).read().optString("token").isEmpty())
        ActivityScenario.launch<VoiceSettingsActivity>(Intent(ctx, VoiceSettingsActivity::class.java).putExtra("signIn", true)).use { screen ->
            screen.onActivity { activity ->
                val root = activity.findViewById<View>(android.R.id.content)
                val views = root.descendants().toList()
                assertTrue(views.any { it is ScrollView && it.isFillViewport })
                val google = views.filterIsInstance<Button>().single { it.text == "Continue with Google" }
                val phone = views.filterIsInstance<Button>().single { it.text == "Continue with phone" }
                assertNotNull(google.compoundDrawablesRelative[0])
                assertTrue(google.maxLines > 1)
                assertTrue(google.minHeight >= 48 * ctx.resources.displayMetrics.density)
                assertEquals(google.width, phone.width)
                assertTrue(phone.performClick())
            }
            screen.recreate()
            screen.onActivity { activity ->
                val views = activity.findViewById<View>(android.R.id.content).descendants().toList()
                val inputs = views.filterIsInstance<EditText>()
                assertEquals(2, inputs.size)
                assertTrue(inputs.all { field -> views.any { it.labelFor == field.id } })
                views.filterIsInstance<Button>().single { it.text == "Use another sign-in method" }.performClick()
                assertTrue(activity.findViewById<View>(android.R.id.content).descendants()
                    .filterIsInstance<Button>().any { it.text == "Continue with Google" })
            }
        }
    }

    @Test fun signedInReturnOffersUnfinishedSetupAgainAfterContinuing() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val token = SessionStore(context).read().optString("token")
        assumeTrue("Requires a signed-in installation with an outstanding screen grant",
            token.isNotEmpty() && !DeviceEnrollment.accessibilityEnabled(context))
        val intent = Intent(context, VoiceSettingsActivity::class.java).putExtra("signIn", true)
        repeat(2) {
            ActivityScenario.launch<VoiceSettingsActivity>(intent).use { scenario ->
                val action = context.getString(earth.plugin.portal.R.string.setup_screen_action)
                val limit = android.os.SystemClock.elapsedRealtime() + 20_000
                var ready = false
                while (!ready && android.os.SystemClock.elapsedRealtime() < limit) {
                    scenario.onActivity { host ->
                        ready = host.findViewById<View>(android.R.id.content).descendants()
                            .any { it is Button && it.text == action && it.isShown }
                    }
                    if (!ready) android.os.SystemClock.sleep(100)
                }
                assertTrue("Expected device setup after the real profile check", ready)
                scenario.recreate()
                scenario.onActivity { host ->
                    val controls = host.findViewById<View>(android.R.id.content).descendants().filterIsInstance<Button>().toList()
                    assertTrue(controls.any { it.text == action && it.isShown })
                    assertTrue(controls.single { it.text == context.getString(earth.plugin.portal.R.string.device_setup_later) }.performClick())
                    assertTrue(host.isFinishing)
                }
            }
            assertTrue("Skipping setup must preserve the account", SessionStore(context).read().optString("token") == token)
        }
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (i in 0 until childCount) yieldAll(getChildAt(i).descendants())
        }
    }
}
