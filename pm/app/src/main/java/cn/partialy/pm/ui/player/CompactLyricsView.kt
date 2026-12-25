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
import cn.partialy.pm.ui.player.font.ActiveLyricTypeface
import cn.partialy.pm.ui.player.font.LyricFontManager
import cn.partialy.pm.ui.player.lyricstyle.LyricFrameRateLimiter
import cn.partialy.pm.ui.player.lyricstyle.LyricIdleFramePolicy
import cn.partialy.pm.ui.player.lyricstyle.SecondaryLyricCanvasDrawer
import cn.partialy.pm.ui.player.lyricstyle.easeOutCubic
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 封面双行歌词：
 * - 有翻译/音译时：第 1 行当前正文 + 第 2 行翻译/音译（更小字号）；
 * - 无翻译时：第 1 行当前行 + 第 2 行下一句（更小字号）；
 * - 顺播切句时旧第 1 行支持 yixi 同款星尘粒子退场消散，第 2 行平滑上移接棒；
 * - 媒体位置由 Activity 校准，离开封面页或宿主停止立即取消帧回调。
 */
class CompactLyricsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    var positionProvider: (() -> Long)? = null

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private var activeFont: ActiveLyricTypeface = LyricFontManager.getInstance(context).currentActiveTypeface()
    private val fontListener: (ActiveLyricTypeface) -> Unit = { font ->
        if (activeFont.version != font.version || activeFont.fontId != font.fontId) {
            activeFont = font
            clearMeasureCache()
            invalidate()
        }
    }
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val particleEngine = CompactLyricParticleEngine()
    private val frameLimiter = LyricFrameRateLimiter()
    private val choreographer = Choreographer.getInstance()

    private var framePosted = false
    private var boundaryWakeDueUptimeMs = 0L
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
    private var particleDisperseEnabled = true
    private var singleLineOnly = false

    private var fadeShader: Shader? = null
    private var fadeLeft = Float.NaN
    private var fadeRight = Float.NaN

    // 切句过渡状态
    private var transitionActive = false
    private var transitionElapsedMs = 0f
    private var transitionFromIndex = -1
    private var outgoingLine: LyricLine? = null
    private var outgoingSecondary: String? = null
    private var outgoingMainX = 0f
    private var outgoingSubX = 0f
    private var outgoingHadSecondary = false
    private var outgoingUseParticles = false

    // 主行 / 副行 / 下一句预览测量缓存（消除 onDraw 每帧重复 measureText 与 ellipsize 字符串分配）
    private var cachedPrimaryLine: LyricLine? = null
    private var cachedPrimarySizeBits = 0
    private var cachedPrimaryBold = false
    private var cachedPrimaryTextWidth = 0f
    private var cachedWordWidths = FloatArray(0)

    private var cachedSubText: String? = null
    private var cachedSubSizeBits = 0
    private var cachedSubBold = false
    private var cachedSubWidth = 0f

    private var cachedNextText: String? = null
    private var cachedNextAvailableBits = 0
    private var cachedNextSizeBits = 0
    private var cachedNextEllipsized = ""
    private var cachedNextWidth = 0f

    private val boundaryWakeRunnable = Runnable {
        boundaryWakeDueUptimeMs = 0L
        if (!canRenderFrames() || !playing) return@Runnable
        val nowUptimeMs = SystemClock.uptimeMillis()
        positionMs = positionProvider?.invoke()
            ?: (anchorPositionMs + (nowUptimeMs - anchorUptimeMs).coerceAtLeast(0L))
        val prevIdx = currentIndex
        updateCurrentIndex(
            nextIndex = CompactLyricRules.currentIndex(lines, positionMs),
            allowTransition = true,
        )
        if (prevIdx != currentIndex || transitionActive || particleEngine.isActive) {
            invalidate()
        }
        updateScheduling(forceReschedule = true)
    }

    private fun clearMeasureCache() {
        cachedPrimaryLine = null
        cachedPrimaryTextWidth = 0f
        cachedSubText = null
        cachedSubWidth = 0f
        cachedNextText = null
        cachedNextEllipsized = ""
        cachedNextWidth = 0f
    }

    private fun ensurePrimaryMetrics(line: LyricLine, textSize: Float, bold: Boolean): Float {
        val sizeBits = textSize.toRawBits()
        if (cachedPrimaryLine === line && cachedPrimarySizeBits == sizeBits && cachedPrimaryBold == bold) {
            return cachedPrimaryTextWidth
        }
        paint.textSize = textSize
        activeFont.applyToPaint(paint, bold)
        val total = paint.measureText(line.lineText)
        val wordCount = line.words.size
        if (cachedWordWidths.size < wordCount) {
            cachedWordWidths = FloatArray(wordCount)
        }
        for (i in 0 until wordCount) {
            cachedWordWidths[i] = paint.measureText(line.words[i].word)
        }
        cachedPrimaryLine = line
        cachedPrimarySizeBits = sizeBits
        cachedPrimaryBold = bold
        cachedPrimaryTextWidth = total
        return total
    }

    private fun ensureSubMetrics(text: String, textSize: Float, bold: Boolean): Float {
        val sizeBits = textSize.toRawBits()
        if (cachedSubText == text && cachedSubSizeBits == sizeBits && cachedSubBold == bold) {
            return cachedSubWidth
        }
        paint.textSize = textSize
        activeFont.applyToPaint(paint, bold)
        val w = paint.measureText(text)
        cachedSubText = text
        cachedSubSizeBits = sizeBits
        cachedSubBold = bold
        cachedSubWidth = w
        return w
    }

    private fun ensureNextPreviewMetrics(text: String, available: Float, textSize: Float): Pair<String, Float> {
        val availBits = available.toRawBits()
        val sizeBits = textSize.toRawBits()
        if (cachedNextText == text && cachedNextAvailableBits == availBits && cachedNextSizeBits == sizeBits) {
            return cachedNextEllipsized to cachedNextWidth
        }
        paint.textSize = textSize
        activeFont.applyToPaint(paint, false)
        val ellipsized = TextUtils.ellipsize(
            text,
            paint,
            available,
            TextUtils.TruncateAt.END,
        ).toString()
        val w = paint.measureText(ellipsized)
        cachedNextText = text
        cachedNextAvailableBits = availBits
        cachedNextSizeBits = sizeBits
        cachedNextEllipsized = ellipsized
        cachedNextWidth = w
        return ellipsized to w
    }

    private fun needsContinuousFrames(): Boolean {
        if (!canRenderFrames()) return false
        if (transitionActive || particleEngine.isActive) return true
        if (!playing || currentIndex !in lines.indices) return false
        val line = lines[currentIndex]
        val available = (width - paddingLeft - paddingRight).toFloat()
        if (available > 0f) {
            val primarySize = currentSize()
            val primaryW = ensurePrimaryMetrics(line, primarySize, style.currentLineBold)
            if (primaryW > available) return true
            val subText = line.secondaryText(effectiveSecondaryMode)?.takeIf { it.isNotBlank() }
            if (subText != null) {
                val subW = ensureSubMetrics(subText, secondaryLineSize(primarySize), style.currentLineBold)
                if (subW > available) return true
            }
        }
        if (useWordTiming && line.hasWordTiming && line.words.isNotEmpty()) {
            val firstStart = line.words.first().startTime
            val lastEnd = line.words.fold(line.startTime) { acc, w -> maxOf(acc, w.endTime) }
            if (positionMs in firstStart..(lastEnd + 200L)) return true
        }
        return false
    }

    private fun updateScheduling(forceReschedule: Boolean) {
        if (needsContinuousFrames()) {
            clearBoundaryWake()
            scheduleFrame()
        } else {
            removeChoreographerFrame()
            if (canRenderFrames() && playing) {
                scheduleBoundaryWake(forceReschedule)
            } else {
                clearBoundaryWake()
            }
        }
    }

    private fun scheduleBoundaryWake(forceReschedule: Boolean) {
        if (!canRenderFrames() || !playing) {
            clearBoundaryWake()
            return
        }
        val nowUptimeMs = SystemClock.uptimeMillis()
        val nextBoundary = LyricIdleFramePolicy.findNextWakeBoundaryMs(
            lines = lines,
            interludes = emptyList(),
            outroStartMs = null,
            currentLine = lines.getOrNull(currentIndex),
            useWordTiming = useWordTiming,
            nowMs = positionMs,
        )
        val waitMs = LyricIdleFramePolicy.computeWakeDelayMs(positionMs, nextBoundary)
        val nextDue = nowUptimeMs + waitMs
        if (LyricIdleFramePolicy.shouldKeepExistingWake(nowUptimeMs, boundaryWakeDueUptimeMs, nextDue, forceReschedule)) {
            return
        }
        clearBoundaryWake()
        boundaryWakeDueUptimeMs = nextDue
        postDelayed(boundaryWakeRunnable, waitMs)
    }

    private fun clearBoundaryWake() {
        removeCallbacks(boundaryWakeRunnable)
        boundaryWakeDueUptimeMs = 0L
    }

    private fun removeChoreographerFrame() {
        if (framePosted) {
            choreographer.removeFrameCallback(frameCallback)
            framePosted = false
        }
    }

    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos ->
        framePosted = false
        if (!canRenderFrames() || (!playing && !transitionActive && !particleEngine.isActive)) {
            return@FrameCallback
        }
        val dtMs = if (lastFrameTimeNanos > 0L) {
            ((frameTimeNanos - lastFrameTimeNanos) / 1_000_000f).coerceIn(1f, 32f)
        } else {
            16f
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
        if (transitionActive) {
            transitionElapsedMs += dtMs
            if (transitionElapsedMs >= TRANSITION_DURATION_MS) {
                transitionActive = false
                outgoingLine = null
                outgoingSecondary = null
            }
        }
        particleEngine.step(dtMs)

        if (frameLimiter.shouldDrawNanos(frameTimeNanos)) {
            postInvalidateOnAnimation()
        }
        updateScheduling(forceReschedule = false)
    }

    fun bind(
        content: LyricContent,
        positionMs: Long,
        isPlaying: Boolean,
        style: LyricDisplayStyle,
        animateTransitions: Boolean = true,
        useWordTiming: Boolean = true,
        secondaryMode: SecondaryLyricMode = SecondaryLyricMode.OFF,
        particleDisperseEnabled: Boolean = this.particleDisperseEnabled,
        singleLineOnly: Boolean = false,
    ) = bind(
        content.displayLines,
        CompactLyricRules.currentIndex(content.displayLines, positionMs),
        positionMs,
        isPlaying,
        style,
        animateTransitions,
        useWordTiming,
        secondaryMode,
        particleDisperseEnabled,
        singleLineOnly,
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
        particleDisperseEnabled: Boolean = this.particleDisperseEnabled,
        singleLineOnly: Boolean = false,
    ) {
        val nowMs = SystemClock.uptimeMillis()
        val contentChanged = this.lines !== lines
        val wasPlaying = playing
        val predictedPosition = if (wasPlaying) {
            anchorPositionMs + (nowMs - anchorUptimeMs).coerceAtLeast(0L)
        } else {
            this.positionMs
        }
        val jumped = abs(predictedPosition - positionMs) > POSITION_RESYNC_THRESHOLD_MS
        val sizeChanged = this.style.textSizeSp != style.textSizeSp ||
            this.style.currentLineEnlargedDxSp != style.currentLineEnlargedDxSp ||
            this.style.currentLineEnlarged != style.currentLineEnlarged ||
            this.singleLineOnly != singleLineOnly

        this.lines = lines
        this.style = style
        this.animate = animateTransitions
        this.useWordTiming = useWordTiming
        this.secondaryMode = secondaryMode
        this.singleLineOnly = singleLineOnly
        this.effectiveSecondaryMode = if (singleLineOnly) {
            SecondaryLyricMode.OFF
        } else {
            LyricParser.resolveEffectiveSecondaryMode(lines, secondaryMode)
        }
        this.particleDisperseEnabled = particleDisperseEnabled
        this.playing = isPlaying

        if (!particleDisperseEnabled || !animateTransitions || jumped || contentChanged) {
            clearTransitionAndParticles()
        }
        if (positionProvider != null || contentChanged || !wasPlaying || !isPlaying || jumped) {
            anchorPositionMs = positionMs
            anchorUptimeMs = nowMs
            this.positionMs = positionMs
        }
        if (contentChanged) {
            clearMeasureCache()
            this.currentIndex = currentIndex
        } else {
            updateCurrentIndex(
                nextIndex = currentIndex,
                allowTransition = isPlaying && !jumped && animateTransitions && renderingActive,
            )
        }
        if (!wasPlaying && isPlaying) {
            lastFrameTimeNanos = 0L
            frameLimiter.reset()
        }
        contentDescription = lines.getOrNull(this.currentIndex)?.lineText.orEmpty()
        if (sizeChanged) requestLayout()
        invalidate()
        updateScheduling(forceReschedule = contentChanged || jumped || !wasPlaying)
    }

    fun setRenderingActive(active: Boolean) {
        if (renderingActive == active) return
        renderingActive = active
        if (!active) {
            if (playing) {
                positionMs = positionProvider?.invoke()
                    ?: (anchorPositionMs + (SystemClock.uptimeMillis() - anchorUptimeMs).coerceAtLeast(0L))
            }
            clearTransitionAndParticles()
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
        val fontManager = LyricFontManager.getInstance(context)
        val latest = fontManager.currentActiveTypeface()
        if (activeFont.version != latest.version || activeFont.fontId != latest.fontId) {
            activeFont = latest
            clearMeasureCache()
        }
        fontManager.addListener(fontListener)
        scheduleFrame()
    }

        override fun onDetachedFromWindow() {
        LyricFontManager.getInstance(context).removeListener(fontListener)
        removeFrame()
        clearTransitionAndParticles()
        clearMeasureCache()
        particleEngine.release()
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
            clearTransitionAndParticles()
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
            clearTransitionAndParticles()
            removeFrame()
        }
    }

    private fun canRenderFrames(): Boolean =
        renderingActive && isShown && windowVisibility == VISIBLE &&
            animate && ValueAnimator.areAnimatorsEnabled() && lines.isNotEmpty()

    private fun scheduleFrame() {
        if (!framePosted && canRenderFrames() && (playing || transitionActive || particleEngine.isActive)) {
            framePosted = true
            choreographer.postFrameCallback(frameCallback)
        }
    }

    private fun removeFrame() {
        clearBoundaryWake()
        removeChoreographerFrame()
    }

    private fun clearTransitionAndParticles() {
        transitionActive = false
        transitionElapsedMs = 0f
        transitionFromIndex = -1
        outgoingLine = null
        outgoingSecondary = null
        outgoingUseParticles = false
        particleEngine.clear()
    }

    private fun updateCurrentIndex(nextIndex: Int, allowTransition: Boolean) {
        if (nextIndex == currentIndex) return
        val prevIndex = currentIndex
        val difference = nextIndex - prevIndex
        val smoothForward = allowTransition &&
            prevIndex >= 0 &&
            nextIndex >= 0 &&
            difference in 1..MAX_TRANSITION_DELTA &&
            ValueAnimator.areAnimatorsEnabled() &&
            width > 0 &&
            height > 0

        if (smoothForward) {
            startTransitionFrom(prevIndex)
        } else {
            clearTransitionAndParticles()
        }
        currentIndex = nextIndex
        contentDescription = lines.getOrNull(nextIndex)?.lineText.orEmpty()
    }

    private fun startTransitionFrom(prevIndex: Int) {
        val prevLine = lines.getOrNull(prevIndex) ?: return
        val available = (width - paddingLeft - paddingRight).toFloat()
        if (available <= 0f) return

        val primarySize = currentSize()
        val secondarySize = secondaryLineSize(primarySize)
        val metrics = computeRowMetrics(primarySize, secondarySize)

        paint.textSize = primarySize
        activeFont.applyToPaint(paint, style.currentLineBold)
        val mainText = prevLine.lineText
        val mainW = paint.measureText(mainText)
        val mainOverflow = (mainW - available).coerceAtLeast(0f)
        val mainOrigin = if (mainOverflow > 0f) paddingLeft.toFloat() else paddingLeft + (available - mainW) / 2f
        val prevEnd = lines.getOrNull(prevIndex + 1)?.startTime
            ?.takeIf { it > prevLine.startTime } ?: prevLine.endTime
        val mainOffset = if (mainOverflow > 0f && animate && ValueAnimator.areAnimatorsEnabled()) {
            CompactLyricRules.horizontalOffset(
                mainOverflow,
                resources.displayMetrics.density,
                positionMs - prevLine.startTime,
                prevEnd - prevLine.startTime,
            )
        } else {
            0f
        }
        val drawX = mainOrigin - mainOffset
        val mainBaseline = metrics.row1CenterY - (paint.ascent() + paint.descent()) / 2f

        val prevSecondary = if (singleLineOnly) {
            null
        } else {
            prevLine.secondaryText(effectiveSecondaryMode)?.takeIf { it.isNotBlank() }
        }
        var subX = 0f
        if (prevSecondary != null) {
            paint.textSize = secondarySize
            activeFont.applyToPaint(paint, style.currentLineBold)
            val subW = paint.measureText(prevSecondary)
            val subOverflow = (subW - available).coerceAtLeast(0f)
            val progress = SecondaryLyricCanvasDrawer.computeMainLineProgress(
                line = prevLine,
                lineEndMs = prevEnd,
                positionMs = positionMs,
                wordMode = useWordTiming && prevLine.hasWordTiming,
            )
            subX = if (subOverflow <= 0f) {
                paddingLeft + (available - subW) / 2f
            } else {
                paddingLeft - subOverflow * progress
            }
        }

        outgoingLine = prevLine
        outgoingSecondary = prevSecondary
        outgoingMainX = drawX
        outgoingSubX = subX
        outgoingHadSecondary = prevSecondary != null
        transitionFromIndex = prevIndex
        transitionElapsedMs = 0f
        transitionActive = true

        if (particleDisperseEnabled) {
            paint.textSize = primarySize
            activeFont.applyToPaint(paint, style.currentLineBold)
            particleEngine.triggerDisperse(
                text = mainText,
                paint = paint,
                drawX = drawX,
                baselineY = mainBaseline,
                clipLeft = paddingLeft.toFloat(),
                clipRight = (width - paddingRight).toFloat(),
                primaryColorArgb = style.currentColorArgb,
                density = resources.displayMetrics.density,
            )
            outgoingUseParticles = particleEngine.isActive
        } else {
            particleEngine.clear()
            outgoingUseParticles = false
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val primarySize = currentSize()
        paint.textSize = primarySize
        activeFont.applyToPaint(paint, style.currentLineBold)
        val primaryH = paint.fontMetrics.run { descent - ascent }

        val desiredH = if (singleLineOnly) {
            (dp(8f) + primaryH + dp(6f) + paddingTop + paddingBottom).roundToInt()
        } else {
            val secondarySize = secondaryLineSize(primarySize)
            paint.textSize = secondarySize
            activeFont.applyToPaint(paint, false)
            val secondaryH = paint.fontMetrics.run { descent - ascent }

            val topHeadroom = dp(14f)
            val rowGap = max(dp(8f), primarySize * 0.30f)
            val bottomPad = dp(6f)
            (topHeadroom + primaryH + rowGap + secondaryH + bottomPad + paddingTop + paddingBottom)
                .roundToInt()
        }

        setMeasuredDimension(
            resolveSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val available = (width - paddingLeft - paddingRight).toFloat()
        if (available <= 0f || currentIndex !in lines.indices) return

        val primarySize = currentSize()
        val secondarySize = secondaryLineSize(primarySize)
        val metrics = computeRowMetrics(primarySize, secondarySize)
        val transitionProgress = if (transitionActive) {
            (transitionElapsedMs / TRANSITION_DURATION_MS).coerceIn(0f, 1f)
        } else {
            1f
        }
        val ease = easeOutCubic(transitionProgress)

        // 1) 退场旧行（先画退场旧文字，避免遮盖即将接棒的新行）
        if (transitionActive && outgoingLine != null) {
            drawOutgoingLayer(canvas, available, primarySize, secondarySize, metrics, transitionProgress, ease)
        }

        // 2) 当前双行展示
        val line = lines[currentIndex]
        val endTimeMs = lines.getOrNull(currentIndex + 1)?.startTime
            ?.takeIf { it > line.startTime } ?: line.endTime
        val secondaryText = if (singleLineOnly) {
            null
        } else {
            line.secondaryText(effectiveSecondaryMode)?.takeIf { it.isNotBlank() }
        }
        val hasSecondary = secondaryText != null

        val normalColor = style.resolvedNormalColor()
        val isSeamlessStepUp = !singleLineOnly &&
            transitionActive &&
            !hasSecondary &&
            !outgoingHadSecondary &&
            currentIndex == transitionFromIndex + 1

        val row1Size: Float
        val row1CenterY: Float
        val row1Alpha: Float
        val row1Emphasis: Float
        if (isSeamlessStepUp) {
            row1Size = secondarySize + (primarySize - secondarySize) * ease
            row1CenterY = metrics.row2CenterY + (metrics.row1CenterY - metrics.row2CenterY) * ease
            row1Alpha = 1f
            row1Emphasis = ease
        } else {
            row1Size = primarySize
            row1CenterY = metrics.row1CenterY + if (transitionActive) dp(10f) * (1f - ease) else 0f
            row1Alpha = if (transitionActive) ease else 1f
            row1Emphasis = 1f
        }

        drawPrimaryCurrentLine(
            canvas = canvas,
            line = line,
            endTimeMs = endTimeMs,
            available = available,
            textSize = row1Size,
            centerY = row1CenterY,
            alphaFactor = row1Alpha,
            emphasis = row1Emphasis,
            normalColor = normalColor,
        )

        if (!singleLineOnly) {
            if (hasSecondary) {
                val subCenterY = metrics.row2CenterY + if (transitionActive) dp(12f) * (1f - ease) else 0f
                val subAlpha = if (transitionActive) ease else 1f
                drawCurrentSecondaryLine(
                    canvas = canvas,
                    line = line,
                    endTimeMs = endTimeMs,
                    secondaryText = secondaryText!!,
                    available = available,
                    textSize = secondarySize,
                    centerY = subCenterY,
                    alphaFactor = subAlpha,
                )
            } else {
                val nextLine = lines.getOrNull(currentIndex + 1)
                if (nextLine != null) {
                    val nextCenterY = metrics.row2CenterY + if (transitionActive) dp(10f) * (1f - ease) else 0f
                    val nextAlpha = if (transitionActive) ease else 1f
                    drawNextPreviewLine(
                        canvas = canvas,
                        nextLine = nextLine,
                        available = available,
                        textSize = secondarySize,
                        centerY = nextCenterY,
                        color = withAlpha(normalColor, nextAlpha),
                    )
                }
            }
        }

        // 3) 星尘粒子层（叠加最上层，允许在顶部呼吸区随风飘散）
        if (particleEngine.isActive) {
            particleEngine.draw(canvas, resources.displayMetrics.density)
        }
    }

    private fun drawOutgoingLayer(
        canvas: Canvas,
        available: Float,
        primarySize: Float,
        secondarySize: Float,
        metrics: RowMetrics,
        transitionProgress: Float,
        ease: Float,
    ) {
        val oldLine = outgoingLine ?: return
        val density = resources.displayMetrics.density

        val oldMainAlpha: Float
        val oldMainShiftY: Float
        if (outgoingUseParticles) {
            oldMainAlpha = CompactLyricParticleMath.disperseTextAlpha(particleEngine.rawProgress)
            oldMainShiftY = -2f * density * particleEngine.rawProgress
        } else {
            oldMainAlpha = (1f - transitionProgress / 0.55f).coerceIn(0f, 1f)
            oldMainShiftY = -14f * density * ease
        }

        if (oldMainAlpha > 0.01f) {
            paint.textSize = primarySize
            activeFont.applyToPaint(paint, style.currentLineBold)
            val baseline = metrics.row1CenterY + oldMainShiftY - (paint.ascent() + paint.descent()) / 2f
            val layer = canvas.saveLayer(
                paddingLeft.toFloat(),
                0f,
                (width - paddingRight).toFloat(),
                height.toFloat(),
                null,
            )
            canvas.clipRect(paddingLeft.toFloat(), 0f, (width - paddingRight).toFloat(), height.toFloat())
            paint.color = withAlpha(style.currentColorArgb, oldMainAlpha)
            canvas.drawText(oldLine.lineText, outgoingMainX, baseline, paint)
            val mainW = paint.measureText(oldLine.lineText)
            if (mainW > available) {
                ensureFadeShader(available)
                maskPaint.shader = fadeShader
                canvas.drawRect(
                    paddingLeft.toFloat(),
                    0f,
                    (width - paddingRight).toFloat(),
                    height.toFloat(),
                    maskPaint,
                )
            }
            canvas.restoreToCount(layer)
        }

        val oldSub = if (singleLineOnly) null else outgoingSecondary
        if (oldSub != null) {
            val subFadeDuration = if (outgoingUseParticles) 220f else 260f
            val subAlpha = (1f - transitionElapsedMs / subFadeDuration).coerceIn(0f, 1f)
            if (subAlpha > 0.01f) {
                paint.textSize = secondarySize
                activeFont.applyToPaint(paint, style.currentLineBold)
                val subShiftY = -4f * density * (1f - subAlpha)
                val subBaseline = metrics.row2CenterY + subShiftY - (paint.ascent() + paint.descent()) / 2f
                canvas.save()
                canvas.clipRect(paddingLeft.toFloat(), 0f, (width - paddingRight).toFloat(), height.toFloat())
                paint.color = withAlpha(style.currentColorArgb, subAlpha)
                canvas.drawText(oldSub, outgoingSubX, subBaseline, paint)
                canvas.restore()
            }
        }
    }

    private fun drawPrimaryCurrentLine(
        canvas: Canvas,
        line: LyricLine,
        endTimeMs: Long,
        available: Float,
        textSize: Float,
        centerY: Float,
        alphaFactor: Float,
        emphasis: Float,
        normalColor: Int,
    ) {
        if (alphaFactor <= 0.01f) return
        paint.textSize = textSize
        val wantPrimaryBold = style.currentLineBold && emphasis >= 0.5f
        activeFont.applyToPaint(paint, wantPrimaryBold)
        val text = line.lineText
        val textWidth = ensurePrimaryMetrics(line, textSize, wantPrimaryBold)
        val overflow = (textWidth - available).coerceAtLeast(0f)
        val origin = if (overflow > 0f) paddingLeft.toFloat() else paddingLeft + (available - textWidth) / 2f
        val offset = if (overflow > 0f && animate && ValueAnimator.areAnimatorsEnabled()) {
            CompactLyricRules.horizontalOffset(
                overflow,
                resources.displayMetrics.density,
                positionMs - line.startTime,
                endTimeMs - line.startTime,
            )
        } else {
            0f
        }
        val x = origin - offset
        val baseline = centerY - (paint.ascent() + paint.descent()) / 2f
        val padY = dp(4f)
        val layerTop = (baseline + paint.ascent() - padY).coerceAtLeast(0f)
        val layerBottom = (baseline + paint.descent() + padY).coerceAtMost(height.toFloat())

        val layer = if (overflow > 0f) {
            canvas.saveLayer(
                paddingLeft.toFloat(),
                layerTop,
                (width - paddingRight).toFloat(),
                layerBottom,
                null,
            )
        } else {
            canvas.save()
        }
        canvas.clipRect(paddingLeft.toFloat(), 0f, (width - paddingRight).toFloat(), height.toFloat())
        val baseUnlit = if (useWordTiming && line.hasWordTiming) {
            blendColor(normalColor, style.normalColorArgb, emphasis)
        } else {
            blendColor(normalColor, style.currentColorArgb, emphasis)
        }
        paint.color = withAlpha(baseUnlit, alphaFactor)
        drawLine(canvas, line, text, x, baseline, selected = true)

        if (useWordTiming && line.hasWordTiming) {
            var sung = 0f
            for (i in line.words.indices) {
                val w = if (i < cachedWordWidths.size) cachedWordWidths[i] else paint.measureText(line.words[i].word)
                sung += w * CompactLyricRules.wordProgress(line.words[i], positionMs)
            }
            if (sung > 0.5f) {
                canvas.save()
                canvas.clipRect(x, 0f, x + sung, height.toFloat())
                paint.color = withAlpha(style.currentColorArgb, alphaFactor)
                drawLine(canvas, line, text, x, baseline, selected = true)
                canvas.restore()
            }
        }
        if (overflow > 0f) {
            ensureFadeShader(available)
            maskPaint.shader = fadeShader
            canvas.drawRect(
                paddingLeft.toFloat(),
                0f,
                (width - paddingRight).toFloat(),
                height.toFloat(),
                maskPaint,
            )
        }
        canvas.restoreToCount(layer)
    }

    private fun drawCurrentSecondaryLine(
        canvas: Canvas,
        line: LyricLine,
        endTimeMs: Long,
        secondaryText: String,
        available: Float,
        textSize: Float,
        centerY: Float,
        alphaFactor: Float,
    ) {
        if (alphaFactor <= 0.01f) return
        val progress = SecondaryLyricCanvasDrawer.computeMainLineProgress(
            line = line,
            lineEndMs = endTimeMs,
            positionMs = positionMs,
            wordMode = useWordTiming && line.hasWordTiming,
        )
        paint.textSize = textSize
        val wantSubBold = style.currentLineBold
        activeFont.applyToPaint(paint, wantSubBold)
        val subWidth = ensureSubMetrics(secondaryText, textSize, wantSubBold)
        val subOverflow = (subWidth - available).coerceAtLeast(0f)
        val subX = if (subOverflow <= 0f) {
            paddingLeft + (available - subWidth) / 2f
        } else {
            paddingLeft - subOverflow * progress
        }
        val baseline = centerY - (paint.ascent() + paint.descent()) / 2f
        val padY = dp(4f)
        val layerTop = (baseline + paint.ascent() - padY).coerceAtLeast(0f)
        val layerBottom = (baseline + paint.descent() + padY).coerceAtMost(height.toFloat())

        val layer = if (subOverflow > 0f) {
            canvas.saveLayer(
                paddingLeft.toFloat(),
                layerTop,
                (width - paddingRight).toFloat(),
                layerBottom,
                null,
            )
        } else {
            canvas.save()
        }
        canvas.clipRect(paddingLeft.toFloat(), 0f, (width - paddingRight).toFloat(), height.toFloat())
        paint.color = withAlpha(style.normalColorArgb, alphaFactor)
        canvas.drawText(secondaryText, subX, baseline, paint)

        if (progress > 0f && subWidth > 0f) {
            canvas.save()
            canvas.clipRect(subX, 0f, subX + subWidth * progress, height.toFloat())
            paint.color = withAlpha(style.currentColorArgb, alphaFactor)
            canvas.drawText(secondaryText, subX, baseline, paint)
            canvas.restore()
        }
        if (subOverflow > 0f) {
            ensureFadeShader(available)
            maskPaint.shader = fadeShader
            canvas.drawRect(
                paddingLeft.toFloat(),
                0f,
                (width - paddingRight).toFloat(),
                height.toFloat(),
                maskPaint,
            )
        }
        canvas.restoreToCount(layer)
    }

    private fun drawNextPreviewLine(
        canvas: Canvas,
        nextLine: LyricLine,
        available: Float,
        textSize: Float,
        centerY: Float,
        color: Int,
    ) {
        val (ellipsized, textW) = ensureNextPreviewMetrics(nextLine.lineText, available, textSize)
        paint.textSize = textSize
        activeFont.applyToPaint(paint, false)
        val x = paddingLeft + (available - textW) / 2f
        val baseline = centerY - (paint.ascent() + paint.descent()) / 2f
        canvas.save()
        canvas.clipRect(paddingLeft.toFloat(), 0f, (width - paddingRight).toFloat(), height.toFloat())
        paint.color = color
        canvas.drawText(ellipsized, x, baseline, paint)
        canvas.restore()
    }

    private fun drawLine(
        canvas: Canvas,
        line: LyricLine,
        text: String,
        x: Float,
        baseline: Float,
        selected: Boolean,
    ) {
        if (!selected || !useWordTiming || !style.wordScaleEnabled ||
            !line.hasWordTiming || !animate || !ValueAnimator.areAnimatorsEnabled()
        ) {
            canvas.drawText(text, x, baseline, paint)
            return
        }
        var cursor = x
        for (i in line.words.indices) {
            val word = line.words[i]
            val wordWidth = if (i < cachedWordWidths.size) cachedWordWidths[i] else paint.measureText(word.word)
            val active = positionMs >= word.startTime && positionMs < word.endTime
            if (active) {
                canvas.save()
                val scale = 1f + .14f * sin(
                    CompactLyricRules.wordProgress(word, positionMs) * PI,
                ).toFloat()
                canvas.scale(scale, scale, cursor + wordWidth / 2f, baseline)
                canvas.drawText(word.word, cursor, baseline, paint)
                canvas.restore()
            } else {
                canvas.drawText(word.word, cursor, baseline, paint)
            }
            cursor += wordWidth
        }
    }

    private fun ensureFadeShader(available: Float) {
        val left = paddingLeft.toFloat()
        val right = width - paddingRight.toFloat()
        if (fadeShader != null && fadeLeft == left && fadeRight == right) return
        val fade = dp(16f).coerceAtMost(available / 2f)
        fadeShader = LinearGradient(
            left,
            0f,
            right,
            0f,
            intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK, Color.TRANSPARENT),
            floatArrayOf(0f, fade / available, 1f - fade / available, 1f),
            Shader.TileMode.CLAMP,
        )
        fadeLeft = left
        fadeRight = right
    }

    private data class RowMetrics(val row1CenterY: Float, val row2CenterY: Float)

    private fun computeRowMetrics(primarySize: Float, secondarySize: Float): RowMetrics {
        if (singleLineOnly) {
            val center = paddingTop + (height - paddingTop - paddingBottom).coerceAtLeast(0) * 0.5f
            return RowMetrics(center, center)
        }
        paint.textSize = primarySize
        activeFont.applyToPaint(paint, style.currentLineBold)
        val primaryH = paint.fontMetrics.run { descent - ascent }

        paint.textSize = secondarySize
        activeFont.applyToPaint(paint, false)
        val secondaryH = paint.fontMetrics.run { descent - ascent }

        val topHeadroom = dp(14f)
        val rowGap = max(dp(8f), primarySize * 0.30f)
        val totalContent = topHeadroom + primaryH + rowGap + secondaryH
        val usable = (height - paddingTop - paddingBottom).toFloat().coerceAtLeast(totalContent)
        val startTop = paddingTop + (usable - totalContent) * 0.5f + topHeadroom
        val row1Center = startTop + primaryH * 0.5f
        val row2Center = startTop + primaryH + rowGap + secondaryH * 0.5f
        return RowMetrics(row1Center, row2Center)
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

    private fun withAlpha(color: Int, factor: Float): Int = Color.argb(
        (Color.alpha(color) * factor).roundToInt().coerceIn(0, 255),
        Color.red(color),
        Color.green(color),
        Color.blue(color),
    )

    private fun currentSize() = sp(
        style.textSizeSp + if (style.currentLineEnlarged) style.currentLineEnlargedDxSp else 0,
    )

    private fun secondaryLineSize(primarySize: Float): Float =
        (primarySize * 0.82f)
            .coerceAtLeast(sp(12f))
            .coerceAtMost((primarySize - sp(2f)).coerceAtLeast(sp(11f)))

    private fun dp(value: Float) = value * resources.displayMetrics.density
    private fun sp(value: Float) = value * resources.displayMetrics.scaledDensity

    private companion object {
        private const val POSITION_RESYNC_THRESHOLD_MS = 120L
        private const val TRANSITION_DURATION_MS = 420f
        private const val MAX_TRANSITION_DELTA = 3
    }
}
