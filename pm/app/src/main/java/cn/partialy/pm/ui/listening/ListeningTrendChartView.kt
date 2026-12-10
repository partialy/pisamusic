package cn.partialy.pm.ui.listening

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import cn.partialy.pm.R
import cn.partialy.pm.listening.ListeningDailyPointDto
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette
import kotlin.math.max
import kotlin.math.min

/**
 * 听歌足迹 7/30 天每日时长趋势柱状图（自研轻量 Canvas View，零第三方图表依赖）。
 * 支持平滑展开动画、点击任意日期柱高亮回调与浅/深双主题自适应。
 */
class ListeningTrendChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var points: List<ListeningDailyPointDto> = emptyList()
    private var selectedIndex: Int = -1
    private var revealProgress: Float = 1f
    private var revealAnimator: ValueAnimator? = null
    private var onBarSelected: ((Int, ListeningDailyPointDto) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val barRect = RectF()

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
    }
    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val activeBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 9.5f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 10f * density
    }

    private var cachedTopColor = 0
    private var cachedBottomColor = 0
    private var cachedGradTop = Float.NaN
    private var cachedGradBottom = Float.NaN

    fun setOnBarSelectedListener(listener: (Int, ListeningDailyPointDto) -> Unit) {
        onBarSelected = listener
    }

    fun setData(
        newPoints: List<ListeningDailyPointDto>,
        selected: Int,
        animate: Boolean = true,
    ) {
        val rangeChanged = points.size != newPoints.size
        points = newPoints
        selectedIndex = if (newPoints.isEmpty()) -1 else selected.coerceIn(0, newPoints.lastIndex)

        if (animate && rangeChanged && ValueAnimator.areAnimatorsEnabled()) {
            revealAnimator?.cancel()
            revealAnimator = ValueAnimator.ofFloat(0.15f, 1f).apply {
                duration = 320L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    revealProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            revealProgress = 1f
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        revealAnimator?.cancel()
        revealAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (points.isEmpty()) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_UP -> {
                val left = paddingLeft.toFloat()
                val usableW = (width - paddingLeft - paddingRight).coerceAtLeast(1).toFloat()
                val relX = (event.x - left).coerceIn(0f, usableW - 0.01f)
                val idx = ((relX / usableW) * points.size).toInt().coerceIn(0, points.lastIndex)
                selectedIndex = idx
                invalidate()
                performClick()
                onBarSelected?.invoke(idx, points[idx])
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val count = points.size
        if (count == 0 || width <= 0 || height <= 0) return

        val violet = DiscoverSemanticPalette.tone(context, "violet")
        val hairline = ContextCompat.getColor(context, R.color.mine_refreshed_hairline)
        val tertiary = ContextCompat.getColor(context, R.color.mine_refreshed_text_tertiary)

        gridPaint.color = hairline
        baselinePaint.color = hairline
        barPaint.color = ColorUtils.setAlphaComponent(violet.iconStart, 72)
        tipPaint.color = violet.accent

        val topPad = 20f * density
        val bottomPad = 24f * density
        val chartLeft = paddingLeft.toFloat()
        val chartRight = (width - paddingRight).toFloat()
        val chartWidth = (chartRight - chartLeft).coerceAtLeast(1f)
        val chartBottom = height - bottomPad
        val chartHeight = (chartBottom - topPad).coerceAtLeast(12f * density)

        val line1Y = topPad + chartHeight * 0.25f
        val line2Y = topPad + chartHeight * 0.62f
        canvas.drawLine(chartLeft, line1Y, chartRight, line1Y, gridPaint)
        canvas.drawLine(chartLeft, line2Y, chartRight, line2Y, gridPaint)
        canvas.drawLine(chartLeft, chartBottom, chartRight, chartBottom, baselinePaint)

        if (cachedTopColor != violet.iconStart || cachedBottomColor != violet.iconEnd ||
            cachedGradTop != topPad || cachedGradBottom != chartBottom
        ) {
            cachedTopColor = violet.iconStart
            cachedBottomColor = violet.iconEnd
            cachedGradTop = topPad
            cachedGradBottom = chartBottom
            activeBarPaint.shader = LinearGradient(
                0f,
                topPad,
                0f,
                chartBottom,
                violet.iconStart,
                violet.iconEnd,
                Shader.TileMode.CLAMP,
            )
        }

        val maxMinutes = max(points.maxOf { it.minutes }, 1)
        val slotWidth = chartWidth / count
        val isDense = count > 10
        val maxBarWidth = (if (isDense) 8f else 24f) * density
        val barWidth = min(maxBarWidth, slotWidth * if (isDense) 0.62f else 0.54f).coerceAtLeast(3f * density)
        val cornerRadius = (if (isDense) 3.5f else 7f) * density
        val minBarHeight = 4f * density

        for (i in 0 until count) {
            val point = points[i]
            val cx = chartLeft + slotWidth * (i + 0.5f)
            val ratio = if (point.minutes <= 0) 0f else point.minutes.toFloat() / maxMinutes.toFloat()
            val rawH = if (point.minutes <= 0) {
                minBarHeight
            } else {
                max(minBarHeight, chartHeight * ratio * revealProgress)
            }
            val barTop = chartBottom - rawH
            val isActive = i == selectedIndex

            barRect.set(cx - barWidth / 2f, barTop, cx + barWidth / 2f, chartBottom)
            canvas.drawRoundRect(
                barRect,
                cornerRadius,
                cornerRadius,
                if (isActive) activeBarPaint else barPaint,
            )

            if (isActive) {
                canvas.drawText(
                    "${point.minutes}m",
                    cx,
                    (barTop - 5f * density).coerceAtLeast(11f * density),
                    tipPaint,
                )
            }

            val axisLabel = formatAxisLabel(point.dayKey, i, count)
            if (axisLabel != null) {
                labelPaint.color = if (isActive) violet.accent else tertiary
                labelPaint.typeface = Typeface.create(
                    Typeface.DEFAULT,
                    if (isActive) Typeface.BOLD else Typeface.NORMAL,
                )
                canvas.drawText(axisLabel, cx, chartBottom + 16f * density, labelPaint)
            }
        }
    }

    private fun formatAxisLabel(dayKey: String, index: Int, total: Int): String? {
        if (total <= 7) {
            if (index == total - 1) return "今日"
            val parts = dayKey.split("-")
            return if (parts.size == 3) "${parts[1]}/${parts[2]}" else dayKey
        }
        val isLast = index == total - 1
        val isTick = index == 0 || index == 7 || index == 14 || index == 21
        if (!isLast && !isTick) return null
        if (isLast) return "今日"
        val parts = dayKey.split("-")
        return if (parts.size == 3) {
            "${parts[1].toIntOrNull() ?: parts[1]}/${parts[2].toIntOrNull() ?: parts[2]}"
        } else {
            dayKey
        }
    }
}
