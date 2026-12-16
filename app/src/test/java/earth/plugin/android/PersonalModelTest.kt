package earth.plugin.android

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PersonalModelTest {
    @Test fun baseRequiresHttpsAndNoEmbeddedCredential() {
        assertEquals("https://example.org/v1/chat/completions", PersonalProvider.endpoint("https://example.org/v1/").toString())
        for (bad in listOf("http://example.org", "https://u:p@example.org", "https://example.org/?key=s", "https://example.org/#test"))
            assertThrows(IllegalArgumentException::class.java) { PersonalProvider.endpoint(bad) }
    }

    @Test fun oneDeviceReceiptFlowsBackToTheSelectedModel() {
        val events = mutableListOf<String>()
        val messages = JSONArray()
        val answer = personalTurn(messages, 3, model = {
            if (it.length() == 0) tool("version") else {
                assertTrue(it.getJSONObject(it.length()-1).getString("content").contains("1.2.3"))
                JSONObject().put("content", "The device reports 1.2.3")
            }
        }, dispatch = { _, _ -> events.add("device"); """{"result":"1.2.3"}""" }, checkpoint = { events.add(it) })
        assertEquals("The device reports 1.2.3", answer)
        assertEquals(listOf("dispatching", "device", "planning"), events)
    }

    @Test fun malformedAndUnadvertisedCallsNeverReachThePhone() {
        for (message in listOf(tool("delete_app"), tool("tap", """{"x":4}"""))) {
            assertThrows(Exception::class.java) { personalTurn(JSONArray(), 2, { message }, { _, _ -> fail("dispatched"); "" }, {}) }
        }
    }
    @Test fun aWithheldActionPausesAfterSavingItsReceipt() {
        val history = JSONArray()
        val phases = mutableListOf<String>()
        val failure = assertThrows(java.io.IOException::class.java) {
            personalTurn(history, 2, { tool("version") }, { _, _ ->
                """{"status":"error","error":"NOT_DISPATCHED:DEVICE_LOCKED"}"""
            }, { phases.add(it) })
        }
        assertTrue(failure.message!!.contains("Unlock"))
        assertEquals(listOf("dispatching", "planning"), phases)
        assertEquals("tool", history.getJSONObject(1).getString("role"))
    }

    @Test fun checkpointFailurePreventsDeviceEffects() {
        assertThrows(java.io.IOException::class.java) {
            personalTurn(JSONArray(), 2, { tool("version") }, { _, _ -> fail("dispatched"); "" },
                { throw java.io.IOException("storage unavailable") })
        }
    }

    private fun tool(name: String,args: String = "{}") = JSONObject().put("tool_calls", JSONArray().put(
        JSONObject().put("id","call-1").put("type","function").put("function",JSONObject().put("name",name).put("arguments",args))))
}
