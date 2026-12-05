package cn.partialy.pm.ui.mine

import cn.partialy.pm.model.CollectedPlaylist
import cn.partialy.pm.model.CollectedPlaylistType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MineRefreshedPlaylistRulesTest {

    private fun playlist(type: CollectedPlaylistType, id: String, name: String, intro: String = "") =
        CollectedPlaylist(type = type, id = id, name = name, intro = intro)

    @Test
    fun `仅有一种或零种在线音源时收起筛选胶囊`() {
        val singleSource = listOf(
            playlist(CollectedPlaylistType.KG, "1", "A"),
            playlist(CollectedPlaylistType.IMPORT_KG, "2", "B"),
        )
        assertTrue(MineRefreshedPlaylistRules.extractDynamicSources(emptyList()).isEmpty())
        assertTrue(MineRefreshedPlaylistRules.extractDynamicSources(singleSource).isEmpty())
    }

    @Test
    fun `多种在线音源按约定顺序去重输出并归一化导入类型`() {
        val mixed = listOf(
            playlist(CollectedPlaylistType.QQ, "q1", "粤语"),
            playlist(CollectedPlaylistType.IMPORT_WY, "w1", "民谣"),
            playlist(CollectedPlaylistType.WY, "w2", "City Pop"),
            playlist(CollectedPlaylistType.IMPORT_KG, "k1", "摇滚"),
            playlist(CollectedPlaylistType.LOCAL, "l1", "忽略本地"),
        )
        assertEquals(listOf("kg", "wy", "qq"), MineRefreshedPlaylistRules.extractDynamicSources(mixed))
    }

    @Test
    fun `选中音源从动态列表消失时自动回退全部`() {
        assertEquals("wy", MineRefreshedPlaylistRules.coerceSelectedSource("wy", listOf("kg", "wy")))
        assertEquals(
            MineRefreshedPlaylistRules.SOURCE_ALL,
            MineRefreshedPlaylistRules.coerceSelectedSource("qq", listOf("kg", "wy")),
        )
        assertEquals(
            MineRefreshedPlaylistRules.SOURCE_ALL,
            MineRefreshedPlaylistRules.coerceSelectedSource("kg", emptyList()),
        )
    }

    @Test
    fun `来源筛选与名称简介关键词组合过滤`() {
        val list = listOf(
            playlist(CollectedPlaylistType.KG, "1", "华语摇滚", "现场版"),
            playlist(CollectedPlaylistType.IMPORT_KG, "2", "深夜民谣", "酷狗收藏"),
            playlist(CollectedPlaylistType.WY, "3", "深夜民谣", "网易热评"),
        )
        val filtered = MineRefreshedPlaylistRules.filterCollectedPlaylists(
            source = list,
            selectedSource = "kg",
            query = "民谣",
        )
        assertEquals(listOf("2"), filtered.map { it.id })
    }
}
