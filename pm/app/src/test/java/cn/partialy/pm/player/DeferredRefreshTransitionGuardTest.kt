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
        guard.beginDeferredRefresh(token = 1L, songKey = "KG_1", autoPlay = true)
        guard.clearPendingInternalPauses()

        assertFalse(guard.consumeInternalPause(playWhenReady = false, isUserRequestReason = true))
        assertFalse(guard.isRefreshActive())
        assertFalse(guard.hasPendingAutoPlay())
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
    fun deferredRefreshTracksAutoPlayAndIgnoresPlaceholderOrNonTargetErrors() {
        val guard = DeferredRefreshTransitionGuard()

        guard.beginDeferredRefresh(token = 10L, songKey = "KG_play_next", autoPlay = true)
        assertTrue(guard.isRefreshActive())
        assertTrue(guard.hasPendingAutoPlay())
        assertTrue(guard.isRefreshingSong("KG_play_next"))
        assertTrue(guard.shouldIgnorePlayerError(isPlaceholder = true, errorSongKey = "KG_play_next"))
        assertTrue(guard.shouldIgnorePlayerError(isPlaceholder = false, errorSongKey = "KG_skipped_next"))
        assertFalse(guard.shouldIgnorePlayerError(isPlaceholder = false, errorSongKey = "KG_play_next"))

        // 旧任务结束不能清掉新任务
        guard.beginDeferredRefresh(token = 11L, songKey = "WY_2", autoPlay = false)
        guard.endDeferredRefresh(token = 10L)
        assertTrue(guard.isRefreshActive())
        assertFalse(guard.hasPendingAutoPlay())
        assertTrue(guard.isRefreshingSong("WY_2"))

        guard.endDeferredRefresh(token = 11L)
        assertFalse(guard.isRefreshActive())
        assertFalse(guard.shouldIgnorePlayerError(isPlaceholder = true, errorSongKey = "WY_2"))
    }

    @Test
    fun resetClearsAllGuardStates() {
        val guard = DeferredRefreshTransitionGuard()

        assertTrue(guard.markInternalPause(wasPlayWhenReady = true))
        assertTrue(guard.markPreparedSeekTransition(currentIndex = 0, targetIndex = 3))
        guard.beginDeferredRefresh(token = 5L, songKey = "KG_1", autoPlay = true)
        guard.reset()

        assertFalse(guard.consumeInternalPause(playWhenReady = false, isUserRequestReason = true))
        assertFalse(guard.consumePreparedSeekTransition(newIndex = 3))
        assertFalse(guard.isRefreshActive())
        assertFalse(guard.hasPendingAutoPlay())
    }
}
