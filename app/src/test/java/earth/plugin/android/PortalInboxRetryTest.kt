package earth.plugin.android

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PortalInboxRetryTest {
    private fun bound() = JSONObject().put("job", "one").put("key", "pairing")
        .put("receipt", JSONObject().put("id", "unacknowledged"))

    @Test fun closingStopsPollingButExplicitReconnectUsesSameProofAndReceipt() {
        val records = JSONObject().put("origin", bound())
        val claimed = JSONObject(records.getJSONObject("origin").toString())
        settlePortalPoll(records, "origin", claimed, 410, "PORTAL_JOB_CLOSED")
        val saved = records.getJSONObject("origin")
        assertFalse(portalPolling(saved))
        assertFalse(reconnectPortalInbox(records, "unrelated"))
        assertTrue(reconnectPortalInbox(records, "one"))
        settlePortalPoll(records, "origin", claimed, 410, "PORTAL_JOB_CLOSED")
        assertTrue(portalPolling(saved))
        assertEquals("pairing", saved.getString("key"))
        assertEquals("unacknowledged", saved.getJSONObject("receipt").getString("id"))
    }

    @Test fun onlyAConfirmedMissingAssignmentRetiresTheCredential() {
        val records = JSONObject().put("origin", bound())
        val old = JSONObject(records.getJSONObject("origin").toString())
        settlePortalPoll(records, "origin", old, 404, "PAGE_NOT_FOUND")
        assertTrue(portalPolling(records.getJSONObject("origin")))
        settlePortalPoll(records, "origin", old, 404, "PORTAL_ASSIGNMENT_NOT_FOUND")
        assertFalse(records.has("origin"))
        assertFalse(reconnectPortalInbox(records, "one"))
    }
}
