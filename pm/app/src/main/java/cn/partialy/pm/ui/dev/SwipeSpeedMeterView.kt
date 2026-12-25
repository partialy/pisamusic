package cn.partialy.pm.ui.dev

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.ui.home.fm.radio.FmRadioVolumeKnobPhysics
import cn.partialy.pm.ui.home.fm.radio.KnobStepEvent
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 开发者调试用触控滑动测速板：
 * - 在 NestedScrollView 内按下时主动禁止父容器拦截，保证上下滑动测速不被滚动抢占；
 * - 实时绘制滑动轨迹、起止点与当前速度；
 * - 同步运行 [FmRadioVolumeKnobPhysics] 模拟当前算法下的调节格数与快滑限幅状态。
 */
class SwipeSpeedMeterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var onLiveUpdate: ((String) -> Unit)? = null
    var onMeasurementCompleted: ((SwipeSpeedResult) -> Unit)? = null

    private val density = resources.displayMetrics.density.coerceAtLeast(1f)
    private val densityDpi = resources.displayMetrics.densityDpi

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.fm_hw_panel_top)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = ContextCompat.getColor(context, R.color.fm_hw_panel_stroke)
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * density
        color = ContextCompat.getColor(context, R.color.search_text_tertiary)
        alpha = 46
        pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
    }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val startDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.mine_refreshed_brand)
    }
    private val endDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.fm_y_primary)
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.search_text_tertiary)
        textSize = 13f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.search_text_primary)
        textSize = 11.5f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.LEFT
    }

    private val cardRect = RectF()
    private val trailPath = Path()
    private val cornerRadius = 16f * density

    private val knobSim = FmRadioVolumeKnobPhysics(density)
    private var velocityTracker: VelocityTracker? = null

    private var hasTrail = false
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var startTimeMs = 0L
    private var lastTimeMs = 0L
    private var totalPathPx = 0f
    private var sampleCount = 0
    private var peakSpeedYPxPerSec = 0f
    private var peakSpeedTotalPxPerSec = 0f
    private var lastTrackerVyPxPerSec = 0f
    private var simulatedSteps = 0
    private var triggeredFastSwipe = false
    private val frameSpeedsYDpPerSec = ArrayList<Float>(64)
    private var liveBadgeText = ""

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val inset = borderPaint.strokeWidth * 0.5f
        cardRect.set(inset, inset, w - inset, h - inset)
        trailPaint.shader = LinearGradient(
            0f,
            0f,
            w.toFloat().coerceAtLeast(1f),
            h.toFloat().coerceAtLeast(1f),
            ContextCompat.getColor(context, R.color.mine_refreshed_brand),
            ContextCompat.getColor(context, R.color.fm_y_primary),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRoundRect(cardRect, cornerRadius, cornerRadius, bgPaint)
        canvas.drawRoundRect(cardRect, cornerRadius, cornerRadius, borderPaint)

        // 绘制十字基准线
        val cx = width * 0.5f
        val cy = height * 0.5f
        canvas.drawLine(cardRect.left + 14f * density, cy, cardRect.right - 14f * density, cy, gridPaint)
        canvas.drawLine(cx, cardRect.top + 14f * density, cx, cardRect.bottom - 14f * density, gridPaint)

        if (!hasTrail) {
            val baseOffset = (hintPaint.descent() + hintPaint.ascent()) * 0.5f
            canvas.drawText(
                context.getString(R.string.dev_swipe_speed_pad_hint),
                cx,
                cy - baseOffset,
                hintPaint,
            )
            return
        }

        canvas.drawPath(trailPath, trailPaint)
        canvas.drawCircle(startX, startY, 5f * density, startDotPaint)
        canvas.drawCircle(lastX, lastY, 5.5f * density, endDotPaint)

        if (liveBadgeText.isNotEmpty()) {
            canvas.drawText(liveBadgeText, 14f * density, 22f * density, badgePaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                resetTracking(event)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (velocityTracker == null) {
                    resetTracking(event)
                }
                velocityTracker?.addMovement(event)
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                val vy = velocityTracker?.yVelocity ?: 0f
                lastTrackerVyPxPerSec = vy
                peakSpeedYPxPerSec = maxOf(peakSpeedYPxPerSec, abs(vy))
                peakSpeedTotalPxPerSec = maxOf(peakSpeedTotalPxPerSec, hypot(vx, vy))

                val historySize = event.historySize
                for (i in 0 until historySize) {
                    recordPoint(
                        x = event.getHistoricalX(i),
                        y = event.getHistoricalY(i),
                        eventTimeMs = event.getHistoricalEventTime(i),
                        trackerVyPxPerSec = vy,
                    )
                }
                recordPoint(
                    x = event.x,
                    y = event.y,
                    eventTimeMs = event.eventTime,
                    trackerVyPxPerSec = vy,
                )

                val curVyDp = abs(vy) / density
                val elapsed = (event.eventTime - startTimeMs).coerceAtLeast(1L)
                liveBadgeText = String.format(
                    Locale.US,
                    "实时 Y: %.0f dp/s | 峰值: %.0f dp/s | %dms | 模拟: %d格",
                    curVyDp,
                    peakSpeedYPxPerSec / density,
                    elapsed,
                    simulatedSteps,
                )
                onLiveUpdate?.invoke(liveBadgeText)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                velocityTracker?.addMovement(event)
                velocityTracker?.computeCurrentVelocity(1000)
                val releaseVx = velocityTracker?.xVelocity ?: 0f
                val releaseVy = velocityTracker?.yVelocity ?: lastTrackerVyPxPerSec
                peakSpeedYPxPerSec = maxOf(peakSpeedYPxPerSec, abs(releaseVy))
                peakSpeedTotalPxPerSec = maxOf(peakSpeedTotalPxPerSec, hypot(releaseVx, releaseVy))

                recordPoint(
                    x = event.x,
                    y = event.y,
                    eventTimeMs = event.eventTime,
                    trackerVyPxPerSec = releaseVy,
                )
                knobSim.endGesture()

                val result = buildResult(event.eventTime, releaseVy)
                liveBadgeText = String.format(
                    Locale.US,
                    "%s | 峰值 Y: %.0f dp/s | %dms | 模拟: %d格",
                    result.directionLabel,
                    result.peakSpeedYDpPerSec,
                    result.durationMs,
                    result.simulatedKnobSteps,
                )
                recycleVelocityTracker()
                invalidate()
                onMeasurementCompleted?.invoke(result)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }

    fun clearDisplay() {
        hasTrail = false
        trailPath.reset()
        liveBadgeText = ""
        invalidate()
    }

    private fun resetTracking(event: MotionEvent) {
        recycleVelocityTracker()
        velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }

        hasTrail = true
        startX = event.x
        startY = event.y
        lastX = event.x
        lastY = event.y
        startTimeMs = event.eventTime
        lastTimeMs = event.eventTime
        totalPathPx = 0f
        sampleCount = 1
        peakSpeedYPxPerSec = 0f
        peakSpeedTotalPxPerSec = 0f
        lastTrackerVyPxPerSec = 0f
        simulatedSteps = 0
        triggeredFastSwipe = false
        frameSpeedsYDpPerSec.clear()
        trailPath.reset()
        trailPath.moveTo(startX, startY)
        knobSim.beginGesture()
        liveBadgeText = "采样中..."
    }

    private fun recordPoint(
        x: Float,
        y: Float,
        eventTimeMs: Long,
        trackerVyPxPerSec: Float,
    ) {
        val dx = x - lastX
        val dy = y - lastY
        val dtMs = (eventTimeMs - lastTimeMs).coerceAtLeast(1L)
        if (dx == 0f && dy == 0f) {
            return
        }
        trailPath.lineTo(x, y)
        totalPathPx += hypot(dx, dy)
        sampleCount += 1

        val instantVyDp = (abs(dy) / density) / (dtMs / 1000f)
        frameSpeedsYDpPerSec.add(instantVyDp)

        val simFrame = knobSim.onDragDelta(
            dyPx = dy,
            dtMs = dtMs,
            velocityYPxPerSec = trackerVyPxPerSec,
        )
        if (knobSim.isFastSwipeActive) {
            triggeredFastSwipe = true
        }
        simFrame.events.forEach { ev ->
            if (ev == KnobStepEvent.StepUp || ev == KnobStepEvent.StepDown) {
                simulatedSteps += 1
            }
        }

        lastX = x
        lastY = y
        lastTimeMs = eventTimeMs
    }

    private fun buildResult(endTimeMs: Long, releaseVyPxPerSec: Float): SwipeSpeedResult {
        val durationMs = (endTimeMs - startTimeMs).coerceAtLeast(1L)
        val durationSec = durationMs / 1000f
        val dxPx = lastX - startX
        val dyPx = lastY - startY
        val sortedFrameSpeeds = frameSpeedsYDpPerSec.sorted()
        val refreshRateHz = resolveRefreshRateHz()

        return SwipeSpeedResult(
            directionLabel = SwipeSpeedResult.resolveDirection(dxPx, dyPx, totalPathPx, density),
            durationMs = durationMs,
            sampleCount = sampleCount,
            dxPx = dxPx,
            dyPx = dyPx,
            dxDp = dxPx / density,
            dyDp = dyPx / density,
            pathPx = totalPathPx,
            pathDp = totalPathPx / density,
            avgSpeedYPxPerSec = abs(dyPx) / durationSec,
            avgSpeedYDpPerSec = (abs(dyPx) / density) / durationSec,
            avgSpeedTotalDpPerSec = (totalPathPx / density) / durationSec,
            peakSpeedYPxPerSec = peakSpeedYPxPerSec,
            peakSpeedYDpPerSec = peakSpeedYPxPerSec / density,
            peakSpeedTotalDpPerSec = peakSpeedTotalPxPerSec / density,
            releaseSpeedYPxPerSec = abs(releaseVyPxPerSec),
            releaseSpeedYDpPerSec = abs(releaseVyPxPerSec) / density,
            frameSpeedP50DpPerSec = SwipeSpeedResult.percentile(sortedFrameSpeeds, 0.50f),
            frameSpeedP90DpPerSec = SwipeSpeedResult.percentile(sortedFrameSpeeds, 0.90f),
            frameSpeedMaxDpPerSec = sortedFrameSpeeds.lastOrNull() ?: 0f,
            simulatedKnobSteps = simulatedSteps,
            triggeredFastSwipe = triggeredFastSwipe,
            density = density,
            densityDpi = densityDpi,
            refreshRateHz = refreshRateHz,
        )
    }

    private fun resolveRefreshRateHz(): Float = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.refreshRate ?: 60f
        } else {
            @Suppress("DEPRECATION")
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? android.view.WindowManager
            @Suppress("DEPRECATION")
            wm?.defaultDisplay?.refreshRate ?: 60f
        }
    }.getOrDefault(60f)

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }
}
