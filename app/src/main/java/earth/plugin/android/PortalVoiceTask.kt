package earth.plugin.android

import android.content.Context
import earth.plugin.portal.config.ConfigManager
import earth.plugin.portal.taskprompt.PortalTaskDetails
import earth.plugin.portal.taskprompt.PortalTaskDetailsResult
import earth.plugin.portal.taskprompt.PortalTaskDraft
import earth.plugin.portal.taskprompt.PortalTaskLaunchCoordinator
import earth.plugin.portal.taskprompt.PortalTaskStateMonitor
import earth.plugin.portal.taskprompt.PortalTaskTracking
import earth.plugin.portal.taskprompt.PortalWaitReason
import java.io.IOException
import java.util.concurrent.CompletableFuture

/** Only app-authored status messages are eligible for spoken error delivery. */
internal class VoiceAdmissionNotice(message: String) : IOException(message)

/** Adapts finalized speech to the task card's admission and the existing task monitor. */
internal class PortalVoiceTask(context: Context) {
    private val config = ConfigManager.getInstance(context.applicationContext)
    private val app = context.applicationContext
    private val jobs = PluginJobClient(app, expectedToken = PluginJobClient.accountToken(app), expectedDeviceId = config.deviceID)
    private val coordinator = PortalTaskLaunchCoordinator(app, jobs)

    @Throws(IOException::class)
    fun answer(sentence: String): String {
        jobs.signedInToken()
        val receipt = CompletableFuture<PortalTaskLaunchCoordinator.Result>()
        val draft = PortalTaskDraft(sentence, config.pluginTaskSettings, config.taskPromptReturnToPortal)
        coordinator.submitInteractive(draft) { receipt.complete(it) }
        val result = receipt.get()
        val record = when (result) {
            is PortalTaskLaunchCoordinator.Result.Success -> result.record
            is PortalTaskLaunchCoordinator.Result.Error -> throw IOException(result.message)
            PortalTaskLaunchCoordinator.Result.Busy -> {
                jobs.signedInToken()
                val activeId = config.activePortalTask?.taskId
                val active = activeId?.let { readDetails(it) } as? PortalTaskDetailsResult.Success
                jobs.signedInToken()
                throw VoiceAdmissionNotice(busyNotice(config.activePortalTask?.taskId, active?.value))
            }
        }
        PortalTaskStateMonitor.observeResult(app, record.taskId).use {
            awaitAnswerState(readStatus = {
                jobs.signedInToken()
                config.activePortalTask?.takeIf { it.taskId == record.taskId }?.lastStatus
            }, waitForNextObservation = { Thread.sleep(500) })
        }
        jobs.signedInToken()
        val response = readDetails(record.taskId)
        jobs.signedInToken()
        return when (response) {
            is PortalTaskDetailsResult.Error -> throw IOException(response.message)
            is PortalTaskDetailsResult.Success -> answerFor(record.taskId, response.value)
        }
    }

    private fun readDetails(jobId: String): PortalTaskDetailsResult {
        val result = CompletableFuture<PortalTaskDetailsResult>()
        jobs.details(jobId) { result.complete(it) }
        return result.get()
    }

    companion object {
        /** The monitor owns task progress. Ending the voice service interrupts only this observer. */
        internal fun awaitAnswerState(readStatus: () -> String?, waitForNextObservation: () -> Unit) {
            while (true) {
                val status = readStatus() ?: return
                if (status == PortalTaskTracking.STATUS_PAUSED || PortalTaskTracking.isLocalTerminalStatus(status)) return
                waitForNextObservation()
            }
        }

        private fun waitingMessage(reason: PortalWaitReason?) = when (reason) {
            PortalWaitReason.DEVICE -> "waiting for device access"
            PortalWaitReason.PERSON -> "waiting for your input"
            PortalWaitReason.AUTHORIZATION -> "waiting for authorization"
            null -> null
        }

        internal fun busyNotice(activeId: String?, details: PortalTaskDetails?): String {
            val wait = details?.takeIf { it.taskId == activeId && it.status == PortalTaskTracking.STATUS_PAUSED }
                ?.let { waitingMessage(it.waitReason) }
            return if (wait == null) "Another task is being handled. This request hasn't started."
                else "A task is $wait. This request hasn't started."
        }

        internal fun answerFor(taskId: String, task: PortalTaskDetails): String {
            if (task.taskId != taskId) throw IOException("Task identity changed.")
            if (task.status == PortalTaskTracking.STATUS_PAUSED) {
                waitingMessage(task.waitReason)?.let { throw VoiceAdmissionNotice("Your task is $it.") }
            }
            if (task.status != PortalTaskTracking.STATUS_COMPLETED || task.succeeded == false) {
                throw IOException("Task status: ${task.status}. Open Plugin to review.")
            }
            return task.summary?.takeIf { it.isNotBlank() }
                ?: throw IOException("The task finished without an answer. Open Plugin to review.")
        }
    }
}
