package earth.plugin.portal.taskprompt

import android.content.Context
import earth.plugin.portal.config.ConfigManager
import io.mockk.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class InteractiveAdmissionTest {
    @Test fun latePollCannotReopenFailedJob() {
        assertEquals("failed", PortalTaskTracking.resolvePolledStatus("failed", "paused", 0))
    }

    @Test fun terminalReceiptReleasesPausedDeviceForOneNewRequest() {
        val ctx = mockk<Context>()
        every { ctx.applicationContext } returns ctx
        val config = mockk<ConfigManager>()
        val previous = PortalTaskLaunchCoordinator.buildActiveTaskRecord("original", PortalTaskSettings(), "id")
            .copy(lastStatus = "paused")
        var stored = previous
        every { config.activePortalTask } answers { stored }
        val jobs = mockk<earth.plugin.android.PluginJobClient>()
        val fetched = slot<(PortalTaskDetailsResult) -> Unit>()
        every { jobs.details("id", capture(fetched)) } just Runs
        val sent = mutableListOf<PortalTaskDraft>()
        every { jobs.launch(capture(sent), null, any()) } answers {
            thirdArg<(PortalTaskLaunchResult) -> Unit>()(PortalTaskLaunchResult.Error("fixture"))
        }
        mockkObject(ConfigManager.Companion, PortalTaskStateMonitor)
        try {
            every { ConfigManager.getInstance(ctx) } returns config
            every { PortalTaskStateMonitor.reconcileTerminalReceipt(ctx, previous, "failed", any()) } answers {
                stored = previous.copy(lastStatus = "failed")
                lastArg<(Boolean) -> Unit>()(true)
            }
            val coordinator = PortalTaskLaunchCoordinator(ctx, jobs)
            val draft = PortalTaskDraft("new request", PortalTaskSettings())
            var result: PortalTaskLaunchCoordinator.Result? = null
            coordinator.submitInteractive(draft) { result = it }
            assertEquals(0, sent.size)
            assertEquals(true, fetched.isCaptured)
            fetched.captured(PortalTaskDetailsResult.Success(PortalTaskDetails("id", "", "", "failed")))
            assertEquals(listOf(draft), sent)
            assertEquals(PortalTaskLaunchCoordinator.Result.Error("fixture"), result)
        } finally { unmockkObject(ConfigManager.Companion, PortalTaskStateMonitor) }
    }

    @Test fun typedVoiceAndBackgroundOriginsCannotRaceOneDeviceAdmission() {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        val config = mockk<ConfigManager>()
        every { config.activePortalTask } returns null
        val jobs = mockk<earth.plugin.android.PluginJobClient>()
        val sent = mutableListOf<PortalTaskDraft>()
        val response = slot<(PortalTaskLaunchResult) -> Unit>()
        every { jobs.launch(capture(sent), null, capture(response)) } just Runs
        mockkObject(ConfigManager.Companion)
        try {
            every { ConfigManager.getInstance(context) } returns config
            val card = PortalTaskLaunchCoordinator(context, jobs)
            val assistant = PortalTaskLaunchCoordinator(context, jobs)
            val draft = PortalTaskDraft("check my Gmail for important bills", PortalTaskSettings(), agentId = "selected")
            card.submitInteractive(draft) {}
            var blocked: PortalTaskLaunchCoordinator.Result? = null
            assistant.submitInteractive(draft) { blocked = it }
            assertSame(PortalTaskLaunchCoordinator.Result.Busy, blocked)
            var background: PortalTaskLaunchCoordinator.Result? = null
            PortalTaskLaunchCoordinator(context, jobs).launchPrompt(
                prompt = "take a reading", settings = PortalTaskSettings(),
                broadcastTaskStateChanged = false,
                metadata = PortalTaskLaunchMetadata(triggerRuleId = "sensor"),
            ) { background = it }
            assertSame(PortalTaskLaunchCoordinator.Result.Busy, background)
            assertEquals(listOf(draft), sent)
            response.captured(PortalTaskLaunchResult.Error("fixture refusal"))
            assistant.submitInteractive(draft) {}
            response.captured(PortalTaskLaunchResult.Error("fixture refusal"))
            assertEquals(listOf(draft, draft), sent)
        } finally {
            unmockkObject(ConfigManager.Companion)
        }
    }
}
