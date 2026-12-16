package earth.plugin.android

import earth.plugin.portal.api.ApiHandler
import earth.plugin.portal.api.ApiResponse
import earth.plugin.portal.keepalive.KeepAliveStatus
import earth.plugin.portal.service.ActionDispatcher
import earth.plugin.portal.service.HeadlessActionSupport
import earth.plugin.portal.PortalJobGrant
import org.json.JSONObject

/** Persist the uncertainty boundary before crossing into Android's UI. */
internal class PortalDelivery(
    private val claim: () -> JSONObject?,
    private val dispatch: (JSONObject) -> JSONObject,
    private val save: (JSONObject?) -> Unit,
    private val acknowledge: (JSONObject) -> Unit,
) {
    fun step(pending: JSONObject?) {
        val receipt = pending ?: run {
            val command = claim() ?: return
            val id = command.getString("id")
            save(JSONObject().put("id", id).put("status", "error").put("error", "execution_outcome_unknown"))
            dispatch(command).also { save(it) }
        }
        acknowledge(receipt)
        save(null)
    }
}

/** Keep the unmet precondition after acknowledgement so a reconnect does not replay a blocked step. */
internal fun savePortalReceipt(binding: JSONObject, receipt: JSONObject?, withheldMethod: String?, keyCode: Int? = null) {
    binding.put("receipt", receipt)
    if (receipt != null) {
        binding.put("waitingMethod", withheldMethod)
        binding.put("waitingKeyCode", keyCode.takeIf { withheldMethod != null && PortalJobGrant.recipient(withheldMethod) == PortalJobGrant.Recipient.KEY })
    }
}

/** An empty inbox can be polled before the required Android operation is known. */
internal fun portalWaitReason(
    surface: () -> KeepAliveStatus,
    accessibilityAvailable: Boolean,
    method: String? = null,
    keyCode: Int = -1,
): String? {
    if (method == null) return null
    if (!accessibilityAvailable && !HeadlessActionSupport.isAllowed(method)) return "ACCESSIBILITY_UNAVAILABLE"
    // A remote job cannot authorize interaction with an unknown focused input recipient.
    val needsInputSurface = when (PortalJobGrant.recipient(method)) {
        PortalJobGrant.Recipient.NONE -> false
        PortalJobGrant.Recipient.KEY -> ApiHandler.globalActionForKey(keyCode) == null
        PortalJobGrant.Recipient.FOCUSED -> true
    }
    if (!needsInputSurface) return null
    val status = surface()
    return when {
        status.deviceLocked -> "DEVICE_LOCKED"
        !status.interactive -> "SCREEN_OFF"
        status.keyguardLocked -> "KEYGUARD_LOCKED"
        else -> null
    }
}

internal fun claimPortalCommand(reason: String?, claim: (JSONObject) -> JSONObject): JSONObject? {
    val body = JSONObject()
    if (reason != null) body.put("ready", false).put("reason", reason)
    val response = claim(body)
    return if (reason == null) response.optJSONObject("command") else null
}

internal fun dispatchOnReadyPortal(waitReason: String?, dispatch: () -> ApiResponse): ApiResponse =
    if (waitReason == null) dispatch() else ApiResponse.Error("NOT_DISPATCHED:$waitReason")

internal fun isGrantedPortalAction(method: String, params: JSONObject): Boolean =
    PortalJobGrant.allows(method, params.keys().asSequence().associateWith { key ->
        params.opt(key).takeUnless { it === JSONObject.NULL }
    })

internal fun dispatchPortalCommand(
    command: JSONObject,
    assignmentCurrent: Boolean,
    surface: () -> KeepAliveStatus,
    connected: ActionDispatcher?,
    headless: () -> ActionDispatcher,
    onWithheld: (String) -> Unit,
): ApiResponse {
    if (!assignmentCurrent) return ApiResponse.Error("portal_assignment_revoked")
    val method = command.getString("method")
    val params = command.getJSONObject("params")
    if (!isGrantedPortalAction(method, params)) return ApiResponse.Error("portal_action_denied")
    val reason = portalWaitReason(surface, connected != null, method, params.optInt("key_code", -1))
    if (reason != null) onWithheld(method)
    return dispatchOnReadyPortal(reason) {
        (connected ?: headless()).dispatch(method, params, ActionDispatcher.Origin.WEBSOCKET_REVERSE, command.getString("id"))
    }
}
