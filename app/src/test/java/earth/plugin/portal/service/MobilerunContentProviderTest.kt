package earth.plugin.portal.service

import com.mobilerun.portal.service.CloudTaskLaunchInvoker
import com.mobilerun.portal.service.buildCloudStatusResponse
import com.mobilerun.portal.service.buildDeviceAudioStatus
import com.mobilerun.portal.service.buildStreamSessionLimitResponse
import com.mobilerun.portal.service.ensureLocalServerHostAvailableForEnable
import com.mobilerun.portal.service.ensurePortalServiceIfNoA11y
import com.mobilerun.portal.service.handleCloudTaskLaunchInsert
import com.mobilerun.portal.service.handleDeviceAudioInsert
import com.mobilerun.portal.service.handleKeepScreenAwakeInsert
import com.mobilerun.portal.service.handleNoA11yModeInsert
import com.mobilerun.portal.service.handleSmsGatewayInsert
import com.mobilerun.portal.service.handleSocketServerToggleInsert
import com.mobilerun.portal.service.handleStreamSessionLimitInsert
import com.mobilerun.portal.service.handleWebSocketServerToggleInsert

import android.content.ContentValues
import android.content.Context
import android.util.Log
import earth.plugin.portal.api.ApiResponse
import earth.plugin.portal.config.ConfigManager
import earth.plugin.portal.keepalive.KeepAliveController
import earth.plugin.portal.keepalive.KeepAliveStartupException
import earth.plugin.portal.taskprompt.PortalActiveTaskRecord
import earth.plugin.portal.taskprompt.PortalTaskLaunchCoordinator
import earth.plugin.portal.taskprompt.PortalTaskSettings
import earth.plugin.portal.taskprompt.PortalTaskTracking
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import io.mockk.verifySequence
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class MobilerunContentProviderTest {
    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.i(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun handleKeepScreenAwakeInsert_returnsSuccessUriWhenEnableSucceeds() {
        val context = mockk<Context>(relaxed = true)

        mockkObject(KeepAliveController)
        every { KeepAliveController.setEnabled(context, true) } just Runs

        val result = handleKeepScreenAwakeInsert(context, true)

        assertEquals(ApiResponse.Success("Keep screen awake set to true"), result)
        verify(exactly = 1) { KeepAliveController.setEnabled(context, true) }
    }

    @Test
    fun handleKeepScreenAwakeInsert_returnsErrorUriWhenStartupFails() {
        val context = mockk<Context>(relaxed = true)

        mockkObject(KeepAliveController)
        every { KeepAliveController.setEnabled(context, true) } throws
            KeepAliveStartupException("foreground_service_start_not_allowed")

        val result = handleKeepScreenAwakeInsert(context, true)

        assertEquals(
            ApiResponse.Error("foreground_service_start_not_allowed"),
            result,
        )
        verify(exactly = 1) { KeepAliveController.setEnabled(context, true) }
    }

    @Test
    fun handleNoA11yModeInsert_rejectsEnableWhenAccessibilityServiceIsRunning() {
        val context = mockk<Context>(relaxed = true)
        val configManager = mockk<ConfigManager>(relaxed = true)
        var startCalled = false

        val result = handleNoA11yModeInsert(
            providerContext = context,
            configManager = configManager,
            enabled = true,
            accessibilityServiceAvailable = true,
            startPortalService = { startCalled = true },
        )

        assertEquals(ApiResponse.Error("Disable AccessibilityService first"), result)
        assertFalse(startCalled)
        verify(exactly = 0) { configManager.noA11yMode = true }
        verify(exactly = 0) { configManager.noA11yMode = false }
    }

    @Test
    fun handleNoA11yModeInsert_enablesAndStartsPortalServiceWhenAccessibilityIsAbsent() {
        val context = mockk<Context>(relaxed = true)
        val configManager = mockk<ConfigManager>(relaxed = true)
        var startCalled = false

        val result = handleNoA11yModeInsert(
            providerContext = context,
            configManager = configManager,
            enabled = true,
            accessibilityServiceAvailable = false,
            portalServiceRunning = false,
            startPortalService = { startCalled = true },
        )

        assertEquals(ApiResponse.Success("no_a11y_mode=true"), result)
        assertTrue(startCalled)
        verify(exactly = 1) { configManager.noA11yMode = true }
    }

    @Test
    fun handleNoA11yModeInsert_disablesAndStopsPortalService() {
        val context = mockk<Context>(relaxed = true)
        val configManager = mockk<ConfigManager>(relaxed = true)
        var stopCalled = false

        val result = handleNoA11yModeInsert(
            providerContext = context,
            configManager = configManager,
            enabled = false,
            stopPortalService = { stopCalled = true },
        )

        assertEquals(ApiResponse.Success("no_a11y_mode=false"), result)
        assertTrue(stopCalled)
        verify(exactly = 1) { configManager.noA11yMode = false }
    }

    @Test
    fun ensurePortalServiceIfNoA11y_startsServiceWhenModeIsPersistedAndServiceIsAbsent() {
        val context = mockk<Context>(relaxed = true)
        val configManager = mockk<ConfigManager>()
        var startCalled = false

        every { configManager.noA11yMode } returns true

        ensurePortalServiceIfNoA11y(
            providerContext = context,
            configManager = configManager,
            portalServiceRunning = false,
            startPortalService = { startCalled = true },
        )

        assertTrue(startCalled)
    }

    @Test
    fun ensurePortalServiceIfNoA11y_doesNotStartServiceWhenModeIsDisabled() {
        val context = mockk<Context>(relaxed = true)
        val configManager = mockk<ConfigManager>()
        var startCalled = false

        every { configManager.noA11yMode } returns false

        ensurePortalServiceIfNoA11y(
            providerContext = context,
            configManager = configManager,
            portalServiceRunning = false,
            startPortalService = { startCalled = true },
        )

        assertFalse(startCalled)
    }

    @Test
    fun ensureLocalServerHostAvailableForEnable_allowsAccessibilityServiceHost() {
        val context = mockk<Context>(relaxed = true)
        val configManager = mockk<ConfigManager>()
        var startCalled = false

        val result = ensureLocalServerHostAvailableForEnable(
            providerContext = context,
            configManager = configManager,
            accessibilityServiceAvailable = true,
            portalServiceRunning = false,
            startPortalService = { startCalled = true },
        )

        assertEquals(null, result)
        assertFalse(startCalled)
    }

    @Test
    fun ensureLocalServerHostAvailableForEnable_rejectsWhenNoHostModeIsActive() {
        val context = mockk<Context>(relaxed = true)
        val configManager = mockk<ConfigManager>()

        every { configManager.noA11yMode } returns false

        val result = ensureLocalServerHostAvailableForEnable(
            providerContext = context,
            configManager = configManager,
            accessibilityServiceAvailable = false,
            portalServiceRunning = false,
        )

        assertEquals(
            ApiResponse.Error("AccessibilityService or no-a11y mode required to enable local servers"),
            result,
        )
    }

    @Test
    fun ensureLocalServerHostAvailableForEnable_startsPortalServiceWhenNoA11yModeIsActive() {
        val context = mockk<Context>(relaxed = true)
        val configManager = mockk<ConfigManager>()
        var startCalled = false

        every { configManager.noA11yMode } returns true

        val result = ensureLocalServerHostAvailableForEnable(
            providerContext = context,
            configManager = configManager,
            accessibilityServiceAvailable = false,
            portalServiceRunning = false,
            startPortalService = { startCalled = true },
        )

        assertEquals(null, result)
        assertTrue(startCalled)
    }

    @Test
    fun ensureLocalServerHostAvailableForEnable_returnsErrorWhenPortalServiceStartFails() {
        val context = mockk<Context>(relaxed = true)
        val configManager = mockk<ConfigManager>()

        every { configManager.noA11yMode } returns true

        val result = ensureLocalServerHostAvailableForEnable(
            providerContext = context,
            configManager = configManager,
            accessibilityServiceAvailable = false,
            portalServiceRunning = false,
            startPortalService = { throw RuntimeException("foreground_service_start_not_allowed") },
        )

        assertEquals(ApiResponse.Error("foreground_service_start_not_allowed"), result)
    }

    @Test
    fun handleSocketServerToggleInsert_updatesConfigWhenHostIsAvailable() {
        val configManager = mockk<ConfigManager>(relaxed = true)
        val values = mockk<ContentValues>()
        var ensureCalled = false

        every { values.getAsInteger("port") } returns 9090
        every { values.getAsBoolean("enabled") } returns true
        every { values.containsKey("port") } returns true
        every { configManager.socketServerEnabled } returns false
        every { configManager.socketServerPort } returns 8080

        val result = handleSocketServerToggleInsert(
            configManager = configManager,
            values = values,
            ensureLocalServerHost = {
                ensureCalled = true
                null
            },
        )

        assertEquals(ApiResponse.Success("HTTP server enabled on port 9090"), result)
        assertTrue(ensureCalled)
        verify(exactly = 1) { configManager.socketServerPort = 9090 }
        verify(exactly = 1) { configManager.setSocketServerEnabledWithNotification(true) }
        verify(exactly = 0) { configManager.setSocketServerPortWithNotification(any()) }
    }

    @Test
    fun handleSocketServerToggleInsert_rejectsEnableWhenNoHostIsAvailable() {
        val configManager = mockk<ConfigManager>(relaxed = true)
        val values = mockk<ContentValues>()

        every { values.getAsInteger("port") } returns 9090
        every { values.getAsBoolean("enabled") } returns true
        every { values.containsKey("port") } returns true
        every { configManager.socketServerEnabled } returns false
        every { configManager.socketServerPort } returns 8080

        val result = handleSocketServerToggleInsert(
            configManager = configManager,
            values = values,
            ensureLocalServerHost = {
                ApiResponse.Error("AccessibilityService or no-a11y mode required to enable local servers")
            },
        )

        assertEquals(
            ApiResponse.Error("AccessibilityService or no-a11y mode required to enable local servers"),
            result,
        )
        verify(exactly = 0) { configManager.socketServerPort = 9090 }
        verify(exactly = 0) { configManager.setSocketServerEnabledWithNotification(any()) }
        verify(exactly = 0) { configManager.setSocketServerPortWithNotification(any()) }
    }

    @Test
    fun handleSocketServerToggleInsert_allowsDisableWithoutHost() {
        val configManager = mockk<ConfigManager>(relaxed = true)
        val values = mockk<ContentValues>()
        var ensureCalled = false

        every { values.getAsInteger("port") } returns null
        every { values.getAsBoolean("enabled") } returns false
        every { values.containsKey("port") } returns false
        every { configManager.socketServerEnabled } returns true
        every { configManager.socketServerPort } returns 8080

        val result = handleSocketServerToggleInsert(
            configManager = configManager,
            values = values,
            ensureLocalServerHost = {
                ensureCalled = true
                ApiResponse.Error("should not be called")
            },
        )

        assertEquals(ApiResponse.Success("HTTP server disabled on port 8080"), result)
        assertFalse(ensureCalled)
        verify(exactly = 1) { configManager.setSocketServerEnabledWithNotification(false) }
    }

    @Test
    fun handleWebSocketServerToggleInsert_updatesConfigWhenHostIsAvailable() {
        val configManager = mockk<ConfigManager>(relaxed = true)
        val values = mockk<ContentValues>()
        var ensureCalled = false

        every { values.getAsInteger("port") } returns 9091
        every { values.getAsBoolean("enabled") } returns true
        every { values.containsKey("port") } returns true
        every { configManager.websocketEnabled } returns false
        every { configManager.websocketPort } returns 8081

        val result = handleWebSocketServerToggleInsert(
            configManager = configManager,
            values = values,
            ensureLocalServerHost = {
                ensureCalled = true
                null
            },
        )

        assertEquals(ApiResponse.Success("WebSocket server enabled on port 9091"), result)
        assertTrue(ensureCalled)
        verify(exactly = 1) { configManager.websocketPort = 9091 }
        verify(exactly = 1) { configManager.setWebSocketEnabledWithNotification(true) }
        verify(exactly = 0) { configManager.setWebSocketPortWithNotification(any()) }
    }

    @Test
    fun handleWebSocketServerToggleInsert_rejectsEnableWhenNoHostIsAvailable() {
        val configManager = mockk<ConfigManager>(relaxed = true)
        val values = mockk<ContentValues>()

        every { values.getAsInteger("port") } returns 9091
        every { values.getAsBoolean("enabled") } returns true
        every { values.containsKey("port") } returns true
        every { configManager.websocketEnabled } returns false
        every { configManager.websocketPort } returns 8081

        val result = handleWebSocketServerToggleInsert(
            configManager = configManager,
            values = values,
            ensureLocalServerHost = {
                ApiResponse.Error("AccessibilityService or no-a11y mode required to enable local servers")
            },
        )

        assertEquals(
            ApiResponse.Error("AccessibilityService or no-a11y mode required to enable local servers"),
            result,
        )
        verify(exactly = 0) { configManager.websocketPort = 9091 }
        verify(exactly = 0) { configManager.setWebSocketEnabledWithNotification(any()) }
        verify(exactly = 0) { configManager.setWebSocketPortWithNotification(any()) }
    }

    @Test
    fun handleWebSocketServerToggleInsert_allowsDisableWithoutHost() {
        val configManager = mockk<ConfigManager>(relaxed = true)
        val values = mockk<ContentValues>()
        var ensureCalled = false

        every { values.getAsInteger("port") } returns null
        every { values.getAsBoolean("enabled") } returns false
        every { values.containsKey("port") } returns false
        every { configManager.websocketEnabled } returns true
        every { configManager.websocketPort } returns 8081

        val result = handleWebSocketServerToggleInsert(
            configManager = configManager,
            values = values,
            ensureLocalServerHost = {
                ensureCalled = true
                ApiResponse.Error("should not be called")
            },
        )

        assertEquals(ApiResponse.Success("WebSocket server disabled on port 8081"), result)
        assertFalse(ensureCalled)
        verify(exactly = 1) { configManager.setWebSocketEnabledWithNotification(false) }
    }

    @Test
    fun handleWebSocketServerToggleInsert_isIdempotentWhenAlreadyEnabledOnSamePort() {
        val configManager = mockk<ConfigManager>(relaxed = true)
        val values = mockk<ContentValues>()
        var ensureCalled = false

        every { values.getAsInteger("port") } returns 8081
        every { values.getAsBoolean("enabled") } returns true
        every { values.containsKey("port") } returns true
        every { configManager.websocketEnabled } returns true
        every { configManager.websocketPort } returns 8081

        val result = handleWebSocketServerToggleInsert(
            configManager = configManager,
            values = values,
            ensureLocalServerHost = {
                ensureCalled = true
                null
            },
        )

        assertEquals(ApiResponse.Success("WebSocket server enabled on port 8081"), result)
        assertTrue(ensureCalled)
        verify(exactly = 0) { configManager.setWebSocketPortWithNotification(any()) }
        verify(exactly = 0) { configManager.setWebSocketEnabledWithNotification(any()) }
    }

    @Test
    fun buildStreamSessionLimitResponse_reportsLimitAndRange() {
        val configManager = mockk<ConfigManager>()
        every { configManager.streamSessionLimit } returns 4

        val result = buildStreamSessionLimitResponse(configManager) as ApiResponse.RawObject

        assertEquals(4, result.json.getInt("limit"))
        assertEquals(1, result.json.getInt("min"))
        assertEquals(5, result.json.getInt("max"))
    }

    @Test
    fun handleStreamSessionLimitInsert_storesLimitInRange() {
        val configManager = mockk<ConfigManager>(relaxed = true)
        val values = mockk<ContentValues>()
        every { values.getAsInteger("limit") } returns 5

        val result = handleStreamSessionLimitInsert(configManager, values)

        assertEquals(ApiResponse.Success("Stream session limit set to 5"), result)
        verify(exactly = 1) { configManager.setStreamSessionLimitWithNotification(5) }
    }

    @Test
    fun handleStreamSessionLimitInsert_rejectsLimitOutOfRange() {
        val configManager = mockk<ConfigManager>(relaxed = true)
        val values = mockk<ContentValues>()

        for (limit in listOf(0, 6, -1)) {
            every { values.getAsInteger("limit") } returns limit

            val result = handleStreamSessionLimitInsert(configManager, values)

            assertEquals(ApiResponse.Error("limit must be between 1 and 5"), result)
        }
        verify(exactly = 0) { configManager.setStreamSessionLimitWithNotification(any()) }
    }

    @Test
    fun handleStreamSessionLimitInsert_rejectsMissingLimit() {
        val configManager = mockk<ConfigManager>(relaxed = true)
        val values = mockk<ContentValues>()
        every { values.getAsInteger("limit") } returns null

        assertEquals(
            ApiResponse.Error("Missing required integer field: limit"),
            handleStreamSessionLimitInsert(configManager, values),
        )
        assertEquals(
            ApiResponse.Error("Missing required integer field: limit"),
            handleStreamSessionLimitInsert(configManager, null),
        )
        verify(exactly = 0) { configManager.setStreamSessionLimitWithNotification(any()) }
    }

    @Test
    fun handleSmsGatewayInsert_setsSwitch() {
        val configManager = mockk<ConfigManager>(relaxed = true)
        val values = mockk<ContentValues>()

        every { values.getAsBoolean("enabled") } returns true
        assertEquals(
            ApiResponse.Success("SMS gateway set to true"),
            handleSmsGatewayInsert(configManager, values),
        )
        every { values.getAsBoolean("enabled") } returns false
        assertEquals(
            ApiResponse.Success("SMS gateway set to false"),
            handleSmsGatewayInsert(configManager, values),
        )

        verifySequence {
            configManager.smsGatewayEnabled = true
            configManager.smsGatewayEnabled = false
        }
    }

    @Test
    fun handleSmsGatewayInsert_rejectsMissingEnabled() {
        val configManager = mockk<ConfigManager>(relaxed = true)
        val values = mockk<ContentValues>()
        every { values.getAsBoolean("enabled") } returns null

        assertEquals(
            ApiResponse.Error("Missing required field: enabled"),
            handleSmsGatewayInsert(configManager, values),
        )
        assertEquals(
            ApiResponse.Error("Missing required field: enabled"),
            handleSmsGatewayInsert(configManager, null),
        )
        verify(exactly = 0) { configManager.smsGatewayEnabled = any() }
    }

    @Test
    fun handleDeviceAudioInsert_setsFlagAndReportsMissingPermission() {
        val configManager = mockk<ConfigManager>(relaxed = true)
        val values = mockk<ContentValues>()

        every { values.getAsBoolean("enabled") } returns true
        assertEquals(
            ApiResponse.Success("Device audio set to true"),
            handleDeviceAudioInsert(configManager, values, permissionGranted = true, supported = true),
        )
        assertEquals(
            ApiResponse.Success("Device audio set to true; RECORD_AUDIO permission is missing"),
            handleDeviceAudioInsert(configManager, values, permissionGranted = false, supported = true),
        )
        assertEquals(
            ApiResponse.Success("Device audio set to true; device audio needs Android 10+"),
            handleDeviceAudioInsert(configManager, values, permissionGranted = true, supported = false),
        )
        every { values.getAsBoolean("enabled") } returns false
        assertEquals(
            ApiResponse.Success("Device audio set to false"),
            handleDeviceAudioInsert(configManager, values, permissionGranted = false, supported = true),
        )

        verifySequence {
            configManager.deviceAudioEnabled = true
            configManager.deviceAudioEnabled = true
            configManager.deviceAudioEnabled = true
            configManager.deviceAudioEnabled = false
        }
    }

    @Test
    fun handleDeviceAudioInsert_rejectsMissingEnabled() {
        val configManager = mockk<ConfigManager>(relaxed = true)

        assertEquals(
            ApiResponse.Error("Missing required field: enabled"),
            handleDeviceAudioInsert(configManager, null, permissionGranted = true, supported = true),
        )
        verify(exactly = 0) { configManager.deviceAudioEnabled = any() }
    }

    @Test
    fun buildDeviceAudioStatus_reportsFlagPermissionAndSupport() {
        val configManager = mockk<ConfigManager>()
        every { configManager.deviceAudioEnabled } returns true

        val json = (buildDeviceAudioStatus(configManager, permissionGranted = false, supported = true) as ApiResponse.RawObject).json

        assertTrue(json.getBoolean("enabled"))
        assertFalse(json.getBoolean("permissionGranted"))
        assertTrue(json.getBoolean("supported"))
    }

    @Test
    fun cloudStatusUsesPluginSessionAndOmitsRetiredProviderCredentials() {
        val config = mockk<ConfigManager>()
        every { config.deviceID } returns "device"
        every { config.activePortalTask } returns PortalActiveTaskRecord(
            "job", "private text", 1L, 10, 10001L,
        )
        for (signedIn in listOf(false, true)) {
            val status = (buildCloudStatusResponse(config, signedIn) as ApiResponse.RawObject).json
            assertEquals(signedIn, status.getBoolean("signedIn"))
            assertEquals("device", status.getString("deviceId"))
            assertFalse(status.has("tokenPresent"))
            assertFalse(status.has("connectionState"))
            if (signedIn) {
                assertEquals("job", status.getJSONObject("activeTask").getString("taskId"))
                assertFalse(status.getJSONObject("activeTask").has("promptPreview"))
            } else {
                assertTrue(status.isNull("activeTask"))
            }
        }
    }

    @Test
    fun handleCloudTaskLaunchInsert_returnsTaskIdOnSuccess() {
        val context = mockk<Context>(relaxed = true)
        val configManager = mockk<ConfigManager>()
        val defaultSettings = PortalTaskSettings(maxSteps = 237)
        every { configManager.taskPromptMaxSteps } returns defaultSettings.maxSteps
        val record = PortalActiveTaskRecord(
            taskId = "task-123",
            promptPreview = "Open Settings",
            startedAtMs = 1_000L,
            executionTimeoutSec = 100,
            pollDeadlineMs = 101_000L,
        )

        every { configManager.activePortalTask } returns null
        every { configManager.taskPromptReturnToPortal } returns false

        val result = handleCloudTaskLaunchInsert(
            providerContext = context,
            configManager = configManager,
            values = null,
            readStringValue = { _, key ->
                when (key) {
                    "prompt" -> "Open Settings"
                    else -> null
                }
            },
            signedIn = { true },
            taskLaunchInvoker = CloudTaskLaunchInvoker { prompt, settings, metadata, skipBusyCheck, memoryNamespace, onComplete ->
                assertEquals("Open Settings", prompt)
                assertEquals(defaultSettings, settings)
                assertFalse(metadata.returnToPortalOnTerminal)
                assertFalse(skipBusyCheck)
                assertEquals(null, memoryNamespace)
                onComplete(PortalTaskLaunchCoordinator.Result.Success(record, "fixture-agent"))
            },
            timeoutMs = 50L,
        )

        assertTrue(result is ApiResponse.RawObject)
        val json = (result as ApiResponse.RawObject).json
        assertEquals("task-123", json.getString("task_id"))
        assertEquals("created", json.getString("status"))
    }

    @Test
    fun handleCloudTaskLaunchInsert_requiresPluginSignIn() {
        val configManager = mockk<ConfigManager>()

        val result = handleCloudTaskLaunchInsert(
            providerContext = mockk(relaxed = true),
            configManager = configManager,
            values = null,
            readStringValue = { _, _ -> "Open Settings" },
            signedIn = { false },
            taskLaunchInvoker = CloudTaskLaunchInvoker { _, _, _, _, _, _ -> },
            timeoutMs = 50L,
        )

        assertEquals(ApiResponse.Error("Sign in to Plugin to submit a task."), result)
    }

    @Test
    fun handleCloudTaskLaunchInsert_rejectsBlankPrompt() {
        val configManager = mockk<ConfigManager>()

        val result = handleCloudTaskLaunchInsert(
            providerContext = mockk(relaxed = true),
            configManager = configManager,
            values = null,
            readStringValue = { _, _ -> "   " },
            signedIn = { true },
            taskLaunchInvoker = CloudTaskLaunchInvoker { _, _, _, _, _, _ -> },
            timeoutMs = 50L,
        )

        assertEquals(ApiResponse.Error("Missing required value: prompt"), result)
    }

    @Test
    fun handleCloudTaskLaunchInsert_leavesCachedBusyDecisionWithTheCoordinator() {
        val configManager = mockk<ConfigManager>(relaxed = true)
        val values = mockk<ContentValues>(relaxed = true)
        val launchCalled = AtomicBoolean(false)
        val activeTask = PortalActiveTaskRecord(
            taskId = "task-active",
            promptPreview = "Running",
            startedAtMs = 1_000L,
            executionTimeoutSec = 100,
            pollDeadlineMs = 101_000L,
            lastStatus = PortalTaskTracking.STATUS_RUNNING,
        )

        every { configManager.activePortalTask } returns activeTask
        every { configManager.taskPromptMaxSteps } returns 100
        every { values.getAsBoolean("skip_busy_check") } returns true

        val result = handleCloudTaskLaunchInsert(
            providerContext = mockk(relaxed = true),
            configManager = configManager,
            values = values,
            readStringValue = { _, key -> if (key == "prompt") "Open Settings" else null },
            signedIn = { true },
            taskLaunchInvoker = CloudTaskLaunchInvoker { _, _, _, skipBusyCheck, _, finish ->
                assertFalse(skipBusyCheck)
                launchCalled.set(true)
                finish(PortalTaskLaunchCoordinator.Result.Busy)
            },
            timeoutMs = 50L,
        )

        assertEquals(ApiResponse.Error("A Plugin task is already running"), result)
        assertTrue(launchCalled.get())
    }

    @Test
    fun handleCloudTaskLaunchInsert_returnsTimeoutWhenCloudDoesNotRespond() {
        val configManager = mockk<ConfigManager>()
        every { configManager.taskPromptMaxSteps } returns 237
        every { configManager.activePortalTask } returns null
        every { configManager.taskPromptReturnToPortal } returns false

        val result = handleCloudTaskLaunchInsert(
            providerContext = mockk(relaxed = true),
            configManager = configManager,
            values = null,
            readStringValue = { _, _ -> "Open Settings" },
            signedIn = { true },
            taskLaunchInvoker = CloudTaskLaunchInvoker { _, _, _, _, _, _ -> },
            timeoutMs = 1L,
        )

        assertEquals(ApiResponse.Error("Timed out waiting for Plugin task launch"), result)
    }

    @Test
    fun handleCloudTaskLaunchInsert_returnsCloudError() {
        val configManager = mockk<ConfigManager>()
        every { configManager.taskPromptMaxSteps } returns 237
        every { configManager.activePortalTask } returns null
        every { configManager.taskPromptReturnToPortal } returns false

        val result = handleCloudTaskLaunchInsert(
            providerContext = mockk(relaxed = true),
            configManager = configManager,
            values = null,
            readStringValue = { _, _ -> "Open Settings" },
            signedIn = { true },
            taskLaunchInvoker = CloudTaskLaunchInvoker { _, _, _, _, _, onComplete ->
                onComplete(PortalTaskLaunchCoordinator.Result.Error("Cloud rejected task"))
            },
            timeoutMs = 50L,
        )

        assertEquals(ApiResponse.Error("Cloud rejected task"), result)
    }
}
