package cn.partialy.pm.ui.player

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import cn.partialy.pm.lyric.LyricContent
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.lyric.SecondaryLyricMode
import cn.partialy.pm.ui.player.lyricstyle.SecondaryLyricCanvasDrawer
import cn.partialy.pm.ui.player.lyricstyle.SpringState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 封面三行歌词：媒体位置由 Activity 校准，Choreographer 在可见时逐帧驱动弹簧插值。
 * 不自行读取播放器；离开封面页或宿主停止立即取消帧回调。
 */
class CompactLyricsView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    var positionProvider: (() -> Long)? = null

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val choreographer = Choreographer.getInstance()
    private var framePosted = false
    private var renderingActive = false
    private var playing = false
    private var lines: List<LyricLine> = emptyList()
    private var currentIndex = -1
    private var positionMs = 0L
    private var anchorPositionMs = 0L
    private var anchorUptimeMs = 0L
    private var lastFrameTimeNanos = 0L
    private var style = LyricDisplayStyle.DEFAULT
    private var animate = true
    private var useWordTiming = true
    private var secondaryMode = SecondaryLyricMode.OFF
    private var effectiveSecondaryMode = SecondaryLyricMode.OFF
    private val visualIndexSpring = SpringState(initialValue = 0f)
    private var fadeShader: Shader? = null
    private var fadeLeft = Float.NaN
    private var fadeRight = Float.NaN

    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos ->
        framePosted = false
        if (!canRenderFrames() || !playing) return@FrameCallback
        val dtSec = if (lastFrameTimeNanos > 0L) {
            ((frameTimeNanos - lastFrameTimeNanos) / 1_000_000f).coerceIn(1f, 32f) / 1000f
        } else {
            0.016f
        }
        lastFrameTimeNanos = frameTimeNanos

        if (playing) {
            positionMs = positionProvider?.invoke()
                ?: (anchorPositionMs + (SystemClock.uptimeMillis() - anchorUptimeMs).coerceAtLeast(0L))
            updateCurrentIndex(
                nextIndex = CompactLyricRules.currentIndex(lines, positionMs),
                allowTransition = true,
            )
        }
        if (currentIndex >= 0) {
            visualIndexSpring.step(dtSec, SPRING_OMEGA, SPRING_ZETA)
        }
        postInvalidateOnAnimation()
        scheduleFrame()
    }

    fun bind(
        content: LyricContent,
        positionMs: Long,
        isPlaying: Boolean,
        style: LyricDisplayStyle,
        animateTransitions: Boolean = true,
        useWordTiming: Boolean = true,
        secondaryMode: SecondaryLyricMode = SecondaryLyricMode.OFF,
    ) = bind(
        content.displayLines,
        CompactLyricRules.currentIndex(content.displayLines, positionMs),
        positionMs, isPlaying, style, animateTransitions, useWordTiming, secondaryMode,
    )

    fun bind(
        lines: List<LyricLine>,
        currentIndex: Int,
        positionMs: Long,
        isPlaying: Boolean,
        style: LyricDisplayStyle,
        animateTransitions: Boolean = true,
        useWordTiming: Boolean = true,
        secondaryMode: SecondaryLyricMode = SecondaryLyricMode.OFF,
    ) {
        val nowMs = SystemClock.uptimeMillis()
        val contentChanged = this.lines !== lines
        val wasPlaying = playing
        val predictedPosition = if (wasPlaying) {
            anchorPositionMs + (nowMs - anchorUptimeMs).coerceAtLeast(0L)
        } else this.positionMs
        val jumped = abs(predictedPosition - positionMs) > POSITION_RESYNC_THRESHOLD_MS
        val sizeChanged = this.style.textSizeSp != style.textSizeSp ||
            this.style.currentLineEnlargedDxSp != style.currentLineEnlargedDxSp ||
            this.style.currentLineEnlarged != style.currentLineEnlarged
        this.lines = lines
        this.style = style
        this.animate = animateTransitions
        this.useWordTiming = useWordTiming
        this.secondaryMode = secondaryMode
        this.effectiveSecondaryMode = LyricParser.resolveEffectiveSecondaryMode(lines, secondaryMode)
        this.playing = isPlaying
        if (positionProvider != null || contentChanged || !wasPlaying || !isPlaying || jumped) {
            anchorPositionMs = positionMs
            anchorUptimeMs = nowMs
            this.positionMs = positionMs
        }
        if (contentChanged) {
            this.currentIndex = currentIndex
            visualIndexSpring.snapTo(currentIndex.coerceAtLeast(0).toFloat())
        } else {
            updateCurrentIndex(
                nextIndex = currentIndex,
                allowTransition = isPlaying && !jumped && animateTransitions && renderingActive,
            )
        }
        if (!wasPlaying && isPlaying) {
            lastFrameTimeNanos = 0L
        }
        contentDescription = lines.getOrNull(this.currentIndex)?.lineText.orEmpty()
        if (sizeChanged) requestLayout()
        invalidate()
        scheduleFrame()
    }

    fun setRenderingActive(active: Boolean) {
        if (renderingActive == active) return
        renderingActive = active
        if (!active) {
            if (playing) {
                positionMs = positionProvider?.invoke()
                    ?: (anchorPositionMs + (SystemClock.uptimeMillis() - anchorUptimeMs).coerceAtLeast(0L))
            }
            removeFrame()
        } else {
            val nowMs = SystemClock.uptimeMillis()
            lastFrameTimeNanos = 0L
            positionProvider?.takeIf { lines.isNotEmpty() }?.let { provider ->
                positionMs = provider.invoke()
                updateCurrentIndex(
                    nextIndex = CompactLyricRules.currentIndex(lines, positionMs),
                    allowTransition = false,
                )
                invalidate()
            }
            anchorPositionMs = positionMs
            anchorUptimeMs = nowMs
            scheduleFrame()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        scheduleFrame()
    }

    override fun onDetachedFromWindow() {
        removeFrame()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) {
            lastFrameTimeNanos = 0L
            positionProvider?.takeIf { lines.isNotEmpty() }?.let { provider ->
                positionMs = provider.invoke()
                updateCurrentIndex(
                    nextIndex = CompactLyricRules.currentIndex(lines, positionMs),
                    allowTransition = false,
                )
                invalidate()
            }
            scheduleFrame()
        } else {
            removeFrame()
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            lastFrameTimeNanos = 0L
            positionProvider?.takeIf { lines.isNotEmpty() }?.let { provider ->
                positionMs = provider.invoke()
                updateCurrentIndex(
                    nextIndex = CompactLyricRules.currentIndex(lines, positionMs),
                    allowTransition = false,
                )
                invalidate()
            }
            scheduleFrame()
        } else {
            removeFrame()
        }
    }

    private fun canRenderFrames(): Boolean =
        renderingActive && isShown && windowVisibility == VISIBLE &&
            animate && ValueAnimator.areAnimatorsEnabled() && lines.isNotEmpty()

    private fun scheduleFrame() {
        if (!framePosted && canRenderFrames() && playing) {
            framePosted = true
            choreographer.postFrameCallback(frameCallback)
        }
    }

    private fun removeFrame() {
        if (framePosted) {
            choreographer.removeFrameCallback(frameCallback)
            framePosted = false
        }
    }

    private fun updateCurrentIndex(nextIndex: Int, allowTransition: Boolean) {
        if (nextIndex == currentIndex) return
        val difference = abs(nextIndex - currentIndex)
        val smooth = allowTransition && currentIndex >= 0 && nextIndex >= 0 &&
            difference in 1..6 && ValueAnimator.areAnimatorsEnabled()
        currentIndex = nextIndex
        if (smooth) {
            visualIndexSpring.target = nextIndex.toFloat()
        } else {
            visualIndexSpring.snapTo(nextIndex.coerceAtLeast(0).toFloat())
        }
        contentDescription = lines.getOrNull(nextIndex)?.lineText.orEmpty()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        paint.textSize = currentSize()
        val row = paint.fontMetrics.run { descent - ascent } + dp(10f)
        setMeasuredDimension(
            resolveSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize((row * 3 + paddingTop + paddingBottom).toInt(), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val available = (width - paddingLeft - paddingRight).toFloat()
        if (available <= 0 || currentIndex !in lines.indices) return
        if (effectiveSecondaryMode != SecondaryLyricMode.OFF) {
            drawDualLineCurrent(canvas, available)
            return
        }
        val row = (height - paddingTop - paddingBottom) / 3f
        val visualIndex = if (animate && ValueAnimator.areAnimatorsEnabled()) {
            visualIndexSpring.value
        } else {
            currentIndex.toFloat()
        }
        val first = (floor(visualIndex).toInt() - 2).coerceAtLeast(0)
        val last = (floor(visualIndex).toInt() + 3).coerceAtMost(lines.lastIndex)
        val normalColor = style.resolvedNormalColor()

        for (index in first..last) {
            val distance = index - visualIndex
            val absDistance = abs(distance)
            if (absDistance >= 1.7f) continue
            val rowAlpha = if (absDistance <= 1f) 1f
                else ((1.7f - absDistance) / 0.7f).coerceIn(0f, 1f)
            val emphasis = (1f - absDistance).coerceIn(0f, 1f)
            val line = lines[index]
            val selected = index == currentIndex
            paint.textSize = sp(style.textSizeSp +
                if (style.currentLineEnlarged) style.currentLineEnlargedDxSp * emphasis else 0f)
            paint.isFakeBoldText = style.currentLineBold && emphasis >= .5f
            val text = if (selected) line.lineText else
                TextUtils.ellipsize(line.lineText, paint, available, TextUtils.TruncateAt.END).toString()
            val centerY = paddingTop + (distance + 1.5f) * row
            val baseline = centerY - (paint.ascent() + paint.descent()) / 2f
            val textWidth = paint.measureText(text)
            val overflow = (textWidth - available).coerceAtLeast(0f)
            val origin = if (overflow > 0f) paddingLeft.toFloat()
                else if (selected) paddingLeft + (available - textWidth) / 2f
                else when (style.alignment) {
                    LyricAlignment.START -> paddingLeft.toFloat()
                    LyricAlignment.CENTER -> paddingLeft + (available - textWidth) / 2f
                    LyricAlignment.END -> width - paddingRight - textWidth
                }
            val offset = if (selected && overflow > 0f && animate &&
                ValueAnimator.areAnimatorsEnabled()) {
                val end = lines.getOrNull(index + 1)?.startTime
                    ?.takeIf { it > line.startTime } ?: line.endTime
                CompactLyricRules.horizontalOffset(
                    overflow, resources.displayMetrics.density,
                    positionMs - line.startTime, end - line.startTime,
                )
            } else 0f
            val x = origin - offset
            val layer = if (selected && overflow > 0f) {
                canvas.saveLayer(
                    paddingLeft.toFloat(), 0f,
                    (width - paddingRight).toFloat(), height.toFloat(), null,
                )
            } else canvas.save()
            canvas.clipRect(paddingLeft.toFloat(), 0f, (width - paddingRight).toFloat(), height.toFloat())
            val baseColor = if (useWordTiming && line.hasWordTiming)
                style.normalColorArgb else style.currentColorArgb
            paint.color = withAlpha(blendColor(normalColor, baseColor, emphasis), rowAlpha)
            drawLine(canvas, line, text, x, baseline, selected)
            if (selected && useWordTiming && line.hasWordTiming) {
                val sung = line.words.sumOf {
                    (paint.measureText(it.word) * CompactLyricRules.wordProgress(it, positionMs)).toDouble()
                }.toFloat()
                canvas.save()
                canvas.clipRect(x, 0f, x + sung, height.toFloat())
                paint.color = withAlpha(style.currentColorArgb, rowAlpha)
                drawLine(canvas, line, text, x, baseline, true)
                canvas.restore()
            }
            if (selected && overflow > 0f) {
                ensureFadeShader(available)
                maskPaint.shader = fadeShader
                canvas.drawRect(
                    paddingLeft.toFloat(), 0f,
                    (width - paddingRight).toFloat(), height.toFloat(), maskPaint,
                )
            }
            canvas.restoreToCount(layer)
        }
    }

    /** 开启副歌词时封面下方展示单组「主词 + 副词」（类桌面歌词样式），副歌词跟随主词进度染色。 */
    private fun drawDualLineCurrent(canvas: Canvas, available: Float) {
        val line = lines[currentIndex]
        val endTimeMs = lines.getOrNull(currentIndex + 1)?.startTime
            ?.takeIf { it > line.startTime } ?: line.endTime
        val secondaryText = line.secondaryText(effectiveSecondaryMode).orEmpty()
        val hasSecondary = secondaryText.isNotBlank()

        val mainSize = currentSize()
        paint.textSize = mainSize
        paint.isFakeBoldText = style.currentLineBold
        val mainMetrics = paint.fontMetrics
        val mainHeight = mainMetrics.descent - mainMetrics.ascent

        val usableHeight = (height - paddingTop - paddingBottom).toFloat().coerceAtLeast(mainHeight)
        var subSize = if (hasSecondary) (mainSize - sp(1f)).coerceAtLeast(sp(11f)) else 0f
        var gap = if (hasSecondary) max(dp(8f), mainSize * 0.34f) else 0f
        var subAscent = 0f
        var subHeight = 0f

        if (hasSecondary) {
            paint.textSize = subSize
            var subMetrics = paint.fontMetrics
            subHeight = subMetrics.descent - subMetrics.ascent
            if (mainHeight + gap + subHeight > usableHeight) {
                gap = max(dp(4f), (usableHeight - mainHeight - subHeight).coerceAtMost(gap))
                if (mainHeight + gap + subHeight > usableHeight) {
                    subSize = (usableHeight - mainHeight - gap).coerceAtLeast(sp(10f))
                    paint.textSize = subSize
                    subMetrics = paint.fontMetrics
                    subHeight = subMetrics.descent - subMetrics.ascent
                }
            }
            subAscent = subMetrics.ascent
        }

        val totalH = if (hasSecondary) mainHeight + gap + subHeight else mainHeight
        val topY = paddingTop + ((height - paddingTop - paddingBottom) - totalH) / 2f
        val mainBaseline = topY - mainMetrics.ascent
        val subBaseline = if (hasSecondary) topY + mainHeight + gap - subAscent else 0f

        // 1) 主词行（中心对齐 + 超长随播放缓动平移 + 逐字染色）
        paint.textSize = mainSize
        val mainText = line.lineText
        val mainWidth = paint.measureText(mainText)
        val mainOverflow = (mainWidth - available).coerceAtLeast(0f)
        val mainOrigin = if (mainOverflow > 0f) paddingLeft.toFloat() else paddingLeft + (available - mainWidth) / 2f
        val mainOffset = if (mainOverflow > 0f && animate && ValueAnimator.areAnimatorsEnabled()) {
            CompactLyricRules.horizontalOffset(
                mainOverflow,
                resources.displayMetrics.density,
                positionMs - line.startTime,
                endTimeMs - line.startTime,
            )
        } else 0f
        val mainX = mainOrigin - mainOffset

        val mainLayer = if (mainOverflow > 0f) {
            canvas.saveLayer(
                paddingLeft.toFloat(), 0f,
                (width - paddingRight).toFloat(), height.toFloat(), null,
            )
        } else canvas.save()
        canvas.clipRect(paddingLeft.toFloat(), 0f, (width - paddingRight).toFloat(), height.toFloat())
        paint.color = if (useWordTiming && line.hasWordTiming) style.normalColorArgb else style.currentColorArgb
        drawLine(canvas, line, mainText, mainX, mainBaseline, true)
        if (useWordTiming && line.hasWordTiming) {
            val sung = line.words.sumOf {
                (paint.measureText(it.word) * CompactLyricRules.wordProgress(it, positionMs)).toDouble()
            }.toFloat()
            canvas.save()
            canvas.clipRect(mainX, 0f, mainX + sung, height.toFloat())
            paint.color = style.currentColorArgb
            drawLine(canvas, line, mainText, mainX, mainBaseline, true)
            canvas.restore()
        }
        if (mainOverflow > 0f) {
            ensureFadeShader(available)
            maskPaint.shader = fadeShader
            canvas.drawRect(
                paddingLeft.toFloat(), 0f,
                (width - paddingRight).toFloat(), height.toFloat(), maskPaint,
            )
        }
        canvas.restoreToCount(mainLayer)

        if (!hasSecondary) return

        // 2) 副词行（按主词进度染色 + 超长同步平移）
        val progress = SecondaryLyricCanvasDrawer.computeMainLineProgress(
            line = line,
            lineEndMs = endTimeMs,
            positionMs = positionMs,
            wordMode = useWordTiming && line.hasWordTiming,
        )
        paint.textSize = subSize
        val subWidth = paint.measureText(secondaryText)
        val subOverflow = (subWidth - available).coerceAtLeast(0f)
        val subX = if (subOverflow <= 0f) {
            paddingLeft + (available - subWidth) / 2f
        } else {
            paddingLeft - subOverflow * progress
        }

        val subLayer = if (subOverflow > 0f) {
            canvas.saveLayer(
                paddingLeft.toFloat(), 0f,
                (width - paddingRight).toFloat(), height.toFloat(), null,
            )
        } else canvas.save()
        canvas.clipRect(paddingLeft.toFloat(), 0f, (width - paddingRight).toFloat(), height.toFloat())
        paint.color = style.normalColorArgb
        canvas.drawText(secondaryText, subX, subBaseline, paint)
        if (progress > 0f && subWidth > 0f) {
            canvas.save()
            canvas.clipRect(subX, topY + mainHeight, subX + subWidth * progress, height.toFloat())
            paint.color = style.currentColorArgb
            canvas.drawText(secondaryText, subX, subBaseline, paint)
            canvas.restore()
        }
        if (subOverflow > 0f) {
            ensureFadeShader(available)
            maskPaint.shader = fadeShader
            canvas.drawRect(
                paddingLeft.toFloat(), 0f,
                (width - paddingRight).toFloat(), height.toFloat(), maskPaint,
            )
        }
        canvas.restoreToCount(subLayer)
    }

    private fun drawLine(
        canvas: Canvas, line: LyricLine, text: String,
        x: Float, baseline: Float, selected: Boolean,
    ) {
        if (!selected || !useWordTiming || !style.wordScaleEnabled ||
            !line.hasWordTiming || !animate || !ValueAnimator.areAnimatorsEnabled()) {
            canvas.drawText(text, x, baseline, paint)
            return
        }
        var cursor = x
        line.words.forEach { word ->
            val wordWidth = paint.measureText(word.word)
            val active = positionMs >= word.startTime && positionMs < word.endTime
            canvas.save()
            if (active) {
                val scale = 1f + .14f * sin(
                    CompactLyricRules.wordProgress(word, positionMs) * PI,
                ).toFloat()
                canvas.scale(scale, scale, cursor + wordWidth / 2f, baseline)
            }
            canvas.drawText(word.word, cursor, baseline, paint)
            canvas.restore()
            cursor += wordWidth
        }
    }

    private fun ensureFadeShader(available: Float) {
        val left = paddingLeft.toFloat()
        val right = width - paddingRight.toFloat()
        if (fadeShader != null && fadeLeft == left && fadeRight == right) return
        val fade = dp(16f).coerceAtMost(available / 2f)
        fadeShader = LinearGradient(
            left, 0f, right, 0f,
            intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK, Color.TRANSPARENT),
            floatArrayOf(0f, fade / available, 1f - fade / available, 1f),
            Shader.TileMode.CLAMP,
        )
        fadeLeft = left
        fadeRight = right
    }

    private fun blendColor(from: Int, to: Int, fraction: Float): Int {
        val p = fraction.coerceIn(0f, 1f)
        fun channel(a: Int, b: Int) = (a + (b - a) * p).roundToInt()
        return Color.argb(
            channel(Color.alpha(from), Color.alpha(to)),
            channel(Color.red(from), Color.red(to)),
            channel(Color.green(from), Color.green(to)),
            channel(Color.blue(from), Color.blue(to)),
        )
    }

    private fun withAlpha(color: Int, factor: Float): Int =
        Color.argb((Color.alpha(color) * factor).roundToInt().coerceIn(0, 255),
            Color.red(color), Color.green(color), Color.blue(color))

    private fun currentSize() = sp(style.textSizeSp +
        if (style.currentLineEnlarged) style.currentLineEnlargedDxSp else 0)
    private fun dp(value: Float) = value * resources.displayMetrics.density
    private fun sp(value: Float) = value * resources.displayMetrics.scaledDensity

    private companion object {
        private const val POSITION_RESYNC_THRESHOLD_MS = 120L
        private const val SPRING_OMEGA = 14.5f
        private const val SPRING_ZETA = 0.88f
    }
}
