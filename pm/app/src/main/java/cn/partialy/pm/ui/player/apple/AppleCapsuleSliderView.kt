package cn.partialy.pm.ui.player.apple

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs

/**
 * 类 Apple Music 胶囊滑条（进度条与系统音量条共用）：
 * - 禁用点击跳转：单次轻点不会改变进度或音量；
 * - 按下时平滑缓慢放大增粗，左右拖动超过 touchSlop 后按相对位移连续调节；
 * - 松手或取消手势后平滑回弹至默认细胶囊形态。
 */
class AppleCapsuleSliderView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    interface Listener {
        fun onScrubStart(fraction: Float) {}
        fun onScrubMove(fraction: Float) {}
        fun onScrubEnd(fraction: Float) {}
        fun onScrubCancel() {}
        fun onTouchActiveChanged(active: Boolean) {}
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val trackRect = RectF()
    private val fillRect = RectF()
    private val clipPath = android.graphics.Path()

    private val collapsedHeightPx = 6f * density
    private val expandedHeightPx = 12.5f * density
    private val horizontalInsetCollapsedPx = 0f
    private val horizontalInsetExpandedPx = 0f

    private var fraction: Float = 0f
    private var expandProgress: Float = 0f
    private var expandAnimator: ValueAnimator? = null

    private var pointerDown = false
    private var isDragging = false
    private var downX = 0f
    private var downY = 0f
    private var dragStartX = 0f
    private var dragStartFraction = 0f

    var scrubbingEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            isEnabled = value
            if (!value && (pointerDown || isDragging)) {
                cancelInteraction()
            }
            invalidate()
        }

    val isScrubbing: Boolean get() = isDragging

    fun setFraction(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        if (isDragging) return
        if (abs(clamped - fraction) < 0.0005f) return
        fraction = clamped
        invalidate()
    }

    fun getFraction(): Float = fraction

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = (30f * density).toInt()
        setMeasuredDimension(
            resolveSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val inset = lerp(horizontalInsetCollapsedPx, horizontalInsetExpandedPx, expandProgress)
        val left = paddingLeft + inset
        val right = (w - paddingRight - inset).coerceAtLeast(left + 1f)
        val trackHeight = lerp(collapsedHeightPx, expandedHeightPx, expandProgress)
        val centerY = h * 0.5f
        val top = centerY - trackHeight * 0.5f
        val bottom = centerY + trackHeight * 0.5f
        val radius = trackHeight * 0.5f

        val trackAlpha = lerp(0x3D.toFloat(), 0x56.toFloat(), expandProgress).toInt()
        val fillAlpha = lerp(0xCC.toFloat(), 0xFF.toFloat(), expandProgress).toInt()
        val disabledScale = if (scrubbingEnabled) 1f else 0.45f

        trackPaint.color = Color.argb((trackAlpha * disabledScale).toInt(), 255, 255, 255)
        fillPaint.color = Color.argb((fillAlpha * disabledScale).toInt(), 255, 255, 255)

        trackRect.set(left, top, right, bottom)
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint)

        val fillWidth = (right - left) * fraction.coerceIn(0f, 1f)
        if (fillWidth > 0.5f) {
            canvas.save()
            clipPath.rewind()
            clipPath.addRoundRect(trackRect, radius, radius, android.graphics.Path.Direction.CW)
            canvas.clipPath(clipPath)
            fillRect.set(left, top, left + fillWidth, bottom)
            canvas.drawRect(fillRect, fillPaint)
            canvas.restore()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!scrubbingEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pointerDown = true
                isDragging = false
                downX = event.x
                downY = event.y
                dragStartX = event.x
                dragStartFraction = fraction
                parent?.requestDisallowInterceptTouchEvent(true)
                listener?.onTouchActiveChanged(true)
                animateExpand(1f, durationMs = 280L)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!pointerDown) return false
                val dx = event.x - downX
                val dy = event.y - downY
                if (!isDragging) {
                    if (abs(dx) >= touchSlop && abs(dx) >= abs(dy) * 0.7f) {
                        isDragging = true
                        dragStartX = event.x
                        dragStartFraction = fraction
                        listener?.onScrubStart(fraction)
                    } else {
                        return true
                    }
                }
                val usableWidth = (width - paddingLeft - paddingRight).coerceAtLeast(1).toFloat()
                val next = (dragStartFraction + (event.x - dragStartX) / usableWidth).coerceIn(0f, 1f)
                if (abs(next - fraction) >= 0.0005f) {
                    fraction = next
                    invalidate()
                    listener?.onScrubMove(fraction)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!pointerDown) return false
                val wasDragging = isDragging
                pointerDown = false
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                animateExpand(0f, durationMs = 220L)
                if (wasDragging) {
                    listener?.onScrubEnd(fraction)
                }
                listener?.onTouchActiveChanged(false)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelInteraction()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun cancelInteraction() {
        val wasDragging = isDragging
        val wasDown = pointerDown
        pointerDown = false
        isDragging = false
        parent?.requestDisallowInterceptTouchEvent(false)
        animateExpand(0f, durationMs = 200L)
        if (wasDragging) {
            listener?.onScrubCancel()
        }
        if (wasDown) {
            listener?.onTouchActiveChanged(false)
        }
    }

    private fun animateExpand(target: Float, durationMs: Long) {
        expandAnimator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            expandProgress = target
            invalidate()
            return
        }
        expandAnimator = ValueAnimator.ofFloat(expandProgress, target).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                expandProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        expandAnimator?.cancel()
        expandAnimator = null
        super.onDetachedFromWindow()
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}
