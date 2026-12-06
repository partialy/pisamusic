package cn.partialy.pm.player.source

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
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
}
