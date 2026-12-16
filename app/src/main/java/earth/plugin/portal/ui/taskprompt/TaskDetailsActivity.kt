package com.mobilerun.portal.ui.taskprompt

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.method.ScrollingMovementMethod
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import earth.plugin.portal.R
import earth.plugin.portal.databinding.ActivityTaskDetailsBinding
import earth.plugin.portal.taskprompt.PortalTaskDetails
import earth.plugin.portal.taskprompt.PortalTaskDetailsResult
import earth.plugin.portal.taskprompt.PortalTaskStatusAppearance
import earth.plugin.portal.taskprompt.PortalTaskUiSupport

class TaskDetailsActivity : AppCompatActivity() {
    companion object {
        private const val EXTRA_TASK_ID = "extra_task_id"

        fun createIntent(context: Context, taskId: String): Intent {
            return Intent(context, TaskDetailsActivity::class.java).putExtra(EXTRA_TASK_ID, taskId)
        }
    }

    private val jobs by lazy { earth.plugin.android.PluginJobClient(this) }
    private lateinit var binding: ActivityTaskDetailsBinding
    private lateinit var taskId: String
    private var currentTaskDetails: PortalTaskDetails? = null

    private val loadingView: View
        get() = binding.taskDetailsLoadingView
    private val errorView: View
        get() = binding.taskDetailsErrorView
    private val errorText: TextView
        get() = binding.taskDetailsErrorText
    private val contentView: NestedScrollView
        get() = binding.taskDetailsContentView
    private val statusChip: TextView
        get() = binding.taskDetailsStatusChip
    private val copyPromptButton: ImageView
        get() = binding.taskDetailsCopyPromptButton
    private val copyMetadataButton: ImageView
        get() = binding.taskDetailsCopyMetadataButton
    private val promptValue: TextView
        get() = binding.taskDetailsPromptValue
    private val resultLabel: TextView
        get() = binding.taskDetailsResultLabel
    private val resultValue: TextView
        get() = binding.taskDetailsResultValue
    private val metadataValue: TextView
        get() = binding.taskDetailsMetadataValue
    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTaskDetailsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        taskId = intent.getStringExtra(EXTRA_TASK_ID)?.trim().orEmpty()
        if (taskId.isBlank()) {
            finish()
            return
        }

        binding.taskDetailsBackButton.setOnClickListener {
            finish()
        }
        binding.taskDetailsRetryButton.setOnClickListener {
            loadTask()
        }

        copyPromptButton.setOnClickListener { copyPromptToClipboard() }
        copyMetadataButton.setOnClickListener { copyMetadataToClipboard() }
        resultValue.movementMethod = ScrollingMovementMethod()
        var resultTouchStartY = 0f
        resultValue.setOnTouchListener { view, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    resultTouchStartY = event.y
                    if (view.canScrollVertically(1) || view.canScrollVertically(-1)) {
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dy = resultTouchStartY - event.y
                    if ((dy > 0 && !view.canScrollVertically(1)) ||
                        (dy < 0 && !view.canScrollVertically(-1))) {
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    view.parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            view.onTouchEvent(event)
        }

        binding.taskDetailsTrajectorySection.visibility = View.GONE
        binding.taskDetailsScreenshotSection.visibility = View.GONE
        loadTask()
    }

    private fun loadTask() {
        loadingView.visibility = View.VISIBLE
        errorView.visibility = View.GONE
        contentView.visibility = View.GONE
        jobs.details(taskId) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread

                when (result) {
                    is PortalTaskDetailsResult.Success -> {
                        renderDetails(result.value)
                    }

                    is PortalTaskDetailsResult.Error -> {
                        loadingView.visibility = View.GONE
                        errorView.visibility = View.VISIBLE
                        contentView.visibility = View.GONE
                        errorText.text = result.message
                    }
                }
            }
        }
    }

    private fun renderDetails(details: PortalTaskDetails) {
        currentTaskDetails = details
        loadingView.visibility = View.GONE
        errorView.visibility = View.GONE
        contentView.visibility = View.VISIBLE

        statusChip.text = PortalTaskUiSupport.statusLabel(this, details.status)
        statusChip.background =
            createChipBackground(PortalTaskUiSupport.statusAppearance(details.status))
        promptValue.text = details.prompt.ifBlank { details.promptPreview.ifBlank { getString(R.string.task_details_value_unavailable) } }

        val resultText = PortalTaskUiSupport.buildSummary(
            context = this,
            status = details.status,
            summary = details.summary,
            steps = details.steps,
            message = details.message,
        )
        resultLabel.visibility = if (resultText.isNullOrBlank()) View.GONE else View.VISIBLE
        resultValue.visibility = if (resultText.isNullOrBlank()) View.GONE else View.VISIBLE
        resultValue.text = resultText.orEmpty()

        metadataValue.text = buildMetadata(details)
    }

    private fun copyPromptToClipboard() {
        val prompt = currentTaskDetails?.prompt?.ifBlank { promptValue.text?.toString().orEmpty() }
            ?: promptValue.text?.toString().orEmpty()
        if (prompt.isBlank()) return

        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Task prompt", prompt))
        Toast.makeText(this, getString(R.string.task_details_prompt_copied), Toast.LENGTH_SHORT).show()
    }

    private fun copyMetadataToClipboard() {
        val metadata = metadataValue.text?.toString().orEmpty().trim()
        if (metadata.isBlank()) return

        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Task metadata", metadata))
        Toast.makeText(this, getString(R.string.task_details_metadata_copied), Toast.LENGTH_SHORT).show()
    }

    private fun buildMetadata(details: PortalTaskDetails): String {
        val unavailable = getString(R.string.task_details_value_unavailable)
        return listOf(
            getString(
                R.string.task_details_metadata_created,
                PortalTaskUiSupport.formatTimestamp(details.createdAt) ?: unavailable,
            ),
            getString(
                R.string.task_details_metadata_finished,
                PortalTaskUiSupport.formatTimestamp(details.finishedAt) ?: unavailable,
            ),
            getString(R.string.task_details_metadata_task_id, details.taskId),
            getString(R.string.task_details_metadata_model, details.llmModel ?: unavailable),
            getString(
                R.string.task_details_metadata_reasoning,
                PortalTaskUiSupport.booleanLabel(this, details.reasoning),
            ),
            getString(
                R.string.task_details_metadata_vision,
                PortalTaskUiSupport.booleanLabel(this, details.vision),
            ),
            getString(
                R.string.task_details_metadata_max_steps,
                details.maxSteps?.toString() ?: unavailable,
            ),
            getString(
                R.string.task_details_metadata_timeout,
                details.executionTimeout?.toString() ?: unavailable,
            ),
            getString(
                R.string.task_details_metadata_temperature,
                details.temperature?.toString() ?: unavailable,
            ),
            getString(
                R.string.task_details_metadata_steps,
                details.steps?.toString() ?: unavailable,
            ),
        ).joinToString("\n")
    }

    private fun createChipBackground(appearance: PortalTaskStatusAppearance): GradientDrawable {
        val colorRes = when (appearance) {
            PortalTaskStatusAppearance.INFO -> R.color.task_prompt_chip_info_bg
            PortalTaskStatusAppearance.SUCCESS -> R.color.task_prompt_chip_success_bg
            PortalTaskStatusAppearance.ERROR -> R.color.task_prompt_chip_error_bg
        }
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(ContextCompat.getColor(this@TaskDetailsActivity, colorRes))
        }
    }

}
