package earth.plugin.portal.taskprompt

import android.content.Context
import earth.plugin.android.PluginJobClient
import earth.plugin.portal.R
import earth.plugin.portal.config.ConfigManager

class PortalTaskLaunchCoordinator(
    context: Context,
    private val jobs: PluginJobClient = PluginJobClient(context),
) {
    sealed class Result {
        data class Success(val record: PortalActiveTaskRecord, val agentId: String) : Result()
        data class Error(val message: String, val requiresSignIn: Boolean = false) : Result()
        object Busy : Result()
    }

    private val appContext = context.applicationContext
    private val configManager = ConfigManager.getInstance(appContext)

    /** Both foreground Submit and an assistant final enter here. */
    fun submitInteractive(draft: PortalTaskDraft, onComplete: (Result) -> Unit) {
        if (draft.prompt.isBlank()) {
            onComplete(Result.Error(appContext.getString(R.string.task_prompt_required)))
            return
        }
        launchPrompt(
            prompt = draft.prompt.trim(),
            settings = draft.settings,
            broadcastTaskStateChanged = true,
            metadata = PortalTaskLaunchMetadata(returnToPortalOnTerminal = draft.returnToPortalOnTerminal),
            memoryNamespace = draft.memoryNamespace,
            agentId = draft.agentId,
            onComplete = onComplete,
        )
    }

    fun launchPrompt(
        prompt: String,
        settings: PortalTaskSettings,
        broadcastTaskStateChanged: Boolean,
        metadata: PortalTaskLaunchMetadata = PortalTaskLaunchMetadata(),
        skipBusyCheck: Boolean = false,
        memoryNamespace: String? = null,
        agentId: String? = null,
        onComplete: (Result) -> Unit,
    ) {
        if (!admissionInFlight.compareAndSet(false, true)) {
            onComplete(Result.Busy)
            return
        }
        val draft = PortalTaskDraft(
            prompt = prompt,
            settings = settings,
            returnToPortalOnTerminal = metadata.returnToPortalOnTerminal,
            memoryNamespace = memoryNamespace,
            agentId = agentId,
        )
        fun finish(outcome: Result) {
            admissionInFlight.set(false)
            onComplete(outcome)
        }

        fun submit() {
            try {
                jobs.launch(draft, metadata.triggerRuleId) { result ->
                    val outcome = try { recordResult(draft, metadata, broadcastTaskStateChanged, result) }
                    catch (e: Exception) { Result.Error(e.localizedMessage ?: "Open Plugin to recover this task.") }
                    finish(outcome)
                }
            } catch (e: RuntimeException) {
                admissionInFlight.set(false)
                throw e
            }
        }

        val active = configManager.activePortalTask
        if (skipBusyCheck || active == null || !PortalTaskTracking.isBlockingStatus(active.lastStatus)) {
            submit()
            return
        }
        jobs.details(active.taskId) { result ->
            val details = (result as? PortalTaskDetailsResult.Success)?.value
            if (details == null || details.taskId != active.taskId || !PortalTaskTracking.isTerminalStatus(details.status)) {
                finish(Result.Busy)
                return@details
            }
            PortalTaskStateMonitor.reconcileTerminalReceipt(appContext, active, details.status) { released ->
                if (released) submit() else finish(Result.Busy)
            }
        }
    }

    fun recoverPending(onError: (String) -> Unit) {
        if (!admissionInFlight.compareAndSet(false, true)) return
        jobs.recover({ configManager.activePortalTask?.taskId }, { draft, trigger, result ->
            val outcome = recordResult(draft, PortalTaskLaunchMetadata(trigger, draft.returnToPortalOnTerminal), true, result)
            if (outcome is Result.Error) onError(outcome.message)
        }, onError, { admissionInFlight.set(false) })
    }

    private fun recordResult(draft: PortalTaskDraft, metadata: PortalTaskLaunchMetadata,
                             broadcastTaskStateChanged: Boolean, result: PortalTaskLaunchResult): Result {
        return when (result) {
            is PortalTaskLaunchResult.Error -> Result.Error(result.message, result.requiresSignIn)
            is PortalTaskLaunchResult.Success -> {
                val record = buildActiveTaskRecord(draft.prompt, draft.settings, result.value.taskId, metadata = metadata)
                val existing = configManager.activePortalTask
                if (existing == null || !PortalTaskTracking.isBlockingStatus(existing.lastStatus)) {
                    configManager.saveActivePortalTask(record, durable = true)
                    TaskPromptNotificationManager.showActiveTask(appContext, record)
                    PortalTaskStateMonitor.initialize(appContext)
                    PortalTaskStateMonitor.reconcileActiveTask(immediate = true)
                }
                jobs.acknowledge(record.taskId)
                if (broadcastTaskStateChanged) TaskPromptNotificationManager.broadcastTaskStateChanged(appContext)
                Result.Success(record, result.value.agentId)
            }
        }
    }

    companion object {
        private val admissionInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

        fun buildActiveTaskRecord(
            prompt: String,
            settings: PortalTaskSettings,
            taskId: String,
            startedAtMs: Long = System.currentTimeMillis(),
            metadata: PortalTaskLaunchMetadata = PortalTaskLaunchMetadata(),
        ): PortalActiveTaskRecord {
            return PortalActiveTaskRecord(
                taskId = taskId,
                promptPreview = PortalTaskTracking.buildPromptPreview(prompt),
                startedAtMs = startedAtMs,
                executionTimeoutSec = settings.executionTimeout,
                pollDeadlineMs = PortalTaskTracking.computePollDeadline(
                    startedAtMs = startedAtMs,
                    executionTimeoutSec = settings.executionTimeout,
                ),
                lastStatus = PortalTaskTracking.STATUS_CREATED,
                startedToastShown = false,
                terminalToastShown = false,
                triggerRuleId = metadata.triggerRuleId,
                returnToPortalOnTerminal = metadata.returnToPortalOnTerminal,
                terminalReturnHandled = false,
                terminalTransitionHandled = false,
            )
        }
    }
}
