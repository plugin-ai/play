package earth.plugin.android

import earth.plugin.portal.config.ConfigManager
import earth.plugin.portal.taskprompt.PortalCloudClient
import earth.plugin.portal.taskprompt.PortalTaskDraft
import earth.plugin.portal.taskprompt.PortalTaskSettings
import earth.plugin.portal.taskprompt.TaskPromptSettingsConstraints
import earth.plugin.portal.taskprompt.PortalTaskDetails
import earth.plugin.portal.taskprompt.PortalWaitReason
import earth.plugin.portal.taskprompt.PortalTaskTracking
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

/** Project the saved settings the Plugin operator accepts without changing upstream preferences. */
internal val ConfigManager.pluginTaskSettings: PortalTaskSettings
    get() = PortalTaskSettings(maxSteps = taskPromptMaxSteps)

/** The request identity is written before the POST and the server receipt before acknowledgment. */
internal object PortalJobAdmission {
    fun encodeDraft(draft: PortalTaskDraft, origin: String?): JSONObject {
        val steps = draft.settings.maxSteps
        require(TaskPromptSettingsConstraints.isValidMaxSteps(steps)) { "Invalid maximum task steps." }
        if (draft.memoryNamespace != null) throw IOException("This backend cannot isolate this task’s memory scope.")
        if (draft.settings != PortalTaskSettings(maxSteps = steps)) {
            throw IOException("This saved task uses options that Plugin cannot apply. Update its settings.")
        }
        val record = JSONObject().put("prompt", draft.prompt).put("origin", origin)
            .put("returnToPortal", draft.returnToPortalOnTerminal)
        // Preserve pre-upgrade persisted request fingerprints at the original task default.
        if (steps != PortalCloudClient.DEFAULT_MAX_STEPS) record.put("maxSteps", steps)
        draft.agentId?.let { id ->
            require(id.isNotBlank()) { "A selected conversation must have an ID." }
            record.put("agentId", id)
        }
        return record
    }

    fun decodeDraft(record: JSONObject): PortalTaskDraft {
        val steps = if (record.has("maxSteps")) record.getInt("maxSteps") else PortalCloudClient.DEFAULT_MAX_STEPS
        return PortalTaskDraft(record.getString("prompt"), PortalTaskSettings(maxSteps = steps),
            returnToPortalOnTerminal = record.optBoolean("returnToPortal"),
            agentId = if (record.has("agentId")) record.getString("agentId") else null)
    }

    fun admit(draft: String, stored: JSONObject, save: (JSONObject) -> Unit, selectedAgentId: String? = null, send: (String) -> JSONObject): JSONObject {
        if (!stored.has("clientRequestId")) {
            stored.put("clientRequestId", UUID.randomUUID().toString()).put("draft", draft)
            save(stored)
        } else if (stored.getString("draft") != draft) {
            throw IOException("A previous submission needs confirmation. Retry that task first.")
        }
        val savedReceipt = stored.optJSONObject("receipt")
        val receipt = savedReceipt ?: send(stored.getString("clientRequestId"))
        for (field in listOf("agentId", "jobId", "messageId")) {
            if (receipt.isNull(field) || receipt.getString(field).isBlank()) throw IOException("The server returned an incomplete task receipt.")
        }
        if (selectedAgentId != null && receipt.getString("agentId") != selectedAgentId) {
            throw IOException("The server returned a receipt for a different conversation.")
        }
        if (savedReceipt != null) return receipt
        stored.put("receipt", receipt)
        save(stored)
        return receipt
    }

    fun details(
        receipt: JSONObject,
        thread: JSONObject,
        readJob: (String) -> JSONObject = { throw IOException("Job status unavailable.") },
        readEarlierMessages: (String) -> JSONObject = { throw IOException("Earlier messages unavailable.") },
    ): PortalTaskDetails {
        val agentId = receipt.getString("agentId")
        val jobId = receipt.getString("jobId")
        if (thread.optString("agentId") != agentId) throw IOException("The server returned a different conversation.")
        val job = if (thread.optString("jobId") == jobId) thread else readJob(jobId)
        if (job.optString("jobId") != jobId) throw IOException("The server returned a different job.")
        val runtimeStatus = job.getString("jobStatus")
        val waitReason = when (runtimeStatus) {
            "WAITING_FOR_DEVICE" -> PortalWaitReason.DEVICE
            "WAITING_FOR_USER" -> PortalWaitReason.PERSON
            "AUTHORIZATION_BLOCKED" -> PortalWaitReason.AUTHORIZATION
            else -> null
        }
        val status = when (runtimeStatus) {
            "COMPLETED" -> PortalTaskTracking.STATUS_COMPLETED
            "FAILED" -> PortalTaskTracking.STATUS_FAILED
            "CANCELLED" -> PortalTaskTracking.STATUS_CANCELLED
            "RETRY_SCHEDULED" -> PortalTaskTracking.STATUS_RETRY_SCHEDULED
            "PENDING" -> PortalTaskTracking.STATUS_CREATED
            "WAITING_FOR_USER", "WAITING_FOR_DEVICE", "AUTHORIZATION_BLOCKED" -> PortalTaskTracking.STATUS_PAUSED
            else -> PortalTaskTracking.STATUS_RUNNING
        }
        val messageId = receipt.getString("messageId")
        val visited = mutableSetOf<String>()
        var page = thread
        var cursorField = "previousMessagesCursor"
        var prompt = receipt.optString("prompt")
        var answer: String? = null
        pages@ while (true) {
            if (page.optString("agentId") != agentId) throw IOException("The server returned a different conversation.")
            val messages = page.getJSONArray("messages")
            for (i in messages.length() - 1 downTo 0) {
                val message = messages.getJSONObject(i)
                when {
                    message.optString("role").equals("user", ignoreCase = true) -> {
                        if (message.optString("id") == messageId) {
                            prompt = textOf(message).ifBlank { prompt }
                            break@pages
                        }
                        answer = null
                    }
                    message.optString("role").equals("assistant", ignoreCase = true) &&
                        message.optString("kind") == "FINAL_RESPONSE" && message.optString("state") == "COMMITTED" ->
                        answer = textOf(message).takeIf { it.isNotBlank() }
                }
            }
            if (page.isNull(cursorField)) {
                answer = null
                break
            }
            val cursor = page.getString(cursorField)
            if (cursor.isBlank() || !visited.add(cursor)) throw IOException("Invalid conversation cursor.")
            page = readEarlierMessages(cursor)
            cursorField = "previousCursor"
        }
        return PortalTaskDetails(jobId, prompt, PortalTaskTracking.buildPromptPreview(prompt),
            status, summary = answer, message = job.optJSONObject("failure")?.optString("message"), waitReason = waitReason)
    }

    private fun textOf(message: JSONObject): String {
        val parts = message.optJSONArray("parts") ?: return ""
        return buildString { for (i in 0 until parts.length()) append(parts.getJSONObject(i).optString("text")) }
    }
}
