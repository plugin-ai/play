package earth.plugin.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import earth.plugin.portal.api.ApiResponse
import earth.plugin.portal.service.ActionDispatcher
import earth.plugin.portal.service.buildHeadlessActionDispatcher
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PortalJobDeviceParityTest {
    @Test fun headlessJobReturnsTheInstalledPackageVersionFromPortal() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dispatcher = ctx.buildHeadlessActionDispatcher()
        val expected = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        val command = JSONObject().put("id", "probe").put("method", "version").put("params", JSONObject())
        val direct = dispatcher.dispatch("version", JSONObject(), ActionDispatcher.Origin.WEBSOCKET_REVERSE, "probe")
        assertEquals(ApiResponse.Success(requireNotNull(expected)), direct)
        val relayed = dispatchPortalCommand(command, true,
            surface = { error("version consulted display readiness") },
            connected = null, headless = { dispatcher }, onWithheld = { error("version withheld") })
        assertEquals(direct, relayed)
    }
}
