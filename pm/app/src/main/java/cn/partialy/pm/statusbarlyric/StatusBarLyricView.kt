package cn.partialy.pm.statusbarlyric

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.ui.player.LyricAlignment
import cn.partialy.pm.ui.player.lyricstyle.KaraokeInterlude
import cn.partialy.pm.ui.player.lyricstyle.KaraokeInterludeDots
import kotlin.math.roundToInt

class StatusBarLyricView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(46, 30, 144, 255)
    }
    private val backgroundRect = RectF()
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        isFakeBoldText = true
    }
    private var lyricText = ""
    private var lyricLine: LyricLine? = null
    private var positionMs: Long = 0L
    private var useWordProgress = false
    private var lineIndex = -1
    private var displayProgress = 0f
    private var sungColor = StatusBarLyricPrefs.DEFAULT.sungColorArgb
    private var unsungColor = StatusBarLyricPrefs.DEFAULT.unsungColorArgb
    private var fontSizeSp = StatusBarLyricPrefs.fontSizeSp(StatusBarLyricPrefs.DEFAULT.fontSizeLevel)
    private var animationStartProgress = 0f
    private var animationMaxProgress = 0f
    private var animationDurationMs = 0L
    private var animationStartAtMs = 0L
    private var animationStopAtMs = 0L
    private var animationRunning = false
    private var boundsVisibleUntilMs = 0L
    private val interludeDots = KaraokeInterludeDots()
    private var activeInterlude: KaraokeInterlude? = null
    private var interludeAnchorPosMs = 0L
    private var interludeAnchorWallMs = 0L
    private var interludeRunning = false

    fun bind(
        config: StatusBarLyricConfig,
        index: Int,
        line: LyricLine,
        positionMs: Long,
        useWordProgress: Boolean,
        lineProgress: Float,
        elapsedMs: Long,
        durationMs: Long,
    ) {
        val previousFontSize = fontSizeSp
        activeInterlude = null
        interludeRunning = false
        lyricText = line.lineText
        lyricLine = line
        this.positionMs = positionMs
        this.useWordProgress = useWordProgress
        lineIndex = index
        sungColor = config.sungColorArgb
        unsungColor = config.unsungColorArgb
        fontSizeSp = StatusBarLyricPrefs.fontSizeSp(config.fontSizeLevel)
        paint.textSize = sp(fontSizeSp)
        if (previousFontSize != fontSizeSp) requestLayout()

        startBoundedLinearProgress(
            initialProgress = lineProgress.coerceIn(0f, 1f),
            elapsedMs = elapsedMs,
            durationMs = durationMs,
        )
    }

    internal fun bindInterlude(
        config: StatusBarLyricConfig,
        interlude: KaraokeInterlude,
        positionMs: Long,
    ) {
        val previousFontSize = fontSizeSp
        activeInterlude = interlude
        lyricText = ""
        lyricLine = null
        useWordProgress = false
        animationRunning = false
        sungColor = config.sungColorArgb
        unsungColor = config.unsungColorArgb
        fontSizeSp = StatusBarLyricPrefs.fontSizeSp(config.fontSizeLevel)
        paint.textSize = sp(fontSizeSp)
        interludeAnchorPosMs = positionMs
        interludeAnchorWallMs = SystemClock.uptimeMillis()
        interludeRunning = interlude.contains(positionMs)
        if (previousFontSize != fontSizeSp) requestLayout()
        if (interludeRunning) {
            postInvalidateOnAnimation()
        } else {
            invalidate()
        }
    }

    fun bindStaticPreview(config: StatusBarLyricConfig, text: String, progress: Float) {
        val previousFontSize = fontSizeSp
        activeInterlude = null
        interludeRunning = false
        lyricText = text
        lyricLine = null
        useWordProgress = false
        lineIndex = PREVIEW_LINE_INDEX
        sungColor = config.sungColorArgb
        unsungColor = config.unsungColorArgb
        fontSizeSp = StatusBarLyricPrefs.fontSizeSp(config.fontSizeLevel)
        paint.textSize = sp(fontSizeSp)
        displayProgress = progress.coerceIn(0f, 1f)
        animationRunning = false
        if (previousFontSize != fontSizeSp) requestLayout()
        invalidate()
    }

    fun showBounds(durationMs: Long = BOUNDS_VISIBLE_MS) {
        boundsVisibleUntilMs = SystemClock.uptimeMillis() + durationMs.coerceAtLeast(0L)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        paint.textSize = sp(fontSizeSp)
        val desiredHeight = (paint.fontMetrics.run { descent - ascent } + dp(8f)).roundToInt()
        val measuredWidth = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(measuredWidth, resolveSize(desiredHeight, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        updateAnimatedProgress()
        drawBoundsIfNeeded(canvas)
        val interlude = activeInterlude
        if (interlude != null) {
            drawInterludeDots(canvas, interlude)
            return
        }
        val maxTextWidth = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        if (maxTextWidth <= 0 || lyricText.isBlank()) return

        paint.textSize = sp(fontSizeSp)
        val textWidth = paint.measureText(lyricText)
        val scrollX = calculateTextScrollX(textWidth, maxTextWidth)
        val x = if (textWidth > maxTextWidth) {
            paddingLeft - scrollX
        } else {
            paddingLeft + (maxTextWidth - textWidth) / 2f
        }
        val baseline = height / 2f - (paint.ascent() + paint.descent()) / 2f

        val clipLeft = paddingLeft.toFloat()
        val clipRight = (width - paddingRight).toFloat()
        canvas.save()
        canvas.clipRect(clipLeft, 0f, clipRight, height.toFloat())

        paint.color = unsungColor
        canvas.drawText(lyricText, x, baseline, paint)

        val sungWidth = if (useWordProgress) {
            calculateWordSungWidth()
        } else {
            textWidth * displayProgress
        }
        if (sungWidth > 0f) {
            canvas.save()
            canvas.clipRect(x, 0f, x + sungWidth, height.toFloat())
            paint.color = sungColor
            canvas.drawText(lyricText, x, baseline, paint)
            canvas.restore()
        }
        canvas.restore()

        if (animationRunning || isBoundsVisible()) postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        animationRunning = false
        activeInterlude = null
        interludeRunning = false
        super.onDetachedFromWindow()
    }

    private fun startBoundedLinearProgress(initialProgress: Float, elapsedMs: Long, durationMs: Long) {
        val safeDuration = durationMs.coerceAtLeast(1L)
        val windowMs = minOf(SYNC_WINDOW_MS, (safeDuration - elapsedMs).coerceAtLeast(0L))
        val maxProgress = ((elapsedMs + windowMs).toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)

        displayProgress = initialProgress.coerceIn(0f, 1f)
        animationStartProgress = displayProgress
        animationMaxProgress = maxProgress.coerceAtLeast(animationStartProgress)
        animationDurationMs = safeDuration
        animationStartAtMs = SystemClock.uptimeMillis()
        animationStopAtMs = animationStartAtMs + windowMs
        animationRunning = windowMs > 0L && animationStartProgress < animationMaxProgress

        if (!animationRunning) {
            invalidate()
            return
        }
        postInvalidateOnAnimation()
    }

    private fun updateAnimatedProgress() {
        if (!animationRunning) return
        if (useWordProgress) {
            val elapsedWallMs = (SystemClock.uptimeMillis() - animationStartAtMs).coerceAtLeast(0L)
            positionMs += elapsedWallMs
            animationStartAtMs = SystemClock.uptimeMillis()
            if (SystemClock.uptimeMillis() >= animationStopAtMs || positionMs >= (lyricLine?.endTime ?: positionMs)) {
                animationRunning = false
            }
            return
        }
        val elapsedWallMs = (SystemClock.uptimeMillis() - animationStartAtMs).coerceAtLeast(0L)
        val advanced = elapsedWallMs.toFloat() / animationDurationMs.toFloat()
        displayProgress = (animationStartProgress + advanced).coerceAtMost(animationMaxProgress)
        if (displayProgress >= animationMaxProgress) {
            animationRunning = false
        }
    }

    private fun drawBoundsIfNeeded(canvas: Canvas) {
        if (!isBoundsVisible()) return
        val inset = dp(1f)
        backgroundRect.set(inset, inset, width - inset, height - inset)
        canvas.drawRoundRect(backgroundRect, dp(8f), dp(8f), backgroundPaint)
    }

    private fun isBoundsVisible(): Boolean = SystemClock.uptimeMillis() < boundsVisibleUntilMs

    private fun drawInterludeDots(canvas: Canvas, interlude: KaraokeInterlude) {
        val maxTextWidth = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        if (maxTextWidth <= 0 || height <= 0) return

        val elapsedWallMs = (SystemClock.uptimeMillis() - interludeAnchorWallMs).coerceAtLeast(0L)
        val livePosMs = (interludeAnchorPosMs + elapsedWallMs).coerceAtMost(interlude.endMs)
        val visibility = interlude.visibility(livePosMs, animate = true)
        if (visibility > 0.01f) {
            paint.textSize = sp(fontSizeSp)
            val dotRadius = (paint.textSize * 0.24f).coerceIn(dp(2.8f), dp(5.5f))
            val dotStride = dotRadius * 3.6f
            val centerX = paddingLeft + maxTextWidth / 2f
            val centerY = height / 2f
            interludeDots.draw(
                canvas = canvas,
                interlude = interlude,
                positionMs = livePosMs,
                visibility = visibility,
                animate = true,
                alignment = LyricAlignment.CENTER,
                anchorX = centerX,
                centerY = centerY,
                density = resources.displayMetrics.density,
                radiusPx = dotRadius,
                stridePx = dotStride,
                colorArgb = unsungColor,
            )
        }
        if (livePosMs >= interlude.endMs) {
            interludeRunning = false
        }
        if (interludeRunning || isBoundsVisible()) {
            postInvalidateOnAnimation()
        }
    }

    private fun calculateTextScrollX(textWidth: Float, maxTextWidth: Int): Float {
        if (textWidth <= maxTextWidth) return 0f
        val sungWidth = if (useWordProgress) {
            calculateWordSungWidth()
        } else {
            textWidth * displayProgress
        }
        val maxScroll = textWidth - maxTextWidth
        return (sungWidth - maxTextWidth * 0.55f).coerceIn(0f, maxScroll)
    }

    private fun calculateWordSungWidth(): Float {
        val line = lyricLine ?: return 0f
        var visibleChars = 0
        var width = 0f
        for (word in line.words) {
            if (visibleChars >= lyricText.length) break
            val text = word.word.take(lyricText.length - visibleChars)
            if (text.isEmpty()) continue
            val wordWidth = paint.measureText(text)
            width += when {
                positionMs >= word.endTime -> wordWidth
                positionMs <= word.startTime -> 0f
                else -> {
                    val duration = (word.endTime - word.startTime).coerceAtLeast(1L)
                    val elapsed = (positionMs - word.startTime).coerceIn(0L, duration)
                    wordWidth * (elapsed.toFloat() / duration.toFloat())
                }
            }
            visibleChars += text.length
        }
        return width
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private fun sp(value: Float): Float = value * resources.displayMetrics.scaledDensity

    private companion object {
        private const val SYNC_WINDOW_MS = 1_000L
        private const val BOUNDS_VISIBLE_MS = 2_000L
        private const val PREVIEW_LINE_INDEX = -1
    }
}
