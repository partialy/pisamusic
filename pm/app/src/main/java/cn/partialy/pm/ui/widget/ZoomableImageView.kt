package cn.partialy.pm.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.widget.AppCompatImageView

/**
 * 支持双指缩放（1x–4x）、双击放大/还原、单指拖拽、未放大竖直下拉关闭与 ViewPager2 边缘手势协同的图片视图。
 */
class ZoomableImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : AppCompatImageView(context, attrs, defStyleAttr) {

    var onSingleTap: (() -> Unit)? = null
    var allowPullToDismiss: Boolean = false
    var onPullChanged: ((Float) -> Unit)? = null
    var onPullEnded: ((Float, Float) -> Unit)? = null

    private val baseMatrix = Matrix()
    private val suppMatrix = Matrix()
    private val drawMatrix = Matrix()
    private val displayRect = RectF()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var currentScale = MIN_SCALE
    private var zoomAnimator: ValueAnimator? = null
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var pullStartX = 0f
    private var pullStartY = 0f
    private var pullDownTime = 0L
    private var pullingToDismiss = false
    private var pullVelocityTracker: VelocityTracker? = null

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val factor = detector.scaleFactor
                if (!factor.isFinite() || factor <= 0f) return false
                val target = (currentScale * factor).coerceIn(MIN_SCALE, MAX_SCALE)
                val delta = target / currentScale
                if (delta != 1f) {
                    suppMatrix.postScale(delta, delta, detector.focusX, detector.focusY)
                    currentScale = target
                    constrainTranslation()
                    applyDisplayMatrix()
                }
                return true
            }
        },
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                onSingleTap?.invoke()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val targetScale = if (currentScale > DOUBLE_TAP_THRESHOLD) MIN_SCALE else DOUBLE_TAP_SCALE
                animateScaleTo(targetScale, e.x, e.y)
                return true
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float,
            ): Boolean {
                if (scaleDetector.isInProgress || currentScale <= ZOOM_EPSILON) return false
                suppMatrix.postTranslate(-distanceX, -distanceY)
                constrainTranslation()
                applyDisplayMatrix()
                return true
            }
        },
    )

    init {
        scaleType = ScaleType.MATRIX
        isClickable = true
        isFocusable = true
    }

    override fun setImageDrawable(drawable: Drawable?) {
        super.setImageDrawable(drawable)
        updateBaseMatrix()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw || h != oldh) {
            updateBaseMatrix()
        }
    }

    override fun onDetachedFromWindow() {
        zoomAnimator?.cancel()
        zoomAnimator = null
        releasePullTracker()
        super.onDetachedFromWindow()
    }

    private fun releasePullTracker() {
        pullVelocityTracker?.recycle()
        pullVelocityTracker = null
        pullingToDismiss = false
    }

    private fun addPullMovement(tracker: VelocityTracker, event: MotionEvent) {
        val screenEvent = MotionEvent.obtain(event)
        screenEvent.offsetLocation(event.rawX - event.x, event.rawY - event.y)
        tracker.addMovement(screenEvent)
        screenEvent.recycle()
    }

    fun resetZoom() {
        zoomAnimator?.cancel()
        zoomAnimator = null
        suppMatrix.reset()
        currentScale = MIN_SCALE
        applyDisplayMatrix()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
                pullStartX = event.rawX
                pullStartY = event.rawY
                pullDownTime = event.downTime
                pullingToDismiss = false
                parent?.requestDisallowInterceptTouchEvent(currentScale > ZOOM_EPSILON)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (pullingToDismiss) {
                    onPullEnded?.invoke(0f, 0f)
                }
                releasePullTracker()
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount > 1 || scaleDetector.isInProgress) {
                    if (pullingToDismiss) {
                        onPullEnded?.invoke(0f, 0f)
                    }
                    releasePullTracker()
                    parent?.requestDisallowInterceptTouchEvent(true)
                } else if (currentScale > ZOOM_EPSILON) {
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    lastTouchX = event.x
                    lastTouchY = event.y
                    if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                        val canScroll = canScrollHorizontallyInDirection(dx)
                        parent?.requestDisallowInterceptTouchEvent(canScroll)
                    } else {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                } else if (allowPullToDismiss) {
                    val dx = event.rawX - pullStartX
                    val dy = event.rawY - pullStartY
                    if (!pullingToDismiss && dy > touchSlop && dy > kotlin.math.abs(dx) * 1.35f) {
                        pullingToDismiss = true
                        pullVelocityTracker?.recycle()
                        val tracker = VelocityTracker.obtain()
                        val downSample = MotionEvent.obtain(
                            pullDownTime,
                            pullDownTime,
                            MotionEvent.ACTION_DOWN,
                            pullStartX,
                            pullStartY,
                            0,
                        )
                        tracker.addMovement(downSample)
                        downSample.recycle()
                        pullVelocityTracker = tracker
                        parent?.requestDisallowInterceptTouchEvent(true)
                        val cancelEvent = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                        super.dispatchTouchEvent(cancelEvent)
                        cancelEvent.recycle()
                    }
                    if (pullingToDismiss) {
                        pullVelocityTracker?.let { addPullMovement(it, event) }
                        onPullChanged?.invoke(dy.coerceAtLeast(0f))
                        return true
                    }
                    parent?.requestDisallowInterceptTouchEvent(false)
                } else {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (pullingToDismiss) {
                    val tracker = pullVelocityTracker
                    val dy = (event.rawY - pullStartY).coerceAtLeast(0f)
                    val velocityY = if (event.actionMasked == MotionEvent.ACTION_UP && tracker != null) {
                        addPullMovement(tracker, event)
                        tracker.computeCurrentVelocity(1000)
                        tracker.yVelocity
                    } else {
                        0f
                    }
                    releasePullTracker()
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onPullEnded?.invoke(if (event.actionMasked == MotionEvent.ACTION_UP) dy else 0f, velocityY)
                    return true
                }
                releasePullTracker()
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        var handled = scaleDetector.onTouchEvent(event)
        if (!scaleDetector.isInProgress) {
            handled = gestureDetector.onTouchEvent(event) || handled
        }
        if (event.actionMasked == MotionEvent.ACTION_UP && currentScale < MIN_SCALE) {
            animateScaleTo(MIN_SCALE, width * 0.5f, height * 0.5f)
        }
        return handled || super.onTouchEvent(event)
    }

    private fun updateBaseMatrix() {
        val d = drawable ?: run {
            baseMatrix.reset()
            suppMatrix.reset()
            currentScale = MIN_SCALE
            imageMatrix = baseMatrix
            return
        }
        val vw = (width - paddingLeft - paddingRight).toFloat()
        val vh = (height - paddingTop - paddingBottom).toFloat()
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        if (vw <= 0f || vh <= 0f || dw <= 0f || dh <= 0f) return

        val scale = minOf(vw / dw, vh / dh)
        val dx = (vw - dw * scale) * 0.5f + paddingLeft
        val dy = (vh - dh * scale) * 0.5f + paddingTop
        baseMatrix.reset()
        baseMatrix.postScale(scale, scale)
        baseMatrix.postTranslate(dx, dy)

        suppMatrix.reset()
        currentScale = MIN_SCALE
        applyDisplayMatrix()
    }

    private fun applyDisplayMatrix() {
        drawMatrix.set(baseMatrix)
        drawMatrix.postConcat(suppMatrix)
        imageMatrix = drawMatrix
        invalidate()
    }

    private fun computeDisplayRect(): Boolean {
        val d = drawable ?: return false
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        if (dw <= 0f || dh <= 0f) return false
        drawMatrix.set(baseMatrix)
        drawMatrix.postConcat(suppMatrix)
        displayRect.set(0f, 0f, dw, dh)
        drawMatrix.mapRect(displayRect)
        return true
    }

    private fun constrainTranslation() {
        if (!computeDisplayRect()) return
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || vh <= 0f) return

        val dx = when {
            displayRect.width() <= vw -> (vw - displayRect.width()) * 0.5f - displayRect.left
            displayRect.left > 0f -> -displayRect.left
            displayRect.right < vw -> vw - displayRect.right
            else -> 0f
        }
        val dy = when {
            displayRect.height() <= vh -> (vh - displayRect.height()) * 0.5f - displayRect.top
            displayRect.top > 0f -> -displayRect.top
            displayRect.bottom < vh -> vh - displayRect.bottom
            else -> 0f
        }
        if (dx != 0f || dy != 0f) {
            suppMatrix.postTranslate(dx, dy)
        }
    }

    private fun canScrollHorizontallyInDirection(dx: Float): Boolean {
        if (!computeDisplayRect()) return false
        val vw = width.toFloat()
        if (displayRect.width() <= vw + EDGE_EPSILON) return false
        // dx > 0 表示手指向右滑（想看左侧内容），需检查 left < 0；dx < 0 想看右侧内容，需检查 right > vw
        return if (dx > 0f) {
            displayRect.left < -EDGE_EPSILON
        } else {
            displayRect.right > vw + EDGE_EPSILON
        }
    }

    private fun animateScaleTo(targetScale: Float, anchorX: Float, anchorY: Float) {
        zoomAnimator?.cancel()
        val startScale = currentScale
        val clampedTarget = targetScale.coerceIn(MIN_SCALE, MAX_SCALE)
        if (kotlin.math.abs(startScale - clampedTarget) < 0.01f) {
            if (clampedTarget == MIN_SCALE) resetZoom()
            return
        }
        zoomAnimator = ValueAnimator.ofFloat(startScale, clampedTarget).apply {
            duration = DOUBLE_TAP_DURATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val value = anim.animatedValue as Float
                val delta = value / currentScale
                if (delta.isFinite() && delta > 0f) {
                    suppMatrix.postScale(delta, delta, anchorX, anchorY)
                    currentScale = value
                    constrainTranslation()
                    applyDisplayMatrix()
                }
            }
            start()
        }
    }

    private companion object {
        private const val MIN_SCALE = 1.0f
        private const val MAX_SCALE = 4.0f
        private const val DOUBLE_TAP_SCALE = 2.5f
        private const val DOUBLE_TAP_THRESHOLD = 1.15f
        private const val ZOOM_EPSILON = 1.02f
        private const val EDGE_EPSILON = 2f
        private const val DOUBLE_TAP_DURATION_MS = 220L
    }
}
