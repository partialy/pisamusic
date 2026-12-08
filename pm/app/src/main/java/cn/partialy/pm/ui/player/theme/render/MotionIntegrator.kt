package cn.partialy.pm.ui.player.theme.render

import kotlin.math.exp

/**
 * 通用动效时间与阻尼积分器：
 * - 钳制单帧 dt <= 50ms，避免后台切回或卡顿导致粒子瞬移
 * - 播放/暂停平滑阻尼衰减 flowFactor（0..1），消除启停突兀跳变
 * - 遵守 reduceMotion 静帧或低速策略
 */
class MotionIntegrator(
    private val maxDeltaSeconds: Float = MAX_DELTA_SECONDS,
    private val resumeTauSeconds: Float = 0.22f,
    private val pauseTauSeconds: Float = 0.38f,
    private val idleFloorFactor: Float = 0f,
) {
    var elapsedSeconds: Float = 0f
        private set

    var phaseSeconds: Float = 0f
        private set

    var flowFactor: Float = 0f
        private set

    /**
     * 推进一帧积分，返回钳制后的有效 deltaSeconds。
     */
    fun step(
        rawDeltaSeconds: Float,
        isPlaying: Boolean,
        reduceMotion: Boolean,
        speedMultiplier: Float = 1f,
    ): Float {
        if (reduceMotion) {
            flowFactor = 0f
            return 0f
        }
        val dt = clampDelta(rawDeltaSeconds)
        if (dt <= 0f) return 0f

        val targetFlow = if (isPlaying) 1f else idleFloorFactor.coerceIn(0f, 1f)
        val tau = if (targetFlow > flowFactor) resumeTauSeconds else pauseTauSeconds
        val alpha = if (tau <= 0f) 1f else (1f - exp((-dt / tau).toDouble()).toFloat()).coerceIn(0f, 1f)
        flowFactor += (targetFlow - flowFactor) * alpha
        if (!isPlaying && idleFloorFactor == 0f && flowFactor < 0.002f) {
            flowFactor = 0f
        }

        val safeSpeed = speedMultiplier.takeIf { it.isFinite() }?.coerceIn(0.1f, 3.0f) ?: 1f
        elapsedSeconds += dt
        phaseSeconds += dt * flowFactor * safeSpeed
        return dt
    }

    fun clampDelta(rawDeltaSeconds: Float): Float {
        if (!rawDeltaSeconds.isFinite() || rawDeltaSeconds <= 0f) return 0f
        return rawDeltaSeconds.coerceAtMost(maxDeltaSeconds)
    }

    fun snapFlow(isPlaying: Boolean, reduceMotion: Boolean) {
        flowFactor = when {
            reduceMotion -> 0f
            isPlaying -> 1f
            else -> idleFloorFactor.coerceIn(0f, 1f)
        }
    }

    fun reset() {
        elapsedSeconds = 0f
        phaseSeconds = 0f
        flowFactor = 0f
    }

    companion object {
        const val MAX_DELTA_SECONDS = 0.05f // 50ms 硬上限
    }
}
