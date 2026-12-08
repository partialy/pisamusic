package cn.partialy.pm.ui.settings

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import cn.partialy.pm.R

/**
 * 98dp 多色分段环形存储容量视图（对齐「本地音乐 · 云盘」CloudCapacityRingView 的无框质感与动画规范）：
 * - 顺时针绘制带圆帽端点与圆角间隙的多段圆弧；
 * - 中心双行展示总占用数值（含较小单位）与占手机存储百分比；
 * - 遵循系统动画开关，离屏/销毁自动释放 ValueAnimator。
 */
class StorageRingChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val strokeWidthPx = 7.5f * density
    private val arcRect = RectF()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx
        color = ContextCompat.getColor(context, R.color.settings_storage_ring_track)
    }

    private val segmentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = strokeWidthPx
    }

    private val totalNumberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        textSize = 18f * scaledDensity
        isFakeBoldText = true
        color = ContextCompat.getColor(context, R.color.search_text_primary)
    }

    private val totalUnitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        textSize = 10.5f * scaledDensity
        isFakeBoldText = true
        color = ContextCompat.getColor(context, R.color.search_text_secondary)
    }

    private val percentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 10f * scaledDensity
        color = ContextCompat.getColor(context, R.color.search_text_tertiary)
    }

    private var arcs: List<StorageRingMath.SegmentArc> = emptyList()
    private var animProgress: Float = 1f
    private var animator: ValueAnimator? = null

    private var centerNumber: String = "0"
    private var centerUnit: String = "B"
    private var centerSubtitle: String = ""

    fun setData(
        segments: List<StorageRingMath.SegmentInput>,
        formattedTotal: String,
        subtitle: String,
        animate: Boolean = true,
    ) {
        val parts = splitSizeNumberAndUnit(formattedTotal)
        centerNumber = parts.first
        centerUnit = parts.second
        centerSubtitle = subtitle

        val nextArcs = StorageRingMath.computeArcs(segments)
        val arcsChanged = nextArcs != arcs
        arcs = nextArcs

        if (!arcsChanged) {
            invalidate()
            return
        }

        animator?.cancel()
        if (!animate || !ValueAnimator.areAnimatorsEnabled() || !isAttachedToWindow || arcs.isEmpty()) {
            animProgress = 1f
            invalidate()
            return
        }
        animProgress = 0f
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                animProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val pad = strokeWidthPx / 2f + 1.5f * density
        val size = minOf(w, h).toFloat()
        val left = (w - size) / 2f + pad
        val top = (h - size) / 2f + pad
        arcRect.set(left, top, left + size - pad * 2f, top + size - pad * 2f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (arcRect.isEmpty) return

        canvas.drawOval(arcRect, trackPaint)

        for (arc in arcs) {
            val sweep = arc.sweepAngleDeg * animProgress
            if (sweep <= 0.1f) continue
            segmentPaint.color = arc.color
            canvas.drawArc(arcRect, arc.startAngleDeg, sweep, false, segmentPaint)
        }

        val cx = width / 2f
        val cy = height / 2f

        val numWidth = totalNumberPaint.measureText(centerNumber)
        val unitGap = if (centerUnit.isNotEmpty()) 2f * density else 0f
        val unitWidth = if (centerUnit.isNotEmpty()) totalUnitPaint.measureText(centerUnit) else 0f
        val rowWidth = numWidth + unitGap + unitWidth
        val startX = cx - rowWidth / 2f

        val numFm = totalNumberPaint.fontMetrics
        val subFm = percentPaint.fontMetrics
        val hasSubtitle = centerSubtitle.isNotEmpty()
        val lineGap = if (hasSubtitle) 3f * density else 0f
        val numHeight = numFm.descent - numFm.ascent
        val subHeight = if (hasSubtitle) subFm.descent - subFm.ascent else 0f
        val blockTop = cy - (numHeight + lineGap + subHeight) / 2f
        val numBaseline = blockTop - numFm.ascent

        canvas.drawText(centerNumber, startX, numBaseline, totalNumberPaint)
        if (centerUnit.isNotEmpty()) {
            canvas.drawText(centerUnit, startX + numWidth + unitGap, numBaseline, totalUnitPaint)
        }
        if (hasSubtitle) {
            val subBaseline = blockTop + numHeight + lineGap - subFm.ascent
            canvas.drawText(centerSubtitle, cx, subBaseline, percentPaint)
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private fun splitSizeNumberAndUnit(formatted: String): Pair<String, String> {
        val trimmed = formatted.trim()
        val idx = trimmed.indexOf(' ')
        return if (idx > 0 && idx < trimmed.lastIndex) {
            trimmed.substring(0, idx) to trimmed.substring(idx + 1).trim()
        } else {
            trimmed to ""
        }
    }
}
