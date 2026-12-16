package earth.plugin.android

import earth.plugin.portal.PortalJobGrant
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class PersonalNotice(message: String) : IOException(message)

/** OpenAI-compatible chat completions. Never forward credentials on redirects or log provider bodies. */
internal class PersonalProvider(base: String, private val model: String, private val key: String,
    private val tools: JSONArray) {
    private val url = endpoint(base)
    private var activeCall: Call? = null
    private var cancelled = false
    @Synchronized fun cancel() {
        cancelled = true
        activeCall?.cancel()
    }
    fun next(messages: JSONArray): JSONObject {
        val body = JSONObject().put("model", model).put("messages", messages).put("tools", tools)
        val request = Request.Builder().url(url).header("Authorization", "Bearer $key")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val call = synchronized(this) {
            if (cancelled) throw PersonalNotice("Task stopped.")
            client.newCall(request).also { activeCall = it }
        }
        try {
            return readStep(call)
        } finally {
            synchronized(this) { activeCall = null }
        }
    }

    private fun readStep(call: Call): JSONObject {
        call.execute().use { response ->
            if (!response.isSuccessful) throw PersonalNotice(when (response.code) {
                401, 403 -> "The provider declined this key. Check its permissions."
                404 -> "The provider could not find this model or API endpoint."
                429 -> "The provider rate limit was reached. You can continue later."
                else -> "Provider request failed (HTTP ${response.code}). Check the model and its tool support."
            })
            val source = response.body?.source() ?: throw PersonalNotice("Empty provider response.")
            if (source.request(1024L * 1024 + 1)) throw PersonalNotice("Provider response exceeds 1 MiB.")
            val choice = JSONObject(source.readUtf8()).getJSONArray("choices").getJSONObject(0)
            if (choice.optString("finish_reason") in setOf("length", "content_filter"))
                throw PersonalNotice("The provider stopped before returning a complete step.")
            return choice.getJSONObject("message")
        }
    }

    companion object {
        private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).readTimeout(5, TimeUnit.MINUTES).build()
        fun endpoint(base: String): HttpUrl {
            val url = base.trim().toHttpUrl()
            require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null)
            return url.newBuilder().encodedPath(url.encodedPath.trimEnd('/') + "/chat/completions").build()
        }

        fun tools(contract: JSONObject): JSONArray {
            val operations = contract.getJSONObject("operations")
            check(operations.keys().asSequence().toSet() == PortalJobGrant.methods())
            val list = JSONArray()
            for (method in PortalJobGrant.methods()) {
                val op = operations.getJSONObject(method)
                val properties = JSONObject()
                val required = JSONArray()
                for (group in listOf("required","optional")) {
                    val fields = op.optJSONObject(group) ?: continue
                    for (field in fields.keys()) {
                        val type = when (fields.getString(field)) {
                            "flag" -> "boolean"
                            "coordinate", "duration", "navigationKey" -> "integer"
                            "packageName", "encodedText" -> "string"
                            else -> error("Unknown device field type")
                        }
                        properties.put(field, JSONObject().put("type",type))
                        if (group == "required") required.put(field)
                    }
                }
                val schema = JSONObject().put("type","object").put("properties",properties)
                    .put("required",required).put("additionalProperties",false)
                val fn = JSONObject().put("name",method.replace('/','_')).put("parameters",schema)
                    .put("description", when (method) {
                        "version" -> "Read the installed device executor version."
                        "state" -> "Read the visible Android UI tree."
                        "app" -> "Open the installed Android package."
                        "keyboard/input" -> "Enter UTF-8 text encoded as base64."
                        else -> "Android device operation: $method"
                    })
                list.put(JSONObject().put("type","function").put("function",fn))
            }
            return list
        }
    }
}

internal fun personalTurn(messages: JSONArray, maxSteps: Int, model: (JSONArray) -> JSONObject,
    dispatch: (String, JSONObject) -> String, checkpoint: (String) -> Unit): String {
    var completed = (0 until messages.length()).count { messages.getJSONObject(it).optString("role") == "tool" }
    while (true) {
        val answer = model(messages)
        val calls = answer.optJSONArray("tool_calls")
        if (calls == null || calls.length() == 0) {
            val content = answer.opt("content") as? String
            return content?.trim()?.takeIf(String::isNotEmpty) ?: throw PersonalNotice("The model returned no answer or action.")
        }
        if (completed >= maxSteps) throw PersonalNotice("This task reached its device step limit.")
        if (calls.length() != 1) throw PersonalNotice("Choose a model that can request one action per step.")
        val call = calls.getJSONObject(0)
        val id = call.getString("id").also { require(it.isNotBlank()) }
        val fn = call.getJSONObject("function")
        val method = PortalJobGrant.methods().singleOrNull { it.replace('/','_') == fn.getString("name") }
            ?: throw PersonalNotice("The model requested an unavailable device action.")
        val params = JSONObject(fn.getString("arguments"))
        if (!isGrantedPortalAction(method, params)) throw PersonalNotice("The model supplied invalid device arguments.")
        checkpoint("dispatching")
        val receipt = dispatch(method,params)
        messages.put(JSONObject().put("role","assistant").put("tool_calls",calls))
        messages.put(JSONObject().put("role","tool").put("tool_call_id",id).put("content",receipt))
        checkpoint("planning")
        val error = JSONObject(receipt).optString("error")
        if (error.startsWith("NOT_DISPATCHED:")) throw PersonalNotice(when (error.substringAfter(':')) {
            "DEVICE_LOCKED", "KEYGUARD_LOCKED" -> "Unlock the phone, then continue the task."
            "SCREEN_OFF" -> "Wake the phone, then continue the task."
            "ACCESSIBILITY_UNAVAILABLE" -> "Enable Plugin in Android Accessibility, then continue the task."
            else -> "Device access is required. Check the phone, then continue the task."
        })
        completed++
    }
}
