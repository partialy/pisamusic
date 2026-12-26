package cn.partialy.pm.statusbarlyric

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import cn.partialy.pm.ui.player.LyricAlignment
import cn.partialy.pm.ui.player.LyricDisplayStyle
import cn.partialy.pm.ui.player.LyricPreviewSamples
import cn.partialy.pm.ui.player.font.ActiveLyricTypeface
import cn.partialy.pm.ui.player.font.LyricFontManager
import cn.partialy.pm.ui.player.lyricstyle.*
import kotlin.math.ceil
import kotlin.math.roundToInt

class StatusBarLyricView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        isFakeBoldText = true
    }
    private val secondaryPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
    }
    private val boundsPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 30, 144, 255) }
    private val boundsRect = RectF()
    private val engine = KaraokeLyricLayoutEngine()
    private val metricsRenderers = LyricEffectRendererRegistry(engine)
    private val dots = KaraokeInterludeDots()
    private val scheduler = StatusBarLyricFrameScheduler(this)
    private var prefs = StatusBarLyricPrefs.DEFAULT
    private var effects = StatusBarLyricEffectConfigRepository.DEFAULT
    private var activeFont: ActiveLyricTypeface = LyricFontManager.getInstance(context).currentActiveTypeface()
    private var appliedFontVersion = -1L
    private var geometry: StatusBarLyricMetrics? = null
    private var geometryHeight = -1
    private var reserveSecondaryRow = false
    private var densityDpi = 0
    private var fontScale = 0f
    private var lastDrawnState: StatusBarLyricPlaybackState? = null
    private var colors: StatusBarStyleColors? = null
    private var displayStyle: LyricDisplayStyle? = null
    private var systemAnimations = true
    private var screenActive = true
    private var provider: (() -> StatusBarLyricPlaybackState?)? = null
    private var current: LineLayer? = null
    private var outgoing: LineLayer? = null
    private val slotA = RendererSlot(engine)
    private val slotB = RendererSlot(engine)
    private var transitionAt = 0L
    private var lastDrawAt = 0L
    private var boundsVisible = false
    private val clearBounds = Runnable { boundsVisible = false; scheduler.request() }

    /** 双槽预分配渲染器集合，切行时复用避免 onDraw 主线程重复分配与 GC 抖动。 */
    private class RendererSlot(engine: KaraokeLyricLayoutEngine) {
        val renderers = LyricEffectRendererRegistry(engine)
        val defaultRenderer = StatusBarDefaultLyricRenderer()
        val secondaryRenderer = StatusBarSecondaryLyricRenderer()
        fun release() {
            renderers.releaseAll()
            defaultRenderer.release()
            secondaryRenderer.release()
        }
    }

    /** 每个可见层持有自己的状态与镜头游标；离场层的歌词时钟冻结。 */
    private class LineLayer(
        var state: StatusBarLyricPlaybackState.Line,
        val layout: EffectLineLayout,
        var cameraX: Float,
        val slot: RendererSlot,
        val secondaryWidth: Float = 0f,
        var secondaryCameraX: Float = 0f,
        var secondaryProgress: Float = 0f,
        val cameraCursor: RowSweepCursor = RowSweepCursor(),
    )

    private fun nextSlot(occupied: RendererSlot?): RendererSlot =
        if (occupied === slotA) slotB else slotA

    internal fun reservesSecondaryRow(): Boolean = reserveSecondaryRow

    internal fun configure(
        config: StatusBarLyricConfig,
        effectConfig: LyricEffectConfig,
        screenHeight: Int,
        reserveSecondary: Boolean,
        source: () -> StatusBarLyricPlaybackState?,
    ): StatusBarLyricMetrics {
        val animate = ValueAnimator.areAnimatorsEnabled()
        val dm = resources.displayMetrics
        val scale = resources.configuration.fontScale
        val latestFont = LyricFontManager.getInstance(context).currentActiveTypeface()
        val fontChanged = appliedFontVersion != latestFont.version
        val changed = prefs != config || effects != effectConfig || systemAnimations != animate ||
            geometryHeight != screenHeight || reserveSecondaryRow != reserveSecondary ||
            densityDpi != dm.densityDpi || fontScale != scale || fontChanged
        provider = source
        if (!changed) geometry?.let { return it }
        geometryHeight = screenHeight
        reserveSecondaryRow = reserveSecondary
        densityDpi = dm.densityDpi
        fontScale = scale
        activeFont = latestFont
        appliedFontVersion = latestFont.version
        if (fontChanged) engine.clearCache()
        if (changed) clearLines()
        prefs = config
        effects = effectConfig
        systemAnimations = animate
        val resolved = StatusBarStyleColors.resolve(prefs, effects)
        colors = resolved
        displayStyle = LyricDisplayStyle.DEFAULT.copy(textSizeSp = StatusBarLyricPrefs.fontSizeSp(prefs.fontSizeLevel),
            normalColorArgb = resolved.unsung, currentColorArgb = resolved.sung,
            currentLineEnlarged = false, wordScaleEnabled = false, alignment = LyricAlignment.START)
        activeFont.applyToPaint(paint, wantBold = true)
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
            StatusBarLyricPrefs.fontSizeSp(config.fontSizeLevel), resources.displayMetrics)
        activeFont.applyToPaint(secondaryPaint, wantBold = false)
        secondaryPaint.textSize = paint.textSize * StatusBarLyricMetrics.SECONDARY_FONT_RATIO
        val density = resources.displayMetrics.density
        val insets = if (!animate) LyricVisualInsets() else if (effects.styleId == LyricEffectStyleId.DEFAULT) {
            StatusBarDefaultLyricRenderer.visualInsets(paint.textSize, density)
        } else metricsRenderers.get(effects.styleId).statusBarVisualInsets(effects, paint.textSize, density)
        val metrics = StatusBarLyricMetrics.calculate(
            yDp = config.yDp,
            density = density,
            ascent = paint.ascent(),
            descent = paint.descent(),
            insets = insets,
            transition = animate && config.lineTransitionEnabled,
            screenHeight = screenHeight,
            secondaryAscent = if (reserveSecondary) secondaryPaint.ascent() else null,
            secondaryDescent = if (reserveSecondary) secondaryPaint.descent() else null,
            secondaryGapPx = if (reserveSecondary) StatusBarLyricMetrics.secondaryGapPx(paint.textSize, density) else 0f,
        )
        if (geometry != metrics) {
            if (!changed) clearLines()
            geometry = metrics
            requestLayout()
        }
        scheduler.setFps(effects.fps)
        scheduler.request()
        return metrics
    }

    internal fun refresh(state: StatusBarLyricPlaybackState) {
        val previous = lastDrawnState
        val redraw = when {
            previous == null || previous.epoch != state.epoch || previous.advancing != state.advancing -> true
            previous is StatusBarLyricPlaybackState.Line && state is StatusBarLyricPlaybackState.Line ->
                previous.current.index != state.current.index || previous.current.line !== state.current.line ||
                    previous.wordMode != state.wordMode || previous.secondaryText != state.secondaryText ||
                    previous.reserveSecondaryRow != state.reserveSecondaryRow ||
                    (previous.positionMs != state.positionMs &&
                    (current?.let { layer ->
                        val end = motionEnd(layer, (width - paddingLeft - paddingRight).coerceAtLeast(0))
                        previous.positionMs < end || state.positionMs < end
                    } ?: true))
            previous is StatusBarLyricPlaybackState.Interlude && state is StatusBarLyricPlaybackState.Interlude ->
                previous.positionMs != state.positionMs || previous.interlude != state.interlude
            else -> true
        }
        if (redraw) scheduler.request()
    }

    internal fun setScreenActive(active: Boolean) {
        if (screenActive != active) {
            screenActive = active
            clearLines()
        }
        updateScheduler()
    }

    fun showBounds(durationMs: Long = 2_000L) {
        boundsVisible = true
        removeCallbacks(clearBounds)
        postDelayed(clearBounds, durationMs.coerceAtLeast(0L))
        scheduler.request()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec),
            resolveSize(geometry?.height ?: 1, heightMeasureSpec))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateScheduler()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateScheduler()
    }

    override fun onDetachedFromWindow() {
        scheduler.setActive(false)
        scheduler.cancel()
        removeCallbacks(clearBounds)
        clearLines()
        engine.clearCache()
        slotA.release()
        slotB.release()
        metricsRenderers.releaseAll()
        provider = null
        super.onDetachedFromWindow()
    }

    private fun updateScheduler() {
        scheduler.setActive(isAttachedToWindow && windowVisibility == VISIBLE && screenActive)
    }

    private fun clearLines() {
        current = null
        outgoing = null
        lastDrawAt = 0L
        lastDrawnState = null
    }

    private fun clearOutgoing() {
        outgoing = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val metrics = geometry ?: return
        if (!screenActive) return
        val state = provider?.invoke()
        val now = scheduler.consumeFrameTimeMs()
        val viewport = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        if (boundsVisible) {
            val d = resources.displayMetrics.density
            val bottom = metrics.secondaryBottom ?: metrics.textBottom
            boundsRect.set(d, metrics.textTop - 3f * d, width - d, bottom + 3f * d)
            canvas.drawRoundRect(boundsRect, 8f * d, 8f * d, boundsPaint)
        }
        if (viewport <= 0 || state == null) {
            clearLines()
            scheduler.afterDraw(false)
            return
        }
        val save = canvas.save()
        canvas.clipRect(paddingLeft.toFloat(), 0f, (width - paddingRight).toFloat(), height.toFloat())
        when (state) {
            is StatusBarLyricPlaybackState.Interlude -> {
                clearLines()
                drawInterlude(canvas, state, metrics, viewport)
                scheduler.afterDraw(state.advancing && systemAnimations,
                    if (state.advancing && !systemAnimations) 100L else null)
            }
            is StatusBarLyricPlaybackState.Line -> {
                drawLineState(canvas, state, metrics, viewport, now)
            }
        }
        canvas.restoreToCount(save)
        lastDrawnState = state
    }

    private fun drawLineState(canvas: Canvas, state: StatusBarLyricPlaybackState.Line,
        metrics: StatusBarLyricMetrics, viewport: Int, now: Long) {
        val previous = current
        val dt = if (lastDrawAt == 0L) 0L else (now - lastDrawAt).coerceAtLeast(0L)
        val sameLine = previous != null && previous.state.epoch == state.epoch &&
            previous.state.current.index == state.current.index &&
            previous.state.current.line === state.current.line &&
            previous.state.wordMode == state.wordMode &&
            previous.state.secondaryText == state.secondaryText
        val secondaryEnabled = metrics.secondaryBaseline != null && !state.secondaryText.isNullOrBlank()
        val secondaryProgress = if (secondaryEnabled) {
            val lineEnd = state.nextStartMs?.takeIf { it > state.current.line.startTime }
                ?: (state.current.line.startTime + state.current.durationMs)
            SecondaryLyricCanvasDrawer.computeMainLineProgress(
                line = state.current.line,
                lineEndMs = lineEnd,
                positionMs = state.positionMs,
                wordMode = state.wordMode,
            )
        } else {
            0f
        }
        if (!sameLine) {
            val layout = engine.buildSingleLineEffectLayout(paint, state.current.line,
                state.current.line.startTime + state.current.durationMs)
            val wrap = previous != null && state.preview && previous.state.preview &&
                previous.state.previewCycle + 1L == state.previewCycle &&
                previous.state.current.index == LyricPreviewSamples.lines.lastIndex && state.current.index == 0
            val natural = previous != null && prefs.lineTransitionEnabled && systemAnimations &&
                StatusBarLineTransition.isNaturalAdvance(previous.state.current.index, state.current.index,
                    previous.state.positionMs, state.positionMs, dt, state.speed, state.current.line.startTime,
                    previous.state.epoch == state.epoch && previous.state.wordMode == state.wordMode, wrap)
            clearOutgoing()
            val occupiedSlot = if (natural && previous != null) {
                outgoing = previous
                transitionAt = now
                previous.slot
            } else {
                null
            }
            val chosenSlot = nextSlot(occupiedSlot)
            val secText = if (secondaryEnabled) state.secondaryText else null
            val secWidth = if (!secText.isNullOrEmpty()) secondaryPaint.measureText(secText) else 0f
            current = LineLayer(
                state = state,
                layout = layout,
                cameraX = 0f,
                slot = chosenSlot,
                secondaryWidth = secWidth,
                secondaryProgress = secondaryProgress,
            ).also { next ->
                next.cameraX = StatusBarLineTransition.cameraTarget(layout.totalLogicalWidth, viewport.toFloat(),
                    if (natural) 0f else focusX(next))
                next.secondaryCameraX = if (secWidth > 0f) {
                    StatusBarLineTransition.cameraTarget(secWidth, viewport.toFloat(),
                        if (natural) 0f else secWidth * secondaryProgress)
                } else {
                    0f
                }
            }
        } else {
            previous.state = state
            previous.secondaryProgress = secondaryProgress
        }

        val layer = current ?: return
        val target = StatusBarLineTransition.cameraTarget(layer.layout.totalLogicalWidth,
            viewport.toFloat(), focusX(layer))
        layer.cameraX = if (systemAnimations) StatusBarLineTransition.smoothCamera(layer.cameraX, target, dt) else target
        val secondaryTarget = if (layer.secondaryWidth > 0f) {
            StatusBarLineTransition.cameraTarget(layer.secondaryWidth, viewport.toFloat(),
                layer.secondaryWidth * layer.secondaryProgress)
        } else {
            0f
        }
        if (layer.secondaryWidth > 0f) {
            layer.secondaryCameraX = if (systemAnimations) {
                StatusBarLineTransition.smoothCamera(layer.secondaryCameraX, secondaryTarget, dt)
            } else {
                secondaryTarget
            }
        }
        val elapsed = now - transitionAt
        if (outgoing != null && elapsed >= StatusBarLineTransition.DURATION_MS) clearOutgoing()
        val old = outgoing
        if (old != null) {
            val frame = StatusBarLineTransition.frame(elapsed)
            drawLayer(canvas, old, metrics, viewport, frame.old)
            drawLayer(canvas, layer, metrics, viewport, frame.new)
        } else {
            drawLayer(canvas, layer, metrics, viewport, null)
        }
        lastDrawAt = now
        val progressMoving = state.advancing && state.positionMs >= state.current.line.startTime &&
            state.positionMs < motionEnd(layer, viewport)
        val cameraMoving = layer.cameraX != target
        val secondaryCameraMoving = layer.secondaryWidth > viewport && layer.secondaryCameraX != secondaryTarget
        val continuous = progressMoving || cameraMoving || secondaryCameraMoving || outgoing != null
        val nextBoundary = if (state.positionMs < state.current.line.startTime) state.current.line.startTime else state.nextStartMs
        val nextDelay = if (state.advancing && !continuous) nextBoundary?.let {
            ((it - state.positionMs).coerceAtLeast(1L) / state.speed.coerceAtLeast(0.01f)).toLong()
        } else null
        scheduler.afterDraw(continuous, nextDelay)
    }

    private fun motionEnd(layer: LineLayer, viewport: Int): Long {
        val state = layer.state
        val start = state.current.line.startTime
        val end = start + state.current.durationMs
        val last = layer.layout.glyphs.lastOrNull()
        val mainEnd = StatusBarFrameDemand.endMs(effects, start, end, state.wordMode,
            layer.layout.glyphs.size, last?.startTimeMs ?: start, last?.endTimeMs ?: end,
            layer.layout.totalLogicalWidth > viewport, systemAnimations)
        return if (layer.secondaryWidth > 0f) maxOf(mainEnd, end) else mainEnd
    }

    private fun focusX(layer: LineLayer): Float {
        val state = layer.state
        if (!state.wordMode) return layer.layout.totalLogicalWidth * state.current.progress
        val timeline = layer.layout.rows.firstOrNull()?.sweepTimeline
        if (timeline != null && !timeline.isEmpty) {
            return timeline.sweepCenter(state.positionMs, layer.cameraCursor)
                .coerceIn(0f, layer.layout.totalLogicalWidth)
        }
        var x = 0f
        for (run in layer.layout.runs) {
            val progress = runProgress(run, state.positionMs)
            if (progress <= 0f) return x
            x = run.x + run.width * progress
            if (progress < 1f) return x
        }
        return layer.layout.totalLogicalWidth
    }

    private fun drawLayer(canvas: Canvas, layer: LineLayer, metrics: StatusBarLyricMetrics,
        viewport: Int, transform: StatusBarLineTransition.Layer?) {
        if (transform != null && transform.alpha <= 0.004f) return
        val density = resources.displayMetrics.density
        val useDefaultRenderer = effects.styleId == LyricEffectStyleId.DEFAULT || !systemAnimations
        val save = if (transform != null && !useDefaultRenderer) canvas.saveLayerAlpha(paddingLeft.toFloat(), 0f,
            (width - paddingRight).toFloat(), height.toFloat(),
            (transform.alpha * 255f).roundToInt()) else canvas.save()
        if (transform != null) {
            val pivotY = (metrics.textTop + (metrics.secondaryBottom ?: metrics.textBottom)) / 2f
            canvas.translate(0f, transform.offsetYDp * density)
            canvas.scale(transform.scale, transform.scale, paddingLeft + viewport / 2f, pivotY)
        }
        val state = layer.state
        val colors = colors ?: StatusBarStyleColors.resolve(prefs, effects)
        val primarySave = canvas.save()
        canvas.translate(paddingLeft + layer.cameraX, metrics.baseline)
        paint.shader = null
        paint.clearShadowLayer()
        if (useDefaultRenderer) {
            layer.slot.defaultRenderer.draw(canvas, layer.layout, paint, state.positionMs,
                state.current.progress, state.wordMode, colors.sung, colors.unsung, density,
                systemAnimations, typewriter = effects.styleId == LyricEffectStyleId.TYPEWRITER,
                staticPalette = colors.staticPalette,
                layerAlpha = transform?.alpha ?: 1f)
        } else {
            val displayStyle = displayStyle ?: LyricDisplayStyle.DEFAULT
            val logicalWidth = ceil(maxOf(viewport.toFloat(), layer.layout.totalLogicalWidth) + 12f * density).toInt()
            layer.slot.renderers.get(effects.styleId).drawCurrentLine(canvas, LyricEffectRenderFrame(
                line = state.current.line, layout = layer.layout, paint = paint,
                displayStyle = displayStyle, effectConfig = effects, positionMs = state.positionMs,
                elapsedMs = state.current.elapsedMs, durationMs = state.current.durationMs,
                wordMode = state.wordMode, showProgress = true, centerBaseline = 0f,
                maxTextWidth = viewport, viewWidth = logicalWidth, viewHeight = height,
                paddingLeft = 0, paddingRight = 0, wrappedLineGapPx = 0f, density = density))
        }
        paint.shader = null
        paint.clearShadowLayer()
        canvas.restoreToCount(primarySave)

        val secondaryBaseline = metrics.secondaryBaseline
        val secondaryText = state.secondaryText
        if (secondaryBaseline != null && !secondaryText.isNullOrBlank() && layer.secondaryWidth > 0f) {
            val secondarySave = canvas.save()
            canvas.translate(paddingLeft + layer.secondaryCameraX, secondaryBaseline)
            layer.slot.secondaryRenderer.draw(
                canvas = canvas,
                text = secondaryText,
                width = layer.secondaryWidth,
                baselineY = 0f,
                paint = secondaryPaint,
                progress = layer.secondaryProgress,
                sung = colors.sung,
                unsung = colors.unsung,
                layerAlpha = if (useDefaultRenderer) transform?.alpha ?: 1f else 1f,
            )
            canvas.restoreToCount(secondarySave)
        }
        canvas.restoreToCount(save)
    }

    private fun drawInterlude(canvas: Canvas, state: StatusBarLyricPlaybackState.Interlude,
        metrics: StatusBarLyricMetrics, viewport: Int) {
        val density = resources.displayMetrics.density
        val visibility = state.interlude.visibility(state.positionMs, animate = systemAnimations)
        if (visibility <= 0.01f) return
        val radius = (paint.textSize * 0.24f).coerceIn(2.8f * density, 5.5f * density)
        val colors = colors ?: StatusBarStyleColors.resolve(prefs, effects)
        dots.draw(canvas, state.interlude, state.positionMs, visibility,
            animate = systemAnimations, alignment = LyricAlignment.CENTER,
            anchorX = paddingLeft + viewport / 2f, centerY = (metrics.textTop + metrics.textBottom) / 2f,
            density = density, radiusPx = radius, stridePx = radius * 3.6f,
            colorArgb = if (effects.styleId == LyricEffectStyleId.DEFAULT) colors.unsung else colors.sung)
    }
}
