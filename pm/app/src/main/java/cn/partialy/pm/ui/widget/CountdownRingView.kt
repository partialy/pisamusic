package cn.partialy.pm.ui.widget

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import cn.partialy.pm.R

/**
 * 丝滑线性环形倒计时跑马灯视图（用于悬浮导航栏 5 秒自动收起读条）。
 * 采用严格线性 ValueAnimator(0f..1f) + Canvas.drawArc，在 60/120/144Hz 刷新率下连续平滑推进，跑满触发收起回调。
 */
class CountdownRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val strokePx = 2.3f * density
    private val ringBounds = RectF()

    private var primaryColor: Int = ContextCompat.getColor(context, R.color.mini_player_accent_primary)
    private var lightColor: Int = ContextCompat.getColor(context, R.color.mini_player_accent_light)
    private var trackColor: Int = ContextCompat.getColor(context, R.color.mini_player_ring_track)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
        color = trackColor
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = strokePx
    }

    private var animator: ValueAnimator? = null
    private var progress: Float = 0f
    private var completionCallback: (() -> Unit)? = null
    private var cancelledByCaller: Boolean = false

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setAccentColors(
        @ColorInt primary: Int,
        @ColorInt light: Int,
        isNightMode: Boolean = isNightTheme(),
    ) {
        val nextTrack = if (isNightMode) {
            ColorUtils.setAlphaComponent(light, 56)
        } else {
            ColorUtils.setAlphaComponent(primary, 41)
        }
        if (primaryColor == primary && lightColor == light && trackColor == nextTrack) return
        primaryColor = primary
        lightColor = light
        trackColor = nextTrack
        trackPaint.color = trackColor
        rebuildShader()
        invalidate()
    }

    /** 启动从 0% -> 100% 的严格线性环形跑马灯；跑满后执行 [onFinished]。 */
    fun startCountdown(durationMs: Long = DEFAULT_DURATION_MS, onFinished: (() -> Unit)? = null) {
        cancelCountdown()
        completionCallback = onFinished
        progress = 0f
        invalidate()

        if (!ValueAnimator.areAnimatorsEnabled()) {
            val finishRunnable = Runnable {
                if (!cancelledByCaller) {
                    progress = 1f
                    invalidate()
                    val cb = completionCallback
                    completionCallback = null
                    cb?.invoke()
                }
            }
            cancelledByCaller = false
            tag = finishRunnable
            postDelayed(finishRunnable, durationMs.coerceAtLeast(100L))
            return
        }

        cancelledByCaller = false
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs.coerceAtLeast(100L)
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                progress = (anim.animatedValue as Float).coerceIn(0f, 1f)
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelledByCaller = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (animator === animation) {
                        animator = null
                    }
                    if (!cancelledByCaller) {
                        progress = 1f
                        invalidate()
                        val cb = completionCallback
                        completionCallback = null
                        cb?.invoke()
                    }
                }
            })
            start()
        }
    }

    /** 仅设置静态进度（用于单元测试或同步进度）。 */
    fun setProgress(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        if (progress == clamped) return
        progress = clamped
        invalidate()
    }

    fun cancelCountdown() {
        cancelledByCaller = true
        completionCallback = null
        (tag as? Runnable)?.let {
            removeCallbacks(it)
            tag = null
        }
        animator?.cancel()
        animator = null
        if (progress != 0f) {
            progress = 0f
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        cancelCountdown()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val inset = strokePx * 0.5f + 0.5f * density
        ringBounds.set(
            inset,
            inset,
            (w - inset).coerceAtLeast(inset + 1f),
            (h - inset).coerceAtLeast(inset + 1f),
        )
        rebuildShader()
    }

    override fun onDraw(canvas: Canvas) {
        if (ringBounds.isEmpty) return
        val cx = ringBounds.centerX()
        val cy = ringBounds.centerY()
        val radius = minOf(ringBounds.width(), ringBounds.height()) * 0.5f
        if (radius <= 0f) return

        canvas.drawCircle(cx, cy, radius, trackPaint)
        if (progress > 0.001f) {
            canvas.drawArc(ringBounds, -90f, 360f * progress, false, progressPaint)
        }
    }

    private fun rebuildShader() {
        if (ringBounds.isEmpty) return
        val cx = ringBounds.centerX()
        progressPaint.shader = LinearGradient(
            cx,
            ringBounds.top,
            cx,
            ringBounds.bottom,
            lightColor,
            primaryColor,
            Shader.TileMode.CLAMP,
        )
    }

    private fun isNightTheme(): Boolean {
        val uiMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return uiMode == Configuration.UI_MODE_NIGHT_YES
    }

    companion object {
        const val DEFAULT_DURATION_MS = 5000L
    }
}
