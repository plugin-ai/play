package earth.plugin.android

import earth.plugin.portal.taskprompt.PortalWaitReason
import earth.plugin.portal.taskprompt.PortalTaskDetails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import earth.plugin.portal.taskprompt.PortalTaskLaunchCoordinator
import earth.plugin.portal.taskprompt.PortalTaskDraft
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.io.IOException
import android.content.Context
import earth.plugin.portal.config.ConfigManager
import io.mockk.*

class PortalVoiceTaskTest {
    private val result = PortalTaskDetails("current", "read the value", "", "completed", summary = "42")

    @Test fun ordinaryTypedAndVoiceRequestsReachAdmissionWithoutAccessibility() {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        val config = mockk<ConfigManager>()
        every { config.deviceID } returns "device"
        every { config.activePortalTask } returns null
        every { config.taskPromptMaxSteps } returns 237
        every { config.taskPromptReturnToPortal } returns false
        mockkObject(ConfigManager.Companion, DeviceEnrollment, PortalJobTransport)
        mockkConstructor(SessionStore::class, PluginApi::class)
        try {
            every { ConfigManager.getInstance(context) } returns config
            every { DeviceEnrollment.accessibilityEnabled(context) } returns false
            every { anyConstructed<SessionStore>().read() } answers { org.json.JSONObject().put("token", "account") }
            every { anyConstructed<SessionStore>().write(any()) } just Runs
            every { PortalJobTransport.keyForRequest(context, any()) } returns "installation-key"
            every { anyConstructed<PluginApi>().admit("account", any(), any(), "installation-key", 237, null) } throws IOException("Reached job admission")
            val received = CompletableFuture<PortalTaskLaunchCoordinator.Result>()
            PortalTaskLaunchCoordinator(context).submitInteractive(
                PortalTaskDraft("inspect an app", config.pluginTaskSettings),
            ) { received.complete(it) }
            val typed = received.get(10, TimeUnit.SECONDS) as PortalTaskLaunchCoordinator.Result.Error
            assertEquals("Reached job admission", typed.message)
            val voice = assertThrows(IOException::class.java) { PortalVoiceTask(context).answer("schedule a weekly review") }
            assertEquals("Reached job admission", voice.message)
            verify(exactly = 2) { anyConstructed<PluginApi>().admit("account", any(), any(), "installation-key", 237, null) }
        } finally {
            unmockkConstructor(SessionStore::class, PluginApi::class)
            unmockkObject(ConfigManager.Companion, DeviceEnrollment, PortalJobTransport)
        }
    }

    @Test fun rejectsAChangedEnrollmentBetweenCaptureAndSendWithoutHostedSpeechLogin() {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        every { context.getSharedPreferences(any(), Context.MODE_PRIVATE) } returns mockk()
        val config = mockk<ConfigManager>()
        every { config.deviceID } returns "enrolled-device"
        mockkObject(ConfigManager.Companion)
        mockkConstructor(SessionStore::class, PluginApi::class)
        try {
            every { ConfigManager.getInstance(context) } returns config
            var accountToken = "signed-in-session"
            every { anyConstructed<SessionStore>().read() } answers { org.json.JSONObject().put("token", accountToken) }
            val task = PortalVoiceTask(context)
            accountToken = "different-account"
            val accountChange = assertThrows(IOException::class.java) { task.answer("schedule a reminder") }
            assertEquals("The device session changed. Open Plugin to review this task.", accountChange.message)
            accountToken = "signed-in-session"
            every { config.deviceID } returns "other-device"
            val failure = assertThrows(IOException::class.java) { task.answer("read a setting") }
            assertEquals("The device session changed. Open Plugin to review this task.", failure.message)
            verify(exactly = 0) { anyConstructed<PluginApi>().admit(any(), any(), any(), any(), any(), null) }
            verify(exactly = 0) { anyConstructed<PluginApi>().thread(any(), any()) }
        } finally {
            unmockkConstructor(SessionStore::class, PluginApi::class)
            unmockkObject(ConfigManager.Companion)
        }
    }

    @Test fun responseObservationLastsUntilReceiptStateChangesOrVoiceSessionStops() {
        var observations = 0
        PortalVoiceTask.awaitAnswerState(readStatus = {
            if (++observations <= 900) "running" else "completed"
        }, waitForNextObservation = {})
        assertEquals(901, observations)
        assertThrows(InterruptedException::class.java) {
            PortalVoiceTask.awaitAnswerState({ "running" }) { throw InterruptedException("session ended") }
        }
        for (status in listOf("paused", "failed", "cancelled", null)) {
            PortalVoiceTask.awaitAnswerState({ status }) { throw AssertionError("unexpected further wait") }
        }
    }

    @Test fun aBusyDeviceExplainsTheBoundJobsWaitWithoutSpeakingItsAnswer() {
        val waiting = result.copy(status = "paused", waitReason = PortalWaitReason.DEVICE)
        assertEquals("A task is waiting for device access. This request hasn't started.",
            PortalVoiceTask.busyNotice("current", waiting))
        assertEquals("Another task is being handled. This request hasn't started.",
            PortalVoiceTask.busyNotice("different", waiting))
        assertEquals("Another task is being handled. This request hasn't started.",
            PortalVoiceTask.busyNotice("current", result))
    }

    @Test fun speaksOnlyTheAcceptedTasksCompletedOutput() {
        assertEquals("42", PortalVoiceTask.answerFor("current", result))
        for (unusable in listOf(result.copy(taskId = "previous"), result.copy(status = "running"),
            result.copy(succeeded = false), result.copy(summary = null))) {
            assertThrows(IOException::class.java) { PortalVoiceTask.answerFor("current", unusable) }
        }
    }
}
