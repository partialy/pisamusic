package cn.partialy.pm.ui.player

import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/**
 * 嵌入播放器单进度 1:1 可中断下拉形变手势：
 * - 真实顶边行程 D = miniTop - fullTop，向下为正，p = clamp(p0 - (y - y0) / D, 0, 1)；
 * - 无橡皮筋、无横向漂移、无 0.06 硬停；触边后继续维持手势并在反向移动时零死区重锚；
 * - 展开/回弹/收起途中随时按下即可冻结当下进度并接管，ACTION_CANCEL 恢复稳定端点。
 */
internal class PlayerInteractiveMorphGesture(
    private val rootView: View,
    private val canStartAt: (rawX: Float, rawY: Float) -> Boolean,
    private val isMorphRunning: () -> Boolean,
    private val currentMorphProgress: () -> Float,
    private val travelDistanceProvider: () -> Float,
    private val onDragStarted: (fromInterrupt: Boolean) -> Unit,
    private val onDragMoved: (progress: Float) -> Unit,
    private val onDragEnded: (targetProgress: Float, velocityYPxPerSec: Float) -> Unit,
    private val onDragCancelled: (currentProgress: Float) -> Unit,
    private val onCancelChildTouches: () -> Unit,
) {
    private val density = rootView.resources.displayMetrics.density
    private val touchSlopPx = ViewConfiguration.get(rootView.context).scaledTouchSlop.toFloat()
    private val stationaryThresholdPxPerSec = STATIONARY_VELOCITY_DP * density

    private var tracking = false
    private var dragging = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var anchorRawY = 0f
    private var anchorProgress = 1f
    private var lastAppliedProgress = 1f
    private var velocityTracker: VelocityTracker? = null

    val isDragging: Boolean get() = dragging

    fun onDispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetTracking()
                // 展开/回弹/收起途中任意位置按下即可立刻冻结并接管。
                if (isMorphRunning() && currentMorphProgress() > INTERRUPT_MIN_PROGRESS) {
                    val p0 = currentMorphProgress().coerceIn(0f, 1f)
                    tracking = true
                    dragging = true
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    anchorRawY = ev.rawY
                    anchorProgress = p0
                    lastAppliedProgress = p0
                    velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                    onCancelChildTouches()
                    onDragStarted(true)
                    return true
                }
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
                        val p0 = currentMorphProgress().coerceIn(0f, 1f)
                        dragging = true
                        anchorRawY = ev.rawY
                        anchorProgress = p0
                        lastAppliedProgress = p0
                        onCancelChildTouches()
                        onDragStarted(false)
                        dispatchDragMove(ev.rawY)
                        return true
                    }
                    return false
                }
                dispatchDragMove(ev.rawY)
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!dragging) {
                    resetTracking()
                    return false
                }
                velocityTracker?.addMovement(ev)
                velocityTracker?.computeCurrentVelocity(1000)
                val velocityY = velocityTracker?.yVelocity ?: 0f
                val d = travelDistanceProvider().coerceAtLeast(1f)
                val progress = PlayerJellySpringMath.progressFromFingerDrag(
                    startProgress = anchorProgress,
                    dragDeltaYPx = ev.rawY - anchorRawY,
                    travelDistancePx = d,
                )
                resetTracking()
                val target = PlayerJellySpringMath.decideReleaseTarget(
                    progress = progress,
                    velocityYPxPerSec = velocityY,
                    travelDistancePx = d,
                    stationaryThresholdPxPerSec = stationaryThresholdPxPerSec,
                )
                onDragEnded(target, velocityY)
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                if (!dragging) {
                    resetTracking()
                    return false
                }
                val current = lastAppliedProgress
                resetTracking()
                onDragCancelled(current)
                return true
            }
        }
        return false
    }

    fun cancel() {
        resetTracking()
    }

    private fun dispatchDragMove(rawY: Float) {
        val d = travelDistanceProvider().coerceAtLeast(1f)
        val rawProgress = PlayerJellySpringMath.progressFromFingerDrag(
            startProgress = anchorProgress,
            dragDeltaYPx = rawY - anchorRawY,
            travelDistancePx = d,
        )
        // 触边维持手势并在继续过拖时重锚，确保一旦反拉即刻 1:1 响应无死区。
        val delta = rawY - anchorRawY
        if ((rawProgress <= 0f && delta > 0f) || (rawProgress >= 1f && delta < 0f)) {
            anchorProgress = rawProgress
            anchorRawY = rawY
        }
        lastAppliedProgress = rawProgress
        onDragMoved(rawProgress)
    }

    private fun resetTracking() {
        tracking = false
        dragging = false
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private companion object {
        const val INTERRUPT_MIN_PROGRESS = 0.02f
        const val STATIONARY_VELOCITY_DP = 140f
    }
}
