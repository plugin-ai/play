package earth.plugin.android

import earth.plugin.portal.taskprompt.PortalTaskDraft
import earth.plugin.portal.taskprompt.PortalTaskSettings
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class PortalConversationTest {
    @Test fun openQuestionRoutesTextToItsOwnGenerationAndNeverTreatsTextAsApproval() {
        val doc = JSONObject("""{"agentId":"a","jobId":"j","messages":[],"previousMessagesCursor":"p",
            "interaction":{"kind":"required_input","interactionId":"q","generation":3,"allowFreeText":true}}""")
        val thread = PortalConversationProjection.thread("a", doc)
        assertEquals("p", thread.previousCursor)
        val target = requireNotNull(thread.interaction)
        assertTrue(target.acceptsText)
        val body = target.inputBody("ready")
        assertEquals(3, body.getInt("generation"))
        assertEquals("PROVIDE_INPUT", body.getJSONObject("response").getString("type"))
        assertEquals("ready", body.getJSONObject("response").getString("value"))
        assertEquals(body.getString("clientRequestId"), target.inputBody("ready").getString("clientRequestId"))
        doc.getJSONObject("interaction").put("kind", "approval")
        assertFalse(requireNotNull(PortalConversationProjection.thread("a", doc).interaction).acceptsText)
        doc.remove("interaction")
        assertNull(PortalConversationProjection.thread("a", doc).interaction)
    }

    @Test fun catalogPreservesServerOrderNullableStateAndOpaqueCursor() {
        val page = PortalConversationProjection.catalog(JSONObject("""{"agents":[
            {"agentId":"b","title":"Invoice","jobStatus":"WAITING_FOR_USER"},
            {"agentId":"a","title":"Travel","jobStatus":null}],"nextCursor":"bk+/="}"""))
        assertEquals(listOf("b", "a"), page.agents.map { it.agentId })
        assertEquals("Invoice", page.agents.first().title)
        assertNull(page.agents.last().jobStatus)
        assertEquals("bk+/=", page.nextCursor)
        assertNull(PortalConversationProjection.catalog(JSONObject("""{"agents":[],"nextCursor":null}""")).nextCursor)
    }

    @Test fun conversationReadsPublicPartsAndAttachmentsWithoutAnyDeviceReceipt() {
        val page = PortalConversationProjection.messages("other-device-agent", JSONObject("""{
            "agentId":"other-device-agent","previousCursor":"older=","messages":[
            {"id":"1","role":"user","parts":[{"ordinal":0,"text":"Check"},{"ordinal":1,"text":" "},{"ordinal":2,"text":"this"}],
             "attachments":[{"name":"invoice.pdf"}]},
            {"id":"2","role":"assistant","kind":"QUESTION","parts":[{"text":"Which month?"}]},
            {"id":"3","role":"user","parts":[],"attachments":[{"name":"response.txt"}]},
            {"id":"4","role":"assistant","kind":"FAILURE","state":"INTERRUPTED","parts":[{"text":"Interrupted"}]},
            {"id":"5","role":"system","parts":[{"text":"not public dialogue"}]}]}"""))
        assertEquals("older=", page.previousCursor)
        assertEquals(listOf("1","2","3","4"), page.messages.map { it.id })
        assertEquals(listOf("Check this\ninvoice.pdf","Which month?","response.txt","Interrupted"), page.messages.map { it.text })
        assertThrows(IOException::class.java) {
            PortalConversationProjection.messages("wrong", JSONObject("""{"agentId":"other","messages":[]}"""))
        }
    }

    @Test fun directedDraftIdentitySurvivesRecoveryAndCannotBeReusedForAnotherConversation() {
        val source = PortalTaskDraft("inspect", PortalTaskSettings(), agentId="retained-agent")
        val record = PortalJobAdmission.encodeDraft(source, "voice")
        assertEquals(source, PortalJobAdmission.decodeDraft(record))
        var snapshot = "{}"
        var first = ""
        assertThrows(IOException::class.java) {
            PortalJobAdmission.admit(record.toString(), JSONObject(snapshot), { snapshot=it.toString() }) {
                first=it
                throw IOException("reply lost")
            }
        }
        val elsewhere = PortalJobAdmission.encodeDraft(source.copy(agentId="other-agent"), "voice")
        assertThrows(IOException::class.java) {
            PortalJobAdmission.admit(elsewhere.toString(), JSONObject(snapshot), {}) { error("wrong target sent") }
        }
        val result = PortalJobAdmission.admit(record.toString(), JSONObject(snapshot), {}) {
            assertEquals(first,it)
            JSONObject("""{"agentId":"retained-agent","messageId":"m","jobId":"j"}""")
        }
        assertEquals("retained-agent",result.getString("agentId"))
    }

    @Test fun directedAdmissionRejectsForeignAndNullReceiptsBeforePersistence() {
        for (received in listOf("another-agent", JSONObject.NULL)) {
            var snapshot = "{}"
            assertThrows(IOException::class.java) {
                PortalJobAdmission.admit("fingerprint", JSONObject(snapshot), { snapshot = it.toString() }, "agent") {
                    JSONObject().put("agentId", received).put("jobId", "j").put("messageId", "m")
                }
            }
            assertFalse(JSONObject(snapshot).has("receipt"))
        }
    }

    @Test fun accountReentryIsSpecificToMissingOrExpiredCredentials() {
        assertTrue(PluginApi.requiresSignIn(PluginApi.MissingSession()))
        assertTrue(PluginApi.requiresSignIn(PluginApi.Failure(401,"INVALID_TOKEN","expired")))
        assertFalse(PluginApi.requiresSignIn(PluginApi.Failure(403,"FORBIDDEN","inaccessible")))
        assertFalse(PluginApi.requiresSignIn(IOException("network")))
    }

    @Test fun directedAdmissionUsesEncodedResourceAndMatchingBody() {
        assertTrue(PluginApi.admissionUrl(null).endsWith("/agents"))
        assertTrue(PluginApi.admissionUrl("agent/a").endsWith("/agents/agent%2Fa/messages"))
        assertEquals("NEW_AGENT",PluginApi.admissionBody(null,"inspect","r").getJSONObject("target").getString("type"))
        val existing=PluginApi.admissionBody("selected","inspect","same-id")
        assertEquals("same-id",existing.getString("clientRequestId"))
        assertEquals("EXISTING_AGENT",existing.getJSONObject("target").getString("type"))
        assertEquals("selected",existing.getJSONObject("target").getString("agentId"))
    }
}
