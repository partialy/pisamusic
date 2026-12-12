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

class ThemeConfigStoreAndResolverTest {

    private class FakeStorage : AppConfigStorage {
        val map = linkedMapOf<String, AppConfigRecord>()
        override fun get(key: String) = map[key]
        override fun put(record: AppConfigRecord) { map[record.key] = record }
        override fun delete(key: String) { map.remove(key) }
        override fun listByNamespace(namespace: String) = map.values.filter { it.namespace == namespace }
    }

    private fun locateAssetsDir(): File {
        val candidates = listOf(
            File("src/main/assets"),
            File("app/src/main/assets"),
            File("pm/app/src/main/assets"),
        )
        return candidates.firstOrNull { File(it, "player-themes").isDirectory }
            ?: error("无法定位 src/main/assets/player-themes，当前工作目录：${File(".").absolutePath}")
    }

    private fun createRegistry(
        remoteProvider: () -> List<PlayerThemeDefinition> = { emptyList() },
    ): PlayerThemeRegistry {
        val catalog = BuiltinThemeCatalog.fromDirectory(locateAssetsDir())
        return PlayerThemeRegistry(catalog, remoteProvider)
    }

    @Test
    fun builtinAssetsLoadAllThreeThemesWithPresetsAndValidFiles() {
        val assetsDir = locateAssetsDir()
        val catalog = BuiltinThemeCatalog.fromDirectory(assetsDir)
        val themes = catalog.loadAll()

        assertEquals(
            listOf(
                ThemeIds.THEME_WINTER_SNOW,
                ThemeIds.THEME_SPARKLING_WATER,
                ThemeIds.THEME_PLANET,
                ThemeIds.THEME_RAINY_SEA,
            ),
            themes.map { it.id },
        )

        val water = themes.first { it.id == ThemeIds.THEME_SPARKLING_WATER }
        val waterFallback = BuiltinThemeCatalog.fallbackBuiltins().first { it.id == ThemeIds.THEME_SPARKLING_WATER }
        for (theme in listOf(water, waterFallback)) {
            assertEquals(CoverStageType.CLASSIC_DISC, theme.config.coverStage.stageType)
            assertEquals(VinylFrameId.NONE, theme.config.coverStage.vinylFrameId)
            assertNull(theme.config.coverStage.frameAsset)
        }

        val planet = themes.first { it.id == ThemeIds.THEME_PLANET }
        assertEquals(6, planet.presets.size)
        assertEquals(
            setOf("saturn-stardust", "lunar-crescent", "chubby-star", "blue-earth", "solar-flare", "neptune-abyss"),
            planet.presets.map { it.id }.toSet(),
        )

        // 核验每个内置主题引用的 SVG 边框与图标文件均存在
        for (theme in themes) {
            val root = File(assetsDir, theme.assetRootPath!!)
            assertTrue("theme root missing: $root", root.isDirectory)
            assertEquals("assets/preview.webp", theme.thumbnailAsset)
            assertTrue(File(root, theme.thumbnailAsset!!).isFile)
            theme.config.coverStage.frameAsset?.let { rel ->
                assertTrue("frameAsset missing: ${theme.id}/$rel", File(root, rel).isFile)
            }
            theme.config.buttons.iconAssets.forEach { (slot, rel) ->
                assertTrue("iconAsset missing: ${theme.id}/$slot -> $rel", File(root, rel).isFile)
            }
        }
    }

    @Test
    fun legacyDynamicBackgroundMigratesIdempotentlyWithoutOverwriting() {
        val storage = FakeStorage()
        var legacyFlag = false
        val store = ThemeConfigStore(
            configStore = AppConfigStore(storage),
            legacyDynamicBackgroundProvider = { legacyFlag },
            registry = createRegistry(),
        )

        val first = store.read()
        assertEquals(PlayerThemeMode.REFRESHED, first.themeMode)
        assertEquals(ClassicBackgroundStyle.COVER_BLUR, first.classic.backgroundStyle)
        val savedRecord = storage.get(ThemeConfigStore.CONFIG_KEY)
        assertNotNull(savedRecord)
        assertEquals(ThemeConfigStore.NAMESPACE, savedRecord!!.namespace)

        // 即使旧布尔值变化，再次初始化新 Store 实例也必须幂等读取已落库记录
        legacyFlag = true
        val reopened = ThemeConfigStore(
            configStore = AppConfigStore(storage),
            legacyDynamicBackgroundProvider = { legacyFlag },
            registry = createRegistry(),
        ).read()
        assertEquals(ClassicBackgroundStyle.COVER_BLUR, reopened.classic.backgroundStyle)

        // 新装默认冬日初雪，经典背景保留 cover-flow
        val freshStorage = FakeStorage()
        val fresh = ThemeConfigStore(
            configStore = AppConfigStore(freshStorage),
            legacyDynamicBackgroundProvider = { true },
            registry = createRegistry(),
        ).read()
        assertEquals(PlayerThemeMode.REFRESHED, fresh.themeMode)
        assertEquals(ThemeIds.THEME_WINTER_SNOW, fresh.refreshed.selectedThemeId)
        assertEquals(ClassicBackgroundStyle.COVER_FLOW, fresh.classic.backgroundStyle)
    }

    @Test
    fun existingClassicProfileIsNeverOverwrittenByNewDefault() {
        val storage = FakeStorage()
        val configStore = AppConfigStore(storage)
        val store = ThemeConfigStore(configStore, { true }, createRegistry())
        store.setClassicBackground(ClassicBackgroundStyle.BLACK)
        val previous = store.read()
        val cold = ThemeConfigStore(AppConfigStore(storage), { false }, createRegistry()).read()
        assertEquals(previous, cold)
        assertEquals(PlayerThemeMode.CLASSIC, cold.themeMode)
        assertEquals(ClassicBackgroundStyle.BLACK, cold.classic.backgroundStyle)
    }

    @Test
    fun switchingModesPreservesRefreshedSelectionAndCustomThemesIndependentlyOfGlobalLayout() {
        val storage = FakeStorage()
        val store = ThemeConfigStore(
            configStore = AppConfigStore(storage),
            legacyDynamicBackgroundProvider = { true },
            registry = createRegistry(),
            clockMs = { 1765120000000L },
            idGenerator = { "abc123" },
        )

        // 验证 2x2 独立组合枚举：全局 LayoutMode 与 PlayerThemeMode 完全正交
        val globalModes = SettingsPrefs.LayoutMode.entries
        val playerModes = PlayerThemeMode.entries
        assertEquals(4, globalModes.size * playerModes.size)

        val custom = store.createCustomTheme(
            name = "雪夜黑胶",
            config = PlayerThemeConfigSpec(
                background = ThemeBackgroundSpec(rendererId = ThemeIds.BG_WINTER),
                particles = ThemeParticleSpec(preset = ParticlePresetId.SNOW.id, density = 60),
                coverStage = ThemeCoverStageSpec(
                    type = CoverStageType.VINYL_PLAYER.id,
                    vinylFrame = VinylFrameId.ICE_CRYSTAL.id,
                ),
                progress = ThemeProgressSpec(rendererId = ThemeIds.PROGRESS_WINTER),
                buttons = ThemeButtonsSpec(shell = ButtonShellStyle.FROZEN.id),
            ),
            selectImmediately = true,
        )
        assertEquals("custom:abc123", custom.id)
        assertEquals(PlayerThemeMode.REFRESHED, store.profileFlow.value.themeMode)
        assertEquals(custom.id, store.profileFlow.value.refreshed.selectedThemeId)

        // 切回 Classic 纯黑模式
        store.setClassicBackground(ClassicBackgroundStyle.BLACK)
        assertEquals(PlayerThemeMode.CLASSIC, store.read().themeMode)
        assertEquals(ClassicBackgroundStyle.BLACK, store.read().classic.backgroundStyle)
        // Refreshed 选中项与 customThemes 完整保留
        assertEquals(custom.id, store.read().refreshed.selectedThemeId)
        assertEquals(1, store.read().customThemes.size)

        // 切回 Refreshed 时无损恢复
        store.setMode(PlayerThemeMode.REFRESHED)
        val restoredPlan = store.resolvePlan(userCoverLinkageEnabled = true)
        assertEquals(PlayerThemeMode.REFRESHED, restoredPlan.mode)
        assertEquals(custom.id, restoredPlan.activeThemeId)
        assertEquals("雪夜黑胶", restoredPlan.displayName)
        assertTrue(restoredPlan.isCustomTheme)
        assertFalse(restoredPlan.isCoverLinkageAllowed)
    }

    @Test
    fun customThemeCrudAndActiveDeleteFallbackWorkCorrectly() {
        val storage = FakeStorage()
        var seq = 0
        var now = 1000L
        val store = ThemeConfigStore(
            configStore = AppConfigStore(storage),
            legacyDynamicBackgroundProvider = { true },
            registry = createRegistry(),
            clockMs = { now += 100L; now },
            idGenerator = { "item${++seq}" },
        )

        val first = store.createCustomTheme(
            name = "深海气泡私藏",
            config = PlayerThemeConfigSpec(
                background = ThemeBackgroundSpec(rendererId = ThemeIds.BG_UNDERWATER),
                particles = ThemeParticleSpec(preset = ParticlePresetId.BUBBLES.id, density = 34),
                coverStage = ThemeCoverStageSpec(type = CoverStageType.CLASSIC_DISC.id),
                progress = ThemeProgressSpec(rendererId = ThemeIds.PROGRESS_WATER),
                buttons = ThemeButtonsSpec(shell = ButtonShellStyle.LIQUID.id),
            ),
            selectImmediately = true,
        )
        assertEquals("custom:item1", first.id)
        assertEquals(1, store.read().customThemes.size)

        val renamed = store.renameCustomTheme(first.id, "海月苏打")
        assertNotNull(renamed)
        assertEquals("海月苏打", renamed!!.name)

        val copy = store.duplicateCustomTheme(first.id)
        assertNotNull(copy)
        assertEquals("custom:item2", copy!!.id)
        assertEquals("海月苏打 副本", copy.name)
        assertEquals(2, store.read().customThemes.size)

        val updated = store.updateCustomTheme(
            id = copy.id,
            config = copy.config.copy(
                coverStage = ThemeCoverStageSpec(
                    type = CoverStageType.VINYL_PLAYER.id,
                    vinylFrame = VinylFrameId.WATER_RING.id,
                ),
            ),
            selectImmediately = true,
        )
        assertNotNull(updated)
        assertEquals(copy.id, store.read().refreshed.selectedThemeId)
        assertFalse(store.isCoverLinkageAllowed(userCoverLinkageEnabled = true))

        // 删除当前活跃自定义搭配 -> 自动回退到默认内置主题（winter-snow）
        assertTrue(store.deleteCustomTheme(copy.id))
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

        // 1. 经典模式：跟随用户开关
        store.setMode(PlayerThemeMode.CLASSIC)
        assertTrue(store.isCoverLinkageAllowed(userCoverLinkageEnabled = true))
        assertFalse(store.isCoverLinkageAllowed(userCoverLinkageEnabled = false))

        // 2. 焕新冬日初雪（默认 classic-disc）：跟随用户开关
        store.selectRefreshedTheme(ThemeIds.THEME_WINTER_SNOW)
        assertTrue(store.isCoverLinkageAllowed(userCoverLinkageEnabled = true))
        assertFalse(store.isCoverLinkageAllowed(userCoverLinkageEnabled = false))

        // 3. 焕新气泡水（原版 classic-disc）：跟随用户开关
        store.selectRefreshedTheme(ThemeIds.THEME_SPARKLING_WATER)
        assertTrue(store.isCoverLinkageAllowed(userCoverLinkageEnabled = true))
        assertFalse(store.isCoverLinkageAllowed(userCoverLinkageEnabled = false))

        // 4. 自定义方封：跟随用户开关；自定义黑胶：强制关闭
        val discCustom = store.createCustomTheme(
            name = "方封搭配",
            config = PlayerThemeConfigSpec(
                coverStage = ThemeCoverStageSpec(type = CoverStageType.CLASSIC_DISC.id),
            ),
            selectImmediately = true,
        )
        assertTrue(store.isCoverLinkageAllowed(userCoverLinkageEnabled = true))
        assertFalse(store.isCoverLinkageAllowed(userCoverLinkageEnabled = false))

        store.updateCustomTheme(
            id = discCustom.id,
            config = discCustom.config.copy(
                coverStage = ThemeCoverStageSpec(
                    type = CoverStageType.VINYL_PLAYER.id,
                    vinylFrame = VinylFrameId.GOLD_RING.id,
                ),
            ),
            selectImmediately = true,
        )
        assertFalse(store.isCoverLinkageAllowed(userCoverLinkageEnabled = true))
    }

    @Test
    fun resolverAppliesPresetAndOverridesAndFallsBackWhenThemeMissingOrIncompatible() {
        val storage = FakeStorage()
        val incompatibleRemote = PlayerThemeDefinition(
            id = "future-v2",
            name = "未来引擎主题",
            source = ThemeSource.REMOTE.id,
            minEngineVersion = ThemeIds.ENGINE_VERSION + 1,
        )
        val registry = createRegistry(remoteProvider = { listOf(incompatibleRemote) })
        val store = ThemeConfigStore(
            configStore = AppConfigStore(storage),
            legacyDynamicBackgroundProvider = { true },
            registry = registry,
        )

        // 星球主题切换至 solar-flare 预设并微调密度（含越界值验证钳制）
        store.selectRefreshedTheme(ThemeIds.THEME_PLANET)
        store.updateThemeOverride(
            themeId = ThemeIds.THEME_PLANET,
            presetId = "solar-flare",
            parameters = mapOf("density" to ThemeParamValue.IntValue(999)),
        )
        val planetPlan = store.resolvePlan(userCoverLinkageEnabled = true)
        assertEquals(ThemeIds.THEME_PLANET, planetPlan.activeThemeId)
        assertEquals("solar-flare", planetPlan.activePresetId)
        assertEquals(ThemeIds.SHAPE_SUN, planetPlan.progress.planetShape)
        assertEquals("#FB923C", planetPlan.progress.particleColor)
        assertEquals(75, planetPlan.particles.density)
        assertNull(planetPlan.fallbackReason)

        // 选择不兼容或不存在的主题 ID -> 自动回退到默认内置主题
        store.selectRefreshedTheme("future-v2")
        val fallbackPlan = ThemeResolver.resolve(store.read(), registry, userCoverLinkageEnabled = true)
        assertEquals(ThemeIds.THEME_WINTER_SNOW, fallbackPlan.activeThemeId)
        assertNotNull(fallbackPlan.fallbackReason)

        // 损坏的落库 JSON -> 冷启动重新读取安全回退到经典 cover-flow
        storage.put(
            AppConfigRecord(
                key = ThemeConfigStore.CONFIG_KEY,
                namespace = ThemeConfigStore.NAMESPACE,
                schemaVersion = 1,
                valueJson = "<<<corrupted>>>",
                updatedAt = 0L,
            ),
        )
        val coldReopened = ThemeConfigStore(
            configStore = AppConfigStore(storage),
            legacyDynamicBackgroundProvider = { true },
            registry = registry,
        )
        val recovered = coldReopened.resolvePlan(userCoverLinkageEnabled = true)
        assertEquals(PlayerThemeMode.CLASSIC, recovered.mode)
        assertEquals(ClassicBackgroundStyle.COVER_FLOW, recovered.classicBackground)
    }
}
