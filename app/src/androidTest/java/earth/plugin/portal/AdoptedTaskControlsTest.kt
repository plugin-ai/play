package earth.plugin.portal

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.view.View
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import earth.plugin.portal.databinding.ViewPhoneComposerBinding
import earth.plugin.portal.taskprompt.PortalTaskSettings
import earth.plugin.portal.ui.taskprompt.TaskPromptCardController
import earth.plugin.portal.triggers.TriggerRule
import earth.plugin.portal.triggers.TriggerRuntime
import earth.plugin.portal.triggers.TriggerSource
import com.mobilerun.portal.ui.taskprompt.TaskDetailsActivity
import com.mobilerun.portal.ui.triggers.TriggerRuleEditorActivity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AdoptedTaskControlsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun aPreviouslyActiveTaskDoesNotPreventTheComposerFromConsultingAdmission() {
        val intent = TaskDetailsActivity.createIntent(context, "composer-admission-fixture")
        ActivityScenario.launch<TaskDetailsActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                val composer = ViewPhoneComposerBinding.inflate(activity.layoutInflater)
                val submissions = mutableListOf<String>()
                val card = TaskPromptCardController(activity, activity.layoutInflater, composer,
                    onVoiceSettings = {}, onSubmit = { submissions.add(it.prompt) },
                    onReturnToPortalChanged = {}, onCancelTask = {}, onOpenTaskDetails = {}, onOpenTaskHistory = {})
                card.applySettings(PortalTaskSettings())
                card.setTaskState(TaskPromptCardController.TaskStateViewModel(
                    taskId = "previous", statusLabel = "Running", statusKind = TaskPromptCardController.StatusKind.INFO,
                    canCancel = true,
                ))
                composer.taskPromptInput.setText("Fixture draft")
                assertTrue(composer.taskPromptSubmitButton.isEnabled)
                assertTrue(composer.taskPromptSubmitButton.performClick())
                assertEquals(listOf("Fixture draft"), submissions)
                card.setSubmitting(true)
                assertFalse(composer.taskPromptSubmitButton.isEnabled)
                card.setSubmitting(false)
                assertTrue(composer.taskPromptSubmitButton.isEnabled)
                composer.taskPromptInput.setText("  ")
                assertFalse(composer.taskPromptSubmitButton.isEnabled)
            }
        }
    }

    @Test
    fun copyControlsCopyTheirRespectiveDisplayedValues() {
        val intent = TaskDetailsActivity.createIntent(context, "local-copy-controls-fixture")
        ActivityScenario.launch<TaskDetailsActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                val clipboard = activity.getSystemService(ClipboardManager::class.java)
                fun checkCopy(valueId: Int, buttonId: Int, value: String) {
                    activity.findViewById<TextView>(valueId).text = value
                    assertTrue(activity.findViewById<View>(buttonId).performClick())
                    assertEquals(value, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
                }
                val previous = clipboard.primaryClip
                try {
                    checkCopy(R.id.task_details_prompt_value, R.id.task_details_copy_prompt_button, "Fixture prompt")
                    checkCopy(R.id.task_details_metadata_value, R.id.task_details_copy_metadata_button, "Fixture metadata")
                } finally {
                    if (previous != null) clipboard.setPrimaryClip(previous)
                    else if (Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip()
                    else clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
                }
            }
        }
    }

    @Test
    fun ruleCanEnablePersistReopenAndClearItsOwnStepBudget() {
        val fixture = TriggerRule(
            name = "Local settings fixture",
            source = TriggerSource.POWER_CONNECTED,
            promptTemplate = "Fixture task",
            enabled = false,
        )
        TriggerRuntime.initialize(context)
        TriggerRuntime.saveRule(fixture)
        try {
            val intent = TriggerRuleEditorActivity.createIntent(context, fixture.id)
            ActivityScenario.launch<TriggerRuleEditorActivity>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    assertTrue(activity.findViewById<CompoundButton>(R.id.switchOverrideTaskSettings).performClick())
                    assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.overrideTaskSettingsContainer).visibility)
                    activity.findViewById<EditText>(R.id.task_prompt_max_steps_input).setText("27")
                    activity.findViewById<View>(R.id.saveRuleButton).performClick()
                }
            }
            fun savedRule() = TriggerRuntime.listRules().single { it.id == fixture.id }
            assertEquals(27, savedRule().taskSettingsOverride?.maxSteps)
            ActivityScenario.launch<TriggerRuleEditorActivity>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    val toggle = activity.findViewById<CompoundButton>(R.id.switchOverrideTaskSettings)
                    assertTrue(toggle.isChecked)
                    assertEquals("27", activity.findViewById<EditText>(R.id.task_prompt_max_steps_input).text.toString())
                    toggle.performClick()
                    activity.findViewById<View>(R.id.saveRuleButton).performClick()
                }
            }
            assertNull(savedRule().taskSettingsOverride)
        } finally {
            TriggerRuntime.deleteRule(fixture.id)
        }
    }
}
