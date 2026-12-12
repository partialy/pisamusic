package cn.partialy.pm.ui.player.theme.engine

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.ResolvedThemePlan
import cn.partialy.pm.ui.player.theme.render.BackgroundRenderer
import cn.partialy.pm.ui.player.theme.render.EffectRenderer
import cn.partialy.pm.ui.player.theme.render.ForegroundRenderer
import cn.partialy.pm.ui.player.theme.render.MotionIntegrator
import cn.partialy.pm.ui.player.theme.render.ProgressRenderer
import cn.partialy.pm.ui.player.theme.render.RenderResourceCache
import cn.partialy.pm.ui.player.theme.render.RendererAttachContext
import cn.partialy.pm.ui.player.theme.render.RendererRegistry
import cn.partialy.pm.ui.player.theme.render.SeekBarTrackGeometry
import cn.partialy.pm.ui.player.theme.render.ThemeRenderer
import cn.partialy.pm.ui.player.theme.render.particle.IceShatterOverlayRenderer
import cn.partialy.pm.ui.player.theme.render.particle.ParticleFieldRenderer
import cn.partialy.pm.ui.player.theme.render.particle.SnowButtonTarget
import cn.partialy.pm.ui.player.theme.themes.rainysea.RainySeaBackgroundRenderer
import cn.partialy.pm.ui.player.theme.themes.rainysea.RainySeaEffectRenderer
import cn.partialy.pm.ui.player.theme.themes.rainysea.RainySeaForegroundRenderer
import cn.partialy.pm.ui.player.theme.themes.water.UnderwaterBackgroundRenderer

/**
 * 单宿主独立渲染会话：
 * - 主播放页与主题中心预览各自持有独立实例，互不污染可变状态与粒子池
 * - 负责按 ResolvedThemePlan 装配/热切各槽位渲染器、同步尺寸、转发事件与异常降级防护
 */
class ThemeRenderSession(
    private val context: Context?,
    private val density: Float,
    private val rendererRegistry: RendererRegistry = RendererRegistry.default,
    val resourceCache: RenderResourceCache = RenderResourceCache(),
    private val onRendererFault: ((slot: String, error: Throwable) -> Unit)? = null,
) {
    private val motionIntegrator = MotionIntegrator()

    var currentPlan: ResolvedThemePlan? = null
        private set

    var backgroundRenderer: BackgroundRenderer? = null
        private set

    var effectRenderer: EffectRenderer? = null
        private set

    var progressRenderer: ProgressRenderer? = null
        private set

    var foregroundRenderer: ForegroundRenderer? = null
        private set

    var latestState: ThemeRenderState = ThemeRenderState.EMPTY
        private set

    private var backgroundSize: Pair<Int, Int> = 0 to 0
    private var effectSize: Pair<Int, Int> = 0 to 0
    private var progressSize: Pair<Int, Int> = 0 to 0
    private var foregroundSize: Pair<Int, Int> = 0 to 0
    private var snowButtonTargetsProvider: (() -> List<SnowButtonTarget>)? = null
    private var classicCoverBoundsProvider: (() -> RectF?)? = null
    private var released = false

    val hasActiveBackgroundCanvas: Boolean
        get() = backgroundRenderer != null

    val hasActiveEffectCanvas: Boolean
        get() = effectRenderer != null

    val hasActiveProgressCanvas: Boolean
        get() = progressRenderer != null

    val hasActiveForegroundCanvas: Boolean
        get() = foregroundRenderer != null

    val hasAnyCanvasRenderer: Boolean
        get() = hasActiveBackgroundCanvas || hasActiveEffectCanvas || hasActiveProgressCanvas || hasActiveForegroundCanvas

    /**
     * 按新方案热切渲染器实例，不销毁宿主 View，且释放旧渲染器避免泄漏。
     */
    fun applyPlan(plan: ResolvedThemePlan, preserveUnchanged: Boolean = false) {
        if (released) return
        val old = currentPlan
        val previousThemeId = old?.activeThemeId
        val partial = preserveUnchanged && old != null && old.mode == plan.mode &&
            old.activeThemeId == plan.activeThemeId && old.assetRootPath == plan.assetRootPath &&
            plan.mode != PlayerThemeMode.CLASSIC
        if (!partial) releaseRenderersOnly()
        if (previousThemeId != null && previousThemeId != plan.activeThemeId) {
            resourceCache.evictTheme(previousThemeId)
        }
        currentPlan = plan

        if (plan.mode == PlayerThemeMode.CLASSIC) {
            motionIntegrator.reset()
            return
        }

        val attachContext = RendererAttachContext(
            context = context,
            density = density,
            plan = plan,
            resourceCache = resourceCache,
        )

        val existingRainySea = backgroundRenderer as? RainySeaBackgroundRenderer
        val keepRainySeaInPlace = partial &&
            existingRainySea != null &&
            old.background.rendererId == cn.partialy.pm.ui.player.theme.model.ThemeIds.BG_RAINY_SEA &&
            plan.background.rendererId == cn.partialy.pm.ui.player.theme.model.ThemeIds.BG_RAINY_SEA
        if (keepRainySeaInPlace) {
            existingRainySea.sharedState.configure(plan.background, plan.particles.density, density)
        } else if (!partial || old.background != plan.background || old.particles != plan.particles ||
            (plan.background.rendererId == cn.partialy.pm.ui.player.theme.model.ThemeIds.BG_COSMIC &&
                plan.background.cosmicColors.isEmpty() && old.progress != plan.progress)) {
            runCatching { backgroundRenderer?.release() }
            backgroundRenderer = attachSafely("background", rendererRegistry.createBackground(plan), attachContext, backgroundSize)
        }
        if (!partial || old.particles != plan.particles || old.background.rendererId != plan.background.rendererId || old.buttons.shell != plan.buttons.shell) {
            runCatching { effectRenderer?.release() }
            effectRenderer = attachSafely("effect", rendererRegistry.createEffect(plan), attachContext, effectSize)
        }
        if (!partial || old.progress != plan.progress || old.particles != plan.particles) {
            runCatching { progressRenderer?.release() }
            progressRenderer = attachSafely("progress", rendererRegistry.createProgress(plan), attachContext, progressSize)
        }
        if (!partial || old.buttons != plan.buttons || old.coverStage != plan.coverStage || old.particles != plan.particles ||
            old.background.rendererId != plan.background.rendererId ||
            old.background.rainySeaForegroundRain != plan.background.rainySeaForegroundRain) {
            runCatching { foregroundRenderer?.release() }
            foregroundRenderer = attachSafely("foreground", rendererRegistry.createForeground(plan), attachContext, foregroundSize)
        }
        wireRendererCollaborators()

        motionIntegrator.snapFlow(
            isPlaying = latestState.isPlaying,
            reduceMotion = plan.performance.reduceMotion || latestState.reduceMotion,
        )
    }

    /**
     * 绑定雪花落到冰冻按钮与默认方形封面顶部积雪脊的坐标供应器（仅宿主层按需注入）。
     */
    fun bindSnowInteractions(
        buttonTargetsProvider: (() -> List<SnowButtonTarget>)?,
        coverBoundsProvider: (() -> RectF?)?,
    ) {
        snowButtonTargetsProvider = buttonTargetsProvider
        classicCoverBoundsProvider = coverBoundsProvider
        wireRendererCollaborators()
    }

    /**
     * 落雪命中冻结按钮时在前景层发射 2 颗微闪冰粒。
     */
    fun spawnSnowSpark(x: Float, y: Float) {
        if (released) return
        val fg = foregroundRenderer as? IceShatterOverlayRenderer ?: return
        guardSlot("foreground", fg) { it.spawnShatter(x, y, count = 2, spreadRadius = 3f * density) }
    }

    private fun wireRendererCollaborators() {
        val effect = effectRenderer as? ParticleFieldRenderer
        val underwater = backgroundRenderer as? UnderwaterBackgroundRenderer
        effect?.ripplePhysicsProvider = if (underwater != null) {
            { underwater.ripplePhysics }
        } else {
            null
        }
        effect?.snowButtonTargetsProvider = snowButtonTargetsProvider
        (foregroundRenderer as? IceShatterOverlayRenderer)?.classicCoverBoundsProvider = classicCoverBoundsProvider

        val rainySeaBg = backgroundRenderer as? RainySeaBackgroundRenderer
        val rainySeaProvider: (() -> cn.partialy.pm.ui.player.theme.themes.rainysea.RainySeaSharedState?)? =
            if (rainySeaBg != null) {
                { rainySeaBg.sharedState }
            } else {
                null
            }
        (effectRenderer as? RainySeaEffectRenderer)?.sharedStateProvider = rainySeaProvider
        (foregroundRenderer as? RainySeaForegroundRenderer)?.sharedStateProvider = rainySeaProvider
    }

    fun onBackgroundResize(width: Int, height: Int) {
        backgroundSize = width to height
        if (width > 0 && height > 0) {
            guardSlot("background", backgroundRenderer) { it.onResize(width, height) }
        }
    }

    fun onEffectResize(width: Int, height: Int) {
        effectSize = width to height
        if (width > 0 && height > 0) {
            guardSlot("effect", effectRenderer) { it.onResize(width, height) }
        }
    }

    fun onProgressResize(width: Int, height: Int) {
        progressSize = width to height
        if (width > 0 && height > 0) {
            guardSlot("progress", progressRenderer) { it.onResize(width, height) }
        }
    }

    fun onForegroundResize(width: Int, height: Int) {
        foregroundSize = width to height
        if (width > 0 && height > 0) {
            guardSlot("foreground", foregroundRenderer) { it.onResize(width, height) }
        }
    }

    fun dispatchEvent(event: ThemePlaybackEvent) {
        if (released) return
        guardSlot("background", backgroundRenderer) { it.onEvent(event) }
        guardSlot("effect", effectRenderer) { it.onEvent(event) }
        guardSlot("progress", progressRenderer) { it.onEvent(event) }
        guardSlot("foreground", foregroundRenderer) { it.onEvent(event) }
    }

    /**
     * 仅同步最新状态快照（不推进时间积分），供静态重绘或暂停时刷新使用。
     */
    fun syncState(baseState: ThemeRenderState): ThemeRenderState {
        val reduceMotion = baseState.reduceMotion || (currentPlan?.performance?.reduceMotion == true)
        val merged = baseState.copy(
            deltaSeconds = 0f,
            elapsedSeconds = motionIntegrator.elapsedSeconds,
            flowFactor = motionIntegrator.flowFactor,
            reduceMotion = reduceMotion,
        )
        latestState = merged
        return merged
    }

    /**
     * 推进背景、氛围粒子与前景层一帧更新。
     */
    fun stepBackgroundAndEffects(
        rawDeltaSeconds: Float,
        baseState: ThemeRenderState,
    ): ThemeRenderState {
        if (released) return latestState
        val plan = currentPlan
        val reduceMotion = baseState.reduceMotion || (plan?.performance?.reduceMotion == true)
        val speed = plan?.particles?.speed ?: 1f
        val dt = motionIntegrator.step(
            rawDeltaSeconds = rawDeltaSeconds,
            isPlaying = baseState.isPlaying,
            reduceMotion = reduceMotion,
            speedMultiplier = speed,
        )
        val state = baseState.copy(
            deltaSeconds = dt,
            elapsedSeconds = motionIntegrator.elapsedSeconds,
            flowFactor = motionIntegrator.flowFactor,
            reduceMotion = reduceMotion,
        )
        latestState = state
        guardSlot("background", backgroundRenderer) { it.update(state) }
        guardSlot("effect", effectRenderer) { it.update(state) }
        guardSlot("foreground", foregroundRenderer) { it.update(state) }
        return state
    }

    /**
     * 推进进度条渲染器一帧更新（与背景层独立分频，互不干扰）。
     */
    fun stepProgress(
        rawDeltaSeconds: Float,
        baseState: ThemeRenderState,
    ): ThemeRenderState {
        if (released) return latestState
        val reduceMotion = baseState.reduceMotion || (currentPlan?.performance?.reduceMotion == true)
        val dt = if (reduceMotion) 0f else motionIntegrator.clampDelta(rawDeltaSeconds)
        val state = baseState.copy(
            deltaSeconds = dt,
            elapsedSeconds = motionIntegrator.elapsedSeconds,
            flowFactor = motionIntegrator.flowFactor,
            reduceMotion = reduceMotion,
        )
        latestState = state
        guardSlot("progress", progressRenderer) { it.update(state) }
        return state
    }

    fun drawBackground(canvas: Canvas) {
        if (released) return
        guardSlot("background", backgroundRenderer) { it.draw(canvas, latestState) }
    }

    fun drawEffect(canvas: Canvas) {
        if (released) return
        guardSlot("effect", effectRenderer) { it.draw(canvas, latestState) }
    }

    fun drawProgress(canvas: Canvas, geometry: SeekBarTrackGeometry) {
        if (released) return
        guardSlot("progress", progressRenderer) { it.drawProgress(canvas, geometry, latestState) }
    }

    fun drawForeground(canvas: Canvas) {
        if (released) return
        guardSlot("foreground", foregroundRenderer) { it.draw(canvas, latestState) }
    }

    fun release() {
        if (released) return
        released = true
        snowButtonTargetsProvider = null
        classicCoverBoundsProvider = null
        releaseRenderersOnly()
        resourceCache.clear()
        currentPlan = null
        motionIntegrator.reset()
    }

    private fun releaseRenderersOnly() {
        runCatching { backgroundRenderer?.release() }
        runCatching { effectRenderer?.release() }
        runCatching { progressRenderer?.release() }
        runCatching { foregroundRenderer?.release() }
        backgroundRenderer = null
        effectRenderer = null
        progressRenderer = null
        foregroundRenderer = null
    }

    private fun <T : ThemeRenderer> attachSafely(
        slot: String,
        renderer: T?,
        attachContext: RendererAttachContext,
        currentSize: Pair<Int, Int>,
    ): T? {
        if (renderer == null) return null
        return try {
            renderer.onAttach(attachContext)
            if (currentSize.first > 0 && currentSize.second > 0) {
                renderer.onResize(currentSize.first, currentSize.second)
            }
            renderer
        } catch (t: Throwable) {
            runCatching { renderer.release() }
            onRendererFault?.invoke(slot, t)
            null
        }
    }

    private inline fun <T : ThemeRenderer> guardSlot(
        slot: String,
        renderer: T?,
        block: (T) -> Unit,
    ) {
        if (renderer == null) return
        try {
            block(renderer)
        } catch (t: Throwable) {
            disableFaultySlot(slot, renderer, t)
        }
    }

    private fun disableFaultySlot(slot: String, renderer: ThemeRenderer, error: Throwable) {
        runCatching { renderer.release() }
        when (slot) {
            "background" -> if (backgroundRenderer === renderer) backgroundRenderer = null
            "effect" -> if (effectRenderer === renderer) effectRenderer = null
            "progress" -> if (progressRenderer === renderer) progressRenderer = null
            "foreground" -> if (foregroundRenderer === renderer) foregroundRenderer = null
        }
        onRendererFault?.invoke(slot, error)
    }
}
