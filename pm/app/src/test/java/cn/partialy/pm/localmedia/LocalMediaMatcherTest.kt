package cn.partialy.pm.localmedia

import cn.partialy.pm.model.SearchTrackRow
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.player.source.PlaybackSourceNormalizer
import org.junit.Assert.*
import org.junit.Test

class LocalMediaMatcherTest {
    private val matcher = LocalMediaMatcher(PlaybackSourceNormalizer { it })
    private val local = SongInfo("local", SongType.LOCAL, "晴天", "周杰伦", "", durationMs = 269000)
    private fun row(id: String = "hash1", name: String = local.name, artist: String = local.artist,
        duration: Long? = local.durationMs, mixId: String? = null) = SearchTrackRow(
        id, name, artist, "https://example.com/cover.jpg", null, SongType.KG, id,
        kgMixSongId = mixId, durationMs = duration)

    @Test fun exactMetadataAutomaticallyMatches() {
        val result = matcher.decide(matcher.rank(local, listOf(row())))
        assertTrue(result is LocalMediaMatchResult.Matched)
        assertEquals("hash1", (result as LocalMediaMatchResult.Matched).candidate.song.id)
        assertEquals(100.0, result.candidate.score, 0.001)
        assertTrue(result.candidate.song.coverUrl.isNotBlank())
    }

    @Test fun versionMismatchAndWrongArtistAreExcluded() {
        val rows = listOf(row(name = "晴天 (Live)"), row(id = "2", artist = "陈奕迅"),
            row(id = "3", duration = 340000))
        assertEquals(LocalMediaMatchResult.NotFound, matcher.decide(matcher.rank(local, rows)))
    }

    @Test fun ambiguousCandidatesRequireConfirmation() {
        val result = matcher.decide(matcher.rank(local, listOf(row(), row(id = "hash2"))))
        assertTrue(result is LocalMediaMatchResult.NeedsConfirmation)
        assertEquals(2, (result as LocalMediaMatchResult.NeedsConfirmation).candidates.size)
    }

    @Test fun sameMixIsDeduplicatedBeforeGapCheck() {
        val result = matcher.decide(matcher.rank(local, listOf(row(mixId = "42"), row(id = "hash2", mixId = "42"))))
        assertTrue(result is LocalMediaMatchResult.Matched)
    }

    @Test fun missingEvidenceNeverAutomaticallyMatches() {
        val candidates = matcher.rank(local.copy(artist = "", durationMs = null), listOf(row()))
        assertTrue(matcher.decide(candidates) is LocalMediaMatchResult.NeedsConfirmation)
    }

    @Test fun withinBroadDurationWindowButNotStrictWindowNeedsConfirmation() {
        val candidates = matcher.rank(local, listOf(row(duration = 275000)))
        assertTrue(matcher.decide(candidates) is LocalMediaMatchResult.NeedsConfirmation)
    }
    @Test fun retryableNetworkFailuresAreNotMissingCandidates() {
        assertTrue(isLocalMediaRetryable(java.net.UnknownHostException()))
        assertTrue(isLocalMediaRetryable(cn.partialy.pm.network.cache.CacheHttpStatusException(429)))
        assertFalse(isLocalMediaRetryable(IllegalStateException("not found")))
    }
}
