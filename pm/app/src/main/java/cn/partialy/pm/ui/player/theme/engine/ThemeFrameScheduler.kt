package cn.partialy.pm.ui.player.theme.engine

import android.animation.ValueAnimator
import android.view.Choreographer
import cn.partialy.pm.ui.player.theme.model.FpsTier
import cn.partialy.pm.ui.player.theme.model.ThemePerformanceConfig
import cn.partialy.pm.ui.player.theme.render.MotionIntegrator
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * 纯 JVM 可测的分频节流判定器：
 * - 单一 Choreographer 帧源驱动，背景层与进度条层按各自目标帧率（15/30/60/120）独立节流
 * - 目标帧率自动受屏幕物理刷新率封顶
 * - 每路独立计算有界 deltaSeconds（<= 50ms）
 */
class FramePaceController(
    backgroundFps: Int = FpsTier.BALANCED.backgroundFps,
    progressFps: Int = FpsTier.BALANCED.progressFps,
    displayRefreshRateHz: Float = 60f,
) {
    data class TickDecision(
        val renderBackground: Boolean,
        val backgroundDeltaSeconds: Float,
        val renderProgress: Boolean,
        val progressDeltaSeconds: Float,
    )

    private var targetBgFps: Int = backgroundFps.coerceAtLeast(1)
    private var targetPgFps: Int = progressFps.coerceAtLeast(1)
    private var displayHz: Float = sanitizeDisplayHz(displayRefreshRateHz)

    private var lastBgFrameNanos: Long = NO_FRAME
    private var lastPgFrameNanos: Long = NO_FRAME

    val effectiveBackgroundFps: Int
        get() = min(targetBgFps, displayHz.toInt().coerceAtLeast(1)).coerceAtLeast(1)

    val effectiveProgressFps: Int
        get() = min(targetPgFps, displayHz.toInt().coerceAtLeast(1)).coerceAtLeast(1)

    fun configure(
        backgroundFps: Int,
        progressFps: Int,
        displayRefreshRateHz: Float = displayHz,
    ) {
        targetBgFps = backgroundFps.coerceAtLeast(1)
        targetPgFps = progressFps.coerceAtLeast(1)
        displayHz = sanitizeDisplayHz(displayRefreshRateHz)
    }

    fun reset() {
        lastBgFrameNanos = NO_FRAME
        lastPgFrameNanos = NO_FRAME
    }

    fun onFrame(
        frameTimeNanos: Long,
        wantBackground: Boolean,
        wantProgress: Boolean,
    ): TickDecision {
        var renderBg = false
        var bgDt = 0f
        if (wantBackground) {
            val intervalNs = frameIntervalNanos(effectiveBackgroundFps)
            if (lastBgFrameNanos == NO_FRAME) {
                lastBgFrameNanos = frameTimeNanos
                renderBg = true
                bgDt = 0f
            } else {
                val elapsedNs = frameTimeNanos - lastBgFrameNanos
                if (elapsedNs >= intervalNs - FRAME_TOLERANCE_NS) {
                    lastBgFrameNanos = frameTimeNanos
                    renderBg = true
                    bgDt = clampDeltaSeconds(elapsedNs)
                }
            }
        } else {
            lastBgFrameNanos = NO_FRAME
        }

        var renderPg = false
        var pgDt = 0f
        if (wantProgress) {
            val intervalNs = frameIntervalNanos(effectiveProgressFps)
            if (lastPgFrameNanos == NO_FRAME) {
                lastPgFrameNanos = frameTimeNanos
                renderPg = true
                pgDt = 0f
            } else {
                val elapsedNs = frameTimeNanos - lastPgFrameNanos
                if (elapsedNs >= intervalNs - FRAME_TOLERANCE_NS) {
                    lastPgFrameNanos = frameTimeNanos
                    renderPg = true
                    pgDt = clampDeltaSeconds(elapsedNs)
                }
            }
        } else {
            lastPgFrameNanos = NO_FRAME
        }

        return TickDecision(
            renderBackground = renderBg,
            backgroundDeltaSeconds = bgDt,
            renderProgress = renderPg,
            progressDeltaSeconds = pgDt,
        )
    }

    private fun frameIntervalNanos(fps: Int): Long =
        (1_000_000_000.0 / fps.coerceAtLeast(1)).roundToLong()

    private fun clampDeltaSeconds(elapsedNs: Long): Float {
        if (elapsedNs <= 0L) return 0f
        val seconds = elapsedNs / 1_000_000_000f
        return seconds.coerceIn(0f, MotionIntegrator.MAX_DELTA_SECONDS)
    }

    private fun sanitizeDisplayHz(hz: Float): Float =
        if (hz.isFinite() && hz >= 15f) hz.coerceAtMost(240f) else 60f

    private companion object {
        const val NO_FRAME = -1L
        const val FRAME_TOLERANCE_NS = 1_500_000L // 1.5ms 容差，避免 60Hz VSync 抖动丢帧
    }
}

/**
 * 统一 Choreographer 单帧调度器：
 * - 单宿主只注册唯一一个 Choreographer.FrameCallback
 * - 严格门控：仅在 running && 宿主可见 && 系统允许动画（或明确请求动画）时持续投递
 * - onPause / 隐藏 / release 立即取消回调，零后台空转
 */
class ThemeFrameScheduler(
    private val canSchedule: () -> Boolean,
    private val wantsBackgroundTick: () -> Boolean,
    private val wantsProgressTick: () -> Boolean,
    private val onTick: (FramePaceController.TickDecision) -> Unit,
    private val areSystemAnimatorsEnabled: () -> Boolean = { ValueAnimator.areAnimatorsEnabled() },
) {
    private val choreographer: Choreographer by lazy { Choreographer.getInstance() }
    private val paceController = FramePaceController()

    private var running = false
    private var posted = false
    private var released = false

    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos ->
        posted = false
        if (!running || released || !canSchedule()) {
            running = false
            paceController.reset()
            return@FrameCallback
        }
        val animatorsEnabled = areSystemAnimatorsEnabled()
        val wantBg = animatorsEnabled && wantsBackgroundTick()
        val wantPg = animatorsEnabled && wantsProgressTick()
        if (!wantBg && !wantPg) {
            running = false
            paceController.reset()
            return@FrameCallback
        }

        val decision = paceController.onFrame(
            frameTimeNanos = frameTimeNanos,
            wantBackground = wantBg,
            wantProgress = wantPg,
        )
        if (decision.renderBackground || decision.renderProgress) {
            onTick(decision)
        }
        if (running && !released && canSchedule()) {
            postNextFrame()
        }
    }

    fun configure(performance: ThemePerformanceConfig, displayRefreshRateHz: Float) {
        paceController.configure(
            backgroundFps = performance.backgroundFps,
            progressFps = performance.progressFps,
            displayRefreshRateHz = displayRefreshRateHz,
        )
    }

    fun start() {
        if (released || !canSchedule()) return
        if (!areSystemAnimatorsEnabled()) return
        if (!wantsBackgroundTick() && !wantsProgressTick()) return
        if (running && posted) return
        running = true
        postNextFrame()
    }

    fun stop() {
        running = false
        if (posted) {
            choreographer.removeFrameCallback(frameCallback)
            posted = false
        }
        paceController.reset()
    }

    fun release() {
        released = true
        stop()
    }

    fun isRunning(): Boolean = running && posted

    private fun postNextFrame() {
        if (posted || released) return
        posted = true
        choreographer.postFrameCallback(frameCallback)
    }
}
