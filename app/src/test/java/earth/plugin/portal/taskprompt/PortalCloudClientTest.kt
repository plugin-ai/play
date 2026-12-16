package earth.plugin.portal.taskprompt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalCloudClientTest {

    @Test
    fun defaultModel_matchesServerCatalogDefault() {
        assertEquals("mobilerun/mobile-agent-fast", PortalCloudClient.DEFAULT_MODEL_ID)
    }

    @Test
    fun deriveRestBaseUrl_convertsDefaultJoinUrl() {
        val url = "wss://api.mobilerun.ai/v1/providers/personal/join"

        assertEquals("https://api.mobilerun.ai/v1", PortalCloudClient.deriveRestBaseUrl(url))
    }

    @Test
    fun deriveRestBaseUrl_returnsNullForUnsupportedPath() {
        val url = "wss://api.mobilerun.ai/ws"

        assertNull(PortalCloudClient.deriveRestBaseUrl(url))
    }

    @Test
    fun deriveCloudBaseUrl_convertsApiHostToCloudHost() {
        val url = "wss://api.mobilerun.ai/v1/providers/personal/join"

        assertEquals("https://cloud.mobilerun.ai", PortalCloudClient.deriveCloudBaseUrl(url))
    }

    @Test
    fun deriveCloudBaseUrl_acceptsCloudHost() {
        val url = "wss://cloud.mobilerun.ai/v1/providers/personal/join"

        assertEquals("https://cloud.mobilerun.ai", PortalCloudClient.deriveCloudBaseUrl(url))
    }

    @Test
    fun deriveCloudBaseUrl_returnsNullForUnsupportedCustomHost() {
        val url = "wss://portal.example.com/v1/providers/personal/join"

        assertNull(PortalCloudClient.deriveCloudBaseUrl(url))
    }

    @Test
    fun isUpstreamCloudConnection_acceptsEquivalentProviderUrlVariants() {
        val defaultUrl = "wss://api.mobilerun.ai/v1/providers/personal/join"

        assertTrue(PortalCloudClient.isUpstreamCloudConnection(defaultUrl, defaultUrl))
        assertTrue(
            PortalCloudClient.isUpstreamCloudConnection(
                "wss://cloud.mobilerun.ai/v1/providers/personal/join",
                defaultUrl,
            ),
        )
        assertTrue(
            PortalCloudClient.isUpstreamCloudConnection(
                "  wss://cloud.mobilerun.ai/v1/providers/personal/join/  ",
                defaultUrl,
            ),
        )
        assertTrue(
            PortalCloudClient.isUpstreamCloudConnection(
                "wss://api.mobilerun.ai:443/v1/providers/personal/join",
                defaultUrl,
            ),
        )
    }

    @Test
    fun isUpstreamCloudConnection_rejectsUnsupportedHostsPathsAndPorts() {
        val defaultUrl = "wss://api.mobilerun.ai/v1/providers/personal/join"

        assertFalse(
            PortalCloudClient.isUpstreamCloudConnection(
                "wss://api.mobilerun.ai:8443/v1/providers/personal/join",
                defaultUrl,
            ),
        )
        assertFalse(
            PortalCloudClient.isUpstreamCloudConnection(
                "wss://portal.example.com/v1/providers/personal/join",
                defaultUrl,
            ),
        )
        assertFalse(
            PortalCloudClient.isUpstreamCloudConnection(
                "wss://api.mobilerun.ai/ws",
                defaultUrl,
            ),
        )
    }

    @Test
    fun selectAvailableModelId_usesOnlyServerReturnedModels() {
        val serverModels = listOf(
            "mobilerun/mobile-agent-fast",
            "google/gemini-3.5-flash",
            "openai/gpt-5.4-mini",
        )

        assertEquals(
            "google/gemini-3.5-flash",
            PortalCloudClient.selectAvailableModelId("google/gemini-3.5-flash", serverModels),
        )
        assertEquals(
            "mobilerun/mobile-agent-fast",
            PortalCloudClient.selectAvailableModelId("missing/model", serverModels),
        )
        assertEquals(
            "mobilerun/mobile-agent-fast",
            PortalCloudClient.selectAvailableModelId(null, serverModels),
        )
        assertNull(PortalCloudClient.selectAvailableModelId("missing/model", emptyList()))
    }
}
