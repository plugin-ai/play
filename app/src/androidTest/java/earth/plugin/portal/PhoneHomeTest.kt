package earth.plugin.portal

import android.view.View
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilerun.portal.ui.MainActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhoneHomeTest {
    @Test fun enrollmentOnHomeReflectsThisInstallationAfterRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun checkHome() = scenario.onActivity { home ->
                val manager = home.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
                val component = android.content.ComponentName(home, com.mobilerun.portal.service.MobilerunAccessibilityService::class.java)
                val enabled = manager.getEnabledAccessibilityServiceList(
                    android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK
                ).any { android.content.ComponentName.unflattenFromString(it.id) == component }
                val micGranted = home.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                val typingOnly = home.getSharedPreferences("device_enrollment", android.content.Context.MODE_PRIVATE)
                    .getBoolean("typingOnly", false)
                val action = home.findViewById<android.widget.Button>(R.id.setup_action)
                assertEquals(!enabled || (!micGranted && !typingOnly), action.isShown)
                if (action.isShown) {
                    val label = if (enabled) R.string.setup_voice_action else R.string.setup_screen_action
                    assertEquals(home.getString(label), action.text.toString())
                    assertEquals(enabled, home.findViewById<View>(R.id.setup_type_only).isShown)
                }
                assertTrue(home.findViewById<View>(R.id.agent_list).isShown)
            }
            checkHome()
            scenario.recreate()
            checkHome()
        }
    }

    @Test fun oneDraftSurvivesToolsBackAndActivityRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { home ->
                val tools = home.findViewById<View>(R.id.portal_tools)
                val draft = home.findViewById<EditText>(R.id.task_prompt_input)
                assertTrue(home.findViewById<View>(R.id.agent_list).isShown)
                assertTrue(draft.isShown)
                assertFalse(tools.isShown)
                draft.setText("  ")
                assertFalse(home.findViewById<View>(R.id.task_prompt_submit_button).isEnabled)
                draft.setText("Unsent device fixture")
                home.findViewById<View>(R.id.home_tools).performClick()
                assertTrue(tools.isShown)
                assertFalse(draft.isShown)
                assertNotNull(home.findViewById<View>(R.id.task_prompt_history_button))
                home.onBackPressedDispatcher.onBackPressed()
                assertTrue(draft.isShown)
                assertEquals("Unsent device fixture", draft.text.toString())
            }
            scenario.recreate()
            scenario.onActivity { home ->
                val draft = home.findViewById<EditText>(R.id.task_prompt_input)
                assertTrue(draft.isShown)
                assertEquals("Unsent device fixture", draft.text.toString())
                assertTrue(home.findViewById<View>(R.id.task_dictate).isShown)
                assertTrue(home.findViewById<View>(R.id.task_prompt_submit_button).isShown)
            }
        }
    }
}
