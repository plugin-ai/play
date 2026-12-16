package earth.plugin.portal.ui.taskprompt

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.widget.doAfterTextChanged
import androidx.core.content.ContextCompat
import earth.plugin.portal.R
import earth.plugin.portal.databinding.ViewPhoneComposerBinding
import earth.plugin.portal.databinding.ViewTaskPromptCardBinding
import earth.plugin.portal.taskprompt.PortalTaskDraft
import earth.plugin.portal.taskprompt.PortalTaskSettings

class TaskPromptCardController(
    private val context: android.app.Activity,
    layoutInflater: LayoutInflater,
    private val composer: ViewPhoneComposerBinding,
    private val onVoiceSettings: () -> Unit,
    private val onSubmit: (PortalTaskDraft) -> Unit,
    private val onReturnToPortalChanged: (Boolean) -> Unit,
    private val onCancelTask: () -> Unit,
    private val onOpenTaskDetails: (String) -> Unit,
    private val onOpenTaskHistory: () -> Unit,
) {
    data class TaskStateViewModel(
        val taskId: String,
        val statusLabel: String,
        val statusKind: StatusKind,
        val promptPreview: String? = null,
        val summary: String? = null,
        val isClickable: Boolean = false,
        val canCancel: Boolean = false,
        val cancelInFlight: Boolean = false,
    )

    enum class StatusKind {
        INFO,
        SUCCESS,
        ERROR,
    }

    private val binding = ViewTaskPromptCardBinding.inflate(layoutInflater)

    private var currentSettings = PortalTaskSettings()
    private var isSubmitting = false
    private var isHistoryEnabled = false
    private var taskState: TaskStateViewModel? = null
    private var suppressReturnToPortalChange = false
    private val settingsController = TaskPromptSettingsPanelController(
        context,
        binding.taskPromptSettingsPanel,
    )

    private var dictating = false
    private var recording = false
    val dictation = earth.plugin.android.Dictation(context) { active, capturing, message ->
        dictating = active
        recording = capturing
        composer.taskDictate.contentDescription = context.getString(if (capturing) R.string.stop_dictation else R.string.dictate_task)
        composer.taskDictate.isSelected = capturing
        showStatus(message, StatusKind.INFO)
        updateSubmitButtonState()
    }

    init {
        binding.taskVoiceSettings.setOnClickListener { onVoiceSettings() }
        composer.taskDictate.setOnClickListener {
            if (recording) dictation.stop() else dictation.start(composer.taskPromptInput)
        }
        binding.taskPromptHistoryButton.setOnClickListener { onOpenTaskHistory() }

        binding.taskPromptCancelButton.setOnClickListener {
            onCancelTask()
        }
        settingsController.showStepBudgetOnly()
        binding.taskPromptReturnToPortalSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (!suppressReturnToPortalChange) {
                onReturnToPortalChanged(isChecked)
            }
        }

        composer.taskPromptInput.doAfterTextChanged { updateSubmitButtonState() }
        composer.taskPromptSubmitButton.setOnClickListener {
            val draft = buildDraft() ?: return@setOnClickListener
            onSubmit(draft)
        }

        updateSubmitButtonState()
        applyTaskState(null)
    }

    fun attachTo(container: ViewGroup) {
        if (binding.root.parent === container) return
        (binding.root.parent as? ViewGroup)?.removeView(binding.root)
        container.removeAllViews()
        container.addView(binding.root)
    }

    fun setVisible(visible: Boolean) {
        binding.root.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun applySettings(settings: PortalTaskSettings, preservePrompt: Boolean = true) {
        currentSettings = settings
        settingsController.applySettings(settings)
        if (!preservePrompt) {
            composer.taskPromptInput.setText("")
        }
    }

    fun setReturnToPortalChecked(checked: Boolean) {
        if (binding.taskPromptReturnToPortalSwitch.isChecked == checked) return
        suppressReturnToPortalChange = true
        binding.taskPromptReturnToPortalSwitch.isChecked = checked
        suppressReturnToPortalChange = false
    }

    fun setTaskState(state: TaskStateViewModel?) {
        taskState = state
        applyTaskState(state)
        updateSubmitButtonState()
    }

    fun setSubmitting(submitting: Boolean) {
        isSubmitting = submitting
        composer.taskDictate.isEnabled = !submitting
        binding.taskPromptReturnToPortalSwitch.isEnabled = !submitting
        settingsController.setEnabled(!submitting)
        updateSubmitButtonState()
    }

    fun setHistoryEnabled(enabled: Boolean) {
        isHistoryEnabled = enabled
        binding.taskPromptHistoryButton.isEnabled = enabled
        binding.taskPromptHistoryButton.alpha = if (enabled) 1f else 0.5f
    }

    fun clearPrompt() {
        composer.taskPromptInput.setText("")
        composer.taskPromptInput.error = null
    }

    fun showTaskCreated(taskId: String) {
        if (taskId.isBlank()) return
        showStatus(context.getString(R.string.task_prompt_started), StatusKind.SUCCESS)
    }

    fun showStatus(message: String?, kind: StatusKind) {
        if (message.isNullOrBlank()) {
            composer.taskPromptStatusText.visibility = View.GONE
            composer.taskPromptStatusText.text = ""
            return
        }

        composer.taskPromptStatusText.visibility = View.VISIBLE
        composer.taskPromptStatusText.text = message
        val colorRes = when (kind) {
            StatusKind.INFO -> R.color.task_prompt_text_secondary
            StatusKind.SUCCESS -> R.color.task_prompt_accent_light
            StatusKind.ERROR -> R.color.task_prompt_error
        }
        composer.taskPromptStatusText.setTextColor(ContextCompat.getColor(context, colorRes))
    }

    fun clearStatus() {
        showStatus(null, StatusKind.INFO)
    }

    private fun updateSubmitButtonState() {
        composer.taskPromptInput.isEnabled = !dictating && !isSubmitting
        composer.taskPromptSubmitButton.contentDescription = when {
            isSubmitting -> context.getString(R.string.task_prompt_starting_button)
            else -> context.getString(R.string.home_send)
        }

        binding.taskPromptCancelButton.text = if (taskState?.cancelInFlight == true) {
            context.getString(R.string.task_prompt_cancelling_button)
        } else {
            context.getString(R.string.task_prompt_cancel_button)
        }

        composer.taskPromptSubmitButton.isEnabled =
            !composer.taskPromptInput.text.isNullOrBlank() && !dictating && !isSubmitting
        composer.taskPromptSubmitButton.alpha = if (composer.taskPromptSubmitButton.isEnabled) 1f else 0.45f
        binding.taskPromptCancelButton.isEnabled =
            taskState?.canCancel == true && taskState?.cancelInFlight != true
        binding.taskPromptHistoryButton.isEnabled = isHistoryEnabled
        binding.taskPromptHistoryButton.alpha = if (isHistoryEnabled) 1f else 0.5f
    }

    private fun buildDraft(): PortalTaskDraft? {
        composer.taskPromptInput.error = null

        val prompt = composer.taskPromptInput.text?.toString()?.trim().orEmpty()
        if (prompt.isBlank()) {
            composer.taskPromptInput.error = context.getString(R.string.task_prompt_required)
            return null
        }

        currentSettings = PortalTaskSettings(maxSteps = settingsController.stepBudgetOrShowError() ?: return null)

        return PortalTaskDraft(
            prompt = prompt,
            settings = currentSettings,
            returnToPortalOnTerminal = binding.taskPromptReturnToPortalSwitch.isChecked,
        )
    }

    private fun applyTaskState(state: TaskStateViewModel?) {
        binding.taskPromptTaskStateContainer.visibility = if (state == null) View.GONE else View.VISIBLE
        if (state == null) {
            binding.taskPromptLatestLabel.visibility = View.GONE
            binding.taskPromptTaskStateSummary.visibility = View.GONE
            binding.taskPromptTaskStateDetail.visibility = View.GONE
            binding.taskPromptCancelButton.visibility = View.GONE
            binding.taskPromptTaskStateContainer.isClickable = false
            binding.taskPromptTaskStateContainer.isFocusable = false
            binding.taskPromptTaskStateContainer.setOnClickListener(null)
            return
        }

        binding.taskPromptLatestLabel.visibility = View.VISIBLE
        binding.taskPromptTaskStateChip.text = state.statusLabel
        binding.taskPromptTaskStateChip.background = createChipBackground(state.statusKind)
        binding.taskPromptTaskStateChip.setTextColor(ContextCompat.getColor(context, R.color.task_prompt_text_primary))

        binding.taskPromptTaskStateDetail.text = state.promptPreview.orEmpty()
        binding.taskPromptTaskStateDetail.visibility =
            if (state.promptPreview.isNullOrBlank()) View.GONE else View.VISIBLE

        binding.taskPromptTaskStateSummary.text = state.summary.orEmpty()
        binding.taskPromptTaskStateSummary.visibility =
            if (state.summary.isNullOrBlank()) View.GONE else View.VISIBLE

        binding.taskPromptCancelButton.visibility =
            if (state.canCancel || state.cancelInFlight) View.VISIBLE else View.GONE

        binding.taskPromptTaskStateContainer.isClickable = state.isClickable
        binding.taskPromptTaskStateContainer.isFocusable = state.isClickable
        binding.taskPromptTaskStateContainer.setOnClickListener(
            if (state.isClickable) {
                View.OnClickListener { onOpenTaskDetails(state.taskId) }
            } else {
                null
            },
        )
    }

    private fun createChipBackground(kind: StatusKind): GradientDrawable {
        val backgroundColor = when (kind) {
            StatusKind.INFO -> ContextCompat.getColor(context, R.color.task_prompt_chip_info_bg)
            StatusKind.SUCCESS -> ContextCompat.getColor(context, R.color.task_prompt_chip_success_bg)
            StatusKind.ERROR -> ContextCompat.getColor(context, R.color.task_prompt_chip_error_bg)
        }

        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(backgroundColor)
        }
    }

}
