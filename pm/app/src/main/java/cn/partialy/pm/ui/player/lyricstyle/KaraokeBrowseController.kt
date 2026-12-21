package cn.partialy.pm.ui.player.lyricstyle

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import cn.partialy.pm.ui.player.PlayerSwipeDirectionPolicy
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow

/**
 * 类 Apple Music（iOS UIScrollView）像素空间滚动物理控制器：
 * - 真像素 1:1 跟手拖拽（零行高跳变、零硬对齐瞬移）；
 * - 指数粘滞惯性减速（0.998^ms）+ 边界橡皮筋拉伸与临界阻尼回弹；
 * - 3 秒无操作或点击歌词时以临界阻尼弹簧丝滑居中交还自动播放。
 */
internal class KaraokeBrowseController(
    context: Context,
    private val requestDisallowIntercept: (Boolean) -> Unit,
    private val requestFrame: () -> Unit,
    private val requestInvalidate: () -> Unit,
    private val performClickAction: () -> Unit,
    private val getLineCount: () -> Int,
    private val getCurrentIndex: () -> Int,
    private val getViewportHeight: () -> Float,
    private val getMaxScrollPx: () -> Float,
    private val getLineCenterYPx: (Int) -> Float,
    private val getPlaybackVisualScrollPx: () -> Float,
    private val onBrowseLineChanged: (Int) -> Unit,
    private val onBrowseEnded: () -> Unit,
    private val onPressDown: (x: Float, y: Float) -> Unit = { _, _ -> },
    private val onPressCancel: () -> Unit = {},
    private val onTapLine: (x: Float, y: Float) -> Boolean = { _, _ -> false },
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minimumFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private val maximumFlingVelocity = ViewConfiguration.get(context).scaledMaximumFlingVelocity

    private var velocityTracker: VelocityTracker? = null
    private var lastTouchY = 0f
    private var touchDownY = 0f
    private var touchDownX = 0f
    private var gestureDirection = PlayerSwipeDirectionPolicy.Direction.UNDECIDED
    private var isDragging = false

    // 原始像素滚动坐标（未经过边界橡皮筋压缩）与当前渲染像素偏移
    private var rawScrollPx = 0f
    private var velocityPxPerSec = 0f
    var visualScrollPx = 0f
        private set

    private var browseLineIndex = -1
    private var returnTargetLineIndex = -1
    private var returnOmega = RETURN_SPRING_OMEGA
    private var flinging = false

    var isBrowsing = false
        private set
    var isAutoReturning = false
        private set

    private val browseTimeoutRunnable = Runnable {
        startAutoReturnToPlayback(notify = true)
    }

    val browsedLineIndex: Int
        get() = if (isBrowsing && !isAutoReturning) browseLineIndex else -1

    val hasActiveAnimation: Boolean
        get() = flinging || isAutoReturning

    fun onTouchEvent(event: MotionEvent): Boolean {
        val count = getLineCount()
        if (count <= 0) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                requestDisallowIntercept(false)
                gestureDirection = PlayerSwipeDirectionPolicy.Direction.UNDECIDED
                touchDownX = event.x
                touchDownY = event.y
                lastTouchY = event.y
                recycleVelocityTracker()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
                // 按下瞬间冻结惯性 / 回弹动画，保留当前实时像素位置，零跳变
                flinging = false
                velocityPxPerSec = 0f
                isDragging = false
                if (isAutoReturning) {
                    isAutoReturning = false
                    rawScrollPx = visualScrollPx
                    resetBrowseTimeout()
                }
                onPressDown(event.x, event.y)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                val dy = event.y - lastTouchY
                gestureDirection = PlayerSwipeDirectionPolicy.resolve(
                    event.x - touchDownX,
                    event.y - touchDownY,
                    touchSlop.toFloat(),
                    gestureDirection,
                )
                if (gestureDirection == PlayerSwipeDirectionPolicy.Direction.HORIZONTAL) {
                    requestDisallowIntercept(false)
                    recycleVelocityTracker()
                    onPressCancel()
                    return true
                }
                if (!isDragging && gestureDirection == PlayerSwipeDirectionPolicy.Direction.VERTICAL) {
                    requestDisallowIntercept(true)
                    isDragging = true
                    onPressCancel()
                    beginBrowsingFromCurrentVisual()
                    // 首帧开始拖动时同步消耗累计位移，确保指尖紧贴歌词字面
                    rawScrollPx -= (event.y - lastTouchY)
                    applyRubberBandFromRaw()
                    notifyBrowseLineChanged()
                    resetBrowseTimeout()
                    requestInvalidate()
                    lastTouchY = event.y
                    return true
                }
                if (isDragging) {
                    rawScrollPx -= dy
                    applyRubberBandFromRaw()
                    notifyBrowseLineChanged()
                    resetBrowseTimeout()
                    requestInvalidate()
                }
                lastTouchY = event.y
                return true
            }

            MotionEvent.ACTION_UP -> {
                velocityTracker?.addMovement(event)
                velocityTracker?.computeCurrentVelocity(1000, maximumFlingVelocity.toFloat())
                val velocityY = velocityTracker?.yVelocity ?: 0f
                recycleVelocityTracker()
                requestDisallowIntercept(false)
                val direction = gestureDirection
                gestureDirection = PlayerSwipeDirectionPolicy.Direction.UNDECIDED
                if (direction == PlayerSwipeDirectionPolicy.Direction.HORIZONTAL) {
                    onPressCancel()
                    return true
                }
                if (!isDragging) {
                    val tapped = onTapLine(event.x, event.y)
                    performClickAction()
                    if (tapped) {
                        return true
                    }
                    if (isBrowsing) resetBrowseTimeout()
                    return true
                }
                isDragging = false
                rawScrollPx = visualScrollPx
                val maxScroll = getMaxScrollPx().coerceAtLeast(0f)
                val outOfBounds = visualScrollPx < -0.5f || visualScrollPx > maxScroll + 0.5f
                if (outOfBounds || (direction == PlayerSwipeDirectionPolicy.Direction.VERTICAL && abs(velocityY) >= minimumFlingVelocity)) {
                    velocityPxPerSec = (-velocityY).coerceIn(-MAX_FLING_VELOCITY_PX, MAX_FLING_VELOCITY_PX)
                    flinging = true
                    requestFrame()
                } else {
                    velocityPxPerSec = 0f
                    flinging = false
                }
                resetBrowseTimeout()
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                gestureDirection = PlayerSwipeDirectionPolicy.Direction.HORIZONTAL
                recycleVelocityTracker()
                requestDisallowIntercept(false)
                if (isDragging) {
                    isDragging = false
                    rawScrollPx = visualScrollPx
                    val maxScroll = getMaxScrollPx().coerceAtLeast(0f)
                    if (visualScrollPx < -0.5f || visualScrollPx > maxScroll + 0.5f) {
                        flinging = true
                        requestFrame()
                    }
                }
                onPressCancel()
                if (isBrowsing) resetBrowseTimeout()
                return true
            }
        }
        return false
    }

    /** 以 240Hz 子步长推进 iOS 指数惯性减速、边界橡皮筋回弹与临界阻尼回正。 */
    fun stepAnimation(dtMs: Float): Boolean {
        val count = getLineCount()
        if (count <= 0) return false
        val clampedDtMs = dtMs.coerceIn(0f, MAX_STEP_MS)
        if (clampedDtMs <= 0f) return flinging || isAutoReturning
        val maxScroll = getMaxScrollPx().coerceAtLeast(0f)

        if (flinging) {
            val steps = ceil(clampedDtMs / SUBSTEP_MS).toInt().coerceAtLeast(1)
            val stepMs = clampedDtMs / steps
            val stepSec = stepMs / 1000f
            val normalDecay = IOS_DECELERATION_RATE.pow(stepMs.toDouble()).toFloat()
            val bounceDecay = IOS_BOUNCE_DECELERATION_RATE.pow(stepMs.toDouble()).toFloat()

            repeat(steps) {
                val belowZero = visualScrollPx < 0f
                val aboveMax = visualScrollPx > maxScroll
                if (belowZero || aboveMax) {
                    val boundary = if (belowZero) 0f else maxScroll
                    val outward = (belowZero && velocityPxPerSec < 0f) || (aboveMax && velocityPxPerSec > 0f)
                    if (outward) {
                        velocityPxPerSec *= bounceDecay
                        visualScrollPx += velocityPxPerSec * stepSec
                        val maxOvershoot = maxOvershootPx()
                        if (belowZero && visualScrollPx < -maxOvershoot) {
                            visualScrollPx = -maxOvershoot
                            velocityPxPerSec = 0f
                        } else if (aboveMax && visualScrollPx > maxScroll + maxOvershoot) {
                            visualScrollPx = maxScroll + maxOvershoot
                            velocityPxPerSec = 0f
                        }
                    } else {
                        val disp = visualScrollPx - boundary
                        val accel = -BOUNCE_OMEGA * BOUNCE_OMEGA * disp - 2f * BOUNCE_OMEGA * velocityPxPerSec
                        velocityPxPerSec += accel * stepSec
                        visualScrollPx += velocityPxPerSec * stepSec
                        if (abs(visualScrollPx - boundary) < 0.35f && abs(velocityPxPerSec) < 8f) {
                            visualScrollPx = boundary
                            velocityPxPerSec = 0f
                        }
                    }
                } else {
                    velocityPxPerSec *= normalDecay
                    visualScrollPx += velocityPxPerSec * stepSec
                }
            }

            rawScrollPx = visualScrollPx
            notifyBrowseLineChanged()
            resetBrowseTimeout()

            val inBounds = visualScrollPx in -0.5f..maxScroll + 0.5f
            if (inBounds && abs(velocityPxPerSec) < STOP_VELOCITY_PX) {
                visualScrollPx = visualScrollPx.coerceIn(0f, maxScroll)
                rawScrollPx = visualScrollPx
                velocityPxPerSec = 0f
                flinging = false
            }
            return flinging || isAutoReturning
        }

        if (isAutoReturning) {
            val targetIdx = (if (returnTargetLineIndex in 0 until count) returnTargetLineIndex else getCurrentIndex())
                .coerceIn(0, count - 1)
            val targetPx = getLineCenterYPx(targetIdx).coerceIn(0f, maxScroll)
            val steps = ceil(clampedDtMs / SUBSTEP_MS).toInt().coerceAtLeast(1)
            val stepSec = (clampedDtMs / steps) / 1000f
            val omega = returnOmega
            val c = 2f * RETURN_SPRING_ZETA * omega
            repeat(steps) {
                val disp = visualScrollPx - targetPx
                val accel = -omega * omega * disp - c * velocityPxPerSec
                velocityPxPerSec += accel * stepSec
                visualScrollPx += velocityPxPerSec * stepSec
            }
            rawScrollPx = visualScrollPx
            if (abs(visualScrollPx - targetPx) < 0.6f && abs(velocityPxPerSec) < 12f) {
                visualScrollPx = targetPx
                rawScrollPx = targetPx
                velocityPxPerSec = 0f
                isAutoReturning = false
                isBrowsing = false
                returnTargetLineIndex = -1
                requestInvalidate()
                return false
            }
            return true
        }

        return false
    }

    /** 点击歌词行跳转到目标句时，从当前视觉位置平滑滑行居中后再交还自动播放。 */
    fun smoothReturnToLine(targetLineIndex: Int, startVisualPx: Float = if (isBrowsing) visualScrollPx else getPlaybackVisualScrollPx()) {
        val count = getLineCount()
        if (targetLineIndex !in 0 until count) return
        isDragging = false
        flinging = false
        mainHandler.removeCallbacks(browseTimeoutRunnable)
        val maxScroll = getMaxScrollPx().coerceAtLeast(0f)
        if (!isBrowsing) {
            visualScrollPx = startVisualPx.coerceIn(-maxOvershootPx(), maxScroll + maxOvershootPx())
            rawScrollPx = visualScrollPx
            velocityPxPerSec = 0f
            isBrowsing = true
        }
        returnTargetLineIndex = targetLineIndex
        returnOmega = TAP_SEEK_SPRING_OMEGA
        isAutoReturning = true
        onBrowseEnded()
        requestFrame()
        requestInvalidate()
    }

    /** 浏览期间后台切行导致高度缓存变化时原地补偿，避免屏幕上歌词微抖。 */
    fun adjustScrollOffset(deltaPx: Float) {
        if (!isBrowsing || abs(deltaPx) < 0.1f) return
        rawScrollPx += deltaPx
        visualScrollPx += deltaPx
    }

    fun onLinesUpdated() {
        val count = getLineCount()
        if (count <= 0) return
        val maxScroll = getMaxScrollPx().coerceAtLeast(0f)
        if (isBrowsing && !isDragging) {
            visualScrollPx = visualScrollPx.coerceIn(-maxOvershootPx(), maxScroll + maxOvershootPx())
            rawScrollPx = visualScrollPx
            notifyBrowseLineChanged()
        }
    }

    fun finishBrowsing(notify: Boolean) {
        if (!isBrowsing) return
        isBrowsing = false
        isAutoReturning = false
        isDragging = false
        flinging = false
        velocityPxPerSec = 0f
        returnTargetLineIndex = -1
        mainHandler.removeCallbacks(browseTimeoutRunnable)
        if (notify) onBrowseEnded()
        requestInvalidate()
    }

    fun stopAll() {
        isAutoReturning = false
        isBrowsing = false
        isDragging = false
        flinging = false
        velocityPxPerSec = 0f
        returnTargetLineIndex = -1
        mainHandler.removeCallbacks(browseTimeoutRunnable)
        recycleVelocityTracker()
    }

    fun onDetached() {
        mainHandler.removeCallbacks(browseTimeoutRunnable)
        recycleVelocityTracker()
    }

    private fun beginBrowsingFromCurrentVisual() {
        if (isBrowsing) return
        val maxScroll = getMaxScrollPx().coerceAtLeast(0f)
        val startPx = getPlaybackVisualScrollPx().coerceIn(0f, maxScroll)
        visualScrollPx = startPx
        rawScrollPx = startPx
        velocityPxPerSec = 0f
        flinging = false
        isAutoReturning = false
        isBrowsing = true
        notifyBrowseLineChanged()
        resetBrowseTimeout()
    }

    private fun startAutoReturnToPlayback(notify: Boolean) {
        if (!isBrowsing) return
        val count = getLineCount()
        val currentIdx = getCurrentIndex()
        if (currentIdx !in 0 until count) {
            finishBrowsing(notify)
            return
        }
        isDragging = false
        flinging = false
        mainHandler.removeCallbacks(browseTimeoutRunnable)
        returnTargetLineIndex = currentIdx
        returnOmega = RETURN_SPRING_OMEGA
        isAutoReturning = true
        if (notify) onBrowseEnded()
        requestFrame()
        requestInvalidate()
    }

    private fun resetBrowseTimeout() {
        mainHandler.removeCallbacks(browseTimeoutRunnable)
        mainHandler.postDelayed(browseTimeoutRunnable, BROWSE_TIMEOUT_MS)
    }

    private fun applyRubberBandFromRaw() {
        val maxScroll = getMaxScrollPx().coerceAtLeast(0f)
        val dim = maxOvershootDimPx()
        visualScrollPx = when {
            rawScrollPx < 0f -> -rubberBand(abs(rawScrollPx), dim)
            rawScrollPx > maxScroll -> maxScroll + rubberBand(rawScrollPx - maxScroll, dim)
            else -> rawScrollPx
        }
    }

    private fun rubberBand(overshoot: Float, dimension: Float): Float {
        if (dimension <= 0f || overshoot <= 0f) return 0f
        return (overshoot * RUBBER_BAND_CONSTANT * dimension) / (overshoot * RUBBER_BAND_CONSTANT + dimension)
    }

    private fun maxOvershootDimPx(): Float =
        (getViewportHeight() * 0.55f).coerceAtLeast(180f)

    private fun maxOvershootPx(): Float =
        (getViewportHeight() * 0.28f).coerceAtLeast(120f)

    private fun notifyBrowseLineChanged() {
        val count = getLineCount()
        if (!isBrowsing || count <= 0) return
        var bestIdx = 0
        var bestDist = Float.MAX_VALUE
        for (i in 0 until count) {
            val d = abs(getLineCenterYPx(i) - visualScrollPx)
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        if (bestIdx != browseLineIndex) {
            browseLineIndex = bestIdx
            onBrowseLineChanged(bestIdx)
        }
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private companion object {
        const val BROWSE_TIMEOUT_MS = 3_000L
        const val SUBSTEP_MS = 1000f / 240f
        const val MAX_STEP_MS = 32f
        // iOS UIScrollViewDecelerationRateNormal
        const val IOS_DECELERATION_RATE = 0.998
        const val IOS_BOUNCE_DECELERATION_RATE = 0.985
        const val RUBBER_BAND_CONSTANT = 0.55f
        const val BOUNCE_OMEGA = 14f
        const val RETURN_SPRING_OMEGA = 7.8f
        const val TAP_SEEK_SPRING_OMEGA = 10.5f
        const val RETURN_SPRING_ZETA = 0.96f
        const val STOP_VELOCITY_PX = 12f
        const val MAX_FLING_VELOCITY_PX = 12_000f
    }
}
