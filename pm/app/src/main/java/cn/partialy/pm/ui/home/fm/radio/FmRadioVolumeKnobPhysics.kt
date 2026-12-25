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
 * - 每格阈值 26dp；
 * - 单次连续手势硬上限最多 ±3 格，达到上限后阻尼显著增大并触发一次止动反馈；
 * - 松手自动重置计数。
 */
class FmRadioVolumeKnobPhysics(
    private val density: Float,
) {
    private val stepThresholdPx: Float = (PX_PER_STEP_DP * density.coerceAtLeast(1f))
    private val tapTolerancePx: Float = (TAP_TOLERANCE_DP * density.coerceAtLeast(1f))

    private var accumPx: Float = 0f
    private var totalMovedPx: Float = 0f
    private var stepsThisGesture: Int = 0
    private var limitNotified: Boolean = false
    private var gestureActive: Boolean = false

    val isGestureActive: Boolean
        get() = gestureActive

    val currentGestureSteps: Int
        get() = stepsThisGesture

    fun beginGesture() {
        gestureActive = true
        accumPx = 0f
        totalMovedPx = 0f
        stepsThisGesture = 0
        limitNotified = false
    }

    fun onDragDelta(dyPx: Float): KnobDragFrame {
        if (!gestureActive) beginGesture()
        totalMovedPx += abs(dyPx)
        if (stepsThisGesture >= MAX_STEPS_PER_GESTURE) {
            val events = if (!limitNotified && abs(dyPx) > 2f * density.coerceAtLeast(1f)) {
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

        accumPx += dyPx
        val events = ArrayList<KnobStepEvent>(2)
        while (abs(accumPx) >= stepThresholdPx && stepsThisGesture < MAX_STEPS_PER_GESTURE) {
            if (accumPx < 0f) {
                accumPx += stepThresholdPx
                stepsThisGesture += 1
                events.add(KnobStepEvent.StepUp)
            } else {
                accumPx -= stepThresholdPx
                stepsThisGesture += 1
                events.add(KnobStepEvent.StepDown)
            }
        }
        return KnobDragFrame(
            scrollDeltaPx = dyPx * NORMAL_SCROLL_GAIN,
            events = events,
            limitActive = stepsThisGesture >= MAX_STEPS_PER_GESTURE,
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
        limitNotified = false
        return wasTapOnly
    }

    companion object {
        const val PX_PER_STEP_DP = 26f
        const val MAX_STEPS_PER_GESTURE = 3
        const val NORMAL_SCROLL_GAIN = 0.72f
        const val LIMIT_SCROLL_GAIN = 0.14f
        const val TAP_TOLERANCE_DP = 8f
    }
}
