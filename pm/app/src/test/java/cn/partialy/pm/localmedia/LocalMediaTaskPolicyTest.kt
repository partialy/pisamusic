package cn.partialy.pm.localmedia

import org.junit.Assert.*
import org.junit.Test

class LocalMediaTaskPolicyTest {
    private val success = LocalMediaResourceState.SUCCESS
    private val skipped = LocalMediaResourceState.SKIPPED
    private val failed = LocalMediaResourceState.FAILED
    private val waiting = LocalMediaResourceState.WAITING_CONFIRMATION

    @Test fun resourcesAreIndependent() {
        assertEquals(LocalMediaItemState.SUCCESS, LocalMediaTaskPolicy.finalState(success, skipped))
        assertEquals(LocalMediaItemState.SKIPPED, LocalMediaTaskPolicy.finalState(skipped, skipped))
        assertEquals(LocalMediaItemState.PARTIAL_SUCCESS, LocalMediaTaskPolicy.finalState(success, failed))
        assertEquals(LocalMediaItemState.FAILED, LocalMediaTaskPolicy.finalState(skipped, failed))
        assertEquals(LocalMediaItemState.WAITING_CONFIRMATION, LocalMediaTaskPolicy.finalState(success, waiting))
    }

    @Test fun pendingAndWaitingAreDifferentProgressStates() {
        val job = LocalMediaMatchJob("job", "all", "all", LocalMediaMatchOptions(),
            LocalMediaJobState.RUNNING, 0, 10, 1)
        val progress = LocalMediaJobProgress(job, mapOf(LocalMediaItemState.SUCCESS to 3,
            LocalMediaItemState.WAITING_CONFIRMATION to 2, LocalMediaItemState.SKIPPED to 1,
            LocalMediaItemState.RUNNING to 3, LocalMediaItemState.PENDING to 1))
        assertEquals(6, progress.processed)
        assertEquals(3, progress.running)
    }

    @Test fun exponentialCooldownHonorsRetryAfter() {
        assertEquals(31_000L, LocalMediaTaskPolicy.retryAt(1000, 0))
        assertEquals(61_000L, LocalMediaTaskPolicy.retryAt(1000, 1))
        assertEquals(121_000L, LocalMediaTaskPolicy.retryAt(1000, 1, 120_000))
        assertEquals(120_000L, retryAfterMillis("120", 0))
        assertEquals(60_000L, retryAfterMillis("Thu, 1 Jan 1970 00:01:00 GMT", 0))
    }

    @Test fun pausedJobIsActiveButNotRunnable() {
        assertTrue(LocalMediaJobState.PAUSED.active)
        assertFalse(LocalMediaJobState.PAUSED.runnable)
        assertFalse(LocalMediaJobState.PARTIAL_COMPLETED.active)
    }
}
