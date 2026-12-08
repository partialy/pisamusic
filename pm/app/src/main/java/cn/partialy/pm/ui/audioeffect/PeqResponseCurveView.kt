package cn.partialy.pm.ui.audioeffect

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.audioeffect.model.DspConfig
import cn.partialy.pm.audioeffect.model.PeqBand
import kotlin.math.hypot

/**
 * DSP V2 可复用实时复频响曲线自定义 View：
 * - 支持音效首页紧凑预览模式（`compact = true`）、基础调音展示模式与 PEQ 交互拖拽模式（`interactive = true`）；
 * - 内置 20Hz–20kHz 对数网格、0dB 虚线、总体响应柔光渐变面积、选中频段紫虚线响应与 10 个可拖拽节点；
 * - 绘制循环零对象分配，拖动节点时自动向父滚动容器请求拦截触摸事件。
 */
class PeqResponseCurveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity

    var compact: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            rebuildLayoutMetrics()
            invalidate()
        }

    var interactive: Boolean = false
    var showNodes: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    var showSelectedBandCurve: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            recomputeCurves()
            invalidate()
        }
    var includeTone: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            recomputeCurves()
            invalidate()
        }

    var onBandSelected: ((bandIndex: Int) -> Unit)? = null
    var onBandDragged: ((bandIndex: Int, frequencyHz: Double, gainDb: Double) -> Unit)? = null
    var onBandDragFinished: ((bandIndex: Int) -> Unit)? = null
    var onPeakDbChanged: ((peakDb: Double) -> Unit)? = null

    private var dspConfig: DspConfig = DspConfig()
    private var bypass: Boolean = false
    private var selectedBand: Int = -1
    private var draggingBand: Int = -1

    private var curveSample = PeqCurveMath.sampleCurve(emptyList())
    private var singleBandDbs: DoubleArray? = null

    // 绘图区域几何缓存
    private var padL = 0f
    private var padR = 0f
    private var padT = 0f
    private var padB = 0f
    private var plotW = 0f
    private var plotH = 0f
    private val nodeXs = FloatArray(10)
    private val nodeYs = FloatArray(10)

    // 复用绘制工具（零 onDraw 分配）
    private val mainPath = Path()
    private val areaPath = Path()
    private val singlePath = Path()
    private val zeroDash = DashPathEffect(floatArrayOf(3f * density, 3f * density), 0f)
    private val singleDash = DashPathEffect(floatArrayOf(4f * density, 3f * density), 0f)

    private val colorMain = ContextCompat.getColor(context, R.color.settings_dsp_curve_main)
    private val colorBypass = ContextCompat.getColor(context, R.color.settings_dsp_curve_bypass)
    private val colorAreaTop = ContextCompat.getColor(context, R.color.settings_dsp_curve_area_top)
    private val colorAreaMid = ContextCompat.getColor(context, R.color.settings_dsp_curve_area_mid)
    private val colorAreaBottom = ContextCompat.getColor(context, R.color.settings_dsp_curve_area_bottom)
    private val colorNodeFill = ContextCompat.getColor(context, R.color.settings_dsp_node_fill)
    private val colorNodeDisabledFill = ContextCompat.getColor(context, R.color.settings_dsp_node_disabled_fill)
    private val colorNodeDisabledStroke = ContextCompat.getColor(context, R.color.settings_dsp_node_disabled_stroke)
    private val colorNodeHalo = ContextCompat.getColor(context, R.color.settings_dsp_node_halo)

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = ContextCompat.getColor(context, R.color.settings_dsp_grid)
    }

    private val zeroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = ContextCompat.getColor(context, R.color.settings_dsp_zero_line)
        pathEffect = zeroDash
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9.5f * scaledDensity
        isFakeBoldText = true
        color = ContextCompat.getColor(context, R.color.settings_dsp_label)
    }

    private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val singleCurvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = ContextCompat.getColor(context, R.color.settings_dsp_curve_single)
        pathEffect = singleDash
    }

    private val mainCurvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val nodeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val nodeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    private val nodeIndexPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 8.5f * scaledDensity
        isFakeBoldText = true
        color = ContextCompat.getColor(context, R.color.settings_dsp_node_text_selected)
    }

    val currentPeakDb: Double
        get() = if (bypass) 0.0 else curveSample.peakDb

    fun setState(
        config: DspConfig,
        bypass: Boolean = false,
        selectedBand: Int = this.selectedBand,
    ): Double {
        this.dspConfig = config
        this.bypass = bypass
        this.selectedBand = selectedBand
        recomputeCurves()
        invalidate()
        val peak = currentPeakDb
        onPeakDbChanged?.invoke(peak)
        return peak
    }

    private fun recomputeCurves() {
        if (bypass) {
            curveSample = PeqCurveMath.sampleCurve(emptyList())
            singleBandDbs = null
            return
        }
        val coeffs = PeqCurveMath.buildCoefficients(dspConfig, includeTone = includeTone)
        curveSample = PeqCurveMath.sampleCurve(coeffs)
        singleBandDbs = if (showSelectedBandCurve && selectedBand in dspConfig.peq.bands.indices) {
            val band = dspConfig.peq.bands[selectedBand]
            if (band.enabled) PeqCurveMath.sampleSingleBand(band) else null
        } else {
            null
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildLayoutMetrics()
    }

    private fun rebuildLayoutMetrics() {
        padL = (if (compact) 10f else 28f) * density
        padR = (if (compact) 10f else 12f) * density
        padT = (if (compact) 10f else 14f) * density
        padB = (if (compact) 18f else 22f) * density
        plotW = (width - padL - padR).coerceAtLeast(1f)
        plotH = (height - padT - padB).coerceAtLeast(1f)
        areaPaint.shader = LinearGradient(
            0f,
            padT,
            0f,
            padT + plotH,
            intArrayOf(colorAreaTop, colorAreaMid, colorAreaBottom),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0 || plotW <= 1f || plotH <= 1f) return

        val zeroY = dbToY(0.0)
        drawGrid(canvas, zeroY)
        drawSingleBandCurve(canvas)
        drawMainCurve(canvas, zeroY)
        if (showNodes) {
            drawNodes(canvas)
        }
    }

    private fun drawGrid(canvas: Canvas, zeroY: Float) {
        val freqTicks = if (compact) COMPACT_FREQ_TICKS else FULL_FREQ_TICKS
        labelPaint.textAlign = Paint.Align.CENTER
        val fm = labelPaint.fontMetrics
        val xLabelY = padT + plotH + 4f * density - fm.ascent
        for (tick in freqTicks) {
            val x = hzToX(tick.first)
            canvas.drawLine(x, padT, x, padT + plotH, gridPaint)
            canvas.drawText(tick.second, x, xLabelY, labelPaint)
        }

        val dbTicks = if (compact) COMPACT_DB_TICKS else FULL_DB_TICKS
        labelPaint.textAlign = Paint.Align.RIGHT
        val yLabelOffset = -(fm.ascent + fm.descent) / 2f
        for (db in dbTicks) {
            val y = dbToY(db.toDouble())
            canvas.drawLine(padL, y, padL + plotW, y, if (db == 0) zeroPaint else gridPaint)
            if (!compact && (db == 12 || db == 0 || db == -12)) {
                val text = if (db > 0) "+$db" else "$db"
                canvas.drawText(text, padL - 5f * density, y + yLabelOffset, labelPaint)
            }
        }
    }

    private fun drawSingleBandCurve(canvas: Canvas) {
        val single = singleBandDbs ?: return
        if (bypass) return
        val xs = curveSample.normalizedXs
        if (xs.size != single.size || xs.isEmpty()) return
        singlePath.reset()
        for (i in xs.indices) {
            val x = padL + xs[i] * plotW
            val y = dbToY(single[i])
            if (i == 0) singlePath.moveTo(x, y) else singlePath.lineTo(x, y)
        }
        canvas.drawPath(singlePath, singleCurvePaint)
    }

    private fun drawMainCurve(canvas: Canvas, zeroY: Float) {
        val xs = curveSample.normalizedXs
        val dbs = curveSample.gainDbs
        if (xs.isEmpty()) return

        mainPath.reset()
        areaPath.reset()
        val firstX = padL + xs[0] * plotW
        areaPath.moveTo(firstX, zeroY)
        for (i in xs.indices) {
            val x = padL + xs[i] * plotW
            val y = dbToY(if (bypass) 0.0 else dbs[i])
            if (i == 0) mainPath.moveTo(x, y) else mainPath.lineTo(x, y)
            areaPath.lineTo(x, y)
        }
        val lastX = padL + xs[xs.lastIndex] * plotW
        areaPath.lineTo(lastX, zeroY)
        areaPath.close()

        if (!bypass) {
            canvas.drawPath(areaPath, areaPaint)
        }
        mainCurvePaint.color = if (bypass) colorBypass else colorMain
        mainCurvePaint.strokeWidth = (if (compact) 2.2f else 2.5f) * density
        canvas.drawPath(mainPath, mainCurvePaint)
    }

    private fun drawNodes(canvas: Canvas) {
        val bands = dspConfig.peq.bands
        val strokeActive = if (bypass) colorBypass else colorMain
        val indexFm = nodeIndexPaint.fontMetrics
        val indexBaselineShift = -(indexFm.ascent + indexFm.descent) / 2f

        for (i in bands.indices.take(nodeXs.size)) {
            val band: PeqBand = bands[i]
            val x = hzToX(band.frequencyHz)
            val y = dbToY(if (bypass) 0.0 else band.gainDb)
            nodeXs[i] = x
            nodeYs[i] = y

            val isSelected = i == selectedBand
            val active = band.enabled && !bypass

            if (isSelected) {
                nodeFillPaint.color = colorNodeHalo
                canvas.drawCircle(x, y, 12f * density, nodeFillPaint)
            }

            val radius = when {
                isSelected -> 7.5f * density
                compact -> 3.2f * density
                else -> 4.8f * density
            }
            nodeFillPaint.color = when {
                !active -> colorNodeDisabledFill
                isSelected -> colorMain
                else -> colorNodeFill
            }
            canvas.drawCircle(x, y, radius, nodeFillPaint)

            nodeStrokePaint.strokeWidth = (if (isSelected) 2f else 1.6f) * density
            nodeStrokePaint.color = if (active) strokeActive else colorNodeDisabledStroke
            canvas.drawCircle(x, y, radius, nodeStrokePaint)

            if (isSelected && !compact) {
                canvas.drawText((i + 1).toString(), x, y + indexBaselineShift, nodeIndexPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interactive || !isEnabled || plotW <= 1f || plotH <= 1f) {
            return super.onTouchEvent(event)
        }
        val bands = dspConfig.peq.bands
        if (bands.isEmpty()) return super.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hitRadiusPx = 26f * density
                var nearest = -1
                var bestDist = hitRadiusPx
                val count = minOf(bands.size, nodeXs.size)
                for (i in 0 until count) {
                    val d = hypot(nodeXs[i] - event.x, nodeYs[i] - event.y)
                    if (d < bestDist) {
                        bestDist = d
                        nearest = i
                    }
                }
                if (nearest >= 0) {
                    draggingBand = nearest
                    selectedBand = nearest
                    parent?.requestDisallowInterceptTouchEvent(true)
                    recomputeCurves()
                    invalidate()
                    onBandSelected?.invoke(nearest)
                    return true
                }
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                val idx = draggingBand
                if (idx < 0 || idx >= bands.size) return false
                val normX = ((event.x - padL) / plotW).coerceIn(0f, 1f)
                val normY = ((event.y - padT) / plotH).coerceIn(0f, 1f)
                val bounds = PeqCurveMath.bandFrequencyBounds(idx)
                val nextHz = PeqCurveMath.normalizedToHz(normX).coerceIn(bounds.start, bounds.endInclusive)
                val nextDb = PeqCurveMath.snapGainDb(PeqCurveMath.normalizedYToDb(normY), step = 0.1)

                // 本地立即重绘预览，回调交给宿主写入 AudioEffectsManager
                val updatedBands = bands.mapIndexed { i, b ->
                    if (i == idx) b.copy(enabled = true, frequencyHz = nextHz, gainDb = nextDb) else b
                }
                dspConfig = dspConfig.copy(peq = dspConfig.peq.copy(bands = updatedBands))
                recomputeCurves()
                invalidate()
                onPeakDbChanged?.invoke(currentPeakDb)
                onBandDragged?.invoke(idx, nextHz, nextDb)
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val idx = draggingBand
                if (idx >= 0) {
                    draggingBand = -1
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onBandDragFinished?.invoke(idx)
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun hzToX(hz: Double): Float = padL + PeqCurveMath.hzToNormalized(hz) * plotW

    private fun dbToY(db: Double): Float = padT + PeqCurveMath.dbToNormalizedY(db) * plotH

    private companion object {
        val COMPACT_FREQ_TICKS = listOf(
            62.5 to "62",
            250.0 to "250",
            1000.0 to "1k",
            4000.0 to "4k",
            16000.0 to "16k",
        )
        val FULL_FREQ_TICKS = listOf(
            31.25 to "31",
            125.0 to "125",
            500.0 to "500",
            1000.0 to "1k",
            4000.0 to "4k",
            16000.0 to "16k",
        )
        val COMPACT_DB_TICKS = intArrayOf(6, 0, -6)
        val FULL_DB_TICKS = intArrayOf(12, 6, 0, -6, -12)
    }
}
