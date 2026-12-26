package cn.partialy.pm.ui.widget.coverflow

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.roundToInt

/**
 * 底部动态胶囊进度指示器：
 * - itemCount <= 1 时自动隐藏；
 * - itemCount <= 12 时绘制圆点 + 22dp 选中胶囊与自动滚动填充进度条，支持点击圆点跳页；
 * - itemCount > 12 时自动切换为紧凑计数胶囊（如 `3 / 24`），防止小屏溢出。
 */
internal class PmCoverFlowIndicatorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var onDotClick: ((Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val dotSizePx = 6f * density
    private val activeWidthPx = 22f * density
    private val dotGapPx = 6f * density
    private val cornerRadiusPx = dotSizePx * 0.5f

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val counterBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val counterTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val dotRect = RectF()
    private val fillRect = RectF()
    private val hitCenters = ArrayList<Float>(MAX_DOT_COUNT)

    private var itemCount = 0
    private var activeIndex = 0
    private var previousIndex = 0
    private var transitionFraction = 1f
    private var fillProgress = 1f
    private var transitionAnimator: ValueAnimator? = null

    private var gradientStart = 0xFF2563EB.toInt()
    private var gradientEnd = 0xFF38BDF8.toInt()
    private var fillShaderLeft = Float.NaN
    private var fillShaderRight = Float.NaN

    init {
        refreshThemeColors()
    }

    fun updateState(count: Int, index: Int, animate: Boolean) {
        val safeCount = count.coerceAtLeast(0)
        val safeIndex = if (safeCount > 0) index.coerceIn(0, safeCount - 1) else 0
        val countChanged = safeCount != itemCount
        val indexChanged = safeIndex != activeIndex
        itemCount = safeCount
        visibility = if (safeCount <= 1) GONE else VISIBLE

        if (countChanged || !indexChanged) {
            previousIndex = safeIndex
            activeIndex = safeIndex
            transitionFraction = 1f
            transitionAnimator?.cancel()
            transitionAnimator = null
            invalidate()
            return
        }

        previousIndex = activeIndex
        activeIndex = safeIndex
        if (!animate || !ValueAnimator.areAnimatorsEnabled() || safeCount > MAX_DOT_COUNT) {
            transitionFraction = 1f
            invalidate()
            return
        }

        transitionAnimator?.cancel()
        transitionFraction = 0f
        transitionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = TRANSITION_DURATION_MS
            interpolator = DecelerateInterpolator(2.2f)
            addUpdateListener {
                transitionFraction = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun setProgress(progress: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        if (fillProgress == clamped) return
        fillProgress = clamped
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = (16f * density).roundToInt()
        val w = resolveSize(MeasureSpec.getSize(widthMeasureSpec), widthMeasureSpec)
        val h = resolveSize(desiredH, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshThemeColors()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        transitionAnimator?.cancel()
        transitionAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (itemCount <= 1) return

        val cy = height * 0.5f
        if (itemCount > MAX_DOT_COUNT) {
            drawCounterPill(canvas, cy)
            return
        }

        hitCenters.clear()
        val totalDotsW = (itemCount - 1) * dotSizePx + activeWidthPx + (itemCount - 1) * dotGapPx
        var cursorX = (width - totalDotsW) * 0.5f
        val top = cy - dotSizePx * 0.5f
        val bottom = cy + dotSizePx * 0.5f

        for (i in 0 until itemCount) {
            val w = when {
                i == activeIndex -> dotSizePx + (activeWidthPx - dotSizePx) * transitionFraction
                i == previousIndex && transitionFraction < 1f -> activeWidthPx - (activeWidthPx - dotSizePx) * transitionFraction
                else -> dotSizePx
            }
            dotRect.set(cursorX, top, cursorX + w, bottom)
            hitCenters.add(dotRect.centerX())
            canvas.drawRoundRect(dotRect, cornerRadiusPx, cornerRadiusPx, trackPaint)

            if (i == activeIndex && fillProgress > 0.01f) {
                val fillW = (w * fillProgress).coerceAtLeast(dotSizePx * fillProgress.coerceAtMost(1f))
                fillRect.set(cursorX, top, (cursorX + fillW).coerceAtMost(cursorX + w), bottom)
                ensureFillShader(cursorX, cursorX + w)
                canvas.drawRoundRect(fillRect, cornerRadiusPx, cornerRadiusPx, fillPaint)
            }
            cursorX += w + dotGapPx
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (itemCount !in 2..MAX_DOT_COUNT || onDotClick == null) return false
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            var nearestIdx = -1
            var nearestDist = Float.MAX_VALUE
            val touchX = event.x
            for (i in hitCenters.indices) {
                val dist = kotlin.math.abs(touchX - hitCenters[i])
                if (dist < nearestDist) {
                    nearestDist = dist
                    nearestIdx = i
                }
            }
            if (nearestIdx in 0 until itemCount && nearestDist <= 18f * density) {
                onDotClick?.invoke(nearestIdx)
                return true
            }
        }
        return event.actionMasked == MotionEvent.ACTION_DOWN
    }

    private fun drawCounterPill(canvas: Canvas, cy: Float) {
        val text = "${activeIndex + 1} / $itemCount"
        val textW = counterTextPaint.measureText(text)
        val pillW = textW + 18f * density
        val pillH = 16f * density
        val left = (width - pillW) * 0.5f
        val top = cy - pillH * 0.5f
        dotRect.set(left, top, left + pillW, top + pillH)
        canvas.drawRoundRect(dotRect, pillH * 0.5f, pillH * 0.5f, counterBgPaint)
        val baseline = cy - (counterTextPaint.descent() + counterTextPaint.ascent()) * 0.5f
        canvas.drawText(text, width * 0.5f, baseline, counterTextPaint)
    }

    private fun ensureFillShader(left: Float, right: Float) {
        if (fillShaderLeft == left && fillShaderRight == right && fillPaint.shader != null) return
        fillShaderLeft = left
        fillShaderRight = right
        fillPaint.shader = LinearGradient(
            left,
            0f,
            right.coerceAtLeast(left + 1f),
            0f,
            gradientStart,
            gradientEnd,
            Shader.TileMode.CLAMP,
        )
    }

    private fun refreshThemeColors() {
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        if (isNight) {
            trackPaint.color = 0x38FFFFFF
            gradientStart = 0xFFE2B35D.toInt()
            gradientEnd = 0xFFF5D896.toInt()
            counterBgPaint.color = 0x2EFFFFFF
            counterTextPaint.color = Color.argb(230, 243, 244, 248)
        } else {
            trackPaint.color = 0x5C94A3B8
            gradientStart = 0xFF2563EB.toInt()
            gradientEnd = 0xFF38BDF8.toInt()
            counterBgPaint.color = 0x2494A3B8
            counterTextPaint.color = 0xFF334155.toInt()
        }
        fillShaderLeft = Float.NaN
        fillShaderRight = Float.NaN
    }

    companion object {
        private const val MAX_DOT_COUNT = 12
        private const val TRANSITION_DURATION_MS = 240L
    }
}
