package cn.partialy.pm.localmedia

import cn.partialy.pm.model.SearchTrackRow
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMediaMatcherV3Test {
    @Test
    fun ranksAndDeduplicatesKgWyAndQqCandidatesWithoutCrossSourceCollision() {
        val local = SongInfo(
            id = "local-1",
            type = SongType.LOCAL,
            name = "稻香",
            artist = "周杰伦",
            coverUrl = "",
            album = "魔杰座",
            duration = 223,
            durationMs = 223_000L,
        )
        val rows = listOf(
            SearchTrackRow("kg:same", "稻香", "周杰伦", "", 223, SongType.KG, "same-id", album = "魔杰座", durationMs = 223_000L),
            SearchTrackRow("wy:same", "稻香", "周杰伦", "", 223, SongType.WY, "same-id", album = "魔杰座", durationMs = 223_000L),
            SearchTrackRow("qq:same", "稻香", "周杰伦", "", 223, SongType.QQ, "same-id", album = "魔杰座", durationMs = 223_000L),
        )
        val ranked = LocalMediaMatcher().rank(local, rows)
        assertEquals(3, ranked.size)
        assertEquals(setOf(SongType.KG, SongType.WY, SongType.QQ), ranked.map { it.song.type }.toSet())
        assertTrue(ranked.all { it.score >= 90.0 && it.autoEligible })
    }
}
