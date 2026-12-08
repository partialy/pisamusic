package cn.partialy.pm.ui.player.theme

import cn.partialy.pm.ui.player.theme.model.ButtonIconPackId
import cn.partialy.pm.ui.player.theme.model.ButtonShellScope
import cn.partialy.pm.ui.player.theme.model.ButtonShellStyle
import cn.partialy.pm.ui.player.theme.model.ClassicBackgroundStyle
import cn.partialy.pm.ui.player.theme.model.ClassicThemeConfig
import cn.partialy.pm.ui.player.theme.model.CoverStageType
import cn.partialy.pm.ui.player.theme.model.CustomThemeEntry
import cn.partialy.pm.ui.player.theme.model.FpsTier
import cn.partialy.pm.ui.player.theme.model.ParticlePresetId
import cn.partialy.pm.ui.player.theme.model.PlayerThemeConfigSpec
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile
import cn.partialy.pm.ui.player.theme.model.RefreshedThemeConfig
import cn.partialy.pm.ui.player.theme.model.ThemeBackgroundSpec
import cn.partialy.pm.ui.player.theme.model.ThemeButtonsSpec
import cn.partialy.pm.ui.player.theme.model.ThemeCoverStageSpec
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.ThemeOverride
import cn.partialy.pm.ui.player.theme.model.ThemeParamValue
import cn.partialy.pm.ui.player.theme.model.ThemeParameterDef
import cn.partialy.pm.ui.player.theme.model.ThemeParameterSchema
import cn.partialy.pm.ui.player.theme.model.ThemeParameterType
import cn.partialy.pm.ui.player.theme.model.ThemeParticleSpec
import cn.partialy.pm.ui.player.theme.model.ThemePerformanceConfig
import cn.partialy.pm.ui.player.theme.model.ThemeProgressSpec
import cn.partialy.pm.ui.player.theme.model.VinylFrameId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerThemeProfileTest {

    @Test
    fun serializationRoundTripPreservesAllFields() {
        val original = PlayerThemeProfile(
            schemaVersion = 1,
            mode = PlayerThemeMode.REFRESHED.id,
            classic = ClassicThemeConfig(background = ClassicBackgroundStyle.BLACK.id),
            refreshed = RefreshedThemeConfig(
                selectedThemeId = "custom:snow-vinyl",
                themeOverrides = mapOf(
                    ThemeIds.THEME_PLANET to ThemeOverride(
                        presetId = "solar-flare",
                        parameters = mapOf(
                            "density" to ThemeParamValue.IntValue(48),
                            "speed" to ThemeParamValue.FloatValue(1.35f),
                            "orbColor" to ThemeParamValue.StringValue("#FDE047"),
                            "extraFlag" to ThemeParamValue.BoolValue(true),
                        ),
                    ),
                ),
            ),
            customThemes = listOf(
                CustomThemeEntry(
                    id = "custom:snow-vinyl",
                    name = "雪夜冰晶黑胶",
                    createdAt = 1765120000000L,
                    updatedAt = 1765120005000L,
                    config = PlayerThemeConfigSpec(
                        background = ThemeBackgroundSpec(rendererId = ThemeIds.BG_WINTER, scrimAlpha = 0.25f, cosmicColors = listOf("#111111", "#222222", "#333333")),
                        particles = ThemeParticleSpec(preset = ParticlePresetId.SNOW.id, density = 58, speed = 0.92f),
                        coverStage = ThemeCoverStageSpec(
                            type = CoverStageType.VINYL_PLAYER.id,
                            vinylFrame = VinylFrameId.ICE_CRYSTAL.id,
                        ),
                        progress = ThemeProgressSpec(
                            rendererId = ThemeIds.PROGRESS_WINTER,
                            planetShape = ThemeIds.SHAPE_SATURN,
                            haloScale = 1.4f,
                            sizeDp = 15.5f,
                        ),
                        buttons = ThemeButtonsSpec(
                            shell = ButtonShellStyle.FROZEN.id,
                            scope = ButtonShellScope.LOWER.id,
                            iconPack = ButtonIconPackId.FROST.id,
                            iconTint = "#D8F3FF",
                            shellTint = "#BCE8FF",
                        ),
                    ),
                ),
            ),
            performance = ThemePerformanceConfig.fromTier(FpsTier.SMOOTH, reduceMotion = true),
        )

        val encoded = original.toJson()
        val decoded = PlayerThemeProfile.fromJson(encoded)

        assertEquals(PlayerThemeMode.REFRESHED, decoded.themeMode)
        assertEquals(ClassicBackgroundStyle.BLACK, decoded.classic.backgroundStyle)
        assertEquals("custom:snow-vinyl", decoded.refreshed.selectedThemeId)
        val planetOverride = decoded.refreshed.themeOverrides[ThemeIds.THEME_PLANET]!!
        assertEquals("solar-flare", planetOverride.presetId)
        assertEquals(48, planetOverride.parameters["density"]?.asIntOrNull())
        assertEquals(1.35f, planetOverride.parameters["speed"]?.asFloatOrNull() ?: 0f, 0.001f)
        assertEquals("#FDE047", planetOverride.parameters["orbColor"]?.asStringOrNull())
        assertEquals(true, planetOverride.parameters["extraFlag"]?.asBoolOrNull())

        assertEquals(1, decoded.customThemes.size)
        val custom = decoded.customThemes.first()
        assertEquals("custom:snow-vinyl", custom.id)
        assertEquals("雪夜冰晶黑胶", custom.name)
        assertEquals(CoverStageType.VINYL_PLAYER, custom.config.coverStage.stageType)
        assertEquals(VinylFrameId.ICE_CRYSTAL, custom.config.coverStage.vinylFrameId)
        assertEquals(ButtonShellStyle.FROZEN, custom.config.buttons.shellStyle)
        assertEquals(1.4f, custom.config.progress.haloScale, .001f)
        assertEquals(15.5f, custom.config.progress.sizeDp, .001f)
        assertEquals(listOf("#111111", "#222222", "#333333"), custom.config.background.cosmicColors)
        assertEquals(1f, ThemeProgressSpec().haloScale, .001f)
        assertEquals(1.5f, ThemeProgressSpec(haloScale = 9f).normalized().haloScale, .001f)
        assertEquals(FpsTier.SMOOTH, decoded.performance.tier)
        assertEquals(60, decoded.performance.backgroundFps)
        assertEquals(120, decoded.performance.progressFps)
        assertTrue(decoded.performance.reduceMotion)
    }

    @Test
    fun brokenJsonFallsBackSafelyToClassicCoverFlow() {
        val fallback = PlayerThemeProfile.fromJson("{broken json!!!")
        assertEquals(PlayerThemeMode.CLASSIC, fallback.themeMode)
        assertEquals(ClassicBackgroundStyle.COVER_FLOW, fallback.classic.backgroundStyle)
        assertTrue(fallback.customThemes.isEmpty())
    }

    @Test
    fun partialCorruptionFallsBackPerFieldWithoutDroppingValidData() {
        val partiallyCorrupt = """
            {
              "schemaVersion": "bad",
              "mode": "unknown-mode",
              "classic": { "background": "cover-blur" },
              "refreshed": {
                "selectedThemeId": "planet",
                "themeOverrides": {
                  "planet": { "presetId": "blue-earth", "parameters": { "density": 40, "bad": [1,2] } }
                }
              },
              "customThemes": [
                { "id": "", "name": "invalid" },
                {
                  "id": "custom:ok",
                  "name": "有效搭配",
                  "config": {
                    "background": { "rendererId": "evil-remote-script", "scrimAlpha": 99.0 },
                    "particles": { "preset": "snow", "density": 999, "speed": 9.9 },
                    "coverStage": { "type": "vinyl-player", "vinylFrame": "bad-frame" },
                    "progress": { "rendererId": "invalid-progress", "planetShape": "saturn" },
                    "buttons": { "shell": "liquid", "iconTint": "not-a-color" }
                  }
                }
              ],
              "performance": { "fpsTier": "eco", "backgroundFps": 999, "progressFps": -1, "reduceMotion": false }
            }
        """.trimIndent()

        val decoded = PlayerThemeProfile.fromJson(partiallyCorrupt)

        assertEquals(PlayerThemeMode.CLASSIC, decoded.themeMode)
        assertEquals(ClassicBackgroundStyle.COVER_BLUR, decoded.classic.backgroundStyle)
        assertEquals("planet", decoded.refreshed.selectedThemeId)
        assertEquals(40, decoded.refreshed.themeOverrides["planet"]?.parameters?.get("density")?.asIntOrNull())
        assertFalse(decoded.refreshed.themeOverrides["planet"]?.parameters?.containsKey("bad") == true)

        assertEquals(1, decoded.customThemes.size)
        val ok = decoded.customThemes.first()
        assertEquals("custom:ok", ok.id)
        assertEquals(ThemeIds.BG_WINTER, ok.config.background.rendererId)
        assertEquals(0.85f, ok.config.background.scrimAlpha, 0.001f)
        assertEquals(75, ok.config.particles.density)
        assertEquals(2.0f, ok.config.particles.speed, 0.001f)
        assertEquals(CoverStageType.VINYL_PLAYER, ok.config.coverStage.stageType)
        assertEquals(VinylFrameId.NONE, ok.config.coverStage.vinylFrameId)
        assertEquals(ThemeIds.PROGRESS_CLASSIC, ok.config.progress.rendererId)
        assertEquals(ThemeIds.SHAPE_SATURN, ok.config.progress.planetShape)
        assertEquals("#FFFFFF", ok.config.buttons.iconTint)

        assertEquals(FpsTier.ECO, decoded.performance.tier)
        assertEquals(15, decoded.performance.backgroundFps)
        assertEquals(30, decoded.performance.progressFps)
    }

    @Test
    fun legacyDynamicBackgroundMapsToClassicCoverFlowOrCoverBlur() {
        val enabled = PlayerThemeProfile.fromLegacyDynamicBackground(true)
        assertEquals(PlayerThemeMode.REFRESHED, enabled.themeMode)
        assertEquals(ClassicBackgroundStyle.COVER_FLOW, enabled.classic.backgroundStyle)

        val disabled = PlayerThemeProfile.fromLegacyDynamicBackground(false)
        assertEquals(PlayerThemeMode.REFRESHED, disabled.themeMode)
        assertEquals(ClassicBackgroundStyle.COVER_BLUR, disabled.classic.backgroundStyle)
    }

    @Test
    fun parameterSchemaNormalizesAndClampsValues() {
        val schema = ThemeParameterSchema(
            parameters = listOf(
                ThemeParameterDef(
                    key = "density",
                    type = ThemeParameterType.INT.id,
                    defaultValue = ThemeParamValue.IntValue(36),
                    min = 0f,
                    max = 75f,
                ),
                ThemeParameterDef(
                    key = "speed",
                    type = ThemeParameterType.FLOAT.id,
                    defaultValue = ThemeParamValue.FloatValue(1.0f),
                    min = 0.4f,
                    max = 2.0f,
                    step = 0.05f,
                ),
                ThemeParameterDef(
                    key = "orbColor",
                    type = ThemeParameterType.COLOR.id,
                    defaultValue = ThemeParamValue.StringValue("#FFD98A"),
                ),
                ThemeParameterDef(
                    key = "planetShape",
                    type = ThemeParameterType.ENUM.id,
                    defaultValue = ThemeParamValue.StringValue("planet-saturn"),
                    options = listOf("planet-saturn", "planet-earth"),
                ),
            ),
        )

        val normalized = schema.normalize(
            mapOf(
                "density" to ThemeParamValue.IntValue(999),
                "speed" to ThemeParamValue.FloatValue(0.12f),
                "orbColor" to ThemeParamValue.StringValue("invalid"),
                "planetShape" to ThemeParamValue.StringValue("unknown-planet"),
            ),
        )

        assertEquals(75, normalized["density"]?.asIntOrNull())
        assertEquals(0.4f, normalized["speed"]?.asFloatOrNull() ?: 0f, 0.001f)
        assertEquals("#FFD98A", normalized["orbColor"]?.asStringOrNull())
        assertEquals("planet-saturn", normalized["planetShape"]?.asStringOrNull())
    }
}
