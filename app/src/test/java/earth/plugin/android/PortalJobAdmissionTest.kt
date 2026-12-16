package earth.plugin.android

import earth.plugin.portal.taskprompt.PortalTaskDraft
import earth.plugin.portal.taskprompt.PortalTaskSettings
import earth.plugin.portal.taskprompt.PortalWaitReason
import earth.plugin.portal.taskprompt.PortalTaskTracking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class PortalJobAdmissionTest {
    @Test fun stepBudgetSurvivesLostAdmissionsAndOldDefaultOutboxRecords() {
        val old = JSONObject().put("prompt", "read").put("returnToPortal", false)
        for (limit in listOf(1, 7, 100, 1000)) {
            val task = earth.plugin.portal.taskprompt.PortalTaskDraft("read",
                earth.plugin.portal.taskprompt.PortalTaskSettings(maxSteps = limit), false)
            val wire = PortalJobAdmission.encodeDraft(task, null)
            assertEquals(limit, PortalJobAdmission.decodeDraft(wire).settings.maxSteps)
            if (limit == 100) assertEquals(old.toString(), wire.toString())
            else assertNotEquals(old.toString(), wire.toString())
        }
        assertEquals(100, PortalJobAdmission.decodeDraft(old).settings.maxSteps)
    }

    @Test fun aScopedTriggerCannotBecomeAnUnscopedAdmission() {
        val draft = PortalTaskDraft("review incoming notifications", PortalTaskSettings())
        for (sender in listOf("package-first", "package-second")) {
            val error = assertThrows(IOException::class.java) {
                PortalJobAdmission.encodeDraft(draft.copy(memoryNamespace = sender), "rule")
            }
            assertEquals("This backend cannot isolate this task’s memory scope.", error.message)
        }
        assertEquals(draft.prompt, PortalJobAdmission.encodeDraft(draft, "rule").getString("prompt"))
    }

    @Test fun lostReceiptAndRestartReuseTheRequestIdentity() {
        var snapshot = "{}"
        val issued = mutableListOf<String>()
        fun attempt(prompt: String): JSONObject =
            PortalJobAdmission.admit(prompt, JSONObject(snapshot), { snapshot = it.toString() }) { id ->
                issued += id
                if (issued.size == 1) throw IOException("response lost")
                JSONObject().put("jobId", "job").put("agentId", "agent").put("messageId", "message")
            }
        try { attempt("inspect a local app"); fail() } catch (_: IOException) {}
        try { attempt("schedule a reminder"); fail() } catch (_: IOException) {}
        assertEquals("job", attempt("inspect a local app").getString("jobId"))
        assertEquals(2, issued.size)
        assertEquals(issued.first(), issued.last())
        assertEquals("job", attempt("inspect a local app").getString("jobId"))
        assertEquals(2, issued.size)
    }

    @Test fun deviceWaitKeepsTheOriginalTaskTrackedAndReflectsResumption() {
        val receipt = JSONObject("""{"agentId":"a","messageId":"m","jobId":"j"}""")
        val thread = JSONObject("""{"agentId":"a","jobId":"j","jobStatus":"WAITING_FOR_DEVICE","messages":[]}""")
        val paused = PortalJobAdmission.details(receipt, thread)
        assertEquals(PortalTaskTracking.STATUS_PAUSED, paused.status)
        assertEquals(PortalWaitReason.DEVICE, paused.waitReason)
        assertEquals(PortalWaitReason.PERSON, PortalJobAdmission.details(receipt, thread.put("jobStatus", "WAITING_FOR_USER")).waitReason)
        assertEquals(PortalWaitReason.AUTHORIZATION, PortalJobAdmission.details(receipt, thread.put("jobStatus", "AUTHORIZATION_BLOCKED")).waitReason)
        thread.put("jobStatus", "RETRY_SCHEDULED")
        assertEquals(PortalTaskTracking.STATUS_RETRY_SCHEDULED, PortalJobAdmission.details(receipt, thread).status)
        thread.put("jobStatus", "RUNNING")
        assertEquals(PortalTaskTracking.STATUS_RUNNING, PortalJobAdmission.details(receipt, thread).status)
    }

    @Test fun committedThreadProjectionShowsOriginalPromptAndMatchingFinalResponse() {
        val receipt = JSONObject("""{"agentId":"a","jobId":"j","messageId":"msg_current"}""")
        val thread = JSONObject("""{"agentId":"a","jobId":"j","jobStatus":"COMPLETED","previousMessagesCursor":null,"messages":[
            {"role":"assistant","id":"msg_older_answer","kind":"FINAL_RESPONSE","state":"COMMITTED","parts":[{"text":"older"}]},
            {"role":"user","id":"msg_current","kind":"USER_MESSAGE","state":"COMMITTED","parts":[{"ordinal":0,"text":"Inspect this setting"}]},
            {"role":"assistant","id":"msg_progress","kind":"WORK_UPDATE","state":"COMMITTED","parts":[{"text":"working"}]},
            {"role":"assistant","id":"msg_answer","kind":"FINAL_RESPONSE","state":"COMMITTED","parts":[{"ordinal":0,"text":"Setting is "},{"ordinal":1,"text":"enabled"}]},
            {"role":"user","id":"msg_later","kind":"USER_MESSAGE","state":"COMMITTED","parts":[{"text":"Next request"}]}
        ]}""")
        val details = PortalJobAdmission.details(receipt, thread)
        assertEquals("Inspect this setting", details.prompt)
        assertEquals("Setting is enabled", details.summary)
    }

    @Test fun olderJobUsesItsOwnStatusAndFollowsMessageBoundariesAcrossPages() {
        val receipt = JSONObject("""{"agentId":"a","jobId":"old","messageId":"m","prompt":"original"}""")
        val latest = JSONObject("""{"agentId":"a","jobId":"new","jobStatus":"FAILED","failure":{"message":"different failure"},"previousMessagesCursor":"cursor","messages":[
            {"role":"assistant","kind":"FINAL_RESPONSE","state":"COMMITTED","parts":[{"text":"original answer"}]},
            {"role":"user","id":"new-message"},{"role":"assistant","kind":"FINAL_RESPONSE","state":"COMMITTED","parts":[{"text":"different answer"}]}]}""")
        val page = JSONObject("""{"agentId":"a","messages":[{"role":"user","id":"m"}],"previousCursor":null}""")
        val details = PortalJobAdmission.details(receipt, latest, { jobId ->
            assertEquals("old", jobId)
            JSONObject().put("jobId", jobId).put("jobStatus", "COMPLETED")
        }) { cursor ->
            assertEquals("cursor", cursor)
            page
        }
        assertEquals("completed", details.status)
        assertEquals("original answer", details.summary)
        assertNull(details.message)
        assertThrows(IOException::class.java) {
            PortalJobAdmission.details(receipt, latest, { latest }) { page }
        }
        assertThrows(IOException::class.java) {
            PortalJobAdmission.details(receipt, latest, { JSONObject().put("jobId", "old").put("jobStatus", "RUNNING") }) {
                page.put("agentId", "other")
            }
        }
    }

    @Test fun turnProjectionRejectsForeignJobAndLaterResponses() {
        val receipt = JSONObject("""{"agentId":"a","messageId":"m","jobId":"j","prompt":"Saved prompt"}""")
        val thread = JSONObject("""{"agentId":"a","jobId":"j","jobStatus":"COMPLETED","messages":[{"id":"m","role":"user"},{"id":"other","role":"user"},{"role":"assistant","state":"COMMITTED","kind":"FINAL_RESPONSE","parts":[{"text":"later"}]}]}""")
        assertEquals("Saved prompt", PortalJobAdmission.details(receipt, thread).prompt)
        assertNull(PortalJobAdmission.details(receipt, thread).summary)
        thread.put("jobId", "different")
        try { PortalJobAdmission.details(receipt, thread); fail() } catch (_: IOException) {}
    }
}
