package cn.partialy.pm.ui.player.apple

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import kotlin.math.abs
import kotlin.math.sign

/**
 * 类 Apple Music 播放页 / 锁屏页大封面态「左右滑动标题+歌手区切歌」控制器：
 * - 仅平移 [container] 的直接子 View，并保持 [container] 自身边界裁剪，绝不遮挡右侧「更多」按钮；
 * - 拖动过程施加非线性橡皮筋阻尼，提供细腻的跟手拉扯感；
 * - 拉扯距离超过容器宽度 30% 时轻震提示，松手后沿滑动方向滑出淡出、触发切歌并从反方向丝滑滑入；
 * - 未超过 30% 或当前无切歌权限时，松手弹性回弹复位。
 */
internal class AppleTitleSwipeSwitchController(
    private val container: ViewGroup,
    private val isEnabled: () -> Boolean,
    private val canSwitch: (direction: Direction) -> Boolean,
    private val onSwitch: (direction: Direction) -> Unit,
    private val onDragStateChanged: (dragging: Boolean) -> Unit = {},
) {
    enum class Direction {
        PREVIOUS,
        NEXT,
    }

    private val density = container.resources.displayMetrics.density
    private val touchSlopPx = ViewConfiguration.get(container.context).scaledTouchSlop.toFloat()
    private val minSpanPx = MIN_SWIPE_SPAN_DP * density
    private val screenLoc = IntArray(2)

    private val reboundInterpolator = PathInterpolator(0.22f, 1.12f, 0.36f, 1f)
    private val exitInterpolator = PathInterpolator(0.40f, 0f, 1f, 1f)
    private val enterInterpolator = PathInterpolator(0.18f, 0.92f, 0.28f, 1f)

    private var tracking = false
    private var dragging = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var dragStartRawX = 0f
    private var lastRawDragDx = 0f
    private var currentVisualTx = 0f
    private var currentVisualAlpha = 1f
    private var crossedThresholdHaptic = false
    private var activeAnimator: ValueAnimator? = null
    private var pendingEnterAnimator: ValueAnimator? = null

    val isDragging: Boolean get() = dragging

    init {
        container.clipChildren = true
        container.clipToPadding = true
    }

    fun onDispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!isEnabled()) {
            if (tracking || dragging) {
                cancelAndRebound()
            }
            return false
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetTracking()
                if (!isPointInContainer(ev.rawX, ev.rawY)) return false
                tracking = true
                downRawX = ev.rawX
                downRawY = ev.rawY
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return false
                val dx = ev.rawX - downRawX
                val dy = ev.rawY - downRawY
                if (!dragging) {
                    if (abs(dy) > touchSlopPx && abs(dy) >= abs(dx)) {
                        resetTracking()
                        return false
                    }
                    if (abs(dx) > touchSlopPx && abs(dx) > abs(dy) * HORIZONTAL_SLOPE_RATIO) {
                        dragging = true
                        cancelAnimators()
                        dragStartRawX = ev.rawX
                        lastRawDragDx = 0f
                        crossedThresholdHaptic = false
                        sendCancelToContainer()
                        onDragStateChanged(true)
                        updateDragVisual(ev.rawX - dragStartRawX)
                        return true
                    }
                    return false
                }
                updateDragVisual(ev.rawX - dragStartRawX)
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) {
                    resetTracking()
                    return false
                }
                val isCancel = ev.actionMasked == MotionEvent.ACTION_CANCEL
                val finalRawDx = if (isCancel) lastRawDragDx else (ev.rawX - dragStartRawX)
                val spanPx = resolveSpanPx()
                resetTracking()
                onDragStateChanged(false)

                val direction = if (finalRawDx < 0f) Direction.NEXT else Direction.PREVIOUS
                val triggered = !isCancel &&
                    shouldTriggerSwitch(finalRawDx, spanPx) &&
                    canSwitch(direction)
                if (triggered) {
                    animateSwitchTransition(direction, spanPx)
                } else {
                    animateRebound()
                }
                return true
            }
        }
        return false
    }

    /** 立即复位（用于竖屏封面→歌词飞行转场前或布局切换）。 */
    fun resetImmediate() {
        val wasDragging = dragging
        resetTracking()
        cancelAnimators()
        applyChildrenTransform(tx = 0f, alpha = 1f)
        if (wasDragging) {
            onDragStateChanged(false)
        }
    }

    fun release() {
        resetImmediate()
    }

    private fun cancelAndRebound() {
        resetTracking()
        onDragStateChanged(false)
        animateRebound()
    }

    private fun updateDragVisual(rawDragDx: Float) {
        lastRawDragDx = rawDragDx
        val spanPx = resolveSpanPx()
        val dampedTx = computeRubberBandOffsetPx(rawDragDx, spanPx)
        val alpha = computeDragAlpha(dampedTx, spanPx)
        applyChildrenTransform(tx = dampedTx, alpha = alpha)

        val direction = if (rawDragDx < 0f) Direction.NEXT else Direction.PREVIOUS
        val crossed = shouldTriggerSwitch(rawDragDx, spanPx) && canSwitch(direction)
        if (crossed && !crossedThresholdHaptic) {
            crossedThresholdHaptic = true
            container.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } else if (!crossed && crossedThresholdHaptic) {
            crossedThresholdHaptic = false
        }
    }

    private fun animateRebound() {
        cancelAnimators()
        val startTx = currentVisualTx
        val startAlpha = currentVisualAlpha
        if (!ValueAnimator.areAnimatorsEnabled() || (abs(startTx) < 0.5f && abs(1f - startAlpha) < 0.01f)) {
            applyChildrenTransform(tx = 0f, alpha = 1f)
            return
        }
        activeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = REBOUND_DURATION_MS
            interpolator = reboundInterpolator
            addUpdateListener { anim ->
                val v = anim.animatedValue as Float
                val tx = startTx * (1f - v)
                val alpha = (startAlpha + (1f - startAlpha) * v).coerceIn(0f, 1f)
                applyChildrenTransform(tx = tx, alpha = alpha)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    activeAnimator = null
                    if (!cancelled) {
                        applyChildrenTransform(tx = 0f, alpha = 1f)
                    }
                }
            })
            start()
        }
    }

    private fun animateSwitchTransition(direction: Direction, spanPx: Float) {
        cancelAnimators()
        // 立即触发切歌，减少音频响应延迟
        onSwitch(direction)

        if (!ValueAnimator.areAnimatorsEnabled()) {
            applyChildrenTransform(tx = 0f, alpha = 1f)
            return
        }

        val exitSign = if (direction == Direction.NEXT) -1f else 1f
        val startTx = currentVisualTx
        val startAlpha = currentVisualAlpha
        val exitTargetTx = exitSign * spanPx * EXIT_DISTANCE_FRACTION
        val enterStartTx = -exitSign * spanPx * ENTER_DISTANCE_FRACTION

        activeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = EXIT_DURATION_MS
            interpolator = exitInterpolator
            addUpdateListener { anim ->
                val v = anim.animatedValue as Float
                val tx = startTx + (exitTargetTx - startTx) * v
                val alpha = (startAlpha * (1f - v)).coerceIn(0f, 1f)
                applyChildrenTransform(tx = tx, alpha = alpha)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    activeAnimator = null
                    if (cancelled) return
                    startEnterAnimator(enterStartTx)
                }
            })
            start()
        }
    }

    private fun startEnterAnimator(enterStartTx: Float) {
        applyChildrenTransform(tx = enterStartTx, alpha = 0f)
        pendingEnterAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ENTER_DURATION_MS
            interpolator = enterInterpolator
            addUpdateListener { anim ->
                val v = anim.animatedValue as Float
                val tx = enterStartTx * (1f - v)
                val alpha = v.coerceIn(0f, 1f)
                applyChildrenTransform(tx = tx, alpha = alpha)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    pendingEnterAnimator = null
                    if (!cancelled) {
                        applyChildrenTransform(tx = 0f, alpha = 1f)
                    }
                }
            })
            start()
        }
    }

    private fun applyChildrenTransform(tx: Float, alpha: Float) {
        currentVisualTx = tx
        currentVisualAlpha = alpha
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            child.translationX = tx
            child.alpha = alpha
        }
    }

    private fun isPointInContainer(rawX: Float, rawY: Float): Boolean {
        if (!container.isShown || container.width <= 0 || container.height <= 0) return false
        container.getLocationOnScreen(screenLoc)
        return rawX >= screenLoc[0] && rawX <= screenLoc[0] + container.width &&
            rawY >= screenLoc[1] && rawY <= screenLoc[1] + container.height
    }

    private fun sendCancelToContainer() {
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        container.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    private fun resolveSpanPx(): Float =
        container.width.toFloat().coerceAtLeast(minSpanPx)

    private fun cancelAnimators() {
        activeAnimator?.cancel()
        activeAnimator = null
        pendingEnterAnimator?.cancel()
        pendingEnterAnimator = null
    }

    private fun resetTracking() {
        tracking = false
        dragging = false
        crossedThresholdHaptic = false
    }

    companion object {
        internal const val SWITCH_THRESHOLD_FRACTION = 0.30f
        private const val MIN_SWIPE_SPAN_DP = 180f
        private const val HORIZONTAL_SLOPE_RATIO = 1.2f
        private const val MAX_VISUAL_PULL_FRACTION = 0.42f
        private const val RUBBER_BAND_STIFFNESS = 0.85f
        private const val EXIT_DISTANCE_FRACTION = 0.50f
        private const val ENTER_DISTANCE_FRACTION = 0.28f
        private const val REBOUND_DURATION_MS = 320L
        private const val EXIT_DURATION_MS = 150L
        private const val ENTER_DURATION_MS = 260L

        /**
         * iOS 风格渐进橡皮筋阻尼映射：
         * - 初始阶段高跟手度，随拉扯距离增大阻力平滑递增，始终有清晰张力且不飞出边界。
         */
        internal fun computeRubberBandOffsetPx(rawDragDx: Float, spanPx: Float): Float {
            if (rawDragDx == 0f || spanPx <= 0f) return 0f
            val maxVisual = spanPx * MAX_VISUAL_PULL_FRACTION
            val absDx = abs(rawDragDx)
            val damped = maxVisual * (1f - 1f / (1f + (absDx / maxVisual) * RUBBER_BAND_STIFFNESS))
            return sign(rawDragDx) * damped
        }

        internal fun computeDragAlpha(dampedTx: Float, spanPx: Float): Float {
            if (spanPx <= 0f) return 1f
            val ratio = (abs(dampedTx) / (spanPx * 0.85f)).coerceIn(0f, 0.32f)
            return (1f - ratio).coerceIn(0.68f, 1f)
        }

        internal fun shouldTriggerSwitch(rawDragDx: Float, spanPx: Float): Boolean {
            if (spanPx <= 0f) return false
            return abs(rawDragDx) / spanPx >= SWITCH_THRESHOLD_FRACTION
        }
    }
}
