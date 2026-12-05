package cn.partialy.pm.ui.local

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import cn.partialy.pm.R

class LocalMusicRadarView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val brand = ContextCompat.getColor(context, R.color.blue_selected)
    private val icon = ContextCompat.getDrawable(context, R.drawable.ic_music_purple_24)?.mutate()?.apply { setTint(brand) }
    private var sweep: SweepGradient? = null
    private var scanning = false
    private var aggregatedVisible = false
    private var turn = 0f
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2_400
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            turn = it.animatedValue as Float
            invalidate()
        }
    }

    fun setScanning(value: Boolean) {
        scanning = value
        updateAnimation()
        invalidate()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        aggregatedVisible = isVisible
        updateAnimation()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    private fun updateAnimation() {
        if (scanning && aggregatedVisible && isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()) {
            if (!animator.isStarted) animator.start()
        } else animator.cancel()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val x = w / 2f
        val y = h / 2f
        sweep = SweepGradient(x, y, intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, ColorUtils.setAlphaComponent(brand, 88)),
            floatArrayOf(0f, 0.75f, 1f))
        val iconHalf = (minOf(w, h) * 0.092f).toInt()
        icon?.setBounds(x.toInt() - iconHalf, y.toInt() - iconHalf, x.toInt() + iconHalf, y.toInt() + iconHalf)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val x = width / 2f
        val y = height / 2f
        val radius = minOf(x, y) * 0.92f
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(brand, 12)
        canvas.drawCircle(x, y, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = resources.displayMetrics.density
        paint.color = ColorUtils.setAlphaComponent(brand, 48)
        canvas.drawCircle(x, y, radius, paint)
        canvas.drawCircle(x, y, radius * 0.76f, paint)
        canvas.drawCircle(x, y, radius * 0.52f, paint)
        if (scanning) {
            paint.color = ColorUtils.setAlphaComponent(brand, ((1f - turn) * 95).toInt())
            canvas.drawCircle(x, y, radius * (0.36f + turn * 0.64f), paint)
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            paint.shader = sweep
            canvas.save()
            canvas.rotate(turn * 360f, x, y)
            canvas.drawCircle(x, y, radius, paint)
            canvas.restore()
            paint.shader = null
        }
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(brand, 32)
        canvas.drawCircle(x, y, radius * 0.34f, paint)
        icon?.draw(canvas)
    }
}
