package earth.plugin.android

import android.content.Context
import earth.plugin.portal.taskprompt.PortalTaskCancelResult
import earth.plugin.portal.taskprompt.PortalTaskDetailsResult
import earth.plugin.portal.taskprompt.PortalTaskDraft
import earth.plugin.portal.taskprompt.PortalTaskHistoryItem
import earth.plugin.portal.taskprompt.PortalTaskHistoryPage
import earth.plugin.portal.taskprompt.PortalTaskHistoryResult
import earth.plugin.portal.taskprompt.PortalTaskLaunchResult
import earth.plugin.portal.taskprompt.PortalTaskLaunchSuccess
import earth.plugin.portal.taskprompt.PortalTaskStatusResult
import earth.plugin.portal.taskprompt.PortalTaskStatusSuccess
import earth.plugin.portal.taskprompt.PortalTaskTracking
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors

/** One durable Plugin admission and result projection for every Portal task origin. */
class PluginJobClient(
    context: Context,
    private val expectedToken: String? = null,
    private val expectedDeviceId: String? = null,
) {
    private val app = context.applicationContext
    private val api = PluginApi()

    fun launch(draft: PortalTaskDraft, origin: String?, done: (PortalTaskLaunchResult) -> Unit) {
        io.execute {
            val result = try { admit(draft, origin, signedInToken()) }
            catch (e: Exception) { PortalTaskLaunchResult.Error(message(e), requiresSignIn(e)) }
            done(result)
        }
    }

    private fun admit(draft: PortalTaskDraft, origin: String?, token: String): PortalTaskLaunchResult {
        val store = outbox(token)
        val pending = store.read()
        val fingerprint = PortalJobAdmission.encodeDraft(draft, origin).toString()
        val receipt = PortalJobAdmission.admit(fingerprint, pending, store::write, draft.agentId) { requestId ->
            val key = PortalJobTransport.keyForRequest(app, requestId)
            api.admit(token, draft.prompt, requestId, key, draft.settings.maxSteps, draft.agentId)
        }
        if (signedInToken() != token) throw IOException("The signed-in account changed.")
        val jobId = receipt.getString("jobId")
        val catalog = receiptStore(token)
        val items = catalog.read()
        if (!items.has(jobId)) {
            val entry = JSONObject(receipt.toString()).put("prompt", draft.prompt)
                .put("acceptedAt", java.time.Instant.now().toString()).put("status", PortalTaskTracking.STATUS_CREATED)
            catalog.write(items.put(jobId, entry))
        }
        PortalJobTransport.bind(app, pending.getString("clientRequestId"), jobId)
        return PortalTaskLaunchResult.Success(PortalTaskLaunchSuccess(jobId, receipt.getString("agentId")))
    }

    fun recover(activeJob: () -> String?, deliver: (PortalTaskDraft, String?, PortalTaskLaunchResult) -> Unit,
                onError: (String) -> Unit, onSettled: () -> Unit) {
        io.execute {
            try {
                val token = accountToken(app).takeIf { it.isNotBlank() } ?: return@execute
                val pending = outbox(token).read()
                if (!pending.has("clientRequestId")) return@execute
                val acceptedJob = pending.optJSONObject("receipt")?.optString("jobId")
                if (acceptedJob != null && activeJob() == acceptedJob) {
                    acknowledge(acceptedJob)
                    return@execute
                }
                val origin = JSONObject(pending.getString("draft"))
                val draft = PortalJobAdmission.decodeDraft(origin)
                val trigger = origin.optString("origin").takeIf { it.isNotBlank() }
                deliver(draft, trigger, admit(draft, trigger, token))
            } catch (e: Exception) { onError(message(e)) }
            finally { onSettled() }
        }
    }

    /** Called after the Portal active-task record has been installed. */
    internal fun acknowledge(jobId: String) {
        try {
            val store = outbox(signedInToken())
            if (store.read().optJSONObject("receipt")?.optString("jobId") == jobId) store.clear()
        } catch (e: Exception) {
            android.util.Log.w("PluginJob", "Retained unacknowledged task receipt: " + e.javaClass.simpleName)
        }
    }

    fun listAgents(cursor: String?, done: (Result<AgentPage>) -> Unit) = withAccount(done) { token ->
        PortalConversationProjection.catalog(api.agents(token, cursor))
    }

    fun conversation(agentId: String, done: (Result<Conversation>) -> Unit) = conversation(agentId, null, done)

    fun conversation(agentId: String, before: String?, done: (Result<Conversation>) -> Unit) = withAccount(done) { token ->
        if (before == null) PortalConversationProjection.thread(agentId, api.thread(token, agentId))
        else PortalConversationProjection.messages(agentId, api.messages(token, agentId, before))
    }

    fun reply(interaction: ConversationInteraction, text: String, done: (Result<Unit>) -> Unit) =
        withAccount(done) { token -> api.respond(token, interaction.id, interaction.inputBody(text)) }

    private fun <T> withAccount(done: (Result<T>) -> Unit, fetch: (String) -> T) {
        // Bind the request when requested, including time spent waiting in the shared I/O queue.
        val token = try { signedInToken() } catch (error: Exception) {
            done(Result.failure(error))
            return
        }
        io.execute {
            val result = try {
                if (signedInToken() != token) throw IOException("The signed-in account changed.")
                val page = fetch(token)
                if (signedInToken() != token) throw IOException("The signed-in account changed.")
                Result.success(page)
            } catch (error: Exception) { Result.failure(error) }
            done(result)
        }
    }

    fun details(jobId: String, done: (PortalTaskDetailsResult) -> Unit) {
        io.execute {
            val result = try {
                val token = signedInToken()
                val catalog = receiptStore(token)
                val items = catalog.read()
                val receipt = items.optJSONObject(jobId) ?: JSONObject()
                if (!receipt.has("agentId")) throw IOException("This device has no Plugin receipt for that task.")
                val agentId = receipt.getString("agentId")
                val thread = api.thread(token, agentId)
                val details = PortalJobAdmission.details(receipt, thread, { id -> api.job(token, id) }) { cursor ->
                    if (signedInToken() != token) throw IOException("The signed-in account changed.")
                    api.messages(token, agentId, cursor)
                }
                if (signedInToken() != token) throw IOException("The signed-in account changed.")
                if (receipt.optString("status") != details.status)
                    catalog.write(items.put(jobId, receipt.put("status", details.status)))
                PortalJobTransport.observeStatus(app, jobId, details.status)
                PortalTaskDetailsResult.Success(details)
            } catch (e: Exception) { PortalTaskDetailsResult.Error(message(e)) }
            done(result)
        }
    }

    fun status(jobId: String, done: (PortalTaskStatusResult) -> Unit) = details(jobId) { result ->
        done(when (result) {
            is PortalTaskDetailsResult.Success -> PortalTaskStatusResult.Success(PortalTaskStatusSuccess(result.value.status))
            is PortalTaskDetailsResult.Error -> PortalTaskStatusResult.Error(result.message)
        })
    }

    fun cancel(jobId: String, done: (PortalTaskCancelResult) -> Unit) {
        io.execute {
            val result = try {
                val token = signedInToken()
                if (!receiptStore(token).read().has(jobId))
                    throw IOException("This device has no Plugin receipt for that task.")
                api.cancel(token, jobId)
                PortalTaskCancelResult.Success
            } catch (e: Exception) { PortalTaskCancelResult.Error(message(e)) }
            done(result)
        }
    }

    fun listTasks(query: String?, page: Int, pageSize: Int, done: (PortalTaskHistoryResult) -> Unit) {
        io.execute {
            val result = try {
                val token = signedInToken()
                val catalog = receiptStore(token).read()
                val tasks = catalog.keys().asSequence().map { id ->
                    val entry = catalog.getJSONObject(id)
                    val prompt = entry.getString("prompt")
                    PortalTaskHistoryItem(id, prompt, PortalTaskTracking.buildPromptPreview(prompt),
                        entry.getString("status"), createdAt = entry.getString("acceptedAt"))
                }.filter { query.isNullOrBlank() || it.prompt.contains(query, ignoreCase = true) }
                    .sortedByDescending { it.createdAt }.toList()
                val size = pageSize.coerceAtLeast(1)
                val pages = (tasks.size + size - 1) / size
                PortalTaskHistoryResult.Success(PortalTaskHistoryPage(tasks.drop((page - 1) * size).take(size),
                    page, size, tasks.size, pages, hasNext = (page < pages), hasPrev = (page > 1)))
            } catch (e: Exception) { PortalTaskHistoryResult.Error(message(e)) }
            done(result)
        }
    }

    /** Check the bound identity again after asynchronous I/O and before presenting its result. */
    internal fun signedInToken(): String {
        val token = accountToken(app).ifBlank { throw PluginApi.MissingSession() }
        if ((expectedToken != null && token != expectedToken) ||
            (expectedDeviceId != null && earth.plugin.portal.config.ConfigManager.getInstance(app).deviceID != expectedDeviceId)) {
            throw IOException("The device session changed. Open Plugin to review this task.")
        }
        return token
    }
    private fun outbox(token: String) = SessionStore(app, "portal-admission-" + accountPartition(token))
    private fun receiptStore(token: String) = SessionStore(app, "portal-receipts-" + accountPartition(token))
    private fun message(e: Exception) = e.localizedMessage ?: "The Plugin runtime could not complete this request."

    companion object {
        private val io = Executors.newSingleThreadExecutor()
        private fun partition(value: String): String =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

        // Local storage partition only. The runtime verifies the bearer token on every remote call.
        private fun accountPartition(token: String): String {
            val payload = token.split('.').getOrNull(1)
            val subject = payload?.let { runCatching {
                JSONObject(String(android.util.Base64.decode(it, android.util.Base64.URL_SAFE))).getString("sub")
            }.getOrNull() }
            return partition(subject?.takeIf { it.isNotBlank() } ?: token)
        }
        @JvmStatic fun accountToken(context: Context): String = SessionStore(context.applicationContext).read().optString("token")
        @JvmStatic fun requiresSignIn(error: Throwable): Boolean = PluginApi.requiresSignIn(error)
        @JvmStatic fun accountScope(context: Context): String? = accountToken(context).takeIf { it.isNotBlank() }?.let(::accountPartition)
        fun isSignedIn(context: Context): Boolean = try { accountToken(context).isNotBlank() } catch (_: Exception) { false }
    }
}
