package cn.partialy.pm.lockscreen.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import cn.partialy.pm.lockscreen.LockScreenSwipeDirection
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 锁屏整页滑动退出容器：
 * - 支持「向右滑动」与「向上滑动」两种手势方向；
 * - 避让屏幕侧边系统手势区、内部可拖动控件（如胶囊进度条）以及沉浸歌词视口；
 * - 达到位移或速度阈值触发 [onDismissTriggered]，未达标或用户取消系统解锁时平滑回弹复位。
 */
class LockScreenSwipeDismissLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    var swipeDirection: LockScreenSwipeDirection = LockScreenSwipeDirection.RIGHT
    var onDismissTriggered: (() -> Unit)? = null
    var shouldIgnoreGestureAt: ((rawX: Float, rawY: Float) -> Boolean)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val minFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity * 2.2f
    private val edgeExcludePx = 22f * resources.displayMetrics.density
    private val smoothInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private var velocityTracker: VelocityTracker? = null
    private var tracking = false
    private var dragging = false
    private var downRawX = 0f
    private var downRawY = 0f

    private fun targetView(): View = if (childCount > 0) getChildAt(0) else this

    fun resetPositionAnimated() {
        val target = targetView()
        target.animate().cancel()
        target.animate()
            .translationX(0f)
            .translationY(0f)
            .alpha(1f)
            .setDuration(260L)
            .setInterpolator(smoothInterpolator)
            .start()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetTracker()
                tracking = false
                dragging = false
                val rawX = ev.rawX
                val rawY = ev.rawY
                // 避让左右最边缘系统返回手势区（仅在右滑模式下保留小边距，防误触）
                val nearLeftEdge = swipeDirection == LockScreenSwipeDirection.RIGHT && rawX < edgeExcludePx
                if (nearLeftEdge || shouldIgnoreGestureAt?.invoke(rawX, rawY) == true) {
                    return false
                }
                downRawX = rawX
                downRawY = rawY
                tracking = true
                velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return false
                velocityTracker?.addMovement(ev)
                val dx = ev.rawX - downRawX
                val dy = ev.rawY - downRawY
                if (hypot(dx.toDouble(), dy.toDouble()) < touchSlop) return false

                val matched = when (swipeDirection) {
                    LockScreenSwipeDirection.RIGHT -> dx > 0f && dx > abs(dy) * 1.25f
                    LockScreenSwipeDirection.UP -> dy < 0f && -dy > abs(dx) * 1.25f
                }
                if (matched) {
                    dragging = true
                    targetView().animate().cancel()
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                } else {
                    tracking = false
                    resetTracker()
                    return false
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracking = false
                dragging = false
                resetTracker()
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!dragging && !tracking) return super.onTouchEvent(event)
        velocityTracker?.addMovement(event)
        val target = targetView()
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging) {
                    val matched = when (swipeDirection) {
                        LockScreenSwipeDirection.RIGHT -> dx > touchSlop && dx > abs(dy) * 1.2f
                        LockScreenSwipeDirection.UP -> -dy > touchSlop && -dy > abs(dx) * 1.2f
                    }
                    if (!matched) return true
                    dragging = true
                }
                when (swipeDirection) {
                    LockScreenSwipeDirection.RIGHT -> {
                        val tx = dx.coerceAtLeast(0f)
                        val progress = (tx / width.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                        target.translationX = tx
                        target.translationY = 0f
                        target.alpha = 1f - progress * 0.35f
                    }
                    LockScreenSwipeDirection.UP -> {
                        val ty = dy.coerceAtMost(0f)
                        val progress = (-ty / height.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                        target.translationX = 0f
                        target.translationY = ty
                        target.alpha = 1f - progress * 0.35f
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                val vy = velocityTracker?.yVelocity ?: 0f
                val wasDragging = dragging
                tracking = false
                dragging = false
                resetTracker()
                if (!wasDragging) return false

                val dismissed = !cancelled && when (swipeDirection) {
                    LockScreenSwipeDirection.RIGHT -> dx > width * 0.28f || (dx > touchSlop * 2f && vx > minFlingVelocity)
                    LockScreenSwipeDirection.UP -> -dy > height * 0.22f || (-dy > touchSlop * 2f && -vy > minFlingVelocity)
                }
                if (dismissed) {
                    animateOutAndTrigger(target)
                } else {
                    resetPositionAnimated()
                }
                return true
            }
        }
        return true
    }

    private fun animateOutAndTrigger(target: View) {
        val anim = target.animate().setDuration(220L).setInterpolator(smoothInterpolator)
        when (swipeDirection) {
            LockScreenSwipeDirection.RIGHT -> anim.translationX(width.toFloat()).alpha(0f)
            LockScreenSwipeDirection.UP -> anim.translationY(-height.toFloat()).alpha(0f)
        }
        anim.withEndAction {
            onDismissTriggered?.invoke()
        }.start()
    }

    private fun resetTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    override fun onDetachedFromWindow() {
        resetTracker()
        super.onDetachedFromWindow()
    }
}
