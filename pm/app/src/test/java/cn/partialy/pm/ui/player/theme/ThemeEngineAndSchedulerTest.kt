package cn.partialy.pm.ui.player.theme

import android.graphics.Canvas
import cn.partialy.pm.ui.player.theme.engine.FramePaceController
import cn.partialy.pm.ui.player.theme.engine.ThemePlaybackEvent
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderSession
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderState
import cn.partialy.pm.ui.player.theme.model.ButtonShellStyle
import cn.partialy.pm.ui.player.theme.model.ClassicBackgroundStyle
import cn.partialy.pm.ui.player.theme.model.CoverStageType
import cn.partialy.pm.ui.player.theme.model.ParticlePresetId
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.ResolvedThemePlan
import cn.partialy.pm.ui.player.theme.model.SurfaceTone
import cn.partialy.pm.ui.player.theme.model.ThemeBackgroundSpec
import cn.partialy.pm.ui.player.theme.model.ThemeButtonsSpec
import cn.partialy.pm.ui.player.theme.model.ThemeCoverStageSpec
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.ThemeParticleSpec
import cn.partialy.pm.ui.player.theme.model.ThemeProgressSpec
import cn.partialy.pm.ui.player.theme.render.BackgroundRenderer
import cn.partialy.pm.ui.player.theme.render.EffectRenderer
import cn.partialy.pm.ui.player.theme.render.MotionIntegrator
import cn.partialy.pm.ui.player.theme.render.ProgressRenderer
import cn.partialy.pm.ui.player.theme.render.RenderResourceCache
import cn.partialy.pm.ui.player.theme.render.RendererAttachContext
import cn.partialy.pm.ui.player.theme.render.RendererRegistry
import cn.partialy.pm.ui.player.theme.render.SeekBarTrackGeometry
import cn.partialy.pm.ui.player.theme.widget.ScrubBubbleOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeEngineAndSchedulerTest {

    @Test
    fun motionIntegratorClampsDeltaSmoothsPauseAndHonorsReduceMotion() {
        val integrator = MotionIntegrator()

        // 巨大跳帧（2 秒）必须钳制到 50ms
        val dt1 = integrator.step(rawDeltaSeconds = 2.0f, isPlaying = true, reduceMotion = false)
        assertEquals(0.05f, dt1, 0.0001f)
        assertTrue(integrator.flowFactor > 0f && integrator.flowFactor < 1f)

        // 持续播放逐渐接近 1.0
        repeat(40) {
            integrator.step(rawDeltaSeconds = 0.016f, isPlaying = true, reduceMotion = false)
        }
        assertTrue(integrator.flowFactor > 0.9f)

        // 暂停后平滑衰减而非瞬间清零，最终归零
        integrator.step(rawDeltaSeconds = 0.016f, isPlaying = false, reduceMotion = false)
        assertTrue(integrator.flowFactor > 0.5f)
        repeat(200) {
            integrator.step(rawDeltaSeconds = 0.03f, isPlaying = false, reduceMotion = false)
        }
        assertEquals(0f, integrator.flowFactor, 0.0001f)

        // reduceMotion 时立即冻结且 dt=0
        integrator.snapFlow(isPlaying = true, reduceMotion = false)
        assertEquals(1f, integrator.flowFactor, 0.0001f)
        val reducedDt = integrator.step(rawDeltaSeconds = 0.016f, isPlaying = true, reduceMotion = true)
        assertEquals(0f, reducedDt, 0.0001f)
        assertEquals(0f, integrator.flowFactor, 0.0001f)
    }

    @Test
    fun framePaceControllerPacesBackgroundAndProgressIndependentlyWithDisplayCap() {
        // 60Hz 屏幕下请求 60/120，进度条目标应被屏幕物理刷新率封顶在 60fps
        val capped = FramePaceController(backgroundFps = 60, progressFps = 120, displayRefreshRateHz = 60f)
        assertEquals(60, capped.effectiveBackgroundFps)
        assertEquals(60, capped.effectiveProgressFps)

        // 均衡档 30/60 在 60Hz 屏幕下：每 16.67ms 进一次帧，进度每帧渲染，背景约隔一帧渲染
        val pace = FramePaceController(backgroundFps = 30, progressFps = 60, displayRefreshRateHz = 60f)
        var bgTicks = 0
        var pgTicks = 0
        val stepNs = 16_666_667L
        for (frame in 0 until 60) {
            val decision = pace.onFrame(
                frameTimeNanos = 1_000_000_000L + frame * stepNs,
                wantBackground = true,
                wantProgress = true,
            )
            if (decision.renderBackground) bgTicks++
            if (decision.renderProgress) pgTicks++
            assertTrue(decision.backgroundDeltaSeconds <= MotionIntegrator.MAX_DELTA_SECONDS + 0.0001f)
            assertTrue(decision.progressDeltaSeconds <= MotionIntegrator.MAX_DELTA_SECONDS + 0.0001f)
        }
        assertEquals(60, pgTicks)
        assertTrue("expected ~30 bg ticks, actual=$bgTicks", bgTicks in 29..31)
    }

    @Test
    fun renderResourceCacheEnforcesPerThemeAndTotalBudgetsWithLruEviction() {
        val evicted = mutableListOf<Any>()
        val cache = RenderResourceCache(
            maxPerThemeBytes = 100L,
            maxTotalBytes = 150L,
            onEvict = { evicted += it },
        )

        // 单条超限拒绝并立即回调清理
        assertFalse(cache.put("t1", "huge", "hugeObj", 120L))
        assertEquals(listOf("hugeObj"), evicted)
        assertEquals(0L, cache.currentTotalBytes())

        assertTrue(cache.put("t1", "a", "A", 60L))
        assertTrue(cache.put("t1", "b", "B", 60L)) // 触发 t1 超过 100，淘汰 a
        assertNull(cache.get<String>("t1", "a"))
        assertEquals("B", cache.get<String>("t1", "b"))
        assertEquals(60L, cache.currentThemeBytes("t1"))

        assertTrue(cache.put("t2", "c", "C", 80L)) // 总计 140 <= 150
        assertEquals(140L, cache.currentTotalBytes())

        // 访问 t1/b 刷新 LRU，随后写入 t3 触发总计超过 150 -> 淘汰最久未用的 t2/c
        assertEquals("B", cache.get<String>("t1", "b"))
        assertTrue(cache.put("t3", "d", "D", 70L))
        assertNull(cache.get<String>("t2", "c"))
        assertEquals("B", cache.get<String>("t1", "b"))
        assertEquals("D", cache.get<String>("t3", "d"))
        assertEquals(130L, cache.currentTotalBytes())

        cache.evictTheme("t1")
        assertNull(cache.get<String>("t1", "b"))
        assertEquals(70L, cache.currentTotalBytes())

        cache.clear()
        assertEquals(0L, cache.currentTotalBytes())
        assertEquals(0, cache.size())
    }

    @Test
    fun themeRenderSessionHotSwapsReleasesOldRenderersAndIsolatesSlotFaults() {
        var releasedBgCount = 0
        var receivedRipples = 0
        var faultedSlot: String? = null

        class CountingBg(override val rendererId: String) : BackgroundRenderer {
            var resizedTo: Pair<Int, Int>? = null
            override fun onResize(width: Int, height: Int) { resizedTo = width to height }
            override fun onEvent(event: ThemePlaybackEvent) {
                if (event is ThemePlaybackEvent.TouchRipple) receivedRipples++
            }
            override fun draw(canvas: Canvas, state: ThemeRenderState) = Unit
            override fun release() { releasedBgCount++ }
        }

        class FaultyEffect : EffectRenderer {
            override val rendererId: String = "faulty"
            override fun onAttach(context: RendererAttachContext) = Unit
            override fun update(state: ThemeRenderState) { error("boom") }
            override fun draw(canvas: Canvas, state: ThemeRenderState) = Unit
        }

        class DummyProgress : ProgressRenderer {
            override val rendererId: String = ThemeIds.PROGRESS_WATER
            override fun drawProgress(canvas: Canvas, geometry: SeekBarTrackGeometry, state: ThemeRenderState) = Unit
        }

        val registry = RendererRegistry().apply {
            registerBackground(ThemeIds.BG_UNDERWATER) { CountingBg(ThemeIds.BG_UNDERWATER) }
            registerBackground(ThemeIds.BG_COSMIC) { CountingBg(ThemeIds.BG_COSMIC) }
            registerEffect(ParticlePresetId.BUBBLES.id) { FaultyEffect() }
            registerProgress(ThemeIds.PROGRESS_WATER) { DummyProgress() }
        }

        val session = ThemeRenderSession(
            context = null,
            density = 3f,
            rendererRegistry = registry,
            onRendererFault = { slot, _ -> faultedSlot = slot },
        )
        session.onBackgroundResize(1080, 2340)

        val waterPlan = ResolvedThemePlan(
            mode = PlayerThemeMode.REFRESHED,
            classicBackground = ClassicBackgroundStyle.COVER_FLOW,
            activeThemeId = ThemeIds.THEME_SPARKLING_WATER,
            displayName = "气泡水",
            isCustomTheme = false,
            surfaceTone = SurfaceTone.DARK,
            background = ThemeBackgroundSpec(rendererId = ThemeIds.BG_UNDERWATER),
            particles = ThemeParticleSpec(preset = ParticlePresetId.BUBBLES.id, density = 30),
            coverStage = ThemeCoverStageSpec(type = CoverStageType.VINYL_PLAYER.id),
            progress = ThemeProgressSpec(rendererId = ThemeIds.PROGRESS_WATER),
            buttons = ThemeButtonsSpec(shell = ButtonShellStyle.LIQUID.id),
        )
        session.applyPlan(waterPlan)

        val bg1 = session.backgroundRenderer as CountingBg
        assertEquals(1080 to 2340, bg1.resizedTo)
        assertTrue(session.hasActiveProgressCanvas)
        assertTrue(session.hasActiveEffectCanvas)

        // 事件只读转发
        session.dispatchEvent(ThemePlaybackEvent.TouchRipple(120f, 240f))
        assertEquals(1, receivedRipples)

        // 故障特效层更新抛异常 -> 自动摘除 effect 槽位，不影响 background 与 progress
        session.stepBackgroundAndEffects(0.016f, ThemeRenderState(isPlaying = true))
        assertEquals("effect", faultedSlot)
        assertFalse(session.hasActiveEffectCanvas)
        assertTrue(session.hasActiveBackgroundCanvas)
        assertTrue(session.hasActiveProgressCanvas)

        // 热切回 Classic -> 释放旧渲染器且不销毁会话本身
        session.applyPlan(ResolvedThemePlan.classic(ClassicBackgroundStyle.COVER_FLOW))
        assertEquals(1, releasedBgCount)
        assertFalse(session.hasAnyCanvasRenderer)

        // 再次热切至 Cosmic -> 正常重新装配并继承已缓存尺寸
        val cosmicPlan = waterPlan.copy(
            activeThemeId = ThemeIds.THEME_PLANET,
            background = ThemeBackgroundSpec(rendererId = ThemeIds.BG_COSMIC),
            particles = ThemeParticleSpec(preset = ParticlePresetId.NONE.id, density = 0),
            progress = ThemeProgressSpec(rendererId = ThemeIds.PROGRESS_CLASSIC),
        )
        session.applyPlan(cosmicPlan)
        assertNotNull(session.backgroundRenderer)
        assertEquals(1080 to 2340, (session.backgroundRenderer as CountingBg).resizedTo)
        assertFalse(session.hasActiveProgressCanvas)

        session.release()
        assertEquals(2, releasedBgCount)
    }

    @Test
    fun trackGeometryAndScrubBubbleClampHandleLtrRtlAndEdges() {
        val ltr = SeekBarTrackGeometry.compute(
            width = 300,
            height = 40,
            paddingLeft = 20,
            paddingRight = 20,
            paddingTop = 4,
            paddingBottom = 4,
            progressFraction = 0.25f,
            isRtl = false,
        )
        assertEquals(20f, ltr.trackLeft, 0.001f)
        assertEquals(280f, ltr.trackRight, 0.001f)
        assertEquals(20f, ltr.trackCenterY, 0.001f)
        assertEquals(85f, ltr.thumbX, 0.001f)

        val rtl = SeekBarTrackGeometry.compute(
            width = 300,
            height = 40,
            paddingLeft = 20,
            paddingRight = 20,
            paddingTop = 4,
            paddingBottom = 4,
            progressFraction = 0.25f,
            isRtl = true,
        )
        assertEquals(215f, rtl.thumbX, 0.001f)

        // 悬浮时间气泡左右边界夹取
        val leftClamped = ScrubBubbleOverlay.clampCenterX(
            requestedX = 5f,
            pillWidth = 60f,
            parentWidth = 360f,
            edgeMargin = 12f,
        )
        assertEquals(42f, leftClamped, 0.001f)

        val rightClamped = ScrubBubbleOverlay.clampCenterX(
            requestedX = 355f,
            pillWidth = 60f,
            parentWidth = 360f,
            edgeMargin = 12f,
        )
        assertEquals(318f, rightClamped, 0.001f)
    }
}
