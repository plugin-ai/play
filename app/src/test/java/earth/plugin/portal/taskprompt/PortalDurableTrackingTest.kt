package earth.plugin.portal.taskprompt

import org.junit.Assert.*
import org.junit.Test

class PortalDurableTrackingTest {
    private val historical = PortalActiveTaskRecord(
        taskId = "job_1", promptPreview = "Inspect a device setting", startedAtMs = 0,
        executionTimeoutSec = 30, pollDeadlineMs = 30_000, lastStatus = PortalTaskTracking.STATUS_TRACKING_TIMEOUT,
        terminalToastShown = true, terminalReturnHandled = true, terminalTransitionHandled = true,
    )

    @Test fun expiredObservationDoesNotSettleOrReturnFromTheJob() {
        assertFalse(PortalTaskTracking.isLocalTerminalStatus(historical.lastStatus))
        assertFalse(PortalTaskTracking.shouldHandleTerminalTransition(historical.copy(terminalTransitionHandled = false)))
        val resumed = PortalTaskTracking.withUpdatedStatus(historical, PortalTaskTracking.STATUS_RUNNING)
        assertEquals(historical.taskId, resumed.taskId)
        assertFalse(resumed.terminalTransitionHandled)
        assertFalse(resumed.terminalReturnHandled)
        assertFalse(resumed.terminalToastShown)
    }

    @Test fun reopeningHistoricalRecordChecksNowAndBacksOffWithoutStartingAnotherTask() {
        assertEquals(0L, PortalTaskTracking.nextStatusPollMs(historical, 120_000, foreground = true, immediate = true))
        assertNull(PortalTaskTracking.nextStatusPollMs(historical, 120_000, foreground = false))
        assertEquals(60_000L, PortalTaskTracking.nextStatusPollMs(historical, 120_000, foreground = true))
        val completed = PortalTaskTracking.withUpdatedStatus(historical, PortalTaskTracking.STATUS_COMPLETED)
        assertTrue(PortalTaskTracking.shouldHandleTerminalTransition(completed))
        assertNull(PortalTaskTracking.nextStatusPollMs(completed, 120_000, foreground = true, immediate = true))
    }

    @Test fun aWaitingConsumerAcceleratesOnlyItsJobUntilTheLastConsumerLeaves() {
        val live = historical.copy(lastStatus = PortalTaskTracking.STATUS_RUNNING)
        val observers = JobResultObservers()
        val first = observers.observe(live.taskId)
        val second = observers.observe(live.taskId)
        fun delay(record: PortalActiveTaskRecord) = PortalTaskTracking.nextStatusPollMs(
            record, 1_000, foreground = observers.hasObserver(record.taskId))
        assertEquals(2_000L, delay(live))
        assertEquals(60_000L, delay(live.copy(taskId = "other")))
        first.close()
        first.close()
        assertEquals(2_000L, delay(live))
        second.close()
        assertEquals(60_000L, delay(live))
    }

    @Test fun slowPollingPreservesJobStatusWhileExecutionContinuesAndRetries() {
        val live = PortalTaskTracking.withUpdatedStatus(historical, PortalTaskTracking.STATUS_RUNNING)
        assertEquals(2_000L, PortalTaskTracking.nextStatusPollMs(live, 1_000, foreground = true))
        assertEquals(30_000L, PortalTaskTracking.nextStatusPollMs(live, 31_000, foreground = true))
        assertEquals(60_000L, PortalTaskTracking.nextStatusPollMs(live, 1_000, foreground = false))
        val retry = PortalTaskTracking.withUpdatedStatus(live, PortalTaskTracking.STATUS_RETRY_SCHEDULED)
        assertTrue(PortalTaskTracking.isBlockingStatus(retry.lastStatus))
        assertEquals(30_000L, PortalTaskTracking.nextStatusPollMs(retry, 1_000, foreground = true))
        assertEquals(0L, PortalTaskTracking.nextStatusPollMs(retry, 80_000, foreground = true, immediate = true))
    }
}
