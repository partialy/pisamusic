package cn.partialy.pm.ui.comment

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.sin

/**
 * 语音评论 5 根动态声波条。
 */
class CommentVoiceWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = context.resources.displayMetrics.density
    private val barWidth = 2.5f * density
    private val barGap = 2.5f * density
    private val maxBarHeight = 14f * density
    private val baseRatios = floatArrayOf(0.43f, 0.78f, 1.0f, 0.64f, 0.43f)
    private val phaseOffsets = floatArrayOf(0f, 0.18f, 0.36f, 0.54f, 0.72f)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var playing = false
    private var barColor = 0xFF7C828A.toInt()
    private var phase = 0f
    private var animator: ValueAnimator? = null

    fun setPlaying(isPlaying: Boolean, color: Int) {
        val colorChanged = barColor != color
        barColor = color
        if (playing == isPlaying) {
            if (colorChanged) invalidate()
            return
        }
        playing = isPlaying
        if (playing && isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()) {
            startAnim()
        } else {
            stopAnim()
        }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val totalW = (barWidth * baseRatios.size + barGap * (baseRatios.size - 1) + 0.5f).toInt()
        val totalH = (maxBarHeight + 0.5f).toInt()
        setMeasuredDimension(
            resolveSize(totalW + paddingLeft + paddingRight, widthMeasureSpec),
            resolveSize(totalH + paddingTop + paddingBottom, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val alpha = if (playing) 230 else 115
        paint.color = (barColor and 0x00FFFFFF) or (alpha shl 24)

        val contentHeight = (height - paddingTop - paddingBottom).toFloat().coerceAtLeast(1f)
        val centerY = paddingTop + contentHeight * 0.5f
        val radius = barWidth * 0.5f
        var x = paddingLeft.toFloat()

        for (i in baseRatios.indices) {
            val ratio = if (playing && ValueAnimator.areAnimatorsEnabled()) {
                val wave = 0.5f + 0.5f * sin(((phase + phaseOffsets[i]) * 2.0 * PI)).toFloat()
                0.42f + 0.58f * wave
            } else {
                baseRatios[i]
            }
            val barH = (maxBarHeight * ratio).coerceAtMost(contentHeight)
            val top = centerY - barH * 0.5f
            rect.set(x, top, x + barWidth, top + barH)
            canvas.drawRoundRect(rect, radius, radius, paint)
            x += barWidth + barGap
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (playing && ValueAnimator.areAnimatorsEnabled()) {
            startAnim()
        }
    }

    override fun onDetachedFromWindow() {
        stopAnim()
        super.onDetachedFromWindow()
    }

    private fun startAnim() {
        if (animator?.isRunning == true) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopAnim() {
        animator?.cancel()
        animator = null
        phase = 0f
    }
}
