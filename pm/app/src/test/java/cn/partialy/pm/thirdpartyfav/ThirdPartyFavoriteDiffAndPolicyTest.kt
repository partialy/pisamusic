package cn.partialy.pm.thirdpartyfav

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThirdPartyFavoriteDiffAndPolicyTest {

    private fun song(
        id: String,
        name: String = "歌名$id",
        artist: String = "歌手$id",
        cover: String = "https://example.com/$id.jpg",
    ) = SongInfo(
        id = id,
        type = SongType.WY,
        name = name,
        artist = artist,
        coverUrl = cover,
        duration = 180,
        durationMs = 180_000L,
    )

    @Test
    fun `shouldAutoRefresh respects 24h boundary`() {
        val dayMs = 24L * 60L * 60L * 1000L
        val base = 1_700_000_000_000L
        assertTrue(ThirdPartyFavoriteMapper.shouldAutoRefresh(0L, base))
        assertFalse(ThirdPartyFavoriteMapper.shouldAutoRefresh(base, base + dayMs - 1L))
        assertTrue(ThirdPartyFavoriteMapper.shouldAutoRefresh(base, base + dayMs))
    }

    @Test
    fun `computeDiff reports unchanged when lists are identical`() {
        val oldList = listOf(song("1"), song("2"))
        val newList = listOf(song("1"), song("2"))
        val diff = ThirdPartyFavoriteMapper.computeDiff(oldList, newList)
        assertFalse(diff.changed)
        assertEquals(0, diff.addedCount)
        assertEquals(0, diff.removedCount)
        assertEquals(0, diff.updatedCount)
        assertTrue(diff.upsertedItems.isEmpty())
        assertTrue(diff.removedIds.isEmpty())
    }

    @Test
    fun `computeDiff detects added removed updated and reordered songs`() {
        val oldList = listOf(song("1"), song("2"), song("3"))
        val newList = listOf(song("4"), song("1", name = "新歌名1"), song("2"))
        val diff = ThirdPartyFavoriteMapper.computeDiff(oldList, newList)

        assertTrue(diff.changed)
        assertEquals(1, diff.addedCount)
        assertEquals(1, diff.removedCount)
        assertEquals(2, diff.updatedCount) // "1" 改名且换位，"2" 换位
        assertEquals(setOf("3"), diff.removedIds)
        assertEquals(setOf("4", "1", "2"), diff.upsertedItems.map { it.song.id }.toSet())
    }
}
