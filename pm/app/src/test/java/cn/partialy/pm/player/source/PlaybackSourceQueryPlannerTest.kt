package cn.partialy.pm.player.source

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSourceQueryPlannerTest {
    private val normalizer = PlaybackSourceNormalizer(TraditionalToSimplifiedConverter { it })
    private val planner = PlaybackSourceQueryPlanner(normalizer)

    @Test
    fun `plans deduplicated primary and translated queries capped at two`() {
        val song = SongInfo(
            id = "975683AC7C56CCE1467F8B5F018CE867",
            type = SongType.KG,
            name = "죽을 만큼 아파서 (死一样的痛苦)(Feat. 멜로우)",
            artist = "MC 몽、Mellow",
            coverUrl = "",
        )
        val meta = TrackMatchMetadata(
            primaryTitle = "죽을 만큼 아파서",
            rawTitle = song.name,
            titleAliases = setOf("死一样的痛苦"),
            artists = listOf(MatchArtist("MC 몽", "17041"), MatchArtist("Mellow", "96582")),
            provenance = MatchMetadataSource.KG_KRM,
            identityVerified = true,
        )

        val queries = planner.planQueries(song, meta)
        assertEquals(2, queries.size)
        assertEquals("죽을 만큼 아파서 MC 몽", queries[0])
        assertEquals("死一样的痛苦 MC 몽", queries[1])
    }

    @Test
    fun `falls back to core title when no alias exists`() {
        val song = SongInfo(
            id = "hash1",
            type = SongType.KG,
            name = "죽을 만큼 아파서 (死一样的痛苦)",
            artist = "MC 몽",
            coverUrl = "",
        )
        val queries = planner.planQueries(song, metadata = null)
        assertTrue(queries.size <= 2)
        assertEquals("죽을 만큼 아파서 MC 몽", queries[0])
    }
}
