package cn.partialy.pm.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeferredRefreshTransitionGuardTest {

    @Test
    fun internalPauseConsumedOnceWhenPlaying() {
        val guard = DeferredRefreshTransitionGuard()

        assertTrue(guard.markInternalPause(wasPlayWhenReady = true))
        assertTrue(guard.consumeInternalPause(playWhenReady = false, isUserRequestReason = true))
        assertFalse(guard.consumeInternalPause(playWhenReady = false, isUserRequestReason = true))
    }

    @Test
    fun internalPauseIgnoredWhenAlreadyPaused() {
        val guard = DeferredRefreshTransitionGuard()

        assertFalse(guard.markInternalPause(wasPlayWhenReady = false))
        assertFalse(guard.consumeInternalPause(playWhenReady = false, isUserRequestReason = true))
    }

    @Test
    fun nonUserPauseOrPlayCallbackDoesNotConsumeInternalPause() {
        val guard = DeferredRefreshTransitionGuard()

        assertTrue(guard.markInternalPause(wasPlayWhenReady = true))
        assertFalse(guard.consumeInternalPause(playWhenReady = true, isUserRequestReason = true))
        assertFalse(guard.consumeInternalPause(playWhenReady = false, isUserRequestReason = false))
        assertTrue(guard.consumeInternalPause(playWhenReady = false, isUserRequestReason = true))
    }

    @Test
    fun clearPendingInternalPausesPreventsSubsequentConsumption() {
        val guard = DeferredRefreshTransitionGuard()

        assertTrue(guard.markInternalPause(wasPlayWhenReady = true))
        guard.clearPendingInternalPauses()

        assertFalse(guard.consumeInternalPause(playWhenReady = false, isUserRequestReason = true))
    }

    @Test
    fun preparedSeekTransitionConsumedOnceForTargetIndex() {
        val guard = DeferredRefreshTransitionGuard()

        assertFalse(guard.markPreparedSeekTransition(currentIndex = 1, targetIndex = 1))
        assertTrue(guard.markPreparedSeekTransition(currentIndex = 0, targetIndex = 1))
        assertTrue(guard.consumePreparedSeekTransition(newIndex = 1))
        assertFalse(guard.consumePreparedSeekTransition(newIndex = 1))
    }

    @Test
    fun mismatchedSeekIndexClearsStalePreparedTransition() {
        val guard = DeferredRefreshTransitionGuard()

        assertTrue(guard.markPreparedSeekTransition(currentIndex = 0, targetIndex = 2))
        assertFalse(guard.consumePreparedSeekTransition(newIndex = 1))
        assertFalse(guard.consumePreparedSeekTransition(newIndex = 2))
    }

    @Test
    fun resetClearsAllGuardStates() {
        val guard = DeferredRefreshTransitionGuard()

        assertTrue(guard.markInternalPause(wasPlayWhenReady = true))
        assertTrue(guard.markPreparedSeekTransition(currentIndex = 0, targetIndex = 3))
        guard.reset()

        assertFalse(guard.consumeInternalPause(playWhenReady = false, isUserRequestReason = true))
        assertFalse(guard.consumePreparedSeekTransition(newIndex = 3))
    }
}
