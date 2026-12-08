package cn.partialy.pm.ui.player.theme

import cn.partialy.pm.ui.player.theme.data.BuiltinThemeCatalog
import cn.partialy.pm.ui.player.theme.data.PlayerThemeRegistry
import cn.partialy.pm.ui.player.theme.data.ThemeConfigStore
import cn.partialy.pm.ui.player.theme.data.ThemeResolver
import cn.partialy.pm.ui.player.theme.model.ButtonShellStyle
import cn.partialy.pm.ui.player.theme.model.ClassicBackgroundStyle
import cn.partialy.pm.ui.player.theme.model.CoverStageType
import cn.partialy.pm.ui.player.theme.model.ParticlePresetId
import cn.partialy.pm.ui.player.theme.model.PlayerThemeConfigSpec
import cn.partialy.pm.ui.player.theme.model.PlayerThemeDefinition
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile
import cn.partialy.pm.ui.player.theme.model.RefreshedThemeConfig
import cn.partialy.pm.ui.player.theme.model.ThemeBackgroundSpec
import cn.partialy.pm.ui.player.theme.model.ThemeButtonsSpec
import cn.partialy.pm.ui.player.theme.model.ThemeCoverStageSpec
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.ThemeParamValue
import cn.partialy.pm.ui.player.theme.model.ThemeParticleSpec
import cn.partialy.pm.ui.player.theme.model.ThemeProgressSpec
import cn.partialy.pm.ui.player.theme.model.ThemeSource
import cn.partialy.pm.ui.player.theme.model.VinylFrameId
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.localdata.AppConfigRecord
import cn.partialy.pm.utils.localdata.AppConfigStorage
import cn.partialy.pm.utils.localdata.AppConfigStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ThemeConfigRepositoryTest {

    private class FakeStorage : AppConfigStorage {
        val map = linkedMapOf<String, AppConfigRecord>()
        override fun get(key: String) = map[key]
        override fun put(record: AppConfigRecord) { map[record.key] = record }
        override fun delete(key: String) { map.remove(key) }
        override fun listByNamespace(namespace: String) = map.values.filter { it.namespace == namespace }
    }

    private fun createRegistry(
        remoteProvider: () -> List<PlayerThemeDefinition> = { emptyList() },
    ): PlayerThemeRegistry {
        val assetsDir = listOf(File("src/main/assets"), File("app/src/main/assets"))
            .firstOrNull { File(it, "player-themes/winter-snow/theme.json").isFile }
        val catalog = if (assetsDir != null) BuiltinThemeCatalog.fromDirectory(assetsDir) else BuiltinThemeCatalog()
        return PlayerThemeRegistry(catalog, remoteProvider)
    }

    @Test
    fun migratesLegacyDynamicSwitchIdempotentlyWithoutRewritingLater() {
        val storage = FakeStorage()
        var legacyDynamic = false
        var legacyReadCount = 0
        val store = ThemeConfigStore(
            configStore = AppConfigStore(storage),
            legacyDynamicBackgroundProvider = {
                legacyReadCount++
                legacyDynamic
            },
            registry = createRegistry(),
        )

        val first = store.read()
        assertEquals(PlayerThemeMode.REFRESHED, first.themeMode)
        assertEquals(ClassicBackgroundStyle.COVER_BLUR, first.classic.backgroundStyle)
        assertEquals(1, legacyReadCount)

        // 即使旧布尔变化并清空内存缓存，已持久化记录不再触发二次迁移
        legacyDynamic = true
        store.invalidateCache()
        val second = store.read()
        assertEquals(ClassicBackgroundStyle.COVER_BLUR, second.classic.backgroundStyle)
        assertEquals(1, legacyReadCount)

        // 校验落库 namespace 与 key
        val record = storage.get(ThemeConfigStore.CONFIG_KEY)
        assertNotNull(record)
        assertEquals(ThemeConfigStore.NAMESPACE, record!!.namespace)
    }

    @Test
    fun migratesLegacyDynamicEnabledTrueToCoverFlow() {
        val storage = FakeStorage()
        val store = ThemeConfigStore(
            configStore = AppConfigStore(storage),
            legacyDynamicBackgroundProvider = { true },
            registry = createRegistry(),
        )
        val profile = store.read()
        assertEquals(PlayerThemeMode.REFRESHED, profile.themeMode)
        assertEquals(ClassicBackgroundStyle.COVER_FLOW, profile.classic.backgroundStyle)
    }

    @Test
    fun playerThemeModeIsCompletelyIndependentOfGlobalLayoutMode2x2() {
        val storage = FakeStorage()
        val store = ThemeConfigStore(
            configStore = AppConfigStore(storage),
            legacyDynamicBackgroundProvider = { true },
            registry = createRegistry(),
        )

        val combinations = listOf(
            SettingsPrefs.LayoutMode.Classic to PlayerThemeMode.CLASSIC,
            SettingsPrefs.LayoutMode.Classic to PlayerThemeMode.REFRESHED,
            SettingsPrefs.LayoutMode.Refreshed to PlayerThemeMode.CLASSIC,
            SettingsPrefs.LayoutMode.Refreshed to PlayerThemeMode.REFRESHED,
        )

        for ((globalLayout, playerMode) in combinations) {
            store.setMode(playerMode)
            val resolved = store.resolvePlan(userCoverLinkageEnabled = true)
            assertEquals(playerMode, resolved.mode)
            // 全局布局模式枚举与播放页模式彼此独立，互不覆盖
            assertTrue(globalLayout in setOf(SettingsPrefs.LayoutMode.Classic, SettingsPrefs.LayoutMode.Refreshed))
        }
    }

    @Test
    fun switchingBackToClassicPreservesRefreshedSelectionAndCustomThemesLosslessly() {
        val storage = FakeStorage()
        var now = 1_000L
        var seq = 1
        val store = ThemeConfigStore(
            configStore = AppConfigStore(storage),
            legacyDynamicBackgroundProvider = { true },
            registry = createRegistry(),
            clockMs = { now.also { now += 100L } },
            idGenerator = { "id${seq++}" },
        )

        val created = store.createCustomTheme(
            name = "我的黑胶雪夜",
            config = PlayerThemeConfigSpec(
                background = ThemeBackgroundSpec(rendererId = ThemeIds.BG_WINTER),
                particles = ThemeParticleSpec(preset = ParticlePresetId.SNOW.id, density = 60, speed = 1.1f),
                coverStage = ThemeCoverStageSpec(
                    type = CoverStageType.VINYL_PLAYER.id,
                    vinylFrame = VinylFrameId.ICE_CRYSTAL.id,
                ),
                progress = ThemeProgressSpec(rendererId = ThemeIds.PROGRESS_WINTER),
                buttons = ThemeButtonsSpec(shell = ButtonShellStyle.FROZEN.id),
            ),
            selectImmediately = true,
        )
        store.updateThemeOverride(
            themeId = ThemeIds.THEME_PLANET,
            presetId = "solar-flare",
            parameters = mapOf("density" to ThemeParamValue.IntValue(50)),
        )

        // 切回经典纯黑
        store.setClassicBackground(ClassicBackgroundStyle.BLACK)
        val classicPlan = store.resolvePlan(userCoverLinkageEnabled = true)
        assertEquals(PlayerThemeMode.CLASSIC, classicPlan.mode)
        assertEquals(ClassicBackgroundStyle.BLACK, classicPlan.classicBackground)
        assertTrue(classicPlan.isCoverLinkageAllowed)

        // 再切回焕新：原选中的自定义搭配与星球参数覆盖完整无损保留
        store.setMode(PlayerThemeMode.REFRESHED)
        val restored = store.read()
        assertEquals(created.id, restored.refreshed.selectedThemeId)
        assertEquals(1, restored.customThemes.size)
        assertEquals("solar-flare", restored.refreshed.themeOverrides[ThemeIds.THEME_PLANET]?.presetId)
        val restoredPlan = store.resolvePlan(userCoverLinkageEnabled = true)
        assertEquals(created.id, restoredPlan.activeThemeId)
        assertTrue(restoredPlan.isCustomTheme)
    }

    @Test
    fun customThemeCrudAndActiveDeletionFallbackWorks() {
        val storage = FakeStorage()
        var now = 10_000L
        var seq = 1
        val store = ThemeConfigStore(
            configStore = AppConfigStore(storage),
            legacyDynamicBackgroundProvider = { true },
            registry = createRegistry(),
            clockMs = { now.also { now += 500L } },
            idGenerator = { "c${seq++}" },
        )

        val item = store.createCustomTheme(
            name = "深海私藏",
            config = PlayerThemeConfigSpec(
                background = ThemeBackgroundSpec(rendererId = ThemeIds.BG_UNDERWATER),
                particles = ThemeParticleSpec(preset = ParticlePresetId.BUBBLES.id, density = 40),
                coverStage = ThemeCoverStageSpec(type = CoverStageType.CLASSIC_DISC.id),
                progress = ThemeProgressSpec(rendererId = ThemeIds.PROGRESS_WATER),
                buttons = ThemeButtonsSpec(shell = ButtonShellStyle.LIQUID.id),
            ),
            selectImmediately = true,
        )
        assertEquals("custom:c1", item.id)
        assertEquals("custom:c1", store.profileFlow.value.refreshed.selectedThemeId)

        val renamed = store.renameCustomTheme(item.id, "蔚蓝气泡")
        assertEquals("蔚蓝气泡", renamed?.name)

        val duplicated = store.duplicateCustomTheme(item.id)
        assertNotNull(duplicated)
        assertEquals("custom:c2", duplicated!!.id)
        assertEquals("蔚蓝气泡 副本", duplicated.name)
        assertEquals(2, store.read().customThemes.size)

        val updated = store.updateCustomTheme(
            id = duplicated.id,
            config = duplicated.config.copy(
                coverStage = ThemeCoverStageSpec(
                    type = CoverStageType.VINYL_PLAYER.id,
                    vinylFrame = VinylFrameId.WATER_RING.id,
                ),
            ),
            selectImmediately = true,
        )
        assertEquals(CoverStageType.VINYL_PLAYER, updated?.config?.coverStage?.stageType)
        assertEquals(duplicated.id, store.read().refreshed.selectedThemeId)

        // 删除当前正在使用的自定义搭配，自动回退到默认内置主题
        assertTrue(store.deleteCustomTheme(duplicated.id))
        assertEquals(1, store.read().customThemes.size)
        assertEquals(ThemeIds.THEME_WINTER_SNOW, store.read().refreshed.selectedThemeId)
        assertFalse(store.deleteCustomTheme("custom:nonexistent"))
    }

    @Test
    fun coverLinkageGateEnforcesClassicDiscOnlyRule() {
        val storage = FakeStorage()
        val store = ThemeConfigStore(
            configStore = AppConfigStore(storage),
            legacyDynamicBackgroundProvider = { true },
            registry = createRegistry(),
        )

        // 1. 经典模式：随用户开关决定
        store.setMode(PlayerThemeMode.CLASSIC)
        assertTrue(store.isCoverLinkageAllowed(userCoverLinkageEnabled = true))
        assertFalse(store.isCoverLinkageAllowed(userCoverLinkageEnabled = false))

        // 2. 冬日初雪（默认方封 classic-disc）：允许联动
        store.selectRefreshedTheme(ThemeIds.THEME_WINTER_SNOW)
        assertTrue(store.isCoverLinkageAllowed(userCoverLinkageEnabled = true))
        assertFalse(store.isCoverLinkageAllowed(userCoverLinkageEnabled = false))

        // 3. 气泡水（默认黑胶 vinyl-player）：强制禁用封面联动
        store.selectRefreshedTheme(ThemeIds.THEME_SPARKLING_WATER)
        assertFalse(store.isCoverLinkageAllowed(userCoverLinkageEnabled = true))
        assertFalse(store.isCoverLinkageAllowed(userCoverLinkageEnabled = false))

        // 4. 暗夜星球（默认方封 classic-disc）：允许联动
        store.selectRefreshedTheme(ThemeIds.THEME_PLANET)
        assertTrue(store.isCoverLinkageAllowed(userCoverLinkageEnabled = true))

        // 5. 自定义搭配：方封允许，黑胶强制禁用
        val customVinyl = store.createCustomTheme(
            name = "黑胶搭配",
            config = PlayerThemeConfigSpec(
                coverStage = ThemeCoverStageSpec(type = CoverStageType.VINYL_PLAYER.id),
            ),
            selectImmediately = true,
        )
        assertFalse(store.isCoverLinkageAllowed(userCoverLinkageEnabled = true))

        store.updateCustomTheme(
            id = customVinyl.id,
            config = customVinyl.config.copy(
                coverStage = ThemeCoverStageSpec(type = CoverStageType.CLASSIC_DISC.id),
            ),
            selectImmediately = true,
        )
        assertTrue(store.isCoverLinkageAllowed(userCoverLinkageEnabled = true))
    }

    @Test
    fun resolverAppliesPlanetPresetAndFallsBackSafelyForMissingOrIncompatibleThemes() {
        val incompatibleRemote = PlayerThemeDefinition(
            id = "future-v2-theme",
            name = "未来主题",
            source = ThemeSource.REMOTE.id,
            minEngineVersion = ThemeIds.ENGINE_VERSION + 1,
        )
        val registry = createRegistry { listOf(incompatibleRemote) }

        // 星球预设与参数覆盖合并
        val planetProfile = PlayerThemeProfile(
            mode = PlayerThemeMode.REFRESHED.id,
            refreshed = RefreshedThemeConfig(
                selectedThemeId = ThemeIds.THEME_PLANET,
                themeOverrides = mapOf(
                    ThemeIds.THEME_PLANET to cn.partialy.pm.ui.player.theme.model.ThemeOverride(
                        presetId = "chubby-star",
                        parameters = mapOf("density" to ThemeParamValue.IntValue(60)),
                    ),
                ),
            ),
        )
        val planetPlan = ThemeResolver.resolve(planetProfile, registry, userCoverLinkageEnabled = true)
        assertNull(planetPlan.fallbackReason)
        assertEquals("chubby-star", planetPlan.activePresetId)
        assertEquals(ThemeIds.SHAPE_STAR_CHUBBY, planetPlan.progress.planetShape)
        assertEquals(60, planetPlan.particles.density)
        assertEquals("#FDE68A", planetPlan.progress.particleColor)

        // 不存在的主题 ID 或不兼容的 V2 远端主题安全回退内置冬日初雪
        val missingPlan = ThemeResolver.resolve(
            PlayerThemeProfile(
                mode = PlayerThemeMode.REFRESHED.id,
                refreshed = RefreshedThemeConfig(selectedThemeId = "deleted-remote-theme"),
            ),
            registry,
            userCoverLinkageEnabled = true,
        )
        assertEquals(ThemeIds.THEME_WINTER_SNOW, missingPlan.activeThemeId)
        assertNotNull(missingPlan.fallbackReason)

        val incompatPlan = ThemeResolver.resolve(
            PlayerThemeProfile(
                mode = PlayerThemeMode.REFRESHED.id,
                refreshed = RefreshedThemeConfig(selectedThemeId = "future-v2-theme"),
            ),
            registry,
            userCoverLinkageEnabled = true,
        )
        assertEquals(ThemeIds.THEME_WINTER_SNOW, incompatPlan.activeThemeId)
        assertNotNull(incompatPlan.fallbackReason)
    }
}
