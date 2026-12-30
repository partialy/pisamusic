package cn.partialy.pm.ui.player.apple

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Outline
import android.os.SystemClock
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 类 Apple Music 播放页整页下拉跟手收起控制器：
 * - 透明底窗上平移整个播放页卡片（cardView），随下拉动态施加顶部圆角（对齐卡片 26dp 圆角）；
 * - 背后黑色遮罩在 0% → 50% 高度区间内从 60% 暗度（40% 透）线性淡出至完全透明；
 * - 慢速下拉超过 50% 高度才收起，否则柔和回弹；快速向下一甩则以优雅慢速滑出收起。
 */
internal class ApplePullDismissController(
    private val cardView: View,
    private val backdropView: View,
    private val isEnabled: () -> Boolean,
    private val canStartAt: (rawX: Float, rawY: Float) -> Boolean,
    private val onDragStateChanged: (dragging: Boolean) -> Unit,
    private val onPullProgressChanged: (progress: Float) -> Unit = {},
    private val onDismissRequested: ((currentOffsetY: Float, currentCornerRadiusPx: Float) -> Boolean)? = null,
    private val onDismissCompleted: () -> Unit,
) {
    private val density = cardView.resources.displayMetrics.density
    private val touchSlopPx = ViewConfiguration.get(cardView.context).scaledTouchSlop.toFloat()
    private val maxCornerRadiusPx = MAX_CORNER_RADIUS_DP * density
    private val cornerRampDistancePx = CORNER_RAMP_DISTANCE_DP * density
    private val flingVelocityThresholdPx = FLING_VELOCITY_THRESHOLD_DP * density
    private val minFlingDistancePx = MIN_FLING_DISTANCE_DP * density

    // 与竖屏纯歌词 UI 收放一致的柔和近线性插值器
    private val restoreInterpolator = PathInterpolator(0.28f, 0.08f, 0.28f, 1.0f)
    // 快速甩动与慢速收尾均保持起速线性平滑节奏，与进场曲线一致
    private val dismissInterpolator = PathInterpolator(0.25f, 0.25f, 0.30f, 1.0f)

    private var currentCornerRadiusPx = 0f
    private var currentOffsetY = 0f
    private var tracking = false
    private var dragging = false
    private var closing = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var dragStartRawY = 0f
    private var dragStartOffsetY = 0f
    private var velocityTracker: VelocityTracker? = null
    private var settleAnimator: ValueAnimator? = null

    val isClosing: Boolean get() = closing

    init {
        cardView.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = currentCornerRadiusPx
                if (r <= 0.5f) {
                    outline.setRect(0, 0, view.width, view.height)
                } else {
                    // 向下多延展一个圆角半径，使底部保持直角、仅顶部两角呈现圆角裁剪
                    outline.setRoundRect(0, 0, view.width, view.height + r.roundToInt(), r)
                }
            }
        }
        cardView.clipToOutline = false
    }

    fun isInteractiveEnabled(): Boolean = !closing && isEnabled()

    fun onDispatchTouchEvent(ev: MotionEvent): Boolean {
        if (closing || !isEnabled()) return false

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetTracking()
                if (!canStartAt(ev.rawX, ev.rawY)) return false
                tracking = true
                downRawX = ev.rawX
                downRawY = ev.rawY
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return false
                velocityTracker?.addMovement(ev)
                val dx = ev.rawX - downRawX
                val dy = ev.rawY - downRawY
                if (!dragging) {
                    if (abs(dx) > touchSlopPx && abs(dx) >= dy) {
                        resetTracking()
                        return false
                    }
                    if (dy < -touchSlopPx) {
                        resetTracking()
                        return false
                    }
                    if (dy > touchSlopPx && dy > abs(dx) * 1.25f) {
                        dragging = true
                        settleAnimator?.cancel()
                        settleAnimator = null
                        dragStartOffsetY = currentOffsetY
                        dragStartRawY = ev.rawY
                        cardView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        sendCancelToCard()
                        onDragStateChanged(true)
                        applyOffset(dragStartOffsetY + (ev.rawY - dragStartRawY))
                        return true
                    }
                    return false
                }
                applyOffset(dragStartOffsetY + (ev.rawY - dragStartRawY))
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) {
                    resetTracking()
                    return false
                }
                val isCancel = ev.actionMasked == MotionEvent.ACTION_CANCEL
                velocityTracker?.addMovement(ev)
                velocityTracker?.computeCurrentVelocity(1000)
                val velocityY = velocityTracker?.yVelocity ?: 0f
                resetTracking()
                val h = resolveContainerHeightPx().toFloat()
                val shouldDismiss = !isCancel && (
                    currentOffsetY > h * DISMISS_THRESHOLD_FRACTION ||
                        (velocityY >= flingVelocityThresholdPx && currentOffsetY >= minFlingDistancePx)
                    )
                if (shouldDismiss) {
                    animateToDismiss()
                } else {
                    animateToRest()
                }
                return true
            }
        }
        return false
    }

    /** 轻点顶部收起把手时复用同一套优雅下滑动画或交由嵌入宿主反向果冻收起。 */
    fun triggerDismiss() {
        if (closing) return
        if (onDismissRequested?.invoke(currentOffsetY, currentCornerRadiusPx) == true) {
            closing = true
            return
        }
        if (!ValueAnimator.areAnimatorsEnabled()) {
            closing = true
            onDismissCompleted()
            return
        }
        resetTracking()
        animateToDismiss()
    }

    fun release() {
        resetTracking()
        settleAnimator?.cancel()
        settleAnimator = null
        cardView.setLayerType(View.LAYER_TYPE_NONE, null)
        closing = false
        applyOffset(0f, notifyProgress = false)
    }

    private fun applyOffset(rawOffsetY: Float, notifyProgress: Boolean = true) {
        val h = resolveContainerHeightPx().toFloat()
        val y = rawOffsetY.coerceIn(0f, h)
        currentOffsetY = y
        cardView.translationY = y

        if (y <= 0.5f) {
            if (currentCornerRadiusPx != 0f) {
                currentCornerRadiusPx = 0f
                cardView.clipToOutline = false
                cardView.invalidateOutline()
            }
            if (backdropView.visibility != View.GONE) {
                backdropView.alpha = 0f
                backdropView.visibility = View.GONE
            }
            if (notifyProgress) {
                onPullProgressChanged(0f)
            }
            return
        }

        val radius = maxCornerRadiusPx * (y / cornerRampDistancePx).coerceIn(0f, 1f)
        if (abs(radius - currentCornerRadiusPx) > 0.25f || !cardView.clipToOutline) {
            currentCornerRadiusPx = radius
            cardView.clipToOutline = true
            cardView.invalidateOutline()
        }

        val threshold = (h * DISMISS_THRESHOLD_FRACTION).coerceAtLeast(1f)
        val backdropProgress = (y / threshold).coerceIn(0f, 1f)
        if (backdropView.visibility != View.VISIBLE) {
            backdropView.visibility = View.VISIBLE
        }
        backdropView.alpha = BACKDROP_START_ALPHA * (1f - backdropProgress)
        if (notifyProgress) {
            // 底层宿主页缩放按整段 0% → 100% 下滑距离线性同步放大
            val fullProgress = (y / h.coerceAtLeast(1f)).coerceIn(0f, 1f)
            onPullProgressChanged(fullProgress)
        }
    }

    private fun animateToRest() {
        settleAnimator?.cancel()
        val h = resolveContainerHeightPx().toFloat().coerceAtLeast(1f)
        val startY = currentOffsetY
        if (startY <= 0.5f) {
            cardView.setLayerType(View.LAYER_TYPE_NONE, null)
            applyOffset(0f)
            onDragStateChanged(false)
            return
        }
        val durationMs = (RESTORE_MAX_DURATION_MS * (startY / h).coerceIn(0.48f, 1f)).roundToLong()
        cardView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        var cancelled = false
        settleAnimator = ValueAnimator.ofFloat(startY, 0f).apply {
            duration = durationMs
            interpolator = restoreInterpolator
            addUpdateListener { applyOffset(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    settleAnimator = null
                    cardView.setLayerType(View.LAYER_TYPE_NONE, null)
                    if (!cancelled) {
                        applyOffset(0f)
                        onDragStateChanged(false)
                    }
                }
            })
            start()
        }
    }

    private fun animateToDismiss() {
        if (closing) return
        if (onDismissRequested?.invoke(currentOffsetY, currentCornerRadiusPx) == true) {
            closing = true
            settleAnimator?.cancel()
            settleAnimator = null
            cardView.setLayerType(View.LAYER_TYPE_NONE, null)
            return
        }
        closing = true
        settleAnimator?.cancel()
        onDragStateChanged(true)
        val h = resolveContainerHeightPx().toFloat().coerceAtLeast(1f)
        val startY = currentOffsetY
        val remainingFraction = ((h - startY) / h).coerceIn(0f, 1f)
        val durationMs = (DISMISS_BASE_DURATION_MS * remainingFraction.coerceIn(0.55f, 1f)).roundToLong()
        cardView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        var cancelled = false
        settleAnimator = ValueAnimator.ofFloat(startY, h).apply {
            duration = durationMs
            interpolator = dismissInterpolator
            addUpdateListener { applyOffset(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    settleAnimator = null
                    cardView.setLayerType(View.LAYER_TYPE_NONE, null)
                    if (!cancelled) {
                        onDismissCompleted()
                    }
                }
            })
            start()
        }
    }

    private fun sendCancelToCard() {
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        cardView.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    private fun resetTracking() {
        tracking = false
        dragging = false
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun resolveContainerHeightPx(): Int =
        cardView.height.takeIf { it > 0 } ?: cardView.resources.displayMetrics.heightPixels

    companion object {
        private const val MAX_CORNER_RADIUS_DP = 26f
        private const val CORNER_RAMP_DISTANCE_DP = 44f
        private const val DISMISS_THRESHOLD_FRACTION = 0.50f
        // 顶部起始 60% 黑色遮罩（40% 透），下拉到 50% 高度时线性降到 0% 完全透明
        private const val BACKDROP_START_ALPHA = 0.60f
        private const val FLING_VELOCITY_THRESHOLD_DP = 1050f
        private const val MIN_FLING_DISTANCE_DP = 24f
        private const val RESTORE_MAX_DURATION_MS = 480f
        private const val DISMISS_BASE_DURATION_MS = 480f
    }
}
