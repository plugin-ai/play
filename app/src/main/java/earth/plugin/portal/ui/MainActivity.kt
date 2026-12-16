package com.mobilerun.portal.ui

import earth.plugin.portal.ui.AppLanguage
import earth.plugin.portal.ui.PhoneHome

import earth.plugin.android.pluginTaskSettings
import earth.plugin.portal.config.ConfigManager
import com.mobilerun.portal.service.MobilerunAccessibilityService
import earth.plugin.portal.state.ConnectionStateManager
import com.mobilerun.portal.input.MobilerunKeyboardIME
import android.view.inputmethod.InputMethodManager

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.widget.SeekBar
import android.widget.Toast
import android.provider.Settings
import android.view.View
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.net.Uri
import org.json.JSONObject
import androidx.appcompat.app.AlertDialog
import android.content.ClipboardManager
import earth.plugin.portal.databinding.ActivityMainBinding
import earth.plugin.portal.taskprompt.PortalActiveTaskRecord
import earth.plugin.portal.taskprompt.PortalTaskCancelResult
import earth.plugin.portal.taskprompt.PortalTaskDetails
import earth.plugin.portal.taskprompt.PortalTaskDetailsResult
import earth.plugin.portal.taskprompt.PortalTaskDetailsRetryGate
import earth.plugin.portal.taskprompt.PortalTaskLaunchCoordinator
import earth.plugin.portal.taskprompt.PortalTaskStateMonitor
import earth.plugin.portal.taskprompt.PortalTaskStatusAppearance
import earth.plugin.portal.taskprompt.PortalTaskDraft
import earth.plugin.portal.taskprompt.PortalTaskTracking
import earth.plugin.portal.taskprompt.PortalTaskUiSupport
import earth.plugin.portal.taskprompt.TaskPromptNotificationManager
import earth.plugin.portal.ui.taskprompt.TaskPromptCardController
import com.mobilerun.portal.ui.taskprompt.TaskDetailsActivity
import com.mobilerun.portal.ui.taskprompt.TaskHistoryActivity
import com.mobilerun.portal.ui.settings.SettingsActivity
import androidx.core.content.ContextCompat

import android.content.BroadcastReceiver
import android.content.IntentFilter
import earth.plugin.android.DeviceEnrollment
import earth.plugin.android.DeviceEnrollmentPanel
import earth.plugin.portal.R
import earth.plugin.portal.api.ApiHandler
import earth.plugin.portal.update.InstallResult
import earth.plugin.portal.update.UpdateCheckResult
import earth.plugin.portal.update.UpdateChecker
import earth.plugin.portal.update.UpdateInfo
import com.mobilerun.portal.update.UpdateInstallReceiver
import com.google.android.material.snackbar.Snackbar
import androidx.core.net.toUri

class MainActivity : AppCompatActivity(), ConfigManager.ConfigChangeListener {

    private lateinit var binding: ActivityMainBinding

    private var responseText: String = ""

    // Endpoints collapsible section
    private var isEndpointsExpanded = false

    private var isProgrammaticUpdate = false
    private var pendingUpdateInfo: UpdateInfo? = null
    private var isInstallReceiverRegistered = false
    private var isSignatureConflictReceiverRegistered = false
    private lateinit var phoneHome: PhoneHome
    private lateinit var taskPromptCardController: TaskPromptCardController
    private lateinit var taskLaunchCoordinator: PortalTaskLaunchCoordinator
    private val jobs by lazy { earth.plugin.android.PluginJobClient(this) }
    private var isTaskPromptSubmitting = false
    private var isTaskPromptVisible = false
    private var isTaskPromptDetailsRequestInFlight = false
    private val taskDetailsRetryGate = PortalTaskDetailsRetryGate()
    private val taskDetailsRetryRunnable = Runnable { refreshTaskPromptUi() }
    private var isTaskPromptCancelInFlight = false
    private var taskPromptStatusMessage: String? = null
    private var taskPromptStatusKind = TaskPromptCardController.StatusKind.INFO
    private val taskPromptPollHandler = Handler(Looper.getMainLooper())
    private var isTaskPromptStateReceiverRegistered = false
    private var activeTaskDetails: PortalTaskDetails? = null

    private val installResultReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ApiHandler.ACTION_INSTALL_RESULT) return
            val success = intent.getBooleanExtra(ApiHandler.EXTRA_INSTALL_SUCCESS, false)
            val message =
                intent.getStringExtra(ApiHandler.EXTRA_INSTALL_MESSAGE)
                    ?: getString(R.string.main_install_success)
            val isPortalUpdate =
                intent.getBooleanExtra(UpdateInstallReceiver.EXTRA_IS_PORTAL_UPDATE, false)
            runOnUiThread {
                if (isPortalUpdate) {
                    resetUpdateBannerButton()
                    if (success) {
                        hideUpdateBanner()
                    }
                }
                showInstallSnackbar(message, success)
            }
        }
    }

    private val signatureConflictReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != UpdateInstallReceiver.ACTION_SIGNATURE_CONFLICT) return
            val apkSavedToDownloads =
                intent.getBooleanExtra(UpdateInstallReceiver.EXTRA_APK_SAVED_TO_DOWNLOADS, false)
            val apkUrl = intent.getStringExtra(UpdateInstallReceiver.EXTRA_APK_URL)
            runOnUiThread { showSignatureConflictDialog(apkSavedToDownloads, apkUrl) }
        }
    }

    private val taskPromptStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != TaskPromptNotificationManager.ACTION_TASK_STATE_CHANGED) return
            runOnUiThread {
                handleTaskPromptStateChanged()
            }
        }
    }

    // Constants for the position offset slider
    companion object {
        private const val TAG = "MainActivity"
        private const val DEFAULT_OFFSET = 0
        private const val MIN_OFFSET = -256
        private const val MAX_OFFSET = 256
        private const val SLIDER_RANGE = MAX_OFFSET - MIN_OFFSET
    }

    private val enrollment by lazy {
        DeviceEnrollmentPanel(binding.deviceSetup.root, DeviceEnrollment.steps(this), ::refreshTaskPromptUi)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (earth.plugin.android.PersonalTasks.enabled(this)) {
            startActivity(Intent(this, earth.plugin.android.PersonalModelActivity::class.java))
            finish()
            return
        }
        AppLanguage.applyDefault()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Register ConfigChangeListener
        ConfigManager.getInstance(this).addListener(this)

        taskPromptCardController = TaskPromptCardController(
            context = this,
            layoutInflater = layoutInflater,
            composer = binding.homeComposer,
            onVoiceSettings = { startActivity(Intent(this, earth.plugin.android.VoiceSettingsActivity::class.java)) },
            onSubmit = { draft ->
                if (!phoneHome.interceptReply(draft.prompt)) submitTaskPrompt(draft.copy(agentId = phoneHome.agentId))
            },
            onReturnToPortalChanged = { enabled ->
                ConfigManager.getInstance(this).taskPromptReturnToPortal = enabled
            },
            onCancelTask = { cancelActiveTask() },
            onOpenTaskDetails = { taskId -> openTaskDetails(taskId) },
            onOpenTaskHistory = { openTaskHistory() },

        )
        taskLaunchCoordinator = PortalTaskLaunchCoordinator(this, jobs)
        PortalTaskStateMonitor.initialize(this)
        taskPromptCardController.applySettings(
            ConfigManager.getInstance(this).pluginTaskSettings,
            preservePrompt = false,
        )
        taskPromptCardController.setReturnToPortalChecked(
            ConfigManager.getInstance(this).taskPromptReturnToPortal,
        )

        phoneHome = PhoneHome(this, binding, jobs, taskPromptCardController.dictation::cancel) {
            startActivity(Intent(this, earth.plugin.android.VoiceSettingsActivity::class.java).putExtra("signIn", true))
        }
        phoneHome.restore(savedInstanceState)
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.statusBarColor = android.graphics.Color.WHITE
        window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!phoneHome.back()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })

        setupNetworkInfo()

        binding.settingsButton.setOnClickListener {
            val intent = Intent(this, SettingsActivity::class.java)
            startActivity(intent)
        }

        // Set app version
        setAppVersion()

        binding.btnUpdate.setOnClickListener {
            pendingUpdateInfo?.let { info -> triggerUpdate(info) }
        }
        binding.btnUpdateProduction.setOnClickListener {
            pendingUpdateInfo?.let { info -> triggerUpdate(info) }
        }

        // Configure the offset slider and input
        setupOffsetSlider()
        setupOffsetInput()

        // Update initial UI state
        updateSocketServerStatus()
        updateAdbForwardCommand()

        // Configure endpoints collapsible section
        setupEndpointsCollapsible()
        attachTaskPromptCardToActiveContainer()

        binding.fetchButton.setOnClickListener {
            fetchElementData()
        }

        binding.toggleOverlay.setOnCheckedChangeListener { _, isChecked ->
            toggleOverlayVisibility(isChecked)
        }

        binding.btnResetOffset.setOnClickListener {
            val accessibilityService = MobilerunAccessibilityService.getInstance()
            if (accessibilityService != null) {
                // Force re-calculation
                accessibilityService.setAutoOffsetEnabled(true)

                // Update UI with the new calculated value
                val newOffset = accessibilityService.getOverlayOffset()
                updateOffsetSlider(newOffset)
                updateOffsetInputField(newOffset)

                Toast.makeText(this, getString(R.string.main_auto_offset_reset, newOffset.toString()), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, getString(R.string.service_not_available), Toast.LENGTH_SHORT).show()
            }
        }

        // Setup enable accessibility button
        binding.enableAccessibilityButton.setOnClickListener {
            openAccessibilitySettings()
        }

        // Setup enable keyboard button
        binding.enableKeyboardButton.setOnClickListener {
            openKeyboardSettings()
        }

        binding.enableFileAccessButton.setOnClickListener {
            openFileAccessSettings()
        }

        // Setup logs link to show dialog
        binding.logsLink.setOnClickListener {
            showLogsDialog()
        }

        // Check initial accessibility status and sync UI
        updateStatusIndicators()
        syncUIWithAccessibilityService()
        updateSocketServerStatus()
        setupAccessibilityStateObserver()
        updateProductionModeUI()
        refreshTaskPromptUi()
    }

    override fun onDestroy() {
        unregisterTaskPromptStateReceiver()
        super.onDestroy()
        ConfigManager.getInstance(this).removeListener(this)
    }

    override fun onStart() {
        super.onStart()
        if (!::phoneHome.isInitialized) return
        registerInstallResultReceiver()
        registerSignatureConflictReceiver()
        registerTaskPromptStateReceiver()
    }

    override fun onResume() {
        super.onResume()
        if (!::phoneHome.isInitialized) return
        if (earth.plugin.android.PersonalTasks.enabled(this)) {
            startActivity(Intent(this, earth.plugin.android.PersonalModelActivity::class.java))
            finish()
            return
        }
        isTaskPromptVisible = true
        phoneHome.resume()
        taskLaunchCoordinator.recoverPending { message ->
            runOnUiThread { updateTaskPromptStatus(message, TaskPromptCardController.StatusKind.ERROR) }
        }
        // Update the status indicators when app resumes
        updateStatusIndicators()
        syncUIWithAccessibilityService()
        updateSocketServerStatus()
        updateProductionModeUI()
        refreshTaskPromptUi()
        syncTaskPromptPolling(immediate = true)
        consumePendingUpdateInstallResult()
        checkForUpdates()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == DeviceEnrollment.REQUEST_PERMISSION) refreshTaskPromptUi()
        if (requestCode == 21) taskPromptCardController.dictation.permission(grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::phoneHome.isInitialized) phoneHome.save(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        if (!::phoneHome.isInitialized) { super.onStop(); return }
        phoneHome.pause()
        taskPromptCardController.dictation.cancel()
        super.onStop()
        isTaskPromptVisible = false
        taskPromptPollHandler.removeCallbacks(taskDetailsRetryRunnable)
        unregisterTaskPromptStateReceiver()
        unregisterInstallResultReceiver()
        unregisterSignatureConflictReceiver()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Update keyboard warning when window regains focus (e.g., after IME picker closes)
        if (hasFocus && ::phoneHome.isInitialized) {
            updateKeyboardWarningBanner()
        }
    }

    private fun updateProductionModeUI() {
        val configManager = ConfigManager.getInstance(this)
        if (configManager.productionMode) {
            binding.layoutStandardUi.visibility = View.GONE
            binding.layoutProductionMode.visibility = View.VISIBLE
            binding.textProductionDeviceId.text = getString(R.string.main_device_id_value, configManager.deviceID)
        } else {
            binding.layoutStandardUi.visibility = View.VISIBLE
            binding.layoutProductionMode.visibility = View.GONE
        }
        syncUpdateBannerVisibility()
        attachTaskPromptCardToActiveContainer()
        refreshTaskPromptUi()
    }

    private fun attachTaskPromptCardToActiveContainer() {
        val container =
            if (ConfigManager.getInstance(this).productionMode) {
                binding.taskPromptContainerProduction
            } else {
                binding.taskPromptContainerStandard
            }
        taskPromptCardController.attachTo(container)
    }

    private fun refreshTaskPromptUi() {
        val configManager = ConfigManager.getInstance(this)
        val signedIn = earth.plugin.android.PluginJobClient.isSignedIn(this)
        val activeTask = configManager.activePortalTask
        val blocking = activeTask?.let { PortalTaskTracking.isBlockingStatus(it.lastStatus) } == true
        if (activeTask?.taskId != activeTaskDetails?.taskId) activeTaskDetails = null

        binding.taskPromptContainerStandard.visibility = if (configManager.productionMode) View.GONE else View.VISIBLE
        binding.taskPromptContainerProduction.visibility = if (configManager.productionMode) View.VISIBLE else View.GONE
        taskPromptCardController.setVisible(true)
        taskPromptCardController.setHistoryEnabled(signedIn)
        taskPromptCardController.setReturnToPortalChecked(configManager.taskPromptReturnToPortal)
        taskPromptCardController.setSubmitting(isTaskPromptSubmitting)
        enrollment.refresh()
        taskPromptCardController.setTaskState(activeTask?.let {
            buildTaskStateViewModel(it, activeTaskDetails, signedIn && blocking)
        })
        if (activeTask != null && signedIn && PortalTaskTracking.isTerminalStatus(activeTask.lastStatus)
            && activeTaskDetails?.taskId != activeTask.taskId) loadTerminalTaskDetails(activeTask)
        renderTaskPromptStatus()
        syncTaskPromptPolling()
    }

    private fun submitTaskPrompt(draft: PortalTaskDraft) {
        val configManager = ConfigManager.getInstance(this)
        if (!earth.plugin.android.PluginJobClient.isSignedIn(this)) {
            startActivity(Intent(this, earth.plugin.android.VoiceSettingsActivity::class.java)
                .putExtra("signIn", true))
            return
        }

        isTaskPromptSubmitting = true
        taskPromptCardController.setSubmitting(true)
        updateTaskPromptStatus(null)

        taskLaunchCoordinator.submitInteractive(draft) { result ->
            runOnUiThread {
                isTaskPromptSubmitting = false
                taskPromptCardController.setSubmitting(false)

                when (result) {
                    is PortalTaskLaunchCoordinator.Result.Success -> {
                        configManager.taskPromptMaxSteps = draft.settings.maxSteps
                        configManager.taskPromptReturnToPortal = draft.returnToPortalOnTerminal
                        activeTaskDetails = null
                        phoneHome.accepted(draft.agentId, result.agentId)
                        taskPromptCardController.applySettings(draft.settings)
                        taskPromptCardController.setReturnToPortalChecked(draft.returnToPortalOnTerminal)
                        updateTaskPromptStatus(
                            getString(R.string.task_prompt_started),
                            TaskPromptCardController.StatusKind.SUCCESS,
                        )
                        refreshTaskPromptUi()
                        syncTaskPromptPolling(immediate = true)
                    }

                    PortalTaskLaunchCoordinator.Result.Busy -> {
                        updateTaskPromptStatus(getString(R.string.home_draft_waiting))
                        refreshTaskPromptUi()
                    }

                    is PortalTaskLaunchCoordinator.Result.Error -> {
                        if (result.requiresSignIn && isTaskPromptVisible) {
                            startActivity(Intent(this, earth.plugin.android.VoiceSettingsActivity::class.java)
                                .putExtra("signIn", true))
                        }
                        updateTaskPromptStatus(
                            result.message,
                            TaskPromptCardController.StatusKind.ERROR,
                        )
                        refreshTaskPromptUi()
                    }
                }
            }
        }
    }

    private fun cancelActiveTask() {
        val configManager = ConfigManager.getInstance(this)
        val activeTask = configManager.activePortalTask ?: return
        if (!PortalTaskTracking.isBlockingStatus(activeTask.lastStatus) || isTaskPromptCancelInFlight) {
            return
        }

        isTaskPromptCancelInFlight = true
        val cancellingRecord =
            PortalTaskTracking.withUpdatedStatus(activeTask, PortalTaskTracking.STATUS_CANCELLING)
        configManager.saveActivePortalTask(cancellingRecord)
        PortalTaskStateMonitor.onCancelRequested(cancellingRecord.taskId)
        updateTaskPromptStatus(null)
        TaskPromptNotificationManager.showActiveTask(this, cancellingRecord)
        PortalTaskStateMonitor.reconcileActiveTask(immediate = true)
        refreshTaskPromptUi()

        jobs.cancel(cancellingRecord.taskId) { result ->
            runOnUiThread {
                isTaskPromptCancelInFlight = false
                when (result) {
                    PortalTaskCancelResult.Success,
                    PortalTaskCancelResult.AlreadyFinished -> {
                        refreshTaskPromptUi()
                        syncTaskPromptPolling(immediate = true)
                    }

                    is PortalTaskCancelResult.Error -> {
                        if (
                            PortalTaskTracking.shouldRestoreAfterFailedCancel(
                                configManager.activePortalTask,
                                activeTask.taskId,
                            )
                        ) {
                            configManager.saveActivePortalTask(activeTask)
                            TaskPromptNotificationManager.showActiveTask(this, activeTask)
                        }
                        updateTaskPromptStatus(
                            result.message,
                            TaskPromptCardController.StatusKind.ERROR,
                        )
                        refreshTaskPromptUi()
                    }
                }
            }
        }
    }

    private fun registerTaskPromptStateReceiver() {
        if (isTaskPromptStateReceiverRegistered) return
        val filter = IntentFilter(TaskPromptNotificationManager.ACTION_TASK_STATE_CHANGED)
        ContextCompat.registerReceiver(
            this,
            taskPromptStateReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        isTaskPromptStateReceiverRegistered = true
    }

    private fun unregisterTaskPromptStateReceiver() {
        if (!isTaskPromptStateReceiverRegistered) return
        try {
            unregisterReceiver(taskPromptStateReceiver)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to unregister task prompt receiver", e)
        } finally {
            isTaskPromptStateReceiverRegistered = false
        }
    }

    private fun handleTaskPromptStateChanged() {
        val activeTask = ConfigManager.getInstance(this).activePortalTask
        if (activeTask == null ||
            activeTask.taskId != activeTaskDetails?.taskId ||
            !PortalTaskTracking.isTerminalStatus(activeTask.lastStatus)
        ) {
            activeTaskDetails = null
        }
        refreshTaskPromptUi()
        phoneHome.taskChanged(activeTask?.lastStatus)
        // The broadcast follows a fresh poll; polling again immediately would loop.
        syncTaskPromptPolling()
    }

    private fun syncTaskPromptPolling(immediate: Boolean = false) {
        val activeTask = ConfigManager.getInstance(this).activePortalTask
        if (!isTaskPromptVisible || activeTask == null) {
            return
        }

        PortalTaskStateMonitor.initialize(this)
        PortalTaskStateMonitor.reconcileActiveTask(immediate = immediate)
    }

    private fun loadTerminalTaskDetails(
        record: PortalActiveTaskRecord,
    ) {
        if (isTaskPromptDetailsRequestInFlight) {
            return
        }

        if (activeTaskDetails?.taskId == record.taskId) {
            refreshTaskPromptUi()
            return
        }

        val fingerprint = record.taskId
        val connectionEpoch = ConnectionStateManager.connectedEpoch
        val retryDelayMs = taskDetailsRetryGate.remainingDelayMs(
            record.taskId,
            fingerprint,
            connectionEpoch,
            SystemClock.elapsedRealtime(),
        )
        if (retryDelayMs > 0L) {
            taskPromptPollHandler.removeCallbacks(taskDetailsRetryRunnable)
            if (isTaskPromptVisible) {
                taskPromptPollHandler.postDelayed(taskDetailsRetryRunnable, retryDelayMs)
            }
            return
        }

        isTaskPromptDetailsRequestInFlight = true
        jobs.details(record.taskId) { result ->
            runOnUiThread {
                isTaskPromptDetailsRequestInFlight = false
                val configManager = ConfigManager.getInstance(this)
                val currentRecord = configManager.activePortalTask ?: record
                if (currentRecord.taskId != record.taskId) {
                    refreshTaskPromptUi()
                    return@runOnUiThread
                }

                when (result) {
                    is PortalTaskDetailsResult.Success -> {
                        taskDetailsRetryGate.reset()
                        activeTaskDetails = result.value
                        var finalRecord = currentRecord
                        if (result.value.status.isNotBlank() && result.value.status != currentRecord.lastStatus) {
                            finalRecord = PortalTaskTracking.withUpdatedStatus(
                                currentRecord,
                                result.value.status,
                            )
                            configManager.saveActivePortalTask(finalRecord)
                        }
                        updateTaskPromptStatus(null)
                        TaskPromptNotificationManager.showTerminalTask(
                            context = this,
                            record = finalRecord,
                            details = result.value,
                            fallbackMessage = buildTerminalFallbackMessage(finalRecord, result.value),
                        )
                    }

                    is PortalTaskDetailsResult.Error -> {
                        taskDetailsRetryGate.onFailure(
                            record.taskId,
                            fingerprint,
                            connectionEpoch,
                            SystemClock.elapsedRealtime(),
                        )
                        activeTaskDetails = null
                        updateTaskPromptStatus(
                            result.message,
                            TaskPromptCardController.StatusKind.ERROR,
                        )
                        TaskPromptNotificationManager.showTerminalTask(
                            context = this,
                            record = currentRecord,
                            details = null,
                            fallbackMessage = buildTerminalFallbackMessage(currentRecord, null),
                        )
                    }
                }
                refreshTaskPromptUi()
            }
        }
    }

    private fun buildTaskStateViewModel(
        record: PortalActiveTaskRecord,
        details: PortalTaskDetails?,
        canCancel: Boolean,
    ): TaskPromptCardController.TaskStateViewModel {
        val promptPreview = details?.promptPreview?.ifBlank { null }
            ?: record.promptPreview.takeIf { it.isNotBlank() }
        val summary = buildTaskSummary(record.lastStatus, details)
        val statusKind = when (PortalTaskUiSupport.statusAppearance(record.lastStatus)) {
            PortalTaskStatusAppearance.SUCCESS -> TaskPromptCardController.StatusKind.SUCCESS
            PortalTaskStatusAppearance.ERROR -> TaskPromptCardController.StatusKind.ERROR
            PortalTaskStatusAppearance.INFO -> TaskPromptCardController.StatusKind.INFO
        }
        return TaskPromptCardController.TaskStateViewModel(
            taskId = record.taskId,
            statusLabel = PortalTaskUiSupport.statusLabel(this, record.lastStatus),
            statusKind = statusKind,
            promptPreview = promptPreview,
            summary = summary,
            isClickable = earth.plugin.android.PluginJobClient.isSignedIn(this) && record.taskId.isNotBlank(),
            canCancel = canCancel && record.lastStatus != PortalTaskTracking.STATUS_CANCELLING,
            cancelInFlight = isTaskPromptCancelInFlight ||
                record.lastStatus == PortalTaskTracking.STATUS_CANCELLING,
        )
    }

    private fun buildTaskSummary(status: String, details: PortalTaskDetails?): String? {
        return PortalTaskUiSupport.buildSummary(
            context = this,
            status = status,
            summary = details?.summary,
            steps = details?.steps,
        )
    }

    private fun buildTerminalFallbackMessage(
        record: PortalActiveTaskRecord,
        details: PortalTaskDetails?,
    ): String {
        return buildTaskSummary(record.lastStatus, details)
            ?: when (record.lastStatus) {
                PortalTaskTracking.STATUS_COMPLETED -> getString(R.string.task_prompt_completed_generic)
                PortalTaskTracking.STATUS_FAILED -> getString(R.string.task_prompt_failed_generic)
                PortalTaskTracking.STATUS_CANCELLED -> getString(R.string.task_prompt_cancelled_generic)
                else -> getString(R.string.task_prompt_timeout_stopped)
            }
    }

    private fun openTaskHistory() {
        startActivity(TaskHistoryActivity.createIntent(this))
    }

    private fun openTaskDetails(taskId: String) {
        if (taskId.isBlank()) return
        startActivity(TaskDetailsActivity.createIntent(this, taskId))
    }

    private fun updateTaskPromptStatus(
        message: String?,
        kind: TaskPromptCardController.StatusKind = TaskPromptCardController.StatusKind.INFO,
    ) {
        taskPromptStatusMessage = message
        taskPromptStatusKind = kind
        renderTaskPromptStatus()
    }

    private fun renderTaskPromptStatus() {
        if (taskPromptStatusMessage.isNullOrBlank()) {
            taskPromptCardController.clearStatus()
        } else {
            taskPromptCardController.showStatus(taskPromptStatusMessage, taskPromptStatusKind)
        }
    }

    private fun showInstallSnackbar(message: String, success: Boolean) {
        val snackbar = Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG)
        if (!success) {
            snackbar.setBackgroundTint(ContextCompat.getColor(this, R.color.plugin_portal_destructive))
        }
        val textView = snackbar.view.findViewById<TextView>(
            com.google.android.material.R.id.snackbar_text
        )
        textView.maxLines = 4
        textView.ellipsize = null
        textView.isSingleLine = false
        snackbar.show()
    }

    private fun registerInstallResultReceiver() {
        if (isInstallReceiverRegistered) return
        val filter = IntentFilter(ApiHandler.ACTION_INSTALL_RESULT)
        ContextCompat.registerReceiver(
            this,
            installResultReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        isInstallReceiverRegistered = true
    }

    private fun unregisterInstallResultReceiver() {
        if (!isInstallReceiverRegistered) return
        try {
            unregisterReceiver(installResultReceiver)
        } catch (e: Exception) {
            Log.w("MainActivity", "Failed to unregister install receiver", e)
        } finally {
            isInstallReceiverRegistered = false
        }
    }

    private fun registerSignatureConflictReceiver() {
        if (isSignatureConflictReceiverRegistered) return
        ContextCompat.registerReceiver(
            this,
            signatureConflictReceiver,
            IntentFilter(UpdateInstallReceiver.ACTION_SIGNATURE_CONFLICT),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        isSignatureConflictReceiverRegistered = true
    }

    private fun unregisterSignatureConflictReceiver() {
        if (!isSignatureConflictReceiverRegistered) return
        try {
            unregisterReceiver(signatureConflictReceiver)
        } catch (e: Exception) {
            Log.w("MainActivity", "Failed to unregister update receiver", e)
        } finally {
            isSignatureConflictReceiverRegistered = false
        }
    }

    private fun checkForUpdates() {
        if (UpdateChecker.isUpdateInstallInProgress()) {
            showUpdateInProgressState()
            return
        }
        UpdateChecker.checkOnStartupIfNeeded(this) { result ->
            if (isFinishing || isDestroyed) return@checkOnStartupIfNeeded
            when (result) {
                is UpdateCheckResult.Available -> showUpdateBanner(result.info)
                UpdateCheckResult.UpToDate,
                is UpdateCheckResult.Failed,
                -> hideUpdateBanner()
            }
        }
    }

    private fun showUpdateBanner(info: UpdateInfo) {
        pendingUpdateInfo = info
        val message = getString(R.string.update_available_version, info.latestVersion)
        binding.updateBannerText.text = message
        binding.updateBannerTextProduction.text = message
        if (UpdateChecker.isUpdateInstallInProgress()) {
            showUpdateInProgressState()
        } else {
            resetUpdateBannerButton()
        }
        syncUpdateBannerVisibility()
    }

    private fun hideUpdateBanner() {
        pendingUpdateInfo = null
        binding.updateBanner.visibility = View.GONE
        binding.updateBannerProduction.visibility = View.GONE
        resetUpdateBannerButton()
    }

    private fun syncUpdateBannerVisibility() {
        if (!::binding.isInitialized) return
        val showUpdate = pendingUpdateInfo != null
        val productionMode = ConfigManager.getInstance(this).productionMode
        binding.updateBanner.visibility =
            if (showUpdate && !productionMode) View.VISIBLE else View.GONE
        binding.updateBannerProduction.visibility =
            if (showUpdate && productionMode) View.VISIBLE else View.GONE
    }

    private fun triggerUpdate(info: UpdateInfo) {
        if (UpdateChecker.isUpdateInstallInProgress()) {
            showUpdateInProgressState()
            return
        }
        if (!packageManager.canRequestPackageInstalls()) {
            showInstallPermissionDialogForUpdate()
            return
        }

        showUpdateInProgressState()
        UpdateChecker.downloadAndInstall(
            context = this,
            updateInfo = info,
            onProgress = { percent ->
                if (isFinishing || isDestroyed) return@downloadAndInstall
                setUpdateButtonsText(getString(R.string.update_downloading_percent, percent))
            },
            onError = { message ->
                if (isFinishing || isDestroyed) return@downloadAndInstall
                resetUpdateBannerButton()
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            },
        )
    }

    private fun resetUpdateBannerButton() {
        if (::binding.isInitialized) {
            setUpdateButtonsEnabled(true)
            setUpdateButtonsText(getString(R.string.update_now))
        }
    }

    private fun showUpdateInProgressState() {
        if (!::binding.isInitialized) return
        setUpdateButtonsEnabled(false)
        setUpdateButtonsText(getString(R.string.update_downloading))
    }

    private fun setUpdateButtonsEnabled(enabled: Boolean) {
        binding.btnUpdate.isEnabled = enabled
        binding.btnUpdateProduction.isEnabled = enabled
    }

    private fun setUpdateButtonsText(text: CharSequence) {
        binding.btnUpdate.text = text
        binding.btnUpdateProduction.text = text
    }

    private fun consumePendingUpdateInstallResult() {
        when (val result = UpdateChecker.pendingInstallResult) {
            is InstallResult.Done -> {
                UpdateChecker.pendingInstallResult = null
                resetUpdateBannerButton()
                if (result.success) hideUpdateBanner()
                showInstallSnackbar(result.message, result.success)
            }
            is InstallResult.SignatureConflict -> {
                UpdateChecker.pendingInstallResult = null
                showSignatureConflictDialog(result.apkSavedToDownloads, result.apkUrl)
            }
            null -> Unit
        }
    }

    private fun showInstallPermissionDialogForUpdate() {
        AlertDialog.Builder(this)
            .setTitle(R.string.update_install_permission_title)
            .setMessage(R.string.update_install_permission_message)
            .setPositiveButton(R.string.update_open_install_settings) { _, _ ->
                UpdateChecker.openInstallPermissionSettings(this)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showSignatureConflictDialog(apkSavedToDownloads: Boolean, apkUrl: String?) {
        resetUpdateBannerButton()
        val builder = AlertDialog.Builder(this)
            .setTitle(R.string.update_requires_reinstall)
            .setNegativeButton(R.string.cancel, null)

        if (apkSavedToDownloads) {
            builder
                .setMessage(R.string.update_signature_mismatch_message)
                .setPositiveButton(R.string.update_uninstall) { _, _ ->
                    UpdateChecker.openAppDetailsSettings(this)
                }
        } else {
            builder.setMessage(R.string.update_signature_mismatch_save_failed_message)
            if (!apkUrl.isNullOrBlank()) {
                builder.setPositiveButton(R.string.update_download_apk) { _, _ ->
                    openUpdateApkUrl(apkUrl)
                }
            } else {
                builder.setPositiveButton(android.R.string.ok, null)
            }
        }

        builder.show()
    }

    private fun openUpdateApkUrl(apkUrl: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(apkUrl)))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.update_open_download_failed, Toast.LENGTH_LONG).show()
        }
    }

    override fun onOverlayVisibilityChanged(visible: Boolean) {
        runOnUiThread {
            binding.toggleOverlay.isChecked = visible
        }
    }

    override fun onOverlayOffsetChanged(offset: Int) {
        runOnUiThread {
            if (!isProgrammaticUpdate) {
                isProgrammaticUpdate = true
                binding.offsetSlider.progress = offset - MIN_OFFSET
                binding.offsetValueDisplay.setText(offset.toString())
                isProgrammaticUpdate = false
            }
        }
    }

    override fun onSocketServerEnabledChanged(enabled: Boolean) {
        // No-op or update UI if needed
    }

    override fun onSocketServerPortChanged(port: Int) {
        // No-op or update UI if needed
    }

    override fun onProductionModeChanged(enabled: Boolean) {
        runOnUiThread {
            updateProductionModeUI()
        }
    }

    private fun setupNetworkInfo() {
        val configManager = ConfigManager.getInstance(this)

        binding.authTokenText.text = configManager.authToken

        binding.btnCopyToken.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = android.content.ClipData.newPlainText("Auth Token", configManager.authToken)
            clipboard.setPrimaryClip(clip)
            Toast.makeText(this, getString(R.string.main_token_copied), Toast.LENGTH_SHORT).show()
        }

        binding.deviceIpText.text = getIpAddress() ?: getString(R.string.main_ip_unavailable)
    }

    private fun getIpAddress(): String? {
        try {
            val interfaces = java.net.NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val networkInterface = interfaces.nextElement()
                val addresses = networkInterface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (!address.isLoopbackAddress && address is java.net.Inet4Address)
                        return address.hostAddress
                }
            }
        } catch (e: Exception) {
            Log.e("MainActivity", "Error getting IP: ${e.message}")
        }
        return null
    }

    private fun updateStatusIndicators() {
        updateAccessibilityStatusIndicator()
        updateKeyboardWarningBanner()
        updateFileAccessBanner()
    }

    private fun syncUIWithAccessibilityService() {
        val accessibilityService = MobilerunAccessibilityService.getInstance()
        if (accessibilityService != null) {
            // Sync overlay toggle
            binding.toggleOverlay.isChecked = accessibilityService.isOverlayVisible()

            // Sync offset controls - show actual applied offset
            val displayOffset = accessibilityService.getOverlayOffset()
            updateOffsetSlider(displayOffset)
            updateOffsetInputField(displayOffset)
        }
    }

    private fun setupOffsetSlider() {
        // Initialize the slider with the new range
        binding.offsetSlider.max = SLIDER_RANGE

        // Get initial value from service if available, otherwise use default
        val accessibilityService = MobilerunAccessibilityService.getInstance()
        val initialOffset = accessibilityService?.getOverlayOffset() ?: DEFAULT_OFFSET

        // Convert the initial offset to slider position
        val initialSliderPosition = initialOffset - MIN_OFFSET
        binding.offsetSlider.progress = initialSliderPosition

        // Set listener for slider changes
        binding.offsetSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                // Convert slider position back to actual offset value (range -256 to +256)
                val offsetValue = progress + MIN_OFFSET

                // Update input field to match slider (only when user is sliding)
                if (fromUser) {
                    updateOffsetInputField(offsetValue)
                    updateOverlayOffset(offsetValue)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                // Not needed
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                // Final update when user stops sliding
                val offsetValue = seekBar?.progress?.plus(MIN_OFFSET) ?: DEFAULT_OFFSET
                updateOverlayOffset(offsetValue)
            }
        })
    }

    private fun setupOffsetInput() {
        // Get initial value from service if available, otherwise use default
        val accessibilityService = MobilerunAccessibilityService.getInstance()
        val initialOffset = accessibilityService?.getOverlayOffset() ?: DEFAULT_OFFSET

        // Set initial value
        isProgrammaticUpdate = true
        binding.offsetValueDisplay.setText(initialOffset.toString())
        isProgrammaticUpdate = false

        // Apply on enter key
        binding.offsetValueDisplay.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                applyInputOffset()
                true
            } else {
                false
            }
        }

        // Input validation and auto-apply
        binding.offsetValueDisplay.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) {
                // Skip processing if this is a programmatic update
                if (isProgrammaticUpdate) return

                try {
                    val value = s.toString().toIntOrNull()
                    if (value != null) {
                        if (value !in MIN_OFFSET..MAX_OFFSET) {
                            binding.offsetValueInputLayout.error =
                                getString(R.string.main_offset_out_of_range, MIN_OFFSET, MAX_OFFSET)
                        } else {
                            binding.offsetValueInputLayout.error = null
                            // Auto-apply if value is valid and complete
                            if (s.toString().length > 1 || (s.toString().length == 1 && !s.toString()
                                    .startsWith("-"))
                            ) {
                                applyInputOffset()
                            }
                        }
                    } else if (s.toString().isNotEmpty() && s.toString() != "-") {
                        binding.offsetValueInputLayout.error = getString(R.string.main_invalid_number)
                    } else {
                        binding.offsetValueInputLayout.error = null
                    }
                } catch (e: Exception) {
                    binding.offsetValueInputLayout.error = getString(R.string.main_invalid_number)
                }
            }
        })
    }

    private fun applyInputOffset() {
        try {
            val inputText = binding.offsetValueDisplay.text.toString()
            val offsetValue = inputText.toIntOrNull()

            if (offsetValue != null) {
                // Ensure the value is within bounds
                val boundedValue = offsetValue.coerceIn(MIN_OFFSET, MAX_OFFSET)

                if (boundedValue != offsetValue) {
                    // Update input if we had to bound the value
                    isProgrammaticUpdate = true
                    binding.offsetValueDisplay.setText(boundedValue.toString())
                    isProgrammaticUpdate = false
                    Toast.makeText(this, getString(R.string.main_value_adjusted), Toast.LENGTH_SHORT).show()
                }

                // Update slider to match and apply the offset
                val sliderPosition = boundedValue - MIN_OFFSET
                binding.offsetSlider.progress = sliderPosition
                updateOverlayOffset(boundedValue)
            } else {
                // Invalid input
                Toast.makeText(this, getString(R.string.main_valid_number), Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Log.e("PLUGIN_MAIN", "Error applying input offset: ${e.message}")
            Toast.makeText(this, getString(R.string.main_error_detail, e.message), Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateOffsetSlider(currentOffset: Int) {
        // Ensure the offset is within our new bounds
        val boundedOffset = currentOffset.coerceIn(MIN_OFFSET, MAX_OFFSET)

        // Update the slider to match the current offset from the service
        val sliderPosition = boundedOffset - MIN_OFFSET
        binding.offsetSlider.progress = sliderPosition
    }

    private fun updateOffsetInputField(currentOffset: Int) {
        // Set flag to prevent TextWatcher from triggering
        isProgrammaticUpdate = true

        // Update the text input to match the current offset
        binding.offsetValueDisplay.setText(currentOffset.toString())

        // Reset flag
        isProgrammaticUpdate = false
    }

    private fun updateOverlayOffset(offsetValue: Int) {
        try {
            val accessibilityService = MobilerunAccessibilityService.getInstance()
            if (accessibilityService != null) {
                val success = accessibilityService.setOverlayOffset(offsetValue)
                if (success) {
                    Log.d("PLUGIN_MAIN", "Offset updated successfully: $offsetValue")
                } else {
                    Log.e("PLUGIN_MAIN", "Failed to update offset: $offsetValue")
                }
            } else {
                Log.e("PLUGIN_MAIN", "Accessibility service not available for offset update")
            }
        } catch (e: Exception) {
            Log.e("PLUGIN_MAIN", "Error updating offset: ${e.message}")
        }
    }

    private fun fetchElementData() {
        try {
            // Use ContentProvider to get combined state (a11y tree + phone state)
            val uri = Uri.parse("content://${packageName}/state")

            val cursor = contentResolver.query(
                uri,
                null,
                null,
                null,
                null
            )

            cursor?.use {
                if (it.moveToFirst()) {
                    val result = it.getString(0)
                    val jsonResponse = JSONObject(result)

                    if (jsonResponse.getString("status") == "success") {
                        val data = jsonResponse.getString("result")
                        responseText = data
                        Toast.makeText(
                            this,
                            getString(R.string.main_state_received),
                            Toast.LENGTH_SHORT
                        ).show()

                        Log.d(
                            "PLUGIN_MAIN",
                            "Combined state data received: ${
                                data.take(100.coerceAtMost(data.length))
                            }...",
                        )
                    } else {
                        val error = jsonResponse.getString("error")
                        responseText = getString(R.string.main_error_detail, error)
                        Toast.makeText(this, getString(R.string.main_error_detail, error), Toast.LENGTH_SHORT).show()
                    }
                }
            }

        } catch (e: Exception) {
            Log.e("PLUGIN_MAIN", "Error fetching combined state data: ${e.message}")
            Toast.makeText(this, getString(R.string.main_error_fetch, e.message), Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleOverlayVisibility(visible: Boolean) {
        try {
            val accessibilityService = MobilerunAccessibilityService.getInstance()
            if (accessibilityService != null) {
                val success = accessibilityService.setOverlayVisible(visible)
                if (success) {
                    Log.d("PLUGIN_MAIN", "Overlay visibility toggled to: $visible")
                } else {
                    Log.e("PLUGIN_MAIN", "Failed to toggle overlay visibility")
                }
            } else {
                Log.e("PLUGIN_MAIN", "Accessibility service not available for overlay toggle")
            }
        } catch (e: Exception) {
            Log.e("PLUGIN_MAIN", "Error toggling overlay: ${e.message}")
        }
    }

    private fun setupAccessibilityStateObserver() {
        MobilerunAccessibilityService.isConnected.observe(this) {
            refreshTaskPromptUi()
            updateStatusIndicators()
            syncUIWithAccessibilityService()
            updateSocketServerStatus()
        }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        return MobilerunAccessibilityService.getInstance() != null
    }

    private fun updateAccessibilityStatusIndicator() {
        val isEnabled = isAccessibilityServiceEnabled()

        if (isEnabled) {
            // Show enabled card, hide banner
            // TODO add ext functions, makeVisible, makeInvisible, makeVisibleIf, makeVisibleIfElse etc.
            binding.accessibilityStatusEnabled.visibility = View.VISIBLE
            binding.accessibilityBanner.visibility = View.GONE
        } else {
            // Show banner, hide enabled card
            binding.accessibilityStatusEnabled.visibility = View.GONE
            binding.accessibilityBanner.visibility = View.VISIBLE
        }
    }

    // Update keyboard warning banner visibility
    private fun updateKeyboardWarningBanner() {
        val isKeyboardSelected = isKeyboardSelected()
        val isAccessibilityEnabled = isAccessibilityServiceEnabled()
        val oneDp = (resources.displayMetrics.density + 0.5f).toInt()

        // Keep keyboard switching accessible from the main screen whenever the app is
        // functional via accessibility or Plugin Keyboard is currently selected.
        if (isAccessibilityEnabled || isKeyboardSelected) {
            val bannerBackgroundColor = ContextCompat.getColor(
                this,
                if (isKeyboardSelected) R.color.background_card else R.color.alert_warning_bg
            )
            val bannerStrokeColor = ContextCompat.getColor(this, R.color.stroke_gray)
            val buttonBackgroundColor = ContextCompat.getColor(
                this,
                if (isKeyboardSelected) android.R.color.transparent else R.color.alert_warning_button
            )
            val buttonTextColor = ContextCompat.getColor(
                this,
                if (isKeyboardSelected) R.color.status_success else R.color.text_white
            )

            binding.keyboardWarningBanner.setCardBackgroundColor(bannerBackgroundColor)
            binding.keyboardWarningBanner.strokeWidth = if (isKeyboardSelected) oneDp else 0
            binding.keyboardWarningBanner.setStrokeColor(bannerStrokeColor)
            binding.enableKeyboardButton.setBackgroundTintList(
                android.content.res.ColorStateList.valueOf(buttonBackgroundColor)
            )
            binding.enableKeyboardButton.setTextColor(buttonTextColor)
            if (isKeyboardSelected) {
                binding.keyboardWarningText.maxLines = 1
                binding.keyboardWarningText.ellipsize = android.text.TextUtils.TruncateAt.END
            } else {
                binding.keyboardWarningText.maxLines = Int.MAX_VALUE
                binding.keyboardWarningText.ellipsize = null
            }
            binding.keyboardWarningText.text = getString(
                if (isKeyboardSelected) R.string.keyboard_enabled_message
                else R.string.keyboard_not_enabled_warning
            )
            binding.enableKeyboardButton.text = getString(
                if (isKeyboardSelected) R.string.switch_keyboard
                else R.string.select_keyboard
            )
            binding.keyboardWarningIcon.setImageResource(
                if (isKeyboardSelected) R.drawable.circle_check else R.drawable.info
            )
            binding.keyboardWarningIcon.imageTintList = if (isKeyboardSelected) {
                null
            } else {
                android.content.res.ColorStateList.valueOf(
                    ContextCompat.getColor(this, R.color.plugin_portal_warning)
                )
            }
            binding.keyboardWarningBanner.visibility = View.VISIBLE
        } else {
            binding.keyboardWarningBanner.visibility = View.GONE
        }
    }

    private fun updateFileAccessBanner() {
        when {
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R -> {
                binding.fileAccessBannerText.setText(R.string.file_access_requires_android_11)
                binding.enableFileAccessButton.visibility = View.GONE
                binding.fileAccessBanner.visibility = View.VISIBLE
            }

            !android.os.Environment.isExternalStorageManager() -> {
                binding.fileAccessBannerText.setText(R.string.file_access_not_granted)
                binding.enableFileAccessButton.visibility = View.VISIBLE
                binding.fileAccessBanner.visibility = View.VISIBLE
            }

            else -> {
                binding.fileAccessBanner.visibility = View.GONE
            }
        }
    }

    private fun openFileAccessSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            Toast.makeText(this, R.string.file_access_requires_android_11, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                "package:$packageName".toUri()
            )
            startActivity(intent)
        } catch (e: Exception) {
            Log.e("MainActivity", "Error opening file access settings: ${e.message}")
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            } catch (_: Exception) {
                Toast.makeText(this, getString(R.string.main_file_access_settings_error), Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Check if MobilerunKeyboardIME is selected as the active input method
    private fun isKeyboardSelected(): Boolean {
        return MobilerunKeyboardIME.isSelected(this)
    }

    // Open keyboard/input method settings
    private fun openKeyboardSettings() {
        if (!isKeyboardEnabled()) {
            openInputMethodSettings(R.string.keyboard_enable_settings_help)
            return
        }

        if (hasAlternativeEnabledKeyboard() && showInputMethodPicker()) {
            return
        }

        openInputMethodSettings(R.string.keyboard_switch_settings_help)
    }

    // Check if MobilerunKeyboardIME is enabled (in the list of available keyboards)
    private fun isKeyboardEnabled(): Boolean {
        return try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            val enabledInputMethods = imm.enabledInputMethodList

            enabledInputMethods.any {
                it.packageName == packageName && it.serviceName.contains("MobilerunKeyboardIME")
            }
        } catch (e: Exception) {
            Log.e("MainActivity", "Error checking keyboard enabled status: ${e.message}")
            false
        }
    }

    private fun hasAlternativeEnabledKeyboard(): Boolean {
        return try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.enabledInputMethodList.size > 1
        } catch (e: Exception) {
            Log.e("MainActivity", "Error checking enabled keyboard count: ${e.message}")
            false
        }
    }

    private fun showInputMethodPicker(): Boolean {
        return try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
            true
        } catch (e: Exception) {
            Log.e("MainActivity", "Error showing IME picker: ${e.message}")
            false
        }
    }

    // Open input method settings
    private fun openInputMethodSettings(messageResId: Int) {
        try {
            val intent = Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)
            startActivity(intent)
            Toast.makeText(
                this,
                getString(messageResId),
                Toast.LENGTH_LONG
            ).show()
        } catch (e: Exception) {
            Log.e("MainActivity", "Error opening keyboard settings: ${e.message}")
            Toast.makeText(
                this,
                getString(R.string.main_keyboard_settings_error),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    // Open accessibility settings to enable the service
    private fun openAccessibilitySettings() = DeviceEnrollment.openAccessibility(this)

    private fun updateSocketServerStatus() {
        try {
            val accessibilityService = MobilerunAccessibilityService.getInstance()
            if (accessibilityService != null) {
                val status = accessibilityService.getSocketServerStatus()
                binding.socketServerStatus.text = status
                binding.socketServerStatus.setTextColor(ContextCompat.getColor(this, R.color.plugin_portal_success))
            } else {
                binding.socketServerStatus.text = getString(R.string.service_not_available)
            }
        } catch (e: Exception) {
            Log.e("PLUGIN_MAIN", "Error updating socket server status: ${e.message}")
            binding.socketServerStatus.text = getString(R.string.main_error)
        }
    }

    private fun updateAdbForwardCommand() {
        try {
            val accessibilityService = MobilerunAccessibilityService.getInstance()
            if (accessibilityService != null) {
                val command = accessibilityService.getAdbForwardCommand()
                binding.adbForwardCommand.text = command
            } else {
                val configManager = ConfigManager.getInstance(this)
                val port = configManager.socketServerPort
                binding.adbForwardCommand.text = "adb forward tcp:$port tcp:$port"
            }
        } catch (e: Exception) {
            Log.e("PLUGIN_MAIN", "Error updating ADB forward command: ${e.message}")
            binding.adbForwardCommand.text = getString(R.string.main_error)
        }
    }

    private fun setupEndpointsCollapsible() {
        binding.endpointsHeader.setOnClickListener {
            isEndpointsExpanded = !isEndpointsExpanded

            if (isEndpointsExpanded) {
                binding.endpointsContent.visibility = View.VISIBLE
                binding.endpointsArrow.rotation = 90f
            } else {
                binding.endpointsContent.visibility = View.GONE
                binding.endpointsArrow.rotation = 0f
            }
        }
    }

    private fun setAppVersion() {
        try {
            val packageInfo = packageManager.getPackageInfo(packageName, 0)
            val version = packageInfo.versionName
            binding.versionText.text = getString(R.string.main_version, version)
        } catch (e: Exception) {
            Log.e("PLUGIN_MAIN", "Error getting app version: ${e.message}")
            binding.versionText.text = getString(R.string.main_version, getString(R.string.dashboard_not_available))
        }
    }

    private fun showLogsDialog() {
        try {
            // Create a scrollable TextView for the logs
            val scrollView = androidx.core.widget.NestedScrollView(this)
            val textView = TextView(this).apply {
                text = responseText.ifEmpty { getString(R.string.main_no_logs) }
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.plugin_portal_foreground))
                setPadding(40, 40, 40, 40)
                setTextIsSelectable(true)
            }
            scrollView.addView(textView)

            AlertDialog.Builder(this)
                .setTitle(R.string.main_response_logs)
                .setView(scrollView)
                .setPositiveButton(R.string.main_close) { dialog, _ ->
                    dialog.dismiss()
                }
                .setNeutralButton(R.string.main_copy) { _, _ ->
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = android.content.ClipData.newPlainText(getString(R.string.main_response_logs), responseText)
                    clipboard.setPrimaryClip(clip)
                    Toast.makeText(this, getString(R.string.main_logs_copied), Toast.LENGTH_SHORT).show()
                }
                .create()
                .apply {
                    window?.setBackgroundDrawableResource(android.R.color.background_dark)
                }
                .show()
        } catch (e: Exception) {
            Log.e("PLUGIN_MAIN", "Error showing logs dialog: ${e.message}")
            Toast.makeText(this, getString(R.string.main_logs_show_error, e.message), Toast.LENGTH_SHORT).show()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

}
