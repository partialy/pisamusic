package cn.partialy.pm.ui.download

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import cn.partialy.pm.R
import cn.partialy.pm.download.task.DownloadTaskStatus

/** 整行圆角低强度进度填充 + 1.8s 扫光；帧由 Drawable callback 调度，离屏/暂停自动停帧。 */
class DownloadProgressBackgroundDrawable(
    private val fillColor: Int,
    private val indeterminateColor: Int,
    private val pausedColor: Int,
    private val saveFailedColor: Int,
    private val shimmerColor: Int,
    private val selectedColor: Int,
    private val playingColor: Int,
    private val cornerRadiusPx: Float,
) : Drawable() {

    enum class VisualMode {
        NONE,
        INDETERMINATE,
        DOWNLOADING,
        PAUSED,
        SAVE_FAILED,
        PROGRESS,
    }

    constructor(context: Context) : this(
        fillColor = ContextCompat.getColor(context, R.color.download_progress_fill),
        indeterminateColor = ContextCompat.getColor(context, R.color.download_progress_indeterminate),
        pausedColor = ContextCompat.getColor(context, R.color.download_progress_paused),
        saveFailedColor = ContextCompat.getColor(context, R.color.download_progress_save_failed),
        shimmerColor = ContextCompat.getColor(context, R.color.download_progress_shimmer),
        selectedColor = ContextCompat.getColor(context, R.color.download_row_selected),
        playingColor = ContextCompat.getColor(context, R.color.download_row_playing),
        cornerRadiusPx = 14f * context.resources.displayMetrics.density,
    )

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val boundsF = RectF()
    private var progress = 0f
    private var mode = VisualMode.NONE
    private var playingHighlight = false
    private var active = false
    private var scheduled = false
    private var phase = 0f
    private var drawableAlpha = 255
    private var selected = false

    private val frame = object : Runnable {
        override fun run() {
            scheduled = false
            if (!shouldAnimate()) {
                invalidateSelf()
                return
            }
            phase = (SystemClock.uptimeMillis() % 1800L) / 1800f
            invalidateSelf()
            scheduleFrame()
        }
    }

    fun update(
        progressPercent: Int,
        unknownLength: Boolean,
        status: DownloadTaskStatus,
        isPlayingRow: Boolean = false,
    ) {
        val nextMode = resolveMode(status, unknownLength)
        val nextProgress = when (nextMode) {
            VisualMode.NONE -> 0f
            VisualMode.INDETERMINATE, VisualMode.SAVE_FAILED -> 1f
            VisualMode.DOWNLOADING, VisualMode.PAUSED, VisualMode.PROGRESS ->
                progressPercent.coerceIn(0, 100) / 100f
        }
        val changed = nextMode != mode || nextProgress != progress || isPlayingRow != playingHighlight
        mode = nextMode
        progress = nextProgress
        playingHighlight = isPlayingRow
        synchronize()
        if (changed) invalidateSelf()
    }

    fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        synchronize()
    }

    private fun shouldAnimate(): Boolean =
        active && isVisible && mode == VisualMode.DOWNLOADING && ValueAnimator.areAnimatorsEnabled()

    private fun synchronize() {
        if (shouldAnimate()) {
            scheduleFrame()
        } else {
            unscheduleSelf(frame)
            scheduled = false
        }
    }

    private fun scheduleFrame() {
        if (!scheduled) {
            scheduled = true
            scheduleSelf(frame, SystemClock.uptimeMillis() + 34L)
        }
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        boundsF.set(bounds)
        clipPath.reset()
        if (!boundsF.isEmpty) {
            clipPath.addRoundRect(boundsF, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
        }
    }

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        val changed = super.setVisible(visible, restart)
        synchronize()
        return changed
    }

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val next = android.R.attr.state_activated in state
        if (next == selected) return false
        selected = next
        invalidateSelf()
        return true
    }

    override fun draw(canvas: Canvas) {
        if (boundsF.isEmpty) return
        val outerSave = canvas.save()
        canvas.clipPath(clipPath)

        val baseHighlight = when {
            selected -> selectedColor
            playingHighlight && mode == VisualMode.NONE -> playingColor
            else -> 0
        }
        if (baseHighlight != 0) {
            paint.shader = null
            paint.color = applyDrawableAlpha(baseHighlight)
            canvas.drawRect(boundsF, paint)
        }

        if (mode != VisualMode.NONE) {
            val width = boundsF.width()
            val fillWidth = width * progress
            if (fillWidth > 0f) {
                val fillSave = canvas.save()
                canvas.clipRect(boundsF.left, boundsF.top, boundsF.left + fillWidth, boundsF.bottom)
                paint.shader = null
                paint.color = applyDrawableAlpha(
                    when (mode) {
                        VisualMode.INDETERMINATE -> indeterminateColor
                        VisualMode.PAUSED -> pausedColor
                        VisualMode.SAVE_FAILED -> saveFailedColor
                        VisualMode.DOWNLOADING, VisualMode.PROGRESS -> fillColor
                        VisualMode.NONE -> 0
                    },
                )
                canvas.drawRect(boundsF, paint)

                if (shouldAnimate()) {
                    val center = boundsF.left + (phase * 1.6f - 0.3f) * fillWidth
                    val half = (fillWidth * 0.26f).coerceAtLeast(28f)
                    val peak = applyDrawableAlpha(shimmerColor)
                    val clear = ColorUtils.setAlphaComponent(peak, 0)
                    paint.shader = LinearGradient(
                        center - half,
                        0f,
                        center + half,
                        0f,
                        intArrayOf(clear, peak, clear),
                        null,
                        Shader.TileMode.CLAMP,
                    )
                    canvas.drawRect(boundsF, paint)
                    paint.shader = null
                }
                canvas.restoreToCount(fillSave)
            }
        }

        canvas.restoreToCount(outerSave)
    }

    private fun applyDrawableAlpha(color: Int): Int {
        if (drawableAlpha >= 255) return color
        val scaled = ((color ushr 24) * drawableAlpha / 255).coerceIn(0, 255)
        return ColorUtils.setAlphaComponent(color, scaled)
    }

    override fun setAlpha(alpha: Int) {
        drawableAlpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        internal fun resolveMode(status: DownloadTaskStatus, unknownLength: Boolean): VisualMode = when (status) {
            DownloadTaskStatus.COMPLETED,
            DownloadTaskStatus.FAILED,
            DownloadTaskStatus.CANCELLED,
            -> VisualMode.NONE
            DownloadTaskStatus.SAVE_FAILED -> VisualMode.SAVE_FAILED
            DownloadTaskStatus.PAUSED,
            DownloadTaskStatus.PAUSING,
            -> VisualMode.PAUSED
            DownloadTaskStatus.PREPARING,
            DownloadTaskStatus.PROCESSING,
            DownloadTaskStatus.SAVE_QUEUED,
            DownloadTaskStatus.SAVING,
            -> VisualMode.INDETERMINATE
            DownloadTaskStatus.DOWNLOADING ->
                if (unknownLength) VisualMode.INDETERMINATE else VisualMode.DOWNLOADING
            DownloadTaskStatus.QUEUED -> VisualMode.PROGRESS
        }
    }
}
