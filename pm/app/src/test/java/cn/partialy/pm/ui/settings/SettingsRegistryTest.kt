package cn.partialy.pm.ui.settings

import cn.partialy.pm.R
import cn.partialy.pm.activity.DspControlPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRegistryTest {
    @Test
    fun homepageOrderAndUniqueIds() {
        val expected = listOf(
            R.id.playbackSettings, R.id.audioEffectsSettings, R.id.lyricSettings,
            R.id.downloadSettings, R.id.appearanceSettings, R.id.playerSettings,
            R.id.dataManagement, R.id.storageSettings, R.id.diagnosticsSettings, R.id.moreSettings,
            R.id.feedbackEntry, R.id.announcementEntry, R.id.checkUpdateEntry,
            R.id.appShareEntry, R.id.permissionEntry, R.id.aboutEntry
        )
        assertEquals(expected, SettingsRegistry.regularHome.map { it.row })
        assertEquals(expected.size, expected.toSet().size)
        assertTrue(SettingsRegistry.debug.row !in expected)
    }

    @Test
    fun lyricHomeEntryUsesStatusBarTitleAndIcon() {
        val entry = SettingsRegistry.regularHome.single { it.row == R.id.lyricSettings }
        assertEquals(R.string.settings_status_bar_lyric_title, entry.title)
        assertEquals(R.drawable.ic_status_bar_lyric_24, entry.classicIcon)
        assertEquals(R.drawable.ic_status_bar_lyric_24, entry.icon)
    }

    @Test
    fun advancedModulesHaveStableOrder() {
        assertEquals(listOf(DspControlPage.PEQ, DspControlPage.TONE,
            DspControlPage.SPATIAL, DspControlPage.REVERB, DspControlPage.OUTPUT),
            DspControlPage.advanced)
    }

    @Test
    fun appearanceAndPlaybackDoNotContainPlayerSettings() {
        val ids = listOf("appearance", "playback").flatMap {
            SettingsRegistry.groupsFor(it).flatMap { group -> group.second }
        }
        assertTrue(ids.none { it == "mini_player_water_advanced" || it == "dynamic_background_settings" })
        assertTrue("theme_mode" in ids)
    }
}
