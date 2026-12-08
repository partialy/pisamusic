package cn.partialy.pm.ui.local.cloud

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import kotlin.math.abs

/**
 * 52dp 个人云盘容量环形进度视图（浅/深双主题自适应，支持系统动画开关）。
 */
class CloudCapacityRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val strokeWidthPx = 4.5f * density
    private val arcRect = RectF()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx
        color = ContextCompat.getColor(context, R.color.personal_cloud_ring_track)
    }

    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = strokeWidthPx
        color = ContextCompat.getColor(context, R.color.personal_cloud_ring_progress)
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 11f * resources.displayMetrics.scaledDensity
        isFakeBoldText = true
        color = ContextCompat.getColor(context, R.color.search_text_primary)
    }

    private var currentRatio = 0f
    private var targetRatio = 0f
    private var labelText = "—%"
    private var animator: ValueAnimator? = null

    fun setProgressColor(@ColorInt color: Int) {
        if (progressPaint.color != color) {
            progressPaint.color = color
            invalidate()
        }
    }

    fun setProgress(ratio: Float, label: String, animate: Boolean = true) {
        val clamped = ratio.coerceIn(0f, 1f)
        val labelChanged = labelText != label
        labelText = label
        if (abs(targetRatio - clamped) < 0.001f) {
            if (labelChanged) invalidate()
            return
        }
        targetRatio = clamped
        animator?.cancel()
        if (!animate || !ValueAnimator.areAnimatorsEnabled() || !isAttachedToWindow) {
            currentRatio = clamped
            invalidate()
            return
        }
        val start = currentRatio
        animator = ValueAnimator.ofFloat(start, clamped).apply {
            duration = 420L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                currentRatio = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val pad = strokeWidthPx / 2f + 1f
        arcRect.set(pad, pad, w - pad, h - pad)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (arcRect.isEmpty) return
        canvas.drawOval(arcRect, trackPaint)
        if (currentRatio > 0.001f) {
            canvas.drawArc(arcRect, -90f, currentRatio * 360f, false, progressPaint)
        }
        val fm = textPaint.fontMetrics
        val baseline = height / 2f - (fm.ascent + fm.descent) / 2f
        canvas.drawText(labelText, width / 2f, baseline, textPaint)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }
}
