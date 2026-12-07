package cn.partialy.pm.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRedesignTest {
    @Test
    fun shortListStaysAtTransparentHeaderEvenAfterInitialInsetShift() {
        assertTrue(SettingsScrollPosition.fitsViewport(240, 600))
        assertEquals(0, SettingsScrollPosition.offsetAtFirstItem(96, 0, true))
        assertEquals(0, SettingsScrollPosition.offsetAtFirstItem(96, 96, true))
    }

    @Test
    fun longListOnlyShowsGlassForRealScrollAndClearsAtStart() {
        assertEquals(false, SettingsScrollPosition.fitsViewport(900, 600))
        assertEquals(false, SettingsScrollPosition.fitsViewport(null, 600))
        assertEquals(0, SettingsScrollPosition.offsetAtFirstItem(96, 96, false))
        assertEquals(40, SettingsScrollPosition.offsetAtFirstItem(96, 56, false))
        assertEquals(0, SettingsScrollPosition.offsetAtFirstItem(96, 108, false))
    }

    @Test
    fun groupingPreservesEveryOriginalItemAndFutureUnknownItems() {
        val quality = SubSettingsItem.Option("download_quality_kg", "音质", "标准")
        val permission = SubSettingsItem.Switch("folder_access", "权限", false, systemManaged = true)
        val path = SubSettingsItem.Option("download_location", "目录", "Music/Pisa Music")
        val future = SubSettingsItem.Navigation("future_setting", "未来设置", enabled = false)
        val original = listOf(quality, permission, path, future)
        val result = SettingsSectionGrouping.group(listOf(SubSettingsSection("download", items = original))) { "group $it" }
        assertEquals(original.toSet(), result.flatMap { it.items }.toSet())
        assertEquals(original.size, result.sumOf { it.items.size })
        assertTrue(result.all { it.items.isNotEmpty() })
        assertEquals(result.size, result.map { it.id }.distinct().size)
    }

    @Test
    fun searchSupportsCaseInsensitiveMultiTermAndAliases() {
        val entries = listOf(
            SettingsSearchIndex.Entry("默认下载音质 · KG", "下载设置", keywords = "酷狗"),
            SettingsSearchIndex.Entry("默认下载音质 · WY", "下载设置", keywords = "网易云"),
            SettingsSearchIndex.Entry("下载目录", "下载设置", keywords = "保存路径"),
        )
        assertEquals(listOf(entries[0]), SettingsSearchIndex.match(entries, "下载 kg"))
        assertEquals(listOf(entries[1]), SettingsSearchIndex.match(entries, "网易云"))
        assertEquals(listOf(entries[2]), SettingsSearchIndex.match(entries, "保存路径"))
        assertTrue(SettingsSearchIndex.match(entries, "  ").isEmpty())
    }

    @Test
    fun titleMatchRanksBeforeCategoryOnlyMatch() {
        val other = SettingsSearchIndex.Entry("歌曲缓存", "缓存管理")
        val exact = SettingsSearchIndex.Entry("缓存管理", "数据管理")
        assertEquals(listOf(exact, other), SettingsSearchIndex.match(listOf(other, exact), "缓存管理"))
    }
}
