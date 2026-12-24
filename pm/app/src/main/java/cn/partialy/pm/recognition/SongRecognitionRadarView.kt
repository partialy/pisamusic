package cn.partialy.pm.recognition

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 听歌识曲声波脉冲雷达 View：
 * - 待机态：2 层舒缓扩散波纹环；
 * - 识别态：3 层加速扩散波纹环 + 36 根随麦克风实时音量平滑跳动的环形频谱柱。
 */
class SongRecognitionRadarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr), Choreographer.FrameCallback {

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private var brandColor: Int = ContextCompat.getColor(context, R.color.search_brand)
    private var listening: Boolean = false
    private var running: Boolean = false
    private var targetAmplitude: Float = 0f
    private var smoothedAmplitude: Float = 0f
    private var startTimeMs: Long = SystemClock.uptimeMillis()

    fun setListening(active: Boolean) {
        if (listening == active) return
        listening = active
        if (!active) targetAmplitude = 0f
        invalidate()
    }

    fun updateAmplitude(amplitude: Float) {
        targetAmplitude = amplitude.coerceIn(0f, 1f)
    }

    fun startAnimation() {
        if (running) return
        running = true
        brandColor = ContextCompat.getColor(context, R.color.search_brand)
        startTimeMs = SystemClock.uptimeMillis()
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun stopAnimation() {
        if (!running) return
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnimation()
    }

    override fun onDetachedFromWindow() {
        stopAnimation()
        super.onDetachedFromWindow()
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        smoothedAmplitude += (targetAmplitude - smoothedAmplitude) * 0.22f
        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f
        val cy = h * 0.5f
        val maxR = min(w, h) * 0.48f
        val orbR = maxR * 0.44f
        val density = resources.displayMetrics.density
        val elapsedSec = (SystemClock.uptimeMillis() - startTimeMs) / 1000f

        val r = (brandColor shr 16) and 0xFF
        val g = (brandColor shr 8) and 0xFF
        val b = brandColor and 0xFF

        val ringCount = if (listening) 3 else 2
        val speed = if (listening) 0.55f else 0.22f
        ringPaint.strokeWidth = (if (listening) 2.2f else 1.5f) * density
        for (i in 0 until ringCount) {
            val phase = (elapsedSec * speed + i.toFloat() / ringCount) % 1f
            val radius = orbR + phase * (maxR - orbR)
            val alpha = ((1f - phase) * (if (listening) 0.36f else 0.16f) * 255f).toInt().coerceIn(0, 255)
            ringPaint.setARGB(alpha, r, g, b)
            canvas.drawCircle(cx, cy, radius, ringPaint)
        }

        if (listening) {
            val barCount = 36
            val baseInner = orbR + 7f * density
            val maxBarLen = (maxR - baseInner) * 0.56f
            barPaint.strokeWidth = 2.6f * density
            val ampBoost = 0.35f + smoothedAmplitude * 0.95f
            for (i in 0 until barCount) {
                val angle = (i.toFloat() / barCount) * (Math.PI * 2.0) + elapsedSec * 0.45
                val wave = sin(elapsedSec * 7.0 + i * 0.9) * 0.5 + cos(elapsedSec * 4.2 - i * 0.5) * 0.5
                val len = (5f * density) + abs(wave).toFloat() * maxBarLen * ampBoost
                val cosA = cos(angle).toFloat()
                val sinA = sin(angle).toFloat()
                val alpha = (110 + (smoothedAmplitude * 90f).toInt()).coerceIn(90, 210)
                barPaint.setARGB(alpha, r, g, b)
                canvas.drawLine(
                    cx + cosA * baseInner,
                    cy + sinA * baseInner,
                    cx + cosA * (baseInner + len),
                    cy + sinA * (baseInner + len),
                    barPaint,
                )
            }
        }
    }
}
