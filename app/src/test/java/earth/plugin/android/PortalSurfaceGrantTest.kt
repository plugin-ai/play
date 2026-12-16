package earth.plugin.android

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalSurfaceGrantTest {
    @Test fun acceptsLauncherEntryAndReadOnlyObservation() {
        assertTrue(isGrantedPortalAction("app", JSONObject("""{"package":"com.android.settings"}""")))
        assertTrue(isGrantedPortalAction("state", JSONObject("""{"filter":false}""")))
        assertTrue(isGrantedPortalAction("packages", JSONObject()))
    }

    @Test fun acceptsStockMobileRunNavigationCommands() {
        assertTrue(isGrantedPortalAction("tap", JSONObject("""{"x":10,"y":20}""")))
        assertTrue(isGrantedPortalAction("swipe", JSONObject("""{"startX":100,"startY":800,"endX":100,"endY":300,"duration":1000.0}""")))
        assertTrue(isGrantedPortalAction("keyboard/input", JSONObject("""{"base64_text":"dGVzdA==","clear":false}""")))
        assertTrue(isGrantedPortalAction("keyboard/key", JSONObject("""{"key_code":4}""")))
    }

    @Test fun rejectsMalformedInteractiveCommandsAndSystemAdministration() {
        assertFalse(isGrantedPortalAction("tap", JSONObject("""{"x":"1","y":2}""")))
        assertFalse(isGrantedPortalAction("tap", JSONObject("""{"x":1.5,"y":2}""")))
        assertFalse(isGrantedPortalAction("keyboard/input", JSONObject("""{"base64_text":"dGVzdA==","clear":"false"}""")))
        assertFalse(isGrantedPortalAction("keyboard/key", JSONObject("""{"key_code":4,"token":"extra"}""")))
        assertFalse(isGrantedPortalAction("keyboard/key", JSONObject("""{"key_code":26}""")))
        assertFalse(isGrantedPortalAction("keyboard/input", JSONObject("""{"base64_text":"!"}""")))
        assertTrue(isGrantedPortalAction("swipe", JSONObject("""{"startX":5,"startY":10,"endX":5,"endY":0,"duration":100.5}""")))
        assertFalse(isGrantedPortalAction("app/stop", JSONObject("""{"package":"com.example"}""")))
    }

    @Test fun rejectsWiderCapabilitiesAndExtraParameters() {
        assertFalse(isGrantedPortalAction("files/delete", JSONObject()))
        assertFalse(isGrantedPortalAction("app", JSONObject("""{"package":"com.example","activity":".Private"}""")))
        assertFalse(isGrantedPortalAction("app", JSONObject("""{"package":"com.example","stopBeforeLaunch":true}""")))
        assertFalse(isGrantedPortalAction("state", JSONObject("""{"filter":"true"}""")))
    }
}
