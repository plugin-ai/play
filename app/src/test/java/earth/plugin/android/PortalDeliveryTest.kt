package earth.plugin.android

import earth.plugin.portal.keepalive.KeepAliveStatus
import earth.plugin.portal.api.ApiResponse
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class PortalDeliveryTest {
    @Test fun screenLockAloneCannotWithholdAnUnknownCommandOrScreenIndependentRead() {
        val locked = KeepAliveStatus(false, false, false, true, true, 0, 0, null)
        val available = claimPortalCommand(portalWaitReason({ locked }, true)) { body ->
            if (body.optBoolean("ready", true))
                JSONObject().put("command", JSONObject().put("method", "time"))
            else JSONObject()
        }
        assertEquals("time", available?.optString("method"))
    }

    @Test fun aProtectedCommandStaysParkedAcrossPollsUntilItsSurfaceBecomesUsable() {
        val awake = KeepAliveStatus(false, false, true, false, false, 0, 0, null)
        val locked = awake.copy(keyguardLocked = true)
        for (method in listOf("packages", "version", "time")) {
            assertNull(portalWaitReason({ locked }, true, method))
            val missingService = if (method == "version") null else "ACCESSIBILITY_UNAVAILABLE"
            assertEquals(missingService, portalWaitReason({ locked }, false, method))
        }
        for (method in listOf("tap", "keyboard/input", "future-method")) {
            assertEquals("KEYGUARD_LOCKED", portalWaitReason({ locked }, true, method))
            assertNull(portalWaitReason({ awake }, true, method))
        }
    }

    @Test fun resumedStateReadReturnsStockObservationOnSecureLock() {
        val locked = KeepAliveStatus(false, false, false, true, true, 0, 0, null)
        val command = JSONObject("""{"id":"read","method":"state","params":{}}""")
        val saved = JSONObject().put("waitingMethod", "state")
        val reason = portalWaitReason({ locked }, true, saved.getString("waitingMethod"))
        assertSame(command, claimPortalCommand(reason) { JSONObject().put("command", command) })
        val observed = ApiResponse.RawObject(JSONObject("""{"a11y_tree":{},"phone_state":{"packageName":"com.android.systemui"},"device_context":{}}"""))
        val unavailable = ApiResponse.Error("No active window or root filtered out")
        for (stock in listOf(observed, unavailable)) {
            val atDispatch = portalWaitReason({ locked }, true, command.getString("method"))
            assertSame(stock, dispatchOnReadyPortal(atDispatch) { stock })
        }
    }

    @Test fun resumedScrollReturnsDispatchersReceiptEvenWhileLocked() {
        val locked = KeepAliveStatus(false, false, true, true, true, 0, 0, null)
        val command = JSONObject("""{"id":"scroll","method":"swipe","params":{"startX":540,"startY":1800,"endX":540,"endY":600,"duration":500}}""")
        val saved = JSONObject().put("waitingMethod", "swipe")
        val claimReason = portalWaitReason({ locked }, true, saved.getString("waitingMethod"))
        assertSame(command, claimPortalCommand(claimReason) { JSONObject().put("command", command) })
        assertTrue(isGrantedPortalAction("swipe", command.getJSONObject("params")))
        val dispatchReason = portalWaitReason({ locked }, true, command.getString("method"))
        for (stock in listOf(ApiResponse.Success("Swipe performed"), ApiResponse.Error("Failed to perform swipe"))) {
            assertSame(stock, dispatchOnReadyPortal(dispatchReason) { stock })
        }
        assertEquals("ACCESSIBILITY_UNAVAILABLE", portalWaitReason({ locked }, false, "swipe"))
    }

    @Test fun explicitAppLaunchUsesStockDispatcherWhileTheDisplayIsLocked() {
        val locked = KeepAliveStatus(false, false, false, true, true, 0, 0, null)
        val reason = portalWaitReason({ locked }, true, "app")
        val failure = ApiResponse.Error("Package unavailable")
        assertSame(failure, dispatchOnReadyPortal(reason) { failure })
        assertEquals("ACCESSIBILITY_UNAVAILABLE", portalWaitReason({ locked }, false, "app"))
    }

    @Test fun acknowledgingAWithheldReceiptPreservesItsRequirementAcrossRestart() {
        val binding = JSONObject().put("job", "same-job")
        val receipt = JSONObject().put("id", "c1").put("status", "error").put("error", "NOT_DISPATCHED:DEVICE_LOCKED")
        savePortalReceipt(binding, receipt, "tap")
        val restored = JSONObject(binding.toString())
        assertEquals("c1", restored.getJSONObject("receipt").getString("id"))
        savePortalReceipt(restored, null, null)
        val locked = KeepAliveStatus(false, false, false, true, true, 0, 0, null)
        assertFalse(restored.has("receipt"))
        assertEquals("DEVICE_LOCKED", portalWaitReason({ locked }, true, restored.getString("waitingMethod")))
        savePortalReceipt(restored, JSONObject().put("id", "c2"), null)
        assertFalse(restored.has("waitingMethod"))
        assertEquals("same-job", restored.getString("job"))
    }

    @Test fun reportsActualReadinessBeforeClaimAndNeverTakesACommandWhileUnavailable() {
        val awake = KeepAliveStatus(false, false, true, false, false, 0, 0, null)
        val command = JSONObject("""{"id":"c1","method":"tap","params":{"x":3,"y":5}}""")
        for ((status, expected) in listOf(
            awake.copy(interactive = false, deviceLocked = true) to "DEVICE_LOCKED",
            awake.copy(interactive = false) to "SCREEN_OFF",
            awake.copy(keyguardLocked = true) to "KEYGUARD_LOCKED",
            awake to "ACCESSIBILITY_UNAVAILABLE",
        )) {
            val reason = portalWaitReason({ status }, accessibilityAvailable = status != awake, method = "tap")
            assertEquals(expected, reason)
            val result = claimPortalCommand(reason) { body ->
                assertFalse(body.getBoolean("ready"))
                assertEquals(expected, body.getString("reason"))
                JSONObject().put("command", command)
            }
            assertNull(result)
        }
        val fresh = claimPortalCommand(portalWaitReason({ awake }, true)) { body ->
            assertEquals(0, body.length())
            JSONObject().put("command", command)
        }
        assertEquals("c1", fresh?.getString("id"))
    }

    @Test fun lockAfterClaimHandsTheCommandBackWithoutAnyDispatch() {
        val command = JSONObject("""{"id":"race","method":"keyboard/key","params":{"key_code":66}}""")
        var saved: JSONObject? = null
        var receipt: JSONObject? = null
        PortalDelivery(
            { command },
            { JSONObject(dispatchOnReadyPortal("DEVICE_LOCKED") { error("locked surface received a key") }.toJson(it.getString("id"))) },
            { saved = it },
            { receipt = it },
        ).step(null)
        assertNull(saved)
        assertEquals("race", receipt!!.getString("id"))
        assertEquals("error", receipt!!.getString("status"))
        assertEquals("NOT_DISPATCHED:DEVICE_LOCKED", receipt!!.getString("error"))

        val upstream = ApiResponse.Error("IME unavailable")
        assertSame(upstream, dispatchOnReadyPortal(null) { upstream })
    }

    @Test fun lostAcknowledgmentRetriesOnlyTheReceipt() {
        var saved: JSONObject? = null
        var actions = 0
        var claims = 0
        val receipts = mutableListOf<String>()
        val delivery = PortalDelivery(
            claim = { claims++; JSONObject("""{"id":"c1","method":"tap","params":{}}""") },
            dispatch = { actions++; JSONObject("""{"id":"c1","status":"success","result":42}""") },
            save = { saved = it },
            acknowledge = {
                receipts.add(it.toString())
                if (receipts.size == 1) throw IOException("lost response")
            },
        )
        try { delivery.step(null); fail("expected lost acknowledgement") } catch (_: IOException) { }
        delivery.step(saved)
        assertNull(saved)
        assertEquals(1, actions)
        assertEquals(1, claims)
        assertEquals(receipts[0], receipts[1])
    }

    @Test fun deathDuringDispatchReturnsUncertainWithoutRepeatingAction() {
        var saved: JSONObject? = null
        val command = JSONObject("""{"id":"c2","method":"swipe","params":{}}""")
        val original = PortalDelivery({ command }, { throw AssertionError("process death") }, { saved = it }, {})
        try { original.step(null) } catch (_: AssertionError) { }
        var observed = ""
        PortalDelivery({ error("second claim") }, { error("duplicate action") }, {},
            { observed = it.getString("error") }).step(saved)
        assertEquals("execution_outcome_unknown", observed)
    }
}
