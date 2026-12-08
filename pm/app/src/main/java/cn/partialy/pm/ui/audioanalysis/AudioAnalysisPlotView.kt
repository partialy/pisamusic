package cn.partialy.pm.ui.audioanalysis

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.audioanalysis.model.AudioAnalysisFrame
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Real PCM plots. No autonomous animation, allocations of drawing primitives or simulated data. */
internal class AudioAnalysisPlotView(context: Context, private val kind: Kind) : View(context) {
    enum class Kind { WAVEFORM, SPECTRUM, ENERGY, BEAT }
    enum class SpectrumMode { BARS, LINE, RING }
    var spectrumMode = SpectrumMode.BARS
        set(value) { field = value; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private val density = resources.displayMetrics.density
    private val brand = ContextCompat.getColor(context, R.color.search_brand)
    private val middle = ContextCompat.getColor(context, R.color.settings_tone_emerald_fg)
    private val high = ContextCompat.getColor(context, R.color.settings_tone_violet_fg)
    private val secondary = ContextCompat.getColor(context, R.color.search_text_secondary)
    private var frame = AudioAnalysisFrame.EMPTY
    private var beat = 0f

    fun render(value: AudioAnalysisFrame, beatPulse: Float = 0f) {
        if (frame === value && beat == beatPulse) return
        frame = value
        beat = beatPulse
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val pad = 8 * density
        paint.color = secondary
        paint.alpha = 30
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        if (kind == Kind.WAVEFORM) canvas.drawLine(pad, h / 2, w - pad, h / 2, paint)
        if (!frame.isValid) return
        paint.alpha = 255
        paint.color = brand
        paint.strokeWidth = 1.5f * density
        paint.strokeCap = Paint.Cap.ROUND
        when (kind) {
            Kind.WAVEFORM -> {
                val n = frame.waveformSize
                if (n < 2) return
                path.rewind()
                for (i in 0 until n) {
                    val x = pad + (w - 2 * pad) * i / (n - 1)
                    val y = h / 2 - frame.waveformAt(i) * (h / 2 - pad)
                    if (i == 0) path.moveTo(x,y) else path.lineTo(x,y)
                }
                canvas.drawPath(path,paint)
            }
            Kind.SPECTRUM -> {
                val n = frame.spectrumSize
                if (n < 2) return
                when (spectrumMode) {
                    SpectrumMode.BARS -> {
                        val stride = (w - pad * 2) / n
                        paint.style = Paint.Style.FILL
                        for (i in 0 until n) {
                            val value = frame.spectrumAt(i)
                            val x = pad + i * stride
                            paint.color = bandColor(i, n)
                            rect.set(x,h-pad-value*(h-pad*2),x+stride*.72f,h-pad)
                            canvas.drawRoundRect(rect,density,density,paint)
                        }
                    }
                    SpectrumMode.LINE -> {
                        path.rewind()
                        for (i in 0 until n) {
                            val x = pad + (w-pad*2)*i/(n-1)
                            val y = h-pad-frame.spectrumAt(i)*(h-pad*2)
                            if(i==0) path.moveTo(x,y) else path.lineTo(x,y)
                        }
                        canvas.drawPath(path,paint)
                    }
                    SpectrumMode.RING -> {
                        val radius = minOf(w,h)*.27f
                        val reach = minOf(w,h)*.19f
                        for(i in 0 until n) {
                            val a = 2*PI*i/n-PI/2
                            val x = cos(a).toFloat()
                            val y = sin(a).toFloat()
                            val end = radius + reach*frame.spectrumAt(i)
                            paint.color = bandColor(i,n)
                            canvas.drawLine(w/2+x*radius,h/2+y*radius,w/2+x*end,h/2+y*end,paint)
                        }
                    }
                }
            }
            Kind.ENERGY -> {
                val row = h / 3
                paint.style = Paint.Style.FILL
                for(i in 0..2) {
                    val value = when(i) { 0 -> frame.low; 1 -> frame.middle; else -> frame.high }
                    paint.color = bandColor(i,3)
                    val y = i*row+row*.3f
                    paint.alpha=35
                    rect.set(pad,y,w-pad,y+row*.38f)
                    canvas.drawRoundRect(rect,4*density,4*density,paint)
                    paint.alpha=255
                    rect.right=pad+(w-2*pad)*value
                    canvas.drawRoundRect(rect,4*density,4*density,paint)
                }
            }
            Kind.BEAT -> {
                val r = minOf(w,h)*.28f
                paint.style = Paint.Style.STROKE
                paint.alpha = (70+beat*185).toInt().coerceIn(0,255)
                paint.strokeWidth = (1.5f+beat*2f)*density
                canvas.drawCircle(w/2,h/2,r*(1+beat*.28f),paint)
                frame.beatPhase?.let { phase ->
                    paint.alpha=255
                    rect.set(w/2-r,h/2-r,w/2+r,h/2+r)
                    canvas.drawArc(rect,-90f,phase*360f,false,paint)
                }
                paint.style=Paint.Style.FILL
                paint.alpha=(35+beat*185).toInt().coerceIn(0,255)
                canvas.drawCircle(w/2,h/2,r*.44f,paint)
            }
        }
    }

    private fun bandColor(index: Int, size: Int): Int =
        if (index*3 < size) brand else if (index*3 < size*2) middle else high
}
