package cn.partialy.pm.ui.player.theme.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View

/**
 * 拖动进度条时悬浮显示的时间气泡：
 * - 非交互、零无障碍重复播报（IMPORTANT_FOR_ACCESSIBILITY_NO）
 * - 水平坐标自动夹取在安全区内，避免滑到 0% / 100% 时被屏幕边缘裁切
 */
class ScrubBubbleOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xDC0C121E.toInt()
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x33FFFFFF
        style = Paint.Style.STROKE
        strokeWidth = density * 1f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            11f,
            resources.displayMetrics,
        )
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val pillRect = RectF()
    private val horizontalPad = density * 10f
    private val pillHeight = density * 24f
    private val edgeMargin = density * 12f
    private val anchorGap = density * 8f

    private var label: String = ""
    private var anchorCenterX: Float = 0f
    private var anchorTopY: Float = 0f
    private var showing: Boolean = false

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        alpha = 0f
        visibility = GONE
    }

    fun showOrUpdate(text: String, centerXInParent: Float, anchorTopYInParent: Float) {
        label = text
        anchorCenterX = centerXInParent
        anchorTopY = anchorTopYInParent
        if (!showing) {
            showing = true
            animate().cancel()
            visibility = VISIBLE
            if (ValueAnimator.areAnimatorsEnabled()) {
                alpha = 0f
                scaleX = 0.92f
                scaleY = 0.92f
                animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(130L).start()
            } else {
                alpha = 1f
                scaleX = 1f
                scaleY = 1f
            }
        }
        invalidate()
    }

    fun hide(immediate: Boolean = false) {
        if (!showing && visibility == GONE) return
        showing = false
        animate().cancel()
        if (immediate || !ValueAnimator.areAnimatorsEnabled()) {
            alpha = 0f
            visibility = GONE
            return
        }
        animate()
            .alpha(0f)
            .scaleX(0.92f)
            .scaleY(0.92f)
            .setDuration(120L)
            .withEndAction {
                if (!showing) visibility = GONE
            }
            .start()
    }

    override fun onDraw(canvas: Canvas) {
        if (label.isEmpty() || width <= 0 || height <= 0) return
        val textWidth = textPaint.measureText(label)
        val pillWidth = (textWidth + horizontalPad * 2f).coerceAtLeast(density * 46f)
        val halfW = pillWidth * 0.5f
        val minCenterX = (edgeMargin + halfW).coerceAtMost(width * 0.5f)
        val maxCenterX = (width - edgeMargin - halfW).coerceAtLeast(minCenterX)
        val clampedX = anchorCenterX.coerceIn(minCenterX, maxCenterX)

        val bottom = (anchorTopY - anchorGap).coerceIn(pillHeight + edgeMargin, height - edgeMargin)
        val top = bottom - pillHeight
        pillRect.set(clampedX - halfW, top, clampedX + halfW, bottom)

        val radius = pillHeight * 0.5f
        canvas.drawRoundRect(pillRect, radius, radius, bgPaint)
        canvas.drawRoundRect(pillRect, radius, radius, strokePaint)

        val fm = textPaint.fontMetrics
        val baseline = pillRect.centerY() - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText(label, clampedX, baseline, textPaint)
    }

    companion object {
        /**
         * 纯计算版本供 JVM 单测校验安全区夹取规则。
         */
        fun clampCenterX(
            requestedX: Float,
            pillWidth: Float,
            parentWidth: Float,
            edgeMargin: Float,
        ): Float {
            if (parentWidth <= 0f) return 0f
            val halfW = pillWidth.coerceAtLeast(0f) * 0.5f
            val minCenter = (edgeMargin + halfW).coerceAtMost(parentWidth * 0.5f)
            val maxCenter = (parentWidth - edgeMargin - halfW).coerceAtLeast(minCenter)
            return requestedX.coerceIn(minCenter, maxCenter)
        }
    }
}
