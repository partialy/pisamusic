package cn.partialy.pm.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubSettingsRefreshedGroupingTest {
    @Test
    fun playbackGroupingAssignsSemanticTones() {
        val section = SubSettingsSection(
            id = "playback",
            items = listOf(
                SubSettingsItem.Option("playback_quality_kg", "KG 音质", "SQ 无损"),
                SubSettingsItem.Option("auto_switch_list", "自动切换", "关闭"),
                SubSettingsItem.Navigation("sleep_timer_config", "定时配置", "15 / 30"),
            ),
        )
        val grouped = SettingsSectionGrouping.group(listOf(section)) { "res_$it" }
        assertEquals(3, grouped.size)
        assertEquals(SettingsTone.SKY, grouped[0].tone)

        assertEquals(SettingsTone.VIOLET, grouped[1].tone)
        assertEquals(SettingsTone.AMBER, grouped[2].tone)
    }

    @Test
    fun appearanceGroupingAssignsEmeraldRoseAndSky() {
        val section = SubSettingsSection(
            id = "appearance",
            items = listOf(
                SubSettingsItem.Switch("local_mode_priority", "本地模式优先", false),
                SubSettingsItem.Option("screen_orientation", "屏幕方向", "竖屏"),
                SubSettingsItem.Option("theme_mode", "主题", "浅色"),
                SubSettingsItem.Switch("header_frosted_glass", "顶栏磨砂", true),
                SubSettingsItem.Stepper("header_feather_height", "羽化程度", 16, 10..40),
                SubSettingsItem.Navigation("future_appearance_item", "未来项"),
            ),
        )
        val grouped = SettingsSectionGrouping.group(listOf(section)) { "res_$it" }
        assertEquals(4, grouped.size)
        assertEquals(SettingsTone.EMERALD, grouped[0].tone)
        assertEquals(listOf("local_mode_priority", "screen_orientation"), grouped[0].items.map { it.id })
        assertEquals(SettingsTone.ROSE, grouped[1].tone)
        assertEquals(SettingsTone.SKY, grouped[2].tone)
        assertEquals(listOf("future_appearance_item"), grouped[3].items.map { it.id })
    }

    @Test
    fun downloadGroupingPreservesPathCodeAndAllItems() {
        val items = listOf(
            SubSettingsItem.Option("download_quality_kg", "KG 下载音质", "SQ"),
            SubSettingsItem.Option("download_location", "下载位置", pathCode = "/Music/PisaMusic"),
            SubSettingsItem.Switch("write_cover", "写入封面", true),
        )
        val grouped = SettingsSectionGrouping.group(listOf(SubSettingsSection("download", items = items))) { "res_$it" }
        assertEquals(3, grouped.size)
        assertEquals(SettingsTone.SKY, grouped[0].tone)
        assertEquals(SettingsTone.EMERALD, grouped[1].tone)
        assertEquals(SettingsTone.VIOLET, grouped[2].tone)
        val location = grouped[1].items.single() as SubSettingsItem.Option
        assertEquals("/Music/PisaMusic", location.pathCode)
        assertTrue(grouped.flatMap { it.items }.size == items.size)
    }
}
