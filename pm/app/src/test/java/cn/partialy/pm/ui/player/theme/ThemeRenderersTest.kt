package cn.partialy.pm.ui.player.theme

import android.graphics.Canvas
import cn.partialy.pm.ui.player.theme.data.BuiltinThemeCatalog
import cn.partialy.pm.ui.player.theme.data.PlayerThemeRegistry
import cn.partialy.pm.ui.player.theme.data.ThemeResolver
import cn.partialy.pm.ui.player.theme.engine.ThemePlaybackEvent
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderSession
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderState
import cn.partialy.pm.ui.player.theme.model.ParticlePresetId
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile
import cn.partialy.pm.ui.player.theme.model.RefreshedThemeConfig
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.ThemeOverride
import cn.partialy.pm.ui.player.theme.render.RendererRegistry
import cn.partialy.pm.ui.player.theme.render.SeekBarTrackGeometry
import cn.partialy.pm.ui.player.theme.render.particle.IceShatterOverlayRenderer
import cn.partialy.pm.ui.player.theme.render.particle.ParticleFieldRenderer
import cn.partialy.pm.ui.player.theme.render.particle.ParticlePool
import cn.partialy.pm.ui.player.theme.render.particle.SnowButtonTarget
import cn.partialy.pm.ui.player.theme.render.progress.ParticleTrailProgressRenderer
import cn.partialy.pm.ui.player.theme.render.progress.TrackGeometry
import cn.partialy.pm.ui.player.theme.themes.planet.CosmicBackgroundRenderer
import cn.partialy.pm.ui.player.theme.themes.planet.PlanetThumbRenderer
import cn.partialy.pm.ui.player.theme.themes.rainysea.RainySeaBackgroundRenderer
import cn.partialy.pm.ui.player.theme.themes.rainysea.RainySeaEffectRenderer
import cn.partialy.pm.ui.player.theme.themes.rainysea.RainySeaForegroundRenderer
import cn.partialy.pm.ui.player.theme.themes.water.UnderwaterBackgroundRenderer
import cn.partialy.pm.ui.player.theme.themes.water.WaterRipplePhysics
import cn.partialy.pm.ui.player.theme.themes.winter.WinterBackgroundRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class ThemeRenderersTest {

    private fun createBuiltinRegistry(): PlayerThemeRegistry {
        val assetsDir = listOf(File("src/main/assets"), File("app/src/main/assets"))
            .firstOrNull { File(it, "player-themes").isDirectory }
        val catalog = if (assetsDir != null) BuiltinThemeCatalog.fromDirectory(assetsDir) else BuiltinThemeCatalog()
        return PlayerThemeRegistry(catalog)
    }

    @Test
    fun defaultRegistryWiresAllThreeBenchmarkThemesWithoutFaults() {
        val themeRegistry = createBuiltinRegistry()
        val rendererRegistry = RendererRegistry.createDefault()
        val faults = mutableListOf<String>()
        val session = ThemeRenderSession(
            context = null,
            density = 3f,
            rendererRegistry = rendererRegistry,
            onRendererFault = { slot, err -> faults += "$slot:${err.message}" },
        )
        session.onBackgroundResize(1080, 2340)
        session.onEffectResize(1080, 2340)
        session.onProgressResize(900, 120)
        session.onForegroundResize(1080, 2340)

        // 1. 气泡水：UnderwaterBackground + Bubbles + Water progress
        val waterPlan = ThemeResolver.resolve(
            PlayerThemeProfile(
                mode = PlayerThemeMode.REFRESHED.id,
                refreshed = RefreshedThemeConfig(selectedThemeId = ThemeIds.THEME_SPARKLING_WATER),
            ),
            themeRegistry,
        )
        session.applyPlan(waterPlan)
        assertTrue(session.backgroundRenderer is UnderwaterBackgroundRenderer)
        assertTrue(session.effectRenderer is ParticleFieldRenderer)
        assertTrue(session.progressRenderer is ParticleTrailProgressRenderer)
        assertFalse(session.hasActiveForegroundCanvas)
        session.dispatchEvent(ThemePlaybackEvent.TouchRipple(500f, 1000f))
        session.stepBackgroundAndEffects(0.016f, ThemeRenderState(isPlaying = true))
        session.stepProgress(0.016f, ThemeRenderState(isPlaying = true, progressFraction = 0.4f))
        assertEquals(1, (session.backgroundRenderer as UnderwaterBackgroundRenderer).ripplePhysics.activeCount())

        // 2. 暗夜星球：CosmicBackground + Stardust + Planet progress（验证 6 套预设切换无异常）
        val planetDef = themeRegistry.findDefinition(ThemeIds.THEME_PLANET)!!
        for (preset in planetDef.presets) {
            val planetPlan = ThemeResolver.resolve(
                PlayerThemeProfile(
                    mode = PlayerThemeMode.REFRESHED.id,
                    refreshed = RefreshedThemeConfig(
                        selectedThemeId = ThemeIds.THEME_PLANET,
                        themeOverrides = mapOf(ThemeIds.THEME_PLANET to ThemeOverride(presetId = preset.id)),
                    ),
                ),
                themeRegistry,
            )
            session.applyPlan(planetPlan)
            assertTrue(session.backgroundRenderer is CosmicBackgroundRenderer)
            assertTrue(session.progressRenderer is ParticleTrailProgressRenderer)
            session.stepBackgroundAndEffects(0.016f, ThemeRenderState(isPlaying = true))
            session.stepProgress(0.016f, ThemeRenderState(isPlaying = true, progressFraction = 0.55f))
        }

        // 3. 冬日初雪：WinterBackground + Snow + Winter progress + IceShatter foreground
        val winterPlan = ThemeResolver.resolve(
            PlayerThemeProfile(
                mode = PlayerThemeMode.REFRESHED.id,
                refreshed = RefreshedThemeConfig(selectedThemeId = ThemeIds.THEME_WINTER_SNOW),
            ),
            themeRegistry,
        )
        session.applyPlan(winterPlan)
        assertTrue(session.backgroundRenderer is WinterBackgroundRenderer)
        assertTrue(session.effectRenderer is ParticleFieldRenderer)
        assertTrue(session.progressRenderer is ParticleTrailProgressRenderer)
        assertTrue(session.foregroundRenderer is IceShatterOverlayRenderer)

        session.dispatchEvent(ThemePlaybackEvent.ButtonTap(ThemeIds.SLOT_PLAY, 540f, 1900f))
        val shatter = session.foregroundRenderer as IceShatterOverlayRenderer
        assertEquals(11, shatter.activeShardCount())
        session.stepBackgroundAndEffects(0.03f, ThemeRenderState(isPlaying = true))

        // 4. 暗夜雨海：RainySeaBackground + RainySeaEffect + RainySeaForeground + 闪电双闪曲线
        val rainySeaPlan = ThemeResolver.resolve(
            PlayerThemeProfile(
                mode = PlayerThemeMode.REFRESHED.id,
                refreshed = RefreshedThemeConfig(selectedThemeId = ThemeIds.THEME_RAINY_SEA),
            ),
            themeRegistry,
        )
        session.applyPlan(rainySeaPlan)
        assertTrue(session.backgroundRenderer is RainySeaBackgroundRenderer)
        assertTrue(session.effectRenderer is RainySeaEffectRenderer)
        assertTrue(session.foregroundRenderer is RainySeaForegroundRenderer)
        val rainyBg = session.backgroundRenderer as RainySeaBackgroundRenderer
        session.dispatchEvent(ThemePlaybackEvent.TriggerLightning)
        assertTrue(rainyBg.sharedState.lightningActive)
        session.stepBackgroundAndEffects(0.039f, ThemeRenderState(isPlaying = true))
        assertTrue(rainyBg.sharedState.flashIntensity > 0.8f)

        assertTrue("Unexpected renderer faults: $faults", faults.isEmpty())
        session.release()
    }

    @Test
    fun waterRipplePhysicsCapsAtFourAndComputesBubblePushImpulse() {
        val physics = WaterRipplePhysics(Random(42))
        repeat(6) { idx ->
            physics.spawn(x = 100f + idx * 10f, y = 200f, canvasWidth = 1080f, canvasHeight = 2340f, density = 3f)
        }
        assertEquals(WaterRipplePhysics.MAX_RIPPLES, physics.activeCount())

        physics.step(dtSeconds = 0.05f, density = 3f)
        val first = physics.activeRipples().first()
        assertTrue(first.currentRadius > first.prevRadius)
        assertTrue(first.alpha > 0f)

        // 位于波前附近的气泡应收到向外推开的冲量
        val push = FloatArray(2)
        physics.computeBubblePush(
            px = first.x + first.currentRadius,
            py = first.y,
            bubbleTier = 1,
            density = 3f,
            outVelocityDelta = push,
        )
        assertTrue("Expected positive outward dvx, got ${push[0]}", push[0] > 0f)

        // 定向受光在主光角处最强
        val (atLight, _) = WaterRipplePhysics.directionalHighlight(WaterRipplePhysics.LIGHT_ANGLE_RAD)
        assertEquals(1f, atLight, 0.001f)

        // 推进超过持续时长后全部自动回收
        repeat(40) { physics.step(dtSeconds = 0.05f, density = 3f) }
        assertEquals(0, physics.activeCount())
    }

    @Test
    fun particlePoolEnforcesHardAmbientCapAndSnowHitsTriggerButtonAccumulation() {
        val pool = ParticlePool(capacity = 500)
        assertEquals(ParticlePool.MAX_AMBIENT_PARTICLES, pool.capacity)
        assertEquals(ParticlePool.MAX_AMBIENT_PARTICLES, pool.setActiveCount(999))

        val snowPlan = ThemeResolver.resolve(
            PlayerThemeProfile(
                mode = PlayerThemeMode.REFRESHED.id,
                refreshed = RefreshedThemeConfig(selectedThemeId = ThemeIds.THEME_WINTER_SNOW),
            ),
            createBuiltinRegistry(),
        )
        val session = ThemeRenderSession(
            context = null,
            density = 2f,
            rendererRegistry = RendererRegistry.createDefault(),
        )
        session.onEffectResize(400, 800)
        session.onForegroundResize(400, 800)
        session.applyPlan(snowPlan)

        var snowHits = 0
        var totalSnowDelta = 0f
        session.bindSnowInteractions(
            buttonTargetsProvider = {
                listOf(
                    SnowButtonTarget(
                        centerX = 200f,
                        centerY = 620f,
                        radius = 180f, // 宽靶区确保多帧内必有雪花命中
                        onSnowHit = { x, y, delta ->
                            snowHits++
                            totalSnowDelta += delta
                            session.spawnSnowSpark(x, y)
                        },
                    ),
                )
            },
            coverBoundsProvider = { null },
        )

        repeat(60) {
            session.stepBackgroundAndEffects(0.04f, ThemeRenderState(isPlaying = true))
        }
        assertTrue("Expected snow hits on frozen button target", snowHits > 0)
        assertTrue(totalSnowDelta > 0f)

        val fg = session.foregroundRenderer as? IceShatterOverlayRenderer
        assertNotNull(fg)
        session.release()
    }

    @Test
    fun trackGeometryVisualSpanSupportsLtrRtlAndEdgeInsets() {
        val ltr = SeekBarTrackGeometry.compute(
            width = 300,
            height = 44,
            paddingLeft = 8,
            paddingRight = 8,
            paddingTop = 0,
            paddingBottom = 0,
            progressFraction = 0.5f,
            isRtl = false,
        )
        val ltrSpan = TrackGeometry.resolveVisualSpan(ltr, progressFraction = 0.5f, minEdgeInsetPx = 16f)
        assertEquals(16f, ltrSpan.startX, 0.001f)
        assertEquals(284f, ltrSpan.endX, 0.001f)
        assertEquals(150f, ltrSpan.thumbX, 0.001f)
        assertEquals(16f, ltrSpan.playedLeft, 0.001f)
        assertEquals(150f, ltrSpan.playedRight, 0.001f)

        val rtl = SeekBarTrackGeometry.compute(
            width = 300,
            height = 44,
            paddingLeft = 8,
            paddingRight = 8,
            paddingTop = 0,
            paddingBottom = 0,
            progressFraction = 0.25f,
            isRtl = true,
        )
        val rtlSpan = TrackGeometry.resolveVisualSpan(rtl, progressFraction = 0.25f, minEdgeInsetPx = 16f)
        assertEquals(217f, rtlSpan.thumbX, 0.001f)
        assertEquals(217f, rtlSpan.playedLeft, 0.001f)
        assertEquals(284f, rtlSpan.playedRight, 0.001f)

        // 确认所有 5 种通用粒子预设均能无异常实例化并更新
        for (preset in ParticlePresetId.entries) {
            if (preset == ParticlePresetId.NONE) continue
            val renderer = ParticleFieldRenderer(preset, Random(7))
            renderer.onResize(400, 800)
            renderer.update(ThemeRenderState(isPlaying = true, deltaSeconds = 0.016f, flowFactor = 1f))
            renderer.draw(Canvas(), ThemeRenderState(isPlaying = true, deltaSeconds = 0.016f, flowFactor = 1f))
            renderer.release()
        }
    }

    @Test
    fun planetThumbRendererDrawsAllTwelveShapesAcrossPreviewAndCustomModes() {
        val renderer = PlanetThumbRenderer()
        val canvas = Canvas()
        assertEquals(12, ThemeIds.PLANET_SHAPES.size)
        for (shapeId in ThemeIds.PLANET_SHAPES) {
            renderer.draw(canvas, 64f, 64f, 32f, 1f, 0f, shapeId, "realistic", 0xFFFFD98A.toInt(), 0f, 0f, false, 3f)
            renderer.draw(canvas, 64f, 64f, 34.5f, 1.08f, 1.35f, shapeId, "realistic", 0xFFFFD98A.toInt(), 1.15f, 1f, true, 3f)
            renderer.draw(canvas, 64f, 64f, 30f, 1f, 2.4f, shapeId, "custom", 0xFF38BDF8.toInt(), 0.9f, 1.1f, false, 3f)
        }
        renderer.drawFourPointStar(canvas, 32f, 32f, 8f, 0xFFFFFFFF.toInt(), 0.9f)
        renderer.release()
    }
}
