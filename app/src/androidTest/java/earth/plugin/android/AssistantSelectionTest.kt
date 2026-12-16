package earth.plugin.android

import android.app.role.RoleManager
import android.os.Build
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AssistantSelectionTest {
    @Test fun setupOpensTheSystemAssistantChooser() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = VoiceSettingsActivity.assistantSelectionIntent(context)
        assertNotNull(intent.resolveActivity(context.packageManager))
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = context.getSystemService(RoleManager::class.java)
            if (roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                val expected = roles.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)
                assertTrue(expected.filterEquals(intent))
                val roleKey = expected.extras!!.keySet().single { key ->
                    expected.getStringExtra(key) == RoleManager.ROLE_ASSISTANT
                }
                assertEquals(RoleManager.ROLE_ASSISTANT, intent.getStringExtra(roleKey))
                return
            }
        }
        assertEquals(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, intent.action)
    }

}
