package cn.partialy.pm.ui.audioeffect

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import cn.partialy.pm.R
import cn.partialy.pm.audioeffect.model.SpatialConfig
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 空间声场舞台拓扑纯几何计算（供 [SpatialStageView] 绘制与 JVM 单测共用）。
 */
object SpatialStageMath {

    data class StageGeometry(
        val halfAngleDeg: Float,
        val rotationDeg: Float,
        val stageRadiusRatio: Float,
        val leftAngleRad: Double,
        val rightAngleRad: Double,
        val centerAnchorRadiusDp: Float,
        val crossfeedAlpha: Float,
    )

    fun computeGeometry(config: SpatialConfig): StageGeometry {
        val widthNorm = (config.width.coerceIn(0, 1000) / 1000f)
        val depthNorm = (config.depth.coerceIn(0, 1000) / 1000f)
        val halfAngleRad = (0.48 + widthNorm * 0.88) * (PI / 2.0)
        val rotationRad = if (config.rotation > 0) {
            ((config.rotation.coerceIn(0, 100) / 100.0) - 0.5) * 0.45
        } else {
            0.0
        }
        val stageRadiusRatio = 0.62f + depthNorm * 0.36f
        val leftAngleRad = -PI / 2.0 - halfAngleRad * 0.72 + rotationRad
        val rightAngleRad = -PI / 2.0 + halfAngleRad * 0.72 + rotationRad
        val centerNorm = ((config.centerRetention.coerceIn(70, 100) - 70) / 30f)
        val centerAnchorRadiusDp = 4f + centerNorm * 4.5f
        val crossfeedAlpha = if (config.crossfeed > 0) {
            (0.24f + (config.crossfeed.coerceIn(0, 1000) / 1000f) * 0.60f).coerceIn(0f, 1f)
        } else {
            0f
        }
        return StageGeometry(
            halfAngleDeg = Math.toDegrees(halfAngleRad).toFloat(),
            rotationDeg = Math.toDegrees(rotationRad).toFloat(),
            stageRadiusRatio = stageRadiusRatio,
            leftAngleRad = leftAngleRad,
            rightAngleRad = rightAngleRad,
            centerAnchorRadiusDp = centerAnchorRadiusDp,
            crossfeedAlpha = crossfeedAlpha,
        )
    }
}

/**
 * DSP V2 空间音效实时声场拓扑舞台自定义 View（~134dp）：
 * - 绘制 3 重景深同心虚弧、宽度+纵深扇形渐变光域、耳机交叉馈送虚弧、L/R 声源节点、中心人声锚点与聆听者中心；
 * - 零空闲帧刷新，仅在 [setSpatialConfig] 数值变更时重绘。
 */
class SpatialStageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity

    private var spatialConfig: SpatialConfig = SpatialConfig()
    private var geometry = SpatialStageMath.computeGeometry(spatialConfig)

    private val arcRect = RectF()
    private val sectorPath = Path()
    private val crossfeedPath = Path()

    private val colorInner = ContextCompat.getColor(context, R.color.settings_dsp_spatial_fill_inner)
    private val colorOuter = ContextCompat.getColor(context, R.color.settings_dsp_spatial_fill_outer)
    private val colorBrand = ContextCompat.getColor(context, R.color.settings_dsp_curve_main)
    private val colorCrossfeedBase = ContextCompat.getColor(context, R.color.settings_dsp_spatial_crossfeed)
    private val colorNodeText = ContextCompat.getColor(context, R.color.settings_dsp_node_text_selected)

    private val depthArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = ContextCompat.getColor(context, R.color.settings_dsp_grid)
        pathEffect = DashPathEffect(floatArrayOf(3f * density, 3f * density), 0f)
    }

    private val sectorFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val sectorStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = ContextCompat.getColor(context, R.color.settings_dsp_spatial_stroke)
    }

    private val crossfeedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        pathEffect = DashPathEffect(floatArrayOf(4f * density, 3f * density), 0f)
    }

    private val sourceDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = colorBrand
    }

    private val sourceLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 9f * scaledDensity
        isFakeBoldText = true
        color = colorNodeText
    }

    private val anchorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.settings_dsp_spatial_anchor)
    }

    private val listenerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.settings_dsp_spatial_listener)
    }

    private var cachedCx = 0f
    private var cachedCy = 0f
    private var cachedStageR = 0f

    fun setSpatialConfig(config: SpatialConfig) {
        if (config == spatialConfig) return
        spatialConfig = config
        geometry = SpatialStageMath.computeGeometry(config)
        cachedStageR = -1f
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val defaultHeightPx = (DEFAULT_HEIGHT_DP * density).roundToInt()
        val w = resolveSize(suggestedMinimumWidth, widthMeasureSpec)
        val h = resolveSize(defaultHeightPx, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cachedStageR = -1f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val cx = width / 2f
        val cy = height - 20f * density
        val maxR = min(width * 0.44f, height - 28f * density).coerceAtLeast(24f * density)

        // 1. 景深 3 重同心虚弧
        for (scale in DEPTH_ARC_SCALES) {
            val r = maxR * scale
            arcRect.set(cx - r, cy - r, cx + r, cy + r)
            canvas.drawArc(arcRect, 180f, 180f, false, depthArcPaint)
        }

        // 2. 声场宽度 + 纵深扇形光域
        val stageR = maxR * geometry.stageRadiusRatio
        if (cachedCx != cx || cachedCy != cy || cachedStageR != stageR) {
            cachedCx = cx
            cachedCy = cy
            cachedStageR = stageR
            sectorFillPaint.shader = RadialGradient(
                cx,
                cy,
                stageR.coerceAtLeast(1f),
                intArrayOf(colorInner, colorOuter),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }

        val startDeg = -90f - geometry.halfAngleDeg + geometry.rotationDeg
        val sweepDeg = geometry.halfAngleDeg * 2f
        arcRect.set(cx - stageR, cy - stageR, cx + stageR, cy + stageR)
        sectorPath.reset()
        sectorPath.moveTo(cx, cy)
        sectorPath.arcTo(arcRect, startDeg, sweepDeg, false)
        sectorPath.close()
        canvas.drawPath(sectorPath, sectorFillPaint)
        canvas.drawPath(sectorPath, sectorStrokePaint)

        // 3. L / R 声源位置与耳机交叉馈送连接虚弧
        val nodeDist = stageR * 0.78f
        val lx = cx + (cos(geometry.leftAngleRad) * nodeDist).toFloat()
        val ly = cy + (sin(geometry.leftAngleRad) * nodeDist).toFloat()
        val rx = cx + (cos(geometry.rightAngleRad) * nodeDist).toFloat()
        val ry = cy + (sin(geometry.rightAngleRad) * nodeDist).toFloat()

        if (geometry.crossfeedAlpha > 0.01f) {
            crossfeedPaint.color = ColorUtils.setAlphaComponent(
                colorCrossfeedBase,
                (geometry.crossfeedAlpha * 255f).roundToInt().coerceIn(0, 255),
            )
            crossfeedPath.reset()
            crossfeedPath.moveTo(lx, ly)
            crossfeedPath.quadTo(cx, cy - stageR * 0.42f, rx, ry)
            canvas.drawPath(crossfeedPath, crossfeedPaint)
        }

        // 4. L / R 声源节点
        val nodeR = 9f * density
        val labelFm = sourceLabelPaint.fontMetrics
        val labelShift = -(labelFm.ascent + labelFm.descent) / 2f
        canvas.drawCircle(lx, ly, nodeR, sourceDotPaint)
        canvas.drawText("L", lx, ly + labelShift, sourceLabelPaint)
        canvas.drawCircle(rx, ry, nodeR, sourceDotPaint)
        canvas.drawText("R", rx, ry + labelShift, sourceLabelPaint)

        // 5. 中心人声锚点（大小随中心保留强度变化）
        canvas.drawCircle(cx, cy - stageR * 0.56f, geometry.centerAnchorRadiusDp * density, anchorPaint)

        // 6. 聆听者中心原点
        canvas.drawCircle(cx, cy, 5.5f * density, listenerPaint)
    }

    private companion object {
        const val DEFAULT_HEIGHT_DP = 134f
        val DEPTH_ARC_SCALES = floatArrayOf(0.38f, 0.68f, 0.98f)
    }
}
