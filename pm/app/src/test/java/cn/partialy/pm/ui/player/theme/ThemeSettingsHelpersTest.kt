package cn.partialy.pm.ui.player.theme

import cn.partialy.pm.ui.player.theme.data.BuiltinThemeCatalog
import cn.partialy.pm.ui.player.theme.model.CustomThemeEntry
import cn.partialy.pm.ui.player.theme.model.PlayerThemeConfigSpec
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile
import cn.partialy.pm.ui.player.theme.model.ThemeBackgroundSpec
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.settings.RefreshedStorePaneController
import cn.partialy.pm.ui.player.theme.settings.StoreThemeInstallStatus
import cn.partialy.pm.ui.player.theme.settings.ThemeSettingsUiKit
import cn.partialy.pm.ui.settings.SettingsSectionGrouping
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ThemeSettingsHelpersTest {

    @Test
    fun cleanupUnreferencedBackgroundImagesDeletesOnlyOrphanFiles() {
        val tempRoot = Files.createTempDirectory("pm_theme_user_bg_test").toFile()
        try {
            val bgDir = File(tempRoot, ThemeSettingsUiKit.USER_BG_DIR_REL).apply { mkdirs() }
            val keptByProfile = File(bgDir, "kept_profile.webp").apply { writeText("img1") }
            val keptByDraft = File(bgDir, "kept_draft.webp").apply { writeText("img2") }
            val orphan = File(bgDir, "orphan.webp").apply { writeText("img3") }

            val profile = PlayerThemeProfile(
                customThemes = listOf(
                    CustomThemeEntry(
                        id = "custom:bg1",
                        name = "相册壁纸",
                        config = PlayerThemeConfigSpec(
                            background = ThemeBackgroundSpec(
                                rendererId = ThemeIds.BG_CUSTOM_PHOTO,
                                imageUri = "${ThemeSettingsUiKit.USER_BG_DIR_REL}/kept_profile.webp",
                            ),
                        ),
                    ),
                ),
            )

            val deletedCount = ThemeSettingsUiKit.cleanupUnreferencedBackgroundImages(
                filesDir = tempRoot,
                profile = profile,
                extraKeepRelativePath = "${ThemeSettingsUiKit.USER_BG_DIR_REL}/kept_draft.webp",
            )

            assertEquals(1, deletedCount)
            assertTrue(keptByProfile.isFile)
            assertTrue(keptByDraft.isFile)
            assertFalse(orphan.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun extractUserBgFileNameRejectsPathTraversalAndExternalPaths() {
        assertEquals(
            "abc.webp",
            ThemeSettingsUiKit.extractUserBgFileName("player-themes/user-bg/abc.webp"),
        )
        assertNull(ThemeSettingsUiKit.extractUserBgFileName("player-themes/user-bg/../secret.webp"))
        assertNull(ThemeSettingsUiKit.extractUserBgFileName("content://media/external/images/1"))
        assertNull(ThemeSettingsUiKit.extractUserBgFileName("player-themes/user-bg/nested/a.webp"))
    }

    @Test
    fun storeDefinitionsMapAllBuiltinsWithExpectedCategoriesAndStatuses() {
        val builtins = BuiltinThemeCatalog.fallbackBuiltins()
        val storeItems = RefreshedStorePaneController.fromDefinitions(builtins)

        assertEquals(4, storeItems.size)
        assertTrue(storeItems.all { it.status == StoreThemeInstallStatus.BUILTIN })
        assertEquals(
            listOf(
                ThemeIds.THEME_WINTER_SNOW,
                ThemeIds.THEME_SPARKLING_WATER,
                ThemeIds.THEME_PLANET,
                ThemeIds.THEME_RAINY_SEA,
            ),
            storeItems.map { it.id },
        )
    }

    @Test
    fun playbackSettingsGroupingPreservesSleepTimerAndExcludesPlayerTheme() {
        val items = listOf(
            SubSettingsItem.Option("auto_switch_list", "切歌策略", value = "关闭"),
            SubSettingsItem.Navigation("sleep_timer_config", "定时配置"),
        )
        val grouped = SettingsSectionGrouping.group(listOf(SubSettingsSection("playback", items = items))) { "g:$it" }
        assertEquals(2, grouped.size)
        assertEquals(listOf("auto_switch_list"), grouped[0].items.map { it.id })
        assertEquals(listOf("sleep_timer_config"), grouped[1].items.map { it.id })
    }

    @Test
    fun byteFormatterFormatsRangesCleanly() {
        assertEquals("512 B", ThemeSettingsUiKit.formatBytes(512L))
        assertEquals("2.0 KB", ThemeSettingsUiKit.formatBytes(2048L))
        assertEquals("3.5 MB", ThemeSettingsUiKit.formatBytes((3.5 * 1024 * 1024).toLong()))
    }
}
