package earth.plugin.android

import android.content.Context
import android.util.Base64
import android.util.Log
import earth.plugin.portal.api.ApiResponse
import earth.plugin.portal.keepalive.KeepAliveController
import earth.plugin.portal.service.buildHeadlessActionDispatcher
import com.mobilerun.portal.service.MobilerunAccessibilityService
import earth.plugin.portal.PortalJobGrant
import org.json.JSONObject
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The durable job is the inbox. Only jobs admitted from this Android profile have a key. */
object PortalJobTransport {
    private val executor = Executors.newSingleThreadScheduledExecutor()
    private var scheduled = false
    private val lock = Any()

    private fun store(ctx: Context) = SessionStore(ctx.applicationContext, "portal-jobs")
    private fun change(ctx: Context, mutate: (JSONObject) -> Unit) = synchronized(lock) {
        val store = store(ctx)
        val records = store.read()
        mutate(records)
        store.write(records)
    }

    fun keyForRequest(context: Context, clientRequestId: String): String = synchronized(lock) {
        require(clientRequestId.isNotBlank())
        val store = store(context)
        val records = store.read()
        records.optJSONObject(clientRequestId)?.let { return it.getString("key") }
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val key = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        records.put(clientRequestId, JSONObject().put("key", key))
        store.write(records)
        key
    }

    fun bind(context: Context, clientRequestId: String, jobId: String) {
        require(jobId.isNotBlank())
        change(context) { records ->
            val record = records.getJSONObject(clientRequestId)
            require(!record.has("job") || record.getString("job") == jobId)
            record.put("job", jobId)
        }
        kick(context)
    }

    fun clear(context: Context) = synchronized(lock) { store(context).clear() }

    fun kick(context: Context) {
        val app = context.applicationContext
        synchronized(lock) {
            if (scheduled) return
            scheduled = true
        }
        executor.execute { poll(app, 1) }
    }

    private fun poll(context: Context, delaySeconds: Long) {
        var nextDelay = 2L
        try {
            val records = synchronized(lock) { store(context).read() }
            val token = PluginJobClient.accountToken(context)
            for (origin in records.keys()) {
                val record = records.getJSONObject(origin)
                if (!record.has("job") || token.isEmpty()) continue
                try {
                    exchange(context, origin, record, token)
                } catch (failure: PluginApi.Failure) {
                    if (failure.status == 410 && failure.code == "PORTAL_JOB_CLOSED" ||
                        failure.status == 404 && failure.code == "PORTAL_ASSIGNMENT_NOT_FOUND") {
                        change(context) { if (it.optJSONObject(origin)?.optString("key") == record.getString("key")) it.remove(origin) }
                    } else {
                        nextDelay = retryDelay(delaySeconds, failure)
                    }
                } catch (error: Exception) {
                    nextDelay = retryDelay(delaySeconds, error)
                }
            }
        } catch (error: Exception) {
            nextDelay = retryDelay(delaySeconds, error)
        } finally {
            synchronized(lock) {
                val active = try {
                    val records = store(context).read()
                    records.keys().asSequence().any { records.getJSONObject(it).has("job") }
                } catch (_: Exception) { true }
                if (active) executor.schedule({ poll(context, nextDelay) }, nextDelay, TimeUnit.SECONDS)
                else scheduled = false
            }
        }
    }

    private fun retryDelay(previous: Long, error: Exception): Long {
        Log.w("PortalJobTransport", "Device inbox retry: " + error.javaClass.simpleName)
        return (previous * 2).coerceIn(2, 30)
    }

    private fun exchange(context: Context, origin: String, record: JSONObject, token: String) {
        val api = PluginApi()
        val job = record.getString("job")
        val key = record.getString("key")
        fun call(op: String, body: JSONObject) = api.portalExchange(job, op, token, key, body)
        fun updateBinding(update: (JSONObject) -> Unit) = change(context) { records ->
            val active = records.getJSONObject(origin)
            require(active.getString("key") == key && active.getString("job") == job)
            update(active)
        }
        var withheldMethod: String? = null
        var withheldKeyCode: Int? = null
        PortalDelivery(
            claim = {
                val waitingMethod = record.optString("waitingMethod").takeIf { it.isNotEmpty() }
                val reason = waitingMethod?.let {
                    portalWaitReason({ KeepAliveController.getStatus(context) },
                        MobilerunAccessibilityService.getInstance() != null, it, record.optInt("waitingKeyCode", -1))
                }
                val command = claimPortalCommand(reason) { body -> call("claim", body) }
                if (command == null && waitingMethod != null && reason == null) updateBinding {
                    it.remove("waitingMethod")
                    it.remove("waitingKeyCode")
                }
                command
            },
            dispatch = { command ->
                val id = command.getString("id")
                val response = synchronized(lock) {
                    val current = store(context).read().optJSONObject(origin)
                    dispatchPortalCommand(
                        command,
                        current != null && current.optString("key") == key && current.optString("job") == job &&
                            PluginJobClient.accountToken(context) == token,
                        { KeepAliveController.getStatus(context) },
                        MobilerunAccessibilityService.getInstance()?.getActionDispatcher(),
                        headless = { context.buildHeadlessActionDispatcher() },
                        onWithheld = { method ->
                            withheldMethod = method
                            if (PortalJobGrant.recipient(method) == PortalJobGrant.Recipient.KEY)
                                withheldKeyCode = command.getJSONObject("params").getInt("key_code")
                        },
                    )
                }
                val encoded = response.toJson(id)
                if (encoded.toByteArray(Charsets.UTF_8).size <= 1024 * 1024) JSONObject(encoded)
                else JSONObject(ApiResponse.Error("portal_observation_too_large").toJson(id))
            },
            save = { receipt -> updateBinding { active ->
                savePortalReceipt(active, receipt, withheldMethod, withheldKeyCode)
            } },
            acknowledge = { call("result", it) },
        ).step(record.optJSONObject("receipt"))
    }
}
