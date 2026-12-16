package earth.plugin.android

import earth.plugin.portal.api.ApiHandler
import earth.plugin.portal.api.ApiResponse
import earth.plugin.portal.keepalive.KeepAliveStatus
import earth.plugin.portal.service.ActionDispatcher
import earth.plugin.portal.service.HeadlessActionSupport
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Call shapes and defaults from MobileRun 11242feb530611fd2bc576982d6f8bcd9ad32393.
 * Only Android's effects are stubbed. Exercise the reverse dispatcher in both paths.
 */
class PortalUpstreamParityTest {
    private data class Request(
        val method: String, val params: String, val needsUnlockedInput: Boolean,
        val handlerCall: ApiHandler.() -> ApiResponse,
    )

    private val requests = listOf(
        Request("time", "{}", false) { getTime() },
        Request("version", "{}", false) { getVersion() },
        Request("packages", "{}", false) { getPackages() },
        Request("state", "{}", false) { getStateFull(false) },
        Request("state", """{"filter":true}""", false) { getStateFull(true) },
        Request("state", """{"filter":false}""", false) { getStateFull(false) },
        Request("app", """{"package":"com.example.fixture"}""", false) { startApp("com.example.fixture", null) },
        Request("swipe", """{"startX":540,"startY":1800,"endX":540,"endY":600,"duration":500}""", false) {
            performSwipe(540, 1800, 540, 600, 500)
        },
        Request("tap", """{"x":21,"y":38}""", true) { performTap(21, 38) },
        Request("swipe", """{"startX":1,"startY":2,"endX":3,"endY":4}""", false) { performSwipe(1, 2, 3, 4, 300) },
        Request("keyboard/input", """{"base64_text":"Yg=="}""", true) { keyboardInput("Yg==", true) },
        Request("keyboard/input", """{"base64_text":"YQ==","clear":false}""", true) { keyboardInput("YQ==", false) },
        Request("keyboard/key", """{"key_code":3}""", false) { keyboardKey(3) },
        Request("keyboard/key", """{"key_code":4}""", false) { keyboardKey(4) },
        Request("keyboard/key", """{"key_code":66}""", true) { keyboardKey(66) },
    )

    @Test fun everyAdmittedOperationHasAnUpstreamComparison() {
        assertEquals(earth.plugin.portal.PortalJobGrant.methods(), requests.map { it.method }.toSet())
    }

    private fun Request.command() = JSONObject().put("id", "fixture-command").put("method", method)
        .put("params", JSONObject(params))

    @Test fun readinessConsultsAndroidLockStateOnlyForActionsRequiringAFocusedRecipient() {
        val locked = KeepAliveStatus(false, false, true, true, true, 0, 0, null)
        var reads = 0
        val observe = { reads++; locked }
        assertNull(portalWaitReason(observe, false))
        assertEquals(0, reads)
        val retiredMethod = "retired/operation"
        assertEquals("DEVICE_LOCKED", portalWaitReason(observe, true, retiredMethod))
        assertFalse(isGrantedPortalAction(retiredMethod, JSONObject()))
        assertEquals(1, reads)
        for (request in requests) {
            val before = reads
            val code = JSONObject(request.params).optInt("key_code", -1)
            portalWaitReason(observe, true, request.method, code)
            assertEquals(request.method, before + if (request.needsUnlockedInput) 1 else 0, reads)
            val afterConnected = reads
            portalWaitReason(observe, false, request.method, code)
            assertEquals(request.method, afterConnected, reads)
        }
    }

    @Test fun lossOfAccessibilityFollowsUpstreamHeadlessSupportForEachAdmittedCommand() {
        val locked = KeepAliveStatus(false, false, false, true, true, 0, 0, null)
        assertNull("An empty inbox has no known service requirement", portalWaitReason({ locked }, false))
        for (request in requests) {
            val supported = HeadlessActionSupport.isAllowed(request.method)
            val expectedWait = if (supported) null else "ACCESSIBILITY_UNAVAILABLE"
            assertEquals(request.method, expectedWait, portalWaitReason({ locked }, false, request.method))
            val handler = mockk<ApiHandler>()
            val receipt = ApiResponse.Success("headless executor")
            every { request.handlerCall(handler) } returns receipt
            var withheld: String? = null
            val result = dispatchPortalCommand(request.command(), true, { locked }, null,
                headless = { check(supported); ActionDispatcher(handler) }, onWithheld = { withheld = it })
            if (supported) assertSame(request.method, receipt, result)
            else assertEquals(ApiResponse.Error("NOT_DISPATCHED:$expectedWait"), result)
            assertEquals(if (supported) null else request.method, withheld)
            verify(exactly = if (supported) 1 else 0) { request.handlerCall(handler) }
        }
    }

    @Test fun serviceReconnectRetainsTheKeyDestinationWithoutSavingFocusedInput() {
        val locked = KeepAliveStatus(false, false, true, true, true, 0, 0, null)
        val binding = JSONObject()
        val receipt = JSONObject().put("id", "test").put("status", "error")
        for ((code, wait) in listOf(3 to null, 4 to null, 66 to "DEVICE_LOCKED")) {
            savePortalReceipt(binding, receipt, "keyboard/key", code)
            savePortalReceipt(binding, null, null)
            val restored = JSONObject(binding.toString())
            assertEquals(wait, portalWaitReason({ locked }, true, restored.getString("waitingMethod"), restored.getInt("waitingKeyCode")))
        }
        savePortalReceipt(binding, receipt, "keyboard/input")
        assertFalse(binding.has("waitingKeyCode"))
        assertEquals("DEVICE_LOCKED", portalWaitReason({ locked }, true, "keyboard/key"))
    }

    @Test fun dispatcherErrorsSurviveTheAdapterAndRevokedOrWiderRequestsNeverReachIt() {
        val locked = KeepAliveStatus(false, false, true, true, true, 0, 0, null)
        val handler = mockk<ApiHandler>()
        val error = ApiResponse.Error("No active window")
        every { handler.getStateFull(false) } returns error
        val command = requests.first { it.method == "state" }.command()
        val connected = ActionDispatcher(handler)
        fun run(current: Boolean) = dispatchPortalCommand(command, current, { locked }, connected,
            headless = { error("unexpected headless call") }, onWithheld = { error("unexpected wait: $it") })
        assertSame(error, run(true))
        assertEquals(ApiResponse.Error("portal_assignment_revoked"), run(false))
        command.put("method", "files/delete")
        assertEquals(ApiResponse.Error("portal_action_denied"), run(true))
        verify(exactly = 1) { handler.getStateFull(false) }
    }

    @Test fun deliveryMatchesDirectDispatchOrTheDocumentedInputRestriction() {
        val awake = KeepAliveStatus(false, false, true, false, false, 0, 0, null)
        val surfaces = listOf(awake, awake.copy(deviceLocked = true), awake.copy(keyguardLocked = true),
            awake.copy(interactive = false))
        for (request in requests) {
            val handler = mockk<ApiHandler>()
            val expected = ApiResponse.Success("executor receipt")
            every { request.handlerCall(handler) } returns expected
            val portal = ActionDispatcher(handler)
            val id = "fixture-command"
            val params = JSONObject(request.params)
            fun direct() = portal.dispatch(request.method, params, ActionDispatcher.Origin.WEBSOCKET_REVERSE, id)
            val baseline = direct()
            assertSame(request.method, expected, baseline)
            var expectedCalls = 1
            for (surface in surfaces) {
                val label = "${request.method} on $surface"
                val expectedWait = if (request.needsUnlockedInput) when {
                    surface.deviceLocked -> "DEVICE_LOCKED"
                    surface.keyguardLocked -> "KEYGUARD_LOCKED"
                    !surface.interactive -> "SCREEN_OFF"
                    else -> null
                } else null
                // A suspended job must be able to claim its next command after restart.
                assertEquals(label, expectedWait, portalWaitReason({ surface }, true, request.method, params.optInt("key_code", -1)))
                var withheld: String? = null
                val result = dispatchPortalCommand(request.command(), true, { surface }, portal,
                    headless = { error("unexpected headless call") }, onWithheld = { withheld = it })
                assertEquals(label, if (expectedWait == null) null else request.method, withheld)
                if (expectedWait == null) {
                    assertSame(label, baseline, result)
                    expectedCalls++
                } else assertEquals(label, ApiResponse.Error("NOT_DISPATCHED:$expectedWait"), result)
            }
            verify(exactly = expectedCalls) { request.handlerCall(handler) }
        }
    }
}
