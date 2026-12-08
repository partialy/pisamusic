package cn.partialy.pm.player

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.player.source.NoAvailableSourceException
import cn.partialy.pm.player.source.PlaybackSourceAttempt
import org.junit.Assert.*
import org.junit.Test

class NoSourceSkipGuardTest {
    private val song = SongInfo("kg1", SongType.KG, "歌曲", "", "")

    @Test fun onlyOriginalUrlFailureQualifies() {
        fun error(source: SongType, id: String?, stage: String, outcome: String) =
            NoAvailableSourceException(attempts = listOf(PlaybackSourceAttempt(source, id, stage = stage, outcome = outcome)))
        assertFalse(NoSourceSkipGuard.isOriginExhausted(error(SongType.KW, "kw1", "resolve_url", "error"), song))
        assertFalse(NoSourceSkipGuard.isOriginExhausted(error(SongType.KG, null, "total_budget", "timeout"), song))
        assertFalse(NoSourceSkipGuard.isOriginExhausted(error(SongType.KG, song.id, "resolve_url", "success"), song))
        assertFalse(NoSourceSkipGuard.isOriginExhausted(error(SongType.KG, song.id, "resolve_url", "cancelled"), song))
        for (outcome in listOf("error", "invalid_url", "timeout")) {
            assertTrue(NoSourceSkipGuard.isOriginExhausted(error(SongType.KG, song.id, "resolve_url", outcome), song))
        }
    }

    @Test fun stopsAfterEveryQueueItemFailsAndResetsOnNewSession() {
        val guard = NoSourceSkipGuard()
        val keys = listOf("a", "b", "c")
        fun next(start: Int) = guard.nextIndex(start, keys.size, { (it + 1) % keys.size }, keys::getOrNull)
        guard.markFailed("session", "a")
        assertEquals(1, next(0))
        guard.markFailed("session", "b")
        assertEquals(2, next(1))
        guard.markFailed("session", "c")
        assertNull(next(2))
        guard.markFailed("new-session", "a")
        assertEquals(1, next(0))
        guard.reset()
        assertTrue(guard.canTry("a"))
    }

    @Test fun followsShuffleOrderAndRejectsSingleItemLoop() {
        val guard = NoSourceSkipGuard()
        val keys = listOf("a", "b", "c")
        guard.markFailed("session", "a")
        assertEquals(2, guard.nextIndex(0, 3, { listOf(2, 0, 1)[it] }, keys::getOrNull))
        assertNull(guard.nextIndex(0, 1, { 0 }, keys::getOrNull))
        guard.markFailed("session", "c")
        assertEquals(1, guard.nextIndex(0, 3, { listOf(2, 0, 1)[it] }, keys::getOrNull))
    }
}