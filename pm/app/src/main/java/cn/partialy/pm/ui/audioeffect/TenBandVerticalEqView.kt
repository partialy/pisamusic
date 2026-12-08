package cn.partialy.pm.ui.audioeffect

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.audioeffect.model.PeqConfig
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 一屏 10 段垂直均衡器推子阵列（31 Hz – 16 kHz，±12 dB）：
 * - 顶部实时 dB 读数、0 dB 中位参考线、双向渐变填充轨道、15dp 圆帽滑块与底部频标；
 * - 垂直拖动按 0.5 dB 步进平滑调参并向父滚动容器请求拦截触摸；
 * - 双击任意频段列快速归零至 0 dB；绘制循环零对象分配。
 */
class TenBandVerticalEqView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val doubleTapTimeoutMs = ViewConfiguration.getDoubleTapTimeout().toLong()

    var gainStepDb: Double = 0.5
    var onBandGainChanged: ((bandIndex: Int, gainDb: Double) -> Unit)? = null
    var onBandReset: ((bandIndex: Int) -> Unit)? = null
    var onActiveBandChanged: ((bandIndex: Int) -> Unit)? = null
    var onDragFinished: ((bandIndex: Int) -> Unit)? = null

    private val gainsDb = DoubleArray(BAND_COUNT)
    private val bandLabels = PeqConfig.defaultBands().map { PeqCurveMath.formatHzShort(it.frequencyHz) }
    private var activeBand = -1
    private var downBand = -1
    private var downX = 0f
    private var downY = 0f
    private var movedBeyondSlop = false
    private var lastTapBand = -1
    private var lastTapTimeMs = 0L

    // 布局几何缓存
    private var trackTop = 0f
    private var trackBottom = 0f
    private var trackCenterY = 0f
    private var railHalfW = 2.25f * density
    private val rect = RectF()

    private val colorBrand = ContextCompat.getColor(context, R.color.settings_dsp_curve_main)
    private val colorDbMuted = ContextCompat.getColor(context, R.color.search_text_tertiary)
    private val colorHzLabel = ContextCompat.getColor(context, R.color.search_text_secondary)
    private val colorThumbFill = ContextCompat.getColor(context, R.color.settings_dsp_fader_thumb_fill)
    private val colorHalo = ContextCompat.getColor(context, R.color.settings_dsp_node_halo)
    private val colorGradStart = ContextCompat.getColor(context, R.color.settings_dsp_fader_grad_start)
    private val colorGradEnd = ContextCompat.getColor(context, R.color.settings_dsp_fader_grad_end)

    private val dbTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 9.5f * scaledDensity
        isFakeBoldText = true
    }

    private val hzTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 9.5f * scaledDensity
        isFakeBoldText = true
        color = colorHzLabel
    }

    private val zeroLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = ContextCompat.getColor(context, R.color.settings_dsp_zero_line)
    }

    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.settings_dsp_fader_rail)
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val thumbHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = colorHalo
    }

    private val thumbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = colorThumbFill
    }

    private val thumbStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        color = colorBrand
    }

    fun setGains(valuesDb: List<Double>) {
        var changed = false
        for (i in 0 until BAND_COUNT) {
            val next = (valuesDb.getOrNull(i) ?: 0.0).coerceIn(PeqCurveMath.GAIN_MIN_DB, PeqCurveMath.GAIN_MAX_DB)
            if (abs(gainsDb[i] - next) > 1e-4) {
                gainsDb[i] = next
                changed = true
            }
        }
        if (changed) invalidate()
    }

    fun getGain(bandIndex: Int): Double = gainsDb.getOrElse(bandIndex) { 0.0 }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val defaultHeightPx = (DEFAULT_HEIGHT_DP * density).roundToInt()
        val w = resolveSize(suggestedMinimumWidth, widthMeasureSpec)
        val h = resolveSize(defaultHeightPx, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val topArea = paddingTop + 22f * density
        val bottomArea = paddingBottom + 22f * density
        trackTop = topArea
        trackBottom = (h - bottomArea).coerceAtLeast(trackTop + 40f * density)
        trackCenterY = (trackTop + trackBottom) / 2f
        fillPaint.shader = LinearGradient(
            0f,
            trackTop,
            0f,
            trackBottom,
            colorGradStart,
            colorGradEnd,
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val contentW = (width - paddingLeft - paddingRight).toFloat()
        if (contentW <= 0f || trackBottom <= trackTop) return

        val colW = contentW / BAND_COUNT
        val trackH = trackBottom - trackTop
        val dbFm = dbTextPaint.fontMetrics
        val dbBaseline = paddingTop + 12f * density - (dbFm.ascent + dbFm.descent) / 2f
        val hzFm = hzTextPaint.fontMetrics
        val hzBaseline = height - paddingBottom - 9f * density - (hzFm.ascent + hzFm.descent) / 2f
        val zeroTickHalf = minOf(colW * 0.34f, 10f * density)

        for (i in 0 until BAND_COUNT) {
            val cx = paddingLeft + colW * (i + 0.5f)
            val db = gainsDb[i]
            val isActive = i == activeBand
            val nonZero = abs(db) >= 0.05

            // 1. 顶部 dB 读数
            dbTextPaint.color = if (isActive || nonZero) colorBrand else colorDbMuted
            canvas.drawText(formatCompactDb(db), cx, dbBaseline, dbTextPaint)

            // 2. 0 dB 参考线
            canvas.drawLine(cx - zeroTickHalf, trackCenterY, cx + zeroTickHalf, trackCenterY, zeroLinePaint)

            // 3. 垂直底轨
            rect.set(cx - railHalfW, trackTop, cx + railHalfW, trackBottom)
            canvas.drawRoundRect(rect, railHalfW, railHalfW, railPaint)

            // 4. 双向渐变填充
            val pct = ((PeqCurveMath.GAIN_MAX_DB - db) / (PeqCurveMath.GAIN_MAX_DB - PeqCurveMath.GAIN_MIN_DB))
                .toFloat()
                .coerceIn(0f, 1f)
            val thumbY = trackTop + pct * trackH
            if (nonZero) {
                val fillTop = minOf(trackCenterY, thumbY)
                val fillBottom = maxOf(trackCenterY, thumbY)
                rect.set(cx - railHalfW, fillTop, cx + railHalfW, fillBottom)
                canvas.drawRoundRect(rect, railHalfW, railHalfW, fillPaint)
            }

            // 5. 圆帽滑块
            val thumbRadius = (if (isActive) 8.8f else 7.2f) * density
            if (isActive) {
                canvas.drawCircle(cx, thumbY, 13.5f * density, thumbHaloPaint)
            }
            canvas.drawCircle(cx, thumbY, thumbRadius, thumbFillPaint)
            canvas.drawCircle(cx, thumbY, thumbRadius, thumbStrokePaint)

            // 6. 底部频标
            canvas.drawText(bandLabels[i], cx, hzBaseline, hzTextPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return super.onTouchEvent(event)
        val contentW = (width - paddingLeft - paddingRight).toFloat()
        if (contentW <= 0f || trackBottom <= trackTop) return super.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val idx = resolveBandIndex(event.x, contentW)
                downBand = idx
                downX = event.x
                downY = event.y
                movedBeyondSlop = false
                activeBand = idx
                parent?.requestDisallowInterceptTouchEvent(true)
                onActiveBandChanged?.invoke(idx)
                updateGainFromY(idx, event.y)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val idx = activeBand
                if (idx !in 0 until BAND_COUNT) return false
                if (!movedBeyondSlop && hypot(event.x - downX, event.y - downY) > touchSlop) {
                    movedBeyondSlop = true
                }
                updateGainFromY(idx, event.y)
                return true
            }

            MotionEvent.ACTION_UP -> {
                val idx = activeBand
                if (idx in 0 until BAND_COUNT) {
                    val now = SystemClock.uptimeMillis()
                    val isDoubleTap = !movedBeyondSlop &&
                        idx == downBand &&
                        idx == lastTapBand &&
                        (now - lastTapTimeMs) <= doubleTapTimeoutMs
                    if (isDoubleTap) {
                        lastTapBand = -1
                        lastTapTimeMs = 0L
                        gainsDb[idx] = 0.0
                        invalidate()
                        onBandGainChanged?.invoke(idx, 0.0)
                        onBandReset?.invoke(idx)
                    } else if (!movedBeyondSlop && idx == downBand) {
                        lastTapBand = idx
                        lastTapTimeMs = now
                    } else {
                        lastTapBand = -1
                    }
                    activeBand = -1
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onActiveBandChanged?.invoke(-1)
                    onDragFinished?.invoke(idx)
                    invalidate()
                    return true
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                val idx = activeBand
                if (idx in 0 until BAND_COUNT) {
                    activeBand = -1
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onActiveBandChanged?.invoke(-1)
                    onDragFinished?.invoke(idx)
                    invalidate()
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun resolveBandIndex(x: Float, contentW: Float): Int {
        val ratio = ((x - paddingLeft) / contentW).coerceIn(0f, 0.9999f)
        return (ratio * BAND_COUNT).toInt().coerceIn(0, BAND_COUNT - 1)
    }

    private fun updateGainFromY(idx: Int, y: Float) {
        val t = ((y - trackTop) / (trackBottom - trackTop)).coerceIn(0f, 1f).toDouble()
        val rawDb = PeqCurveMath.GAIN_MAX_DB - t * (PeqCurveMath.GAIN_MAX_DB - PeqCurveMath.GAIN_MIN_DB)
        val snapped = PeqCurveMath.snapGainDb(rawDb, step = gainStepDb)
        if (abs(gainsDb[idx] - snapped) > 1e-4) {
            gainsDb[idx] = snapped
            onBandGainChanged?.invoke(idx, snapped)
        }
        invalidate()
    }

    private fun formatCompactDb(db: Double): String {
        val rounded = (db * 10.0).roundToInt() / 10.0
        if (abs(rounded) < 0.05) return "0"
        val isWhole = abs(rounded - rounded.roundToInt()) < 0.05
        return if (isWhole) {
            val v = rounded.roundToInt()
            if (v > 0) "+$v" else "$v"
        } else {
            val formatted = String.format(Locale.US, "%.1f", abs(rounded))
            if (rounded > 0) "+$formatted" else "-$formatted"
        }
    }

    private companion object {
        const val BAND_COUNT = 10
        const val DEFAULT_HEIGHT_DP = 192f
    }
}
