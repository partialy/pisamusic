package cn.partialy.pm.ui.player

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.text.TextPaint
import android.util.AttributeSet
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import cn.partialy.pm.lyric.LyricFormat
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.lyric.SecondaryLyricMode
import cn.partialy.pm.ui.player.lyricstyle.KaraokeBrowseController
import cn.partialy.pm.ui.player.lyricstyle.KaraokeInterlude
import cn.partialy.pm.ui.player.lyricstyle.KaraokeInterludeDots
import cn.partialy.pm.ui.player.lyricstyle.KaraokeLyricLayoutEngine
import cn.partialy.pm.ui.player.lyricstyle.LyricCascadeScrollController
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectConfig
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectRenderFrame
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectRendererRegistry
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectStyleId
import cn.partialy.pm.ui.player.lyricstyle.LyricFrameRateLimiter
import cn.partialy.pm.ui.player.lyricstyle.RowDualLayout
import cn.partialy.pm.ui.player.lyricstyle.SecondaryLyricCanvasDrawer
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 完整歌词页原生 Canvas 视图：
 * 负责 Choreographer 限帧调度与生命周期管理，
 * 折行字素布局、手动浏览回弹、AMLyric 级联弹簧滚动与 7 款样式绘制分别委托给 lyricstyle 模块。
 */
class KaraokeLyricsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var onBrowseLineChanged: ((Int) -> Unit)? = null
    var onBrowseEnded: (() -> Unit)? = null
    var positionProvider: (() -> Long)? = null

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
    }
    private val layoutEngine = KaraokeLyricLayoutEngine()
    private val renderers = LyricEffectRendererRegistry(layoutEngine)
    private val frameLimiter = LyricFrameRateLimiter()
    private val interludeDots = KaraokeInterludeDots()

    private val choreographer: Choreographer = Choreographer.getInstance()
    private var frameScheduled = false
    private lateinit var frameCallback: Choreographer.FrameCallback

    private var lines: List<LyricLine> = emptyList()
    private var currentIndex: Int = -1
    private var style: LyricDisplayStyle = LyricDisplayStyle.DEFAULT
    private var effectConfig: LyricEffectConfig = LyricEffectConfig.DEFAULT
    private var useWordTiming: Boolean = true
    private var secondaryMode: SecondaryLyricMode = SecondaryLyricMode.TRANSLATION
    private var effectiveSecondaryMode: SecondaryLyricMode = SecondaryLyricMode.OFF
    private var interludeFormat = LyricFormat.NONE
    private var interludes = emptyList<KaraokeInterlude>()
    private var activeInterlude: KaraokeInterlude? = null
    private var animateInterludes = true
    private val playbackFocusIndex: Int get() = activeInterlude?.nextLineIndex ?: currentIndex
    private val playbackSelectedIndex: Int get() = if (activeInterlude == null) currentIndex else -1

    private var anchorPositionMs: Long = 0L
    private var anchorUptimeMs: Long = 0L
    private var isPlaying: Boolean = false
    private var renderingActive = true
    private var positionMs: Long = 0L

    private val cascadeScroll = LyricCascadeScrollController()
    private var lastFrameTimeNanos: Long = 0L
    private var wasBrowsing: Boolean = false

    private val browseController = KaraokeBrowseController(
        context = context,
        requestDisallowIntercept = { disallow -> parent?.requestDisallowInterceptTouchEvent(disallow) },
        requestFrame = { ensureFrameScheduled() },
        requestInvalidate = { invalidate() },
        performClickAction = { performClick() },
        getLineCount = { lines.size },
        getCurrentIndex = { playbackFocusIndex },
        getRowStride = { rowStride() },
        onBrowseLineChanged = { idx -> onBrowseLineChanged?.invoke(idx) },
        onBrowseEnded = { onBrowseEnded?.invoke() },
    )

    init {
        isClickable = true
        frameCallback = Choreographer.FrameCallback { frameTimeNanos ->
            frameScheduled = false
            if (!renderingActive || !isShown || windowVisibility != VISIBLE) return@FrameCallback
            val nowUptimeMs = SystemClock.uptimeMillis()
            val dtMs = if (lastFrameTimeNanos > 0L) {
                ((frameTimeNanos - lastFrameTimeNanos) / 1_000_000f).coerceIn(1f, 32f)
            } else {
                16f
            }
            lastFrameTimeNanos = frameTimeNanos
            var needNextFrame = false
            var stateFinishedThisFrame = false

            if (isPlaying && lines.isNotEmpty() && currentIndex in lines.indices) {
                positionMs = positionProvider?.invoke()
                    ?: (anchorPositionMs + (nowUptimeMs - anchorUptimeMs).coerceAtLeast(0L))
                var lineAdvanced = false
                val resolvedIndex = LyricParser.findCurrentLine(lines, positionMs)?.index ?: currentIndex
                if (resolvedIndex in lines.indices && resolvedIndex != currentIndex) {
                    currentIndex = resolvedIndex
                    lineAdvanced = true
                }
                val previousInterlude = activeInterlude
                val interludeChanged = refreshInterlude()
                if (interludeChanged && previousInterlude != null && positionMs >= previousInterlude.endMs) {
                    val afterInterludeIndex = LyricParser.findCurrentLine(lines, positionMs)?.index ?: currentIndex
                    if (afterInterludeIndex in lines.indices && afterInterludeIndex != currentIndex) {
                        currentIndex = afterInterludeIndex
                        lineAdvanced = true
                    }
                }
                if (lineAdvanced || interludeChanged) {
                    updateCascadeTarget(animateInterludes)
                }
                needNextFrame = true
            }

            if (browseController.isBrowsing) {
                if (browseController.stepAnimation(nowUptimeMs)) {
                    needNextFrame = true
                }
                if (!browseController.isBrowsing) {
                    cascadeScroll.snapTo(playbackFocusIndex, playbackSelectedIndex)
                    stateFinishedThisFrame = true
                }
            } else {
                if (wasBrowsing) {
                    cascadeScroll.snapTo(playbackFocusIndex, playbackSelectedIndex)
                    stateFinishedThisFrame = true
                }
                val wasCascadeActive = cascadeScroll.hasActiveAnimation
                if (cascadeScroll.step(dtMs)) {
                    needNextFrame = true
                } else if (wasCascadeActive) {
                    stateFinishedThisFrame = true
                }
            }
            wasBrowsing = browseController.isBrowsing

            if (stateFinishedThisFrame || (needNextFrame && frameLimiter.shouldDrawNanos(frameTimeNanos))) {
                invalidate()
            }
            if (needNextFrame) {
                ensureFrameScheduled()
            }
        }
    }

    /** 保留浏览状态与三秒恢复计时，仅暂停屏幕帧调度。 */
    fun setRenderingActive(active: Boolean) {
        renderingActive = active
        cancelFrame()
        if (active && isShown && windowVisibility == VISIBLE) {
            val nowUptime = SystemClock.uptimeMillis()
            anchorUptimeMs = nowUptime
            lastFrameTimeNanos = 0L
            frameLimiter.reset()
            positionProvider?.takeIf { lines.isNotEmpty() }?.let { provider ->
                positionMs = provider.invoke()
                val resolvedIndex = LyricParser.findCurrentLine(lines, positionMs)?.index ?: currentIndex
                if (resolvedIndex in lines.indices) {
                    currentIndex = resolvedIndex
                }
                refreshInterlude()
                if (!browseController.isBrowsing) {
                    cascadeScroll.snapTo(playbackFocusIndex, playbackSelectedIndex)
                }
                invalidate()
            }
            if (isPlaying || cascadeScroll.hasActiveAnimation || browseController.hasActiveAnimation) {
                ensureFrameScheduled()
            }
        }
    }

    val browsedLineIndex: Int
        get() = browseController.browsedLineIndex

    /** 更换歌词数据前清理上一首的行号与位移动画，不继承跨歌曲过渡。 */
    fun resetContent() {
        stopAnimations()
        layoutEngine.clearCache()
        renderers.releaseAll()
        lines = emptyList()
        currentIndex = -1
        interludes = emptyList()
        activeInterlude = null
        effectiveSecondaryMode = SecondaryLyricMode.OFF
        cascadeScroll.reset(-1)
        invalidate()
    }

    fun resumeAutoScroll() {
        browseController.finishBrowsing(notify = true)
        cascadeScroll.snapTo(playbackFocusIndex, playbackSelectedIndex)
        invalidate()
    }

    fun bind(
        lines: List<LyricLine>,
        currentIndex: Int,
        positionMs: Long,
        isPlaying: Boolean = true,
        style: LyricDisplayStyle,
        animateTransitions: Boolean = true,
        effectConfig: LyricEffectConfig = this.effectConfig,
        useWordTiming: Boolean = true,
        secondaryMode: SecondaryLyricMode = this.secondaryMode,
        interludeFormat: LyricFormat = LyricFormat.NONE,
    ) {
        val normalizedEffect = effectConfig.normalized()
        val linesChanged = this.lines !== lines
        val styleChanged = this.style != style
        val effectChanged = this.effectConfig != normalizedEffect
        val wordModeChanged = this.useWordTiming != useWordTiming
        val secondaryChanged = this.secondaryMode != secondaryMode
        val interludeDataChanged = linesChanged || this.interludeFormat != interludeFormat
        val oldSize = this.style.textSizeSp

        if (linesChanged || styleChanged || effectChanged || secondaryChanged) {
            layoutEngine.clearCache()
        }
        if (effectChanged) {
            frameLimiter.setTargetFps(normalizedEffect.fps)
        }

        this.lines = lines
        this.style = style
        this.effectConfig = normalizedEffect
        this.useWordTiming = useWordTiming
        this.secondaryMode = secondaryMode
        this.effectiveSecondaryMode = LyricParser.resolveEffectiveSecondaryMode(lines, secondaryMode)
        if (interludeDataChanged) {
            this.interludeFormat = interludeFormat
            interludes = KaraokeInterlude.build(lines, interludeFormat)
        }

        if (linesChanged) {
            cascadeScroll.reset(-1)
        }

        val lineChanged = currentIndex != this.currentIndex
        this.currentIndex = currentIndex

        val wasPlaying = this.isPlaying
        this.isPlaying = isPlaying
        val nowUptime = SystemClock.uptimeMillis()
        val predicted = if (wasPlaying) anchorPositionMs + (nowUptime - anchorUptimeMs).coerceAtLeast(0L) else this.positionMs
        val jumped = abs(predicted - positionMs) > POSITION_RESYNC_THRESHOLD_MS

        if (positionProvider != null || linesChanged || !wasPlaying || !isPlaying || jumped) {
            anchorPositionMs = positionMs
            anchorUptimeMs = nowUptime
            this.positionMs = positionMs
        }
        val interludeChanged = refreshInterlude()

        browseController.onLinesUpdated()

        if (oldSize != style.textSizeSp) requestLayout()

        val animAllowed = animateTransitions && ValueAnimator.areAnimatorsEnabled()
        animateInterludes = animAllowed
        updateCascadeTarget(animAllowed)

        if (!animAllowed) {
            stopAnimations()
            return
        }

        val shouldAnimate = renderingActive && (
            isPlaying ||
                cascadeScroll.hasActiveAnimation ||
                browseController.hasActiveAnimation
            )

        if (shouldAnimate) {
            if (!wasPlaying || effectChanged) {
                frameLimiter.reset()
            }
            if (!frameScheduled) {
                lastFrameTimeNanos = 0L
            }
            ensureFrameScheduled()
        } else {
            cancelFrame()
        }

        // 播放中常规 100ms 校准不额外打断 Choreographer 限帧节奏，仅在关键状态变化或暂停时立即重绘。
        if (!isPlaying || !wasPlaying || linesChanged || lineChanged || styleChanged || effectChanged ||
            wordModeChanged || secondaryChanged || interludeChanged || jumped
        ) {
            invalidate()
        }
    }

    private fun refreshInterlude(): Boolean {
        val next = interludes.firstOrNull { it.contains(positionMs) }
        if (next === activeInterlude) return false
        activeInterlude = next
        return true
    }

    private fun updateCascadeTarget(animate: Boolean) {
        val focus = playbackFocusIndex
        if (focus !in lines.indices) {
            cascadeScroll.reset(-1)
            return
        }
        val radius = estimatedVisibleRadius()
        cascadeScroll.updateTarget(
            nextCurrentIndex = focus,
            nextSelectedIndex = playbackSelectedIndex,
            animate = animate && !browseController.isBrowsing,
            visibleStart = (focus - radius).coerceAtLeast(0),
            visibleEnd = (focus + radius).coerceAtMost(lines.lastIndex),
        )
    }

    /** 供独立预览暂停或静态展示使用，不触发浏览返回动画。 */
    fun stopAnimations() {
        isPlaying = false
        cascadeScroll.snapTo(playbackFocusIndex, playbackSelectedIndex)
        browseController.stopAll()
        cancelFrame()
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (lines.isEmpty()) return super.onTouchEvent(event)
        return browseController.onTouchEvent(event) || super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (renderingActive && visibility == VISIBLE) {
            val nowUptime = SystemClock.uptimeMillis()
            anchorUptimeMs = nowUptime
            lastFrameTimeNanos = 0L
            frameLimiter.reset()
            positionProvider?.takeIf { lines.isNotEmpty() }?.let { provider ->
                positionMs = provider.invoke()
                val resolvedIndex = LyricParser.findCurrentLine(lines, positionMs)?.index ?: currentIndex
                if (resolvedIndex in lines.indices) {
                    currentIndex = resolvedIndex
                }
                refreshInterlude()
                if (!browseController.isBrowsing) {
                    cascadeScroll.snapTo(playbackFocusIndex, playbackSelectedIndex)
                }
                invalidate()
            }
            if (isPlaying || cascadeScroll.hasActiveAnimation || browseController.hasActiveAnimation) {
                ensureFrameScheduled()
            }
        } else {
            cancelFrame()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelFrame()
        browseController.onDetached()
        layoutEngine.clearCache()
        renderers.releaseAll()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (lines.isEmpty() || currentIndex !in lines.indices) return
        val maxTextWidth = currentMaxTextWidth()
        if (maxTextWidth <= 0) return

        val density = resources.displayMetrics.density
        val scaledDensity = resources.displayMetrics.scaledDensity
        val currentTextSize = currentTextSizePx()
        val normalTextSize = normalTextSizePx()
        val rowStride = rowStride()
        val isBrowsingMode = browseController.isBrowsing
        val interlude = activeInterlude.takeUnless { isBrowsingMode }
        val centerTextSize = if (interlude == null) currentTextSize else normalTextSize
        val centerBaseline = height / 2f - layoutEngine.textCenterOffset(paint, centerTextSize)
        val renderer = renderers.get(effectConfig.styleId)
        val selectedExtraPadding = renderer.extraVerticalPaddingPx(
            config = effectConfig,
            textSizePx = currentTextSize,
            density = density,
        )

        val browseCenterPos = when {
            browseController.isAutoReturning -> browseController.returnCenterPosition
            browseController.isBrowsing -> browseController.browseCenterPosition
            else -> playbackFocusIndex.toFloat()
        }.coerceIn(0f, lines.lastIndex.toFloat())

        val selectedIndex = if (isBrowsingMode && !browseController.isAutoReturning) {
            browseController.browseCenterPosition.roundToInt().coerceIn(0, lines.lastIndex)
        } else {
            if (isBrowsingMode) currentIndex else playbackSelectedIndex
        }

        val interludeVisibility = interlude?.visibility(positionMs, animateInterludes) ?: 0f
        val interludeHalfHeight = dp(18f)
        val nextLineHalfHeight = if (interlude == null) 0f else {
            paint.isFakeBoldText = false
            layoutEngine.measureRowDualLayout(
                paint = paint,
                line = lines[interlude.nextLineIndex],
                isSelected = false,
                currentTextSize = currentTextSize,
                normalTextSize = normalTextSize,
                maxTextWidth = maxTextWidth,
                wrappedLineGapPx = wrappedLineGap(),
                effectiveSecondaryMode = effectiveSecondaryMode,
                density = density,
                scaledDensity = scaledDensity,
            ).totalContentHeight / 2f
        }

        val windowAnchor = if (isBrowsingMode) browseCenterPos else playbackFocusIndex.toFloat()
        val visibleRadius = estimatedVisibleRadius() + 2
        val first = floor(windowAnchor - visibleRadius).toInt().coerceAtLeast(0)
        val last = floor(windowAnchor + visibleRadius).toInt().coerceAtMost(lines.lastIndex)
        val pivotX = alignmentPivotX()

        for (index in first..last) {
            val isSelected = index == selectedIndex
            val lineCenterPos = if (isBrowsingMode) {
                browseCenterPos
            } else {
                cascadeScroll.scrollPositionForLine(index, playbackFocusIndex).coerceIn(0f, lines.lastIndex.toFloat())
            }
            val emphasis = if (isBrowsingMode) {
                if (isSelected) 1f else 0f
            } else {
                cascadeScroll.emphasisForLine(index, selectedIndex)
            }

            paint.textSize = if (isSelected) currentTextSize else normalTextSize
            paint.isFakeBoldText = isSelected && style.currentLineBold
            paint.shader = null
            paint.clearShadowLayer()

            // 给点阵预留单独一行，沿用原有歌词索引与级联滚动。
            val interludeOffset = when {
                interlude == null -> 0f
                index < interlude.nextLineIndex -> nextLineHalfHeight - interludeHalfHeight + lyricRowGap()
                else -> nextLineHalfHeight + interludeHalfHeight
            } * interludeVisibility
            val baseline = centerBaseline + interludeOffset + layoutEngine.rowCenterOffset(
                paint = paint,
                lines = lines,
                index = index,
                centerPosition = lineCenterPos,
                selectedIndex = selectedIndex,
                maxTextWidth = maxTextWidth,
                currentTextSize = currentTextSize,
                normalTextSize = normalTextSize,
                wrappedLineGapPx = wrappedLineGap(),
                lyricRowGapPx = lyricRowGap(),
                selectedExtraVerticalPaddingPx = selectedExtraPadding,
                effectiveSecondaryMode = effectiveSecondaryMode,
                density = density,
                scaledDensity = scaledDensity,
            )
            if (baseline < -rowStride * 2f || baseline > height + rowStride * 2f) continue

            if (interlude != null && index == interlude.nextLineIndex && interludeVisibility > 0f) {
                interludeDots.draw(
                    canvas = canvas,
                    interlude = interlude,
                    positionMs = positionMs,
                    visibility = interludeVisibility,
                    animate = animateInterludes,
                    alignment = style.alignment,
                    anchorX = pivotX,
                    centerY = height / 2f + (baseline - centerBaseline) - nextLineHalfHeight - interludeHalfHeight,
                    density = density,
                )
            }

            if (isSelected) {
                val line = lines[index]
                val showProgress = !isBrowsingMode || index == currentIndex
                val lineEndMs = layoutEngine.resolveLineEndTimeMs(lines, index)
                val lineDurationMs = max(1L, lineEndMs - line.startTime)
                val elapsedMs = max(0L, positionMs - line.startTime)
                val wordMode = useWordTiming && line.hasWordTiming

                val activeBlock = layoutEngine.measureRowDualLayout(
                    paint = paint,
                    line = line,
                    isSelected = true,
                    currentTextSize = currentTextSize,
                    normalTextSize = normalTextSize,
                    maxTextWidth = maxTextWidth,
                    wrappedLineGapPx = wrappedLineGap(),
                    effectiveSecondaryMode = effectiveSecondaryMode,
                    density = density,
                    scaledDensity = scaledDensity,
                )
                val mainCenterBaseline = baseline + activeBlock.mainCenterShiftY

                paint.textSize = currentTextSize
                paint.isFakeBoldText = style.currentLineBold
                val layout = layoutEngine.buildCurrentLineEffectLayout(
                    paint = paint,
                    line = line,
                    lineEndMs = lineEndMs,
                    centerBaseline = mainCenterBaseline,
                    maxTextWidth = maxTextWidth,
                    viewWidth = width,
                    paddingLeft = paddingLeft,
                    paddingRight = paddingRight,
                    wrappedLineGapPx = wrappedLineGap(),
                    alignment = style.alignment,
                )
                val frame = LyricEffectRenderFrame(
                    line = line,
                    layout = layout,
                    paint = paint,
                    displayStyle = style,
                    effectConfig = effectConfig,
                    positionMs = positionMs,
                    elapsedMs = elapsedMs,
                    durationMs = lineDurationMs,
                    wordMode = wordMode,
                    showProgress = showProgress,
                    centerBaseline = mainCenterBaseline,
                    maxTextWidth = maxTextWidth,
                    viewWidth = width,
                    viewHeight = height,
                    paddingLeft = paddingLeft,
                    paddingRight = paddingRight,
                    wrappedLineGapPx = wrappedLineGap(),
                    density = density,
                )

                val minScale = if (currentTextSize > 0f) normalTextSize / currentTextSize else 1f
                val scale = minScale + (1f - minScale) * emphasis
                val needScale = !isBrowsingMode && abs(scale - 1f) > 0.002f
                paint.shader = null
                paint.clearShadowLayer()
                paint.color = Color.WHITE
                if (needScale) {
                    canvas.save()
                    canvas.scale(scale, scale, pivotX, baseline)
                }
                renderer.drawCurrentLine(canvas, frame)
                drawSelectedSecondary(
                    canvas = canvas,
                    block = activeBlock,
                    line = line,
                    lineEndMs = lineEndMs,
                    baseline = baseline,
                    maxTextWidth = maxTextWidth,
                    wordMode = wordMode,
                    showProgress = showProgress,
                )
                if (needScale) {
                    canvas.restore()
                }
            } else {
                drawNormalLine(
                    canvas = canvas,
                    line = lines[index],
                    baseline = baseline,
                    maxTextWidth = maxTextWidth,
                    emphasis = emphasis,
                    currentTextSize = currentTextSize,
                    normalTextSize = normalTextSize,
                    pivotX = pivotX,
                    density = density,
                    scaledDensity = scaledDensity,
                )
            }
        }
    }

    private fun drawSelectedSecondary(
        canvas: Canvas,
        block: RowDualLayout,
        line: LyricLine,
        lineEndMs: Long,
        baseline: Float,
        maxTextWidth: Int,
        wordMode: Boolean,
        showProgress: Boolean,
    ) {
        if (block.secondarySegments.isEmpty()) return
        paint.textSize = block.secondaryTextSizePx
        paint.isFakeBoldText = style.currentLineBold
        val progress = if (showProgress) {
            SecondaryLyricCanvasDrawer.computeMainLineProgress(
                line = line,
                lineEndMs = lineEndMs,
                positionMs = positionMs,
                wordMode = wordMode,
            )
        } else {
            0f
        }
        val palette = SecondaryLyricCanvasDrawer.resolvePalette(style, effectConfig)
        SecondaryLyricCanvasDrawer.drawSecondarySegments(
            canvas = canvas,
            paint = paint,
            layoutEngine = layoutEngine,
            segments = block.secondarySegments,
            topBaseline = baseline + block.secondaryTopShiftY,
            lineHeight = block.secondaryLineHeightPx,
            maxTextWidth = maxTextWidth,
            viewWidth = width,
            viewHeight = height,
            paddingLeft = paddingLeft,
            paddingRight = paddingRight,
            alignment = style.alignment,
            palette = palette,
            progress = progress,
            showProgress = showProgress,
        )
    }

    private fun drawNormalLine(
        canvas: Canvas,
        line: LyricLine,
        baseline: Float,
        maxTextWidth: Int,
        emphasis: Float,
        currentTextSize: Float,
        normalTextSize: Float,
        pivotX: Float,
        density: Float,
        scaledDensity: Float,
    ) {
        val clampedEmphasis = emphasis.coerceIn(0f, 1f)
        val block = layoutEngine.measureRowDualLayout(
            paint = paint,
            line = line,
            isSelected = false,
            currentTextSize = currentTextSize,
            normalTextSize = normalTextSize,
            maxTextWidth = maxTextWidth,
            wrappedLineGapPx = wrappedLineGap(),
            effectiveSecondaryMode = effectiveSecondaryMode,
            density = density,
            scaledDensity = scaledDensity,
        )
        val normalColor = style.resolvedNormalColor()
        val lineColor = if (clampedEmphasis > 0.002f) {
            blendArgb(normalColor, resolveEmphasisColor(), clampedEmphasis)
        } else {
            normalColor
        }
        val maxScale = if (normalTextSize > 0f) currentTextSize / normalTextSize else 1f
        val scale = 1f + (maxScale - 1f) * emphasis.coerceAtLeast(0f)
        val needScale = abs(scale - 1f) > 0.002f
        if (needScale) {
            canvas.save()
            canvas.scale(scale, scale, pivotX, baseline)
        }

        val scaleRatio = if (currentTextSize > 0f) normalTextSize / currentTextSize else 1f
        paint.textSize = normalTextSize
        paint.isFakeBoldText = style.currentLineBold && clampedEmphasis >= 0.5f
        paint.shader = null
        paint.clearShadowLayer()
        paint.color = lineColor
        layoutEngine.drawWrappedSegmentsCentered(
            paint = paint,
            segments = block.mainSegments,
            centerBaseline = baseline + block.mainCenterShiftY,
            wrappedLineGapPx = wrappedLineGap() * scaleRatio,
        ) { segment, segmentBaseline ->
            val x = layoutEngine.lineX(
                paint = paint,
                text = segment.text,
                maxTextWidth = maxTextWidth,
                viewWidth = width,
                paddingLeft = paddingLeft,
                paddingRight = paddingRight,
                alignment = style.alignment,
            )
            canvas.drawText(segment.text, x, segmentBaseline, paint)
        }

        if (block.secondarySegments.isNotEmpty()) {
            paint.textSize = block.secondaryTextSizePx
            paint.color = normalColor
            block.secondarySegments.forEachIndexed { subIndex, segment ->
                val subBaseline = baseline + block.secondaryTopShiftY + subIndex * block.secondaryLineHeightPx
                val x = layoutEngine.lineX(
                    paint = paint,
                    text = segment.text,
                    maxTextWidth = maxTextWidth,
                    viewWidth = width,
                    paddingLeft = paddingLeft,
                    paddingRight = paddingRight,
                    alignment = style.alignment,
                )
                canvas.drawText(segment.text, x, subBaseline, paint)
            }
        }

        if (needScale) {
            canvas.restore()
        }
    }

    private fun ensureFrameScheduled() {
        if (frameScheduled || !renderingActive || !isShown || windowVisibility != VISIBLE) return
        frameScheduled = true
        choreographer.postFrameCallback(frameCallback)
    }

    private fun cancelFrame() {
        if (!frameScheduled) return
        choreographer.removeFrameCallback(frameCallback)
        frameScheduled = false
    }

    private fun rowStride(): Float = layoutEngine.rowStride(
        paint = paint,
        currentTextSize = currentTextSizePx(),
        normalTextSize = normalTextSizePx(),
        lyricRowGapPx = lyricRowGap(),
    )

    private fun estimatedVisibleRadius(): Int {
        if (height <= 0) return 6
        val stride = rowStride().coerceAtLeast(1f)
        return max(2, (height / stride).roundToInt() / 2 + 2)
    }

    private fun alignmentPivotX(): Float = when (style.alignment) {
        LyricAlignment.START -> paddingLeft.toFloat()
        LyricAlignment.CENTER -> width / 2f
        LyricAlignment.END -> (width - paddingRight).toFloat()
    }

    private fun resolveEmphasisColor(): Int = when (effectConfig.styleId) {
        LyricEffectStyleId.DEFAULT, LyricEffectStyleId.ACCOMPANIST -> style.currentColorArgb
        LyricEffectStyleId.TYPEWRITER -> effectConfig.typewriter.textColorArgb
        LyricEffectStyleId.INK -> effectConfig.ink.highlightStartColorArgb
        LyricEffectStyleId.BOUNCE -> effectConfig.bounce.sungColorArgb
        LyricEffectStyleId.SPOTLIGHT -> effectConfig.spotlight.sungColorArgb
        LyricEffectStyleId.NEON -> effectConfig.neon.colorMidArgb
        LyricEffectStyleId.OCEAN -> effectConfig.ocean.sungColorArgb
    }

    private fun blendArgb(from: Int, to: Int, fraction: Float): Int {
        val p = fraction.coerceIn(0f, 1f)
        val a = (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * p).roundToInt().coerceIn(0, 255)
        val r = (Color.red(from) + (Color.red(to) - Color.red(from)) * p).roundToInt().coerceIn(0, 255)
        val g = (Color.green(from) + (Color.green(to) - Color.green(from)) * p).roundToInt().coerceIn(0, 255)
        val b = (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * p).roundToInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    private fun currentTextSizePx() =
        sp(if (style.currentLineEnlarged) style.textSizeSp + style.currentLineEnlargedDxSp else style.textSizeSp)

    private fun normalTextSizePx() = sp(style.textSizeSp)

    private fun currentMaxTextWidth(): Int = (width - paddingLeft - paddingRight).coerceAtLeast(0)

    private fun wrappedLineGap() = dp(8f)

    // 行间距适度加大，让级联弹簧的单行位移与错峰波浪更明显
    private fun lyricRowGap() = dp(24f)

    private fun dp(value: Float) = value * resources.displayMetrics.density

    private fun sp(value: Float) = value * resources.displayMetrics.scaledDensity

    private companion object {
        const val POSITION_RESYNC_THRESHOLD_MS = 180L
    }
}
