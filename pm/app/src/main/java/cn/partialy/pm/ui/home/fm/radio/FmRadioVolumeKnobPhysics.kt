package cn.partialy.pm.ui.home.fm.radio

import kotlin.math.abs

sealed interface KnobStepEvent {
    data object StepUp : KnobStepEvent
    data object StepDown : KnobStepEvent
    data object LimitReached : KnobStepEvent
}

data class KnobDragFrame(
    val scrollDeltaPx: Float,
    val events: List<KnobStepEvent>,
    val limitActive: Boolean,
)

/**
 * 纯 Kotlin 滚花音量旋钮物理阻尼状态机（零 Android 依赖，供 JVM 单测直接覆盖）：
 * - 上滑（dy < 0）触发 +1 格，下滑（dy > 0）触发 -1 格；
 * - 常规慢/中速拖动：每格阈值 26dp，无单次手势总格数上限（可从 0 一直调到满）；
 * - 快速滑动（|vy| >= FAST_SPEED_THRESHOLD_DP_PER_SEC）：按速度线性提升灵敏度，
 *   但快滑爆发阶段最多累计输出 5 格，且任意单帧最多输出 5 格；
 * - 快滑结束后需连续低速保持超过 NORMAL_RECOVERY_DURATION_MS 才恢复常规无上限微调，
 *   防止抬手前的尾帧减速泄露额外格数。
 */
class FmRadioVolumeKnobPhysics(
    private val density: Float,
) {
    private val safeDensity: Float = density.coerceAtLeast(1f)
    private val stepThresholdPx: Float = PX_PER_STEP_DP * safeDensity
    private val tapTolerancePx: Float = TAP_TOLERANCE_DP * safeDensity

    private var accumPx: Float = 0f
    private var totalMovedPx: Float = 0f
    private var stepsThisGesture: Int = 0
    private var fastBurstActive: Boolean = false
    private var fastBurstSteps: Int = 0
    private var lowSpeedAccumMs: Long = 0L
    private var limitNotified: Boolean = false
    private var gestureActive: Boolean = false
    private var _lastSpeedDpPerSec: Float = 0f

    val isGestureActive: Boolean
        get() = gestureActive

    val currentGestureSteps: Int
        get() = stepsThisGesture

    val isFastSwipeActive: Boolean
        get() = fastBurstActive

    val lastSpeedDpPerSec: Float
        get() = _lastSpeedDpPerSec

    fun beginGesture() {
        gestureActive = true
        accumPx = 0f
        totalMovedPx = 0f
        stepsThisGesture = 0
        fastBurstActive = false
        fastBurstSteps = 0
        lowSpeedAccumMs = 0L
        limitNotified = false
        _lastSpeedDpPerSec = 0f
    }

    fun onDragDelta(
        dyPx: Float,
        dtMs: Long = DEFAULT_DT_MS,
        velocityYPxPerSec: Float? = null,
    ): KnobDragFrame {
        if (!gestureActive) beginGesture()
        totalMovedPx += abs(dyPx)
        val safeDtMs = dtMs.coerceAtLeast(1L)

        // 优先使用 VelocityTracker 平滑速度，避免 120Hz/220Hz 触控屏单帧瞬时毛刺误触快滑
        val speedDpPerSec = if (velocityYPxPerSec != null) {
            abs(velocityYPxPerSec) / safeDensity
        } else {
            (abs(dyPx) / safeDensity) / (safeDtMs / 1000f)
        }
        _lastSpeedDpPerSec = speedDpPerSec

        // 判定是否进入/退出快滑爆发状态
        if (speedDpPerSec >= FAST_SPEED_THRESHOLD_DP_PER_SEC) {
            fastBurstActive = true
            lowSpeedAccumMs = 0L
        } else if (fastBurstActive) {
            if (speedDpPerSec <= NORMAL_RECOVERY_SPEED_DP_PER_SEC) {
                lowSpeedAccumMs += safeDtMs
                if (lowSpeedAccumMs >= NORMAL_RECOVERY_DURATION_MS) {
                    fastBurstActive = false
                    fastBurstSteps = 0
                    lowSpeedAccumMs = 0L
                    limitNotified = false
                    accumPx = 0f
                }
            } else {
                lowSpeedAccumMs = 0L
            }
        }

        // 若处于快滑爆发态且已达到最大 5 格，仅做阻尼视觉滚动并触发一次止动反馈
        if (fastBurstActive && fastBurstSteps >= MAX_FAST_SWIPE_STEPS) {
            val events = if (!limitNotified && abs(dyPx) > 2f * safeDensity) {
                limitNotified = true
                listOf(KnobStepEvent.LimitReached)
            } else {
                emptyList()
            }
            return KnobDragFrame(
                scrollDeltaPx = dyPx * LIMIT_SCROLL_GAIN,
                events = events,
                limitActive = true,
            )
        }

        // 根据速度动态计算步进倍率（常规 1.0x，快滑 1.0x..2.2x）
        val speedMultiplier = if (fastBurstActive) {
            val ratio = (
                (speedDpPerSec - FAST_SPEED_THRESHOLD_DP_PER_SEC) /
                    (MAX_FAST_SPEED_DP_PER_SEC - FAST_SPEED_THRESHOLD_DP_PER_SEC)
                ).coerceIn(0f, 1f)
            1f + ratio * (MAX_FAST_SPEED_MULTIPLIER - 1f)
        } else {
            1f
        }

        accumPx += dyPx * speedMultiplier
        val frameStepCap = if (fastBurstActive) {
            (MAX_FAST_SWIPE_STEPS - fastBurstSteps).coerceAtLeast(0)
        } else {
            MAX_FAST_SWIPE_STEPS
        }

        val events = ArrayList<KnobStepEvent>(frameStepCap.coerceAtLeast(1))
        var emittedThisFrame = 0
        while (abs(accumPx) >= stepThresholdPx && emittedThisFrame < frameStepCap) {
            if (accumPx < 0f) {
                accumPx += stepThresholdPx
                events.add(KnobStepEvent.StepUp)
            } else {
                accumPx -= stepThresholdPx
                events.add(KnobStepEvent.StepDown)
            }
            emittedThisFrame += 1
            stepsThisGesture += 1
            if (fastBurstActive) {
                fastBurstSteps += 1
            }
        }

        // 单帧达到快滑上限后丢弃剩余惯性位移，避免下一帧误放格
        if (fastBurstActive && fastBurstSteps >= MAX_FAST_SWIPE_STEPS) {
            accumPx = 0f
        }

        return KnobDragFrame(
            scrollDeltaPx = dyPx * NORMAL_SCROLL_GAIN,
            events = events,
            limitActive = fastBurstActive && fastBurstSteps >= MAX_FAST_SWIPE_STEPS,
        )
    }

    /**
     * 结束手势并重置状态；返回 true 表示用户仅轻点未有效拖动。
     */
    fun endGesture(): Boolean {
        val wasTapOnly = stepsThisGesture == 0 && totalMovedPx < tapTolerancePx
        gestureActive = false
        accumPx = 0f
        totalMovedPx = 0f
        stepsThisGesture = 0
        fastBurstActive = false
        fastBurstSteps = 0
        lowSpeedAccumMs = 0L
        limitNotified = false
        _lastSpeedDpPerSec = 0f
        return wasTapOnly
    }

    companion object {
        const val DEFAULT_DT_MS = 16L
        const val PX_PER_STEP_DP = 26f
        const val FAST_SPEED_THRESHOLD_DP_PER_SEC = 2500f
        const val NORMAL_RECOVERY_SPEED_DP_PER_SEC = 1400f
        const val NORMAL_RECOVERY_DURATION_MS = 120L
        const val MAX_FAST_SPEED_DP_PER_SEC = 6500f
        const val MAX_FAST_SPEED_MULTIPLIER = 2.0f
        const val MAX_FAST_SWIPE_STEPS = 5
        const val NORMAL_SCROLL_GAIN = 0.72f
        const val LIMIT_SCROLL_GAIN = 0.14f
        const val TAP_TOLERANCE_DP = 8f
    }
}
