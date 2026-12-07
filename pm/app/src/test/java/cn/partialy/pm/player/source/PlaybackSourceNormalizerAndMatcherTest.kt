package cn.partialy.pm.player.source

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.search.toSearchTrackRow
import cn.partialy.pm.network.wy.WyArtistDto
import cn.partialy.pm.network.wy.WySongDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSourceNormalizerAndMatcherTest {

    private val testConverter = TraditionalToSimplifiedConverter { input ->
        input
            .replace('體', '体')
            .replace('麵', '面')
            .replace('傑', '杰')
            .replace('倫', '伦')
            .replace('演', '演')
            .replace('唱', '唱')
            .replace('會', '会')
            .replace('聽', '听')
            .replace('愛', '爱')
            .replace('歌', '歌')
    }

    private val normalizer = PlaybackSourceNormalizer(testConverter)
    private val matcher = PlaybackSourceMatcher(normalizer)

    private fun originSong(
        name: String,
        artist: String,
        durationSec: Int? = 240,
        album: String? = null,
    ) = SongInfo(
        id = "kg_hash_1",
        type = SongType.KG,
        name = name,
        artist = artist,
        coverUrl = "",
        album = album,
        duration = durationSec,
    )

    private fun candidate(
        id: String,
        title: String,
        artist: String,
        durationSec: Int? = 240,
        album: String? = null,
        index: Int = 0,
    ) = PlaybackMatchCandidate(
        stableId = "kw_$id",
        source = SongType.KW,
        playRef = id,
        title = title,
        artist = artist,
        durationSec = durationSec,
        album = album,
        searchIndex = index,
    )

    @Test
    fun `matches live version when same artist and duration within limit`() {
        val origin = originSong("ABC", "张三", durationSec = 240)
        val live = candidate("1", "ABC (Live)", "张三", durationSec = 243)
        val scored = matcher.scoreCandidate(origin, live, minMatchScore = 0.85, maxDurationDiffSec = 5)
        assertNotNull(scored)
        assertTrue(scored!!.score >= 0.85)
    }

    @Test
    fun `rejects live version when duration exceeds limit`() {
        val origin = originSong("ABC", "张三", durationSec = 240)
        val live = candidate("1", "ABC (Live)", "张三", durationSec = 247)
        assertNull(matcher.scoreCandidate(origin, live, minMatchScore = 0.85, maxDurationDiffSec = 5))
    }

    @Test
    fun `rejects same title with different artist`() {
        val origin = originSong("晴天", "周杰伦", durationSec = 269)
        val otherArtist = candidate("1", "晴天", "林俊杰", durationSec = 269)
        assertNull(matcher.scoreCandidate(origin, otherArtist, minMatchScore = 0.85, maxDurationDiffSec = 5))
    }

    @Test
    fun `matches traditional and simplified chinese`() {
        val origin = originSong("愛在西元前", "周傑倫", durationSec = 234)
        val simplified = candidate("1", "爱在西元前", "周杰伦", durationSec = 234)
        val scored = matcher.scoreCandidate(origin, simplified, minMatchScore = 0.85, maxDurationDiffSec = 5)
        assertNotNull(scored)
        assertEquals(1.0, scored!!.titleSim, 0.001)
        assertEquals(1.0, scored.artistSim, 0.001)
    }

    @Test
    fun `matches multiple artists regardless of order and delimiter`() {
        val origin = originSong("珊瑚海", "周杰伦 / 梁心颐", durationSec = 256)
        val swapped = candidate("1", "珊瑚海", "梁心颐、周杰伦", durationSec = 256)
        val scored = matcher.scoreCandidate(origin, swapped, minMatchScore = 0.85, maxDurationDiffSec = 5)
        assertNotNull(scored)
        assertEquals(1.0, scored!!.artistSim, 0.001)
    }

    @Test
    fun `preserves internal spaces in artist names like Taylor Swift`() {
        val artists = normalizer.normalizeArtists("Taylor Swift feat. Ed Sheeran")
        assertEquals(setOf("taylor swift", "ed sheeran"), artists)
    }

    @Test
    fun `rejects near match for short song titles`() {
        val origin = originSong("红豆", "王菲", durationSec = 255)
        val near = candidate("1", "红豆曲", "王菲", durationSec = 255)
        assertNull(matcher.scoreCandidate(origin, near, minMatchScore = 0.85, maxDurationDiffSec = 5))
    }

    @Test
    fun `rejects dj remix instrumental cover conflicts`() {
        val origin = originSong("夜曲", "周杰伦", durationSec = 226)
        val dj = candidate("1", "夜曲 (DJ版)", "周杰伦", durationSec = 226)
        val inst = candidate("2", "夜曲 (伴奏)", "周杰伦", durationSec = 226)
        val remix = candidate("3", "夜曲 Remix", "周杰伦", durationSec = 226)
        assertNull(matcher.scoreCandidate(origin, dj, 0.85, 5))
        assertNull(matcher.scoreCandidate(origin, inst, 0.85, 5))
        assertNull(matcher.scoreCandidate(origin, remix, 0.85, 5))

        // 同类版本可匹配
        val originDj = originSong("夜曲 (DJ版)", "周杰伦", durationSec = 226)
        assertNotNull(matcher.scoreCandidate(originDj, dj, 0.85, 5))
    }

    @Test
    fun `rejects version difference when duration is unknown`() {
        val origin = originSong("ABC", "张三", durationSec = null)
        val live = candidate("1", "ABC (Live)", "张三", durationSec = 240)
        assertNull(matcher.scoreCandidate(origin, live, 0.85, 5))

        val exact = candidate("2", "ABC", "张三", durationSec = null)
        assertNotNull(matcher.scoreCandidate(origin, exact, 0.85, 5))
    }

    @Test
    fun `ranks same version class ahead of live even if slightly higher duration diff`() {
        val origin = originSong("光年之外", "邓紫棋", durationSec = 235)
        val live = candidate("1", "光年之外 (Live)", "邓紫棋", durationSec = 235, index = 0)
        val studio = candidate("2", "光年之外", "邓紫棋", durationSec = 236, index = 1)
        val ranked = matcher.rankCandidates(origin, listOf(live, studio), 0.85, 5)
        assertEquals(2, ranked.size)
        assertEquals("2", ranked.first().candidate.playRef)
    }

    @Test
    fun `v2 matches mellow via official alias evidence and rejects jamie or truncated clips`() {
        val origin = SongInfo(
            id = "975683AC7C56CCE1467F8B5F018CE867",
            type = SongType.KG,
            name = "죽을 만큼 아파서 (死一样的痛苦)(Feat. 멜로우)",
            artist = "MC 몽、Mellow",
            coverUrl = "",
            duration = 270,
            durationMs = 269531L,
        )
        val metaWithAlias = TrackMatchMetadata(
            primaryTitle = "죽을 만큼 아파서",
            rawTitle = origin.name,
            titleAliases = setOf("死一样的痛苦"),
            artists = listOf(
                MatchArtist(name = "MC 몽", sourceArtistId = "17041"),
                MatchArtist(
                    name = "Mellow",
                    sourceArtistId = "96582",
                    aliases = setOf("멜로우"),
                    aliasEvidence = mapOf("멜로우" to "外文名：멜로우"),
                ),
            ),
            featuredArtists = setOf("멜로우"),
            durationMs = 269531L,
            durationSec = 270,
            provenance = MatchMetadataSource.KG_KRM,
            identityVerified = true,
        )

        // A01: KW 日志样本（MC몽 + 멜로우，紧凑空格等价 + 官方别名）
        val kwMatch = candidate("kw_1", "죽을 만큼 아파서 (Feat. 멜로우)", "MC몽", durationSec = 270)
        val kwEval = matcher.evaluateCandidate(origin, metaWithAlias, kwMatch, 0.85, 10)
        assertTrue(kwEval is MatchCandidateEvaluation.Qualified)
        assertTrue((kwEval as MatchCandidateEvaluation.Qualified).scored.aliasEvidence.isNotEmpty())

        // A02: QQ 日志样本（无 Feat 后缀，结构化歌手完整）
        val qqMatch = candidate("qq_1", "죽을 만큼 아파서", "MC 몽、Mellow", durationSec = 270)
        val qqEval = matcher.evaluateCandidate(origin, metaWithAlias, qqMatch, 0.85, 10)
        assertTrue(qqEval is MatchCandidateEvaluation.Qualified)

        // A03: 同名同主唱同时长但不同合作歌手 JAMIE 必须硬拒绝
        val jamie = candidate("kg_jamie", "죽을 만큼 아파서", "MC 몽、JAMIE", durationSec = 270)
        val jamieEval = matcher.evaluateCandidate(origin, metaWithAlias, jamie, 0.85, 10)
        assertTrue(jamieEval is MatchCandidateEvaluation.Rejected)
        assertEquals("artist_identity_conflict", (jamieEval as MatchCandidateEvaluation.Rejected).rejected.reason)

        // A04: 129s / 59s 片段必须拒绝
        val clip129 = candidate("clip_129", "죽을 만큼 아파서", "MC 몽、Mellow", durationSec = 129)
        val clip129Eval = matcher.evaluateCandidate(origin, metaWithAlias, clip129, 0.85, 10)
        assertTrue(clip129Eval is MatchCandidateEvaluation.Rejected)
        assertEquals("duration_diff_exceeded", (clip129Eval as MatchCandidateEvaluation.Rejected).rejected.reason)

        // A05: Part 2 冲突必须拒绝
        val part2 = candidate("part_2", "죽을만큼 아파서 Part.2", "MC 몽、Mellow", durationSec = 269)
        val part2Eval = matcher.evaluateCandidate(origin, metaWithAlias, part2, 0.85, 10)
        assertTrue(part2Eval is MatchCandidateEvaluation.Rejected)
        assertEquals("version_conflict", (part2Eval as MatchCandidateEvaluation.Rejected).rejected.reason)
    }

    @Test
    fun `wy song dto maps dt and fallback duration in milliseconds without guessing`() {
        val withDt = WySongDto(
            id = 1001L,
            name = "Test",
            ar = listOf(WyArtistDto(1L, "Singer")),
            dt = 269531L,
            duration = 260000L,
        ).toSearchTrackRow()!!
        assertEquals(269531L, withDt.durationMs)
        assertEquals(270, withDt.durationSec)

        val withDurationFallback = WySongDto(
            id = 1002L,
            name = "Test",
            ar = listOf(WyArtistDto(1L, "Singer")),
            dt = null,
            duration = 240000L,
        ).toSearchTrackRow()!!
        assertEquals(240000L, withDurationFallback.durationMs)
        assertEquals(240, withDurationFallback.durationSec)

        val unknownOrZero = WySongDto(
            id = 1003L,
            name = "Test",
            ar = listOf(WyArtistDto(1L, "Singer")),
            dt = 0L,
            duration = -10L,
        ).toSearchTrackRow()!!
        assertNull(unknownOrZero.durationMs)
        assertNull(unknownOrZero.durationSec)
    }
}
