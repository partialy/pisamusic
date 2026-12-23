package cn.partialy.pm.ui.player

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.text.TextPaint
import android.util.AttributeSet
import android.view.Choreographer
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import cn.partialy.pm.lyric.LyricFormat
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.lyric.SecondaryLyricMode
import cn.partialy.pm.ui.player.font.ActiveLyricTypeface
import cn.partialy.pm.ui.player.font.LyricFontManager
import cn.partialy.pm.ui.player.lyricstyle.KaraokeBrowseController
import cn.partialy.pm.ui.player.lyricstyle.KaraokeInactiveBlurCache
import cn.partialy.pm.ui.player.lyricstyle.KaraokeInterlude
import cn.partialy.pm.ui.player.lyricstyle.KaraokeInterludeDots
import cn.partialy.pm.ui.player.lyricstyle.KaraokeLyricLayoutEngine
import cn.partialy.pm.ui.player.lyricstyle.KaraokeOutroDisintegrationEngine
import cn.partialy.pm.ui.player.lyricstyle.KaraokeOutroRules
import cn.partialy.pm.ui.player.lyricstyle.KaraokeOutroSpec
import cn.partialy.pm.ui.player.lyricstyle.KaraokeVisualRow
import cn.partialy.pm.ui.player.lyricstyle.KaraokeVisualTimeline
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectConfig
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectRenderFrame
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectRendererRegistry
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectStyleId
import cn.partialy.pm.ui.player.lyricstyle.LyricFrameRateLimiter
import cn.partialy.pm.ui.player.lyricstyle.LyricIdleFramePolicy
import cn.partialy.pm.ui.player.lyricstyle.LyricV2ScrollController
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
    var onLineClick: ((Int) -> Unit)? = null
    var suppressTapHighlight: ((rawX: Float, rawY: Float) -> Boolean)? = null
    var positionProvider: (() -> Long)? = null
    var rowGapMultiplier: Float = 1.0f
        set(value) {
            val safe = value.coerceIn(0.6f, 2.5f)
            if (field == safe) return
            field = safe
            layoutEngine.clearCache()
            browseLayoutDirty = true
            invalidate()
        }

    /** 纯 GPU 垂直中心偏移（像素）：仅触发 invalidate，不触发 requestLayout，用于纯歌词展开/收起时平滑重居中。 */
    var verticalCenterOffsetPx: Float = 0f
        set(value) {
            if (abs(field - value) < 0.25f) return
            field = value
            invalidate()
        }

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
    }
    private var activeFont: ActiveLyricTypeface = LyricFontManager.getInstance(context).currentActiveTypeface()
    private val fontListener: (ActiveLyricTypeface) -> Unit = { font ->
        if (activeFont.version != font.version || activeFont.fontId != font.fontId) {
            activeFont = font
            layoutEngine.clearCache()
            SecondaryLyricCanvasDrawer.clearCache()
            renderers.releaseAll()
            inactiveBlurCache.release()
            browseLayoutDirty = true
            invalidate()
        }
    }
    private val layoutEngine = KaraokeLyricLayoutEngine()
    private val renderers = LyricEffectRendererRegistry(layoutEngine)
    private val frameLimiter = LyricFrameRateLimiter()
    private val interludeDots = KaraokeInterludeDots()
    private val outroEngine = KaraokeOutroDisintegrationEngine(layoutEngine)

    private val choreographer: Choreographer = Choreographer.getInstance()
    private var frameScheduled = false
    private var boundaryWakeDueUptimeMs = 0L
    private lateinit var frameCallback: Choreographer.FrameCallback
    private val boundaryWakeRunnable = Runnable {
        boundaryWakeDueUptimeMs = 0L
        if (!renderingActive || !isShown || windowVisibility != VISIBLE || !isPlaying) return@Runnable
        val nowUptimeMs = SystemClock.uptimeMillis()
        positionMs = positionProvider?.invoke()
            ?: (anchorPositionMs + (nowUptimeMs - anchorUptimeMs).coerceAtLeast(0L))
        val lineChanged = syncCurrentLineIndex(positionMs)
        val interludeChanged = refreshInterlude()
        if (lineChanged || interludeChanged) {
            updateCascadeTarget(animateInterludes)
            invalidate()
        }
        updateFrameScheduling(forceReschedule = true)
    }

    private var baseLines: List<LyricLine> = emptyList()
    private var lines: List<LyricLine> = emptyList()
    private var outroSpec: KaraokeOutroSpec? = null
    private var currentIndex: Int = -1
    private var style: LyricDisplayStyle = LyricDisplayStyle.DEFAULT
    private var effectConfig: LyricEffectConfig = LyricEffectConfig.DEFAULT
    private var useWordTiming: Boolean = true
    private var secondaryMode: SecondaryLyricMode = SecondaryLyricMode.TRANSLATION
    private var effectiveSecondaryMode: SecondaryLyricMode = SecondaryLyricMode.OFF
    private var interludeFormat = LyricFormat.NONE
    private var interludes = emptyList<KaraokeInterlude>()
    private var visualTimeline = KaraokeVisualTimeline.EMPTY
    private var activeInterlude: KaraokeInterlude? = null
    private var animateInterludes = true
    private val playbackFocusIndex: Int get() = activeInterlude?.nextLineIndex ?: currentIndex
    private val playbackFocusVisualIndex: Int
        get() = activeInterlude?.let { visualTimeline.interludeVisualIndexByInterlude[it] }
            ?: visualTimeline.lyricToVisualIndex.getOrElse(currentIndex) { -1 }
    private val playbackSelectedVisualIndex: Int
        get() = if (activeInterlude == null) {
            visualTimeline.lyricToVisualIndex.getOrElse(currentIndex) { -1 }
        } else {
            -1
        }

    private var rowHeightsBuf = FloatArray(64)
    private var prefixYBuf = FloatArray(64)
    private var rowExpandsBuf = FloatArray(64)

    private var anchorPositionMs: Long = 0L
    private var anchorUptimeMs: Long = 0L
    private var isPlaying: Boolean = false
    private var renderingActive = true
    private var positionMs: Long = 0L

    private val v2Scroll = LyricV2ScrollController()
    private var lastFrameTimeNanos: Long = 0L
    private var wasBrowsing: Boolean = false
    private var browseBlurFactor: Float = 1f
    private val inactiveBlurCache = KaraokeInactiveBlurCache()
    private var cachedSoftwareBlurFilter: BlurMaskFilter? = null
    private var cachedSoftwareBlurHalfPx: Int = 0

    // 可见歌词行垂直命中区缓存（零逐帧分配）与 Apple Music 风格按压圆角高亮反馈
    private var visibleHitCount = 0
    private var visibleHitIndices = IntArray(24)
    private var visibleHitTops = FloatArray(24)
    private var visibleHitBottoms = FloatArray(24)
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var pressedLineIndex = -1
    private var pressedBgAlpha = 0f
    private var pressedScale = 1f
    private var pressAnimator: ValueAnimator? = null
    private val pressDownInterpolator = DecelerateInterpolator()
    private val pressUpInterpolator = OvershootInterpolator(1.4f)
    private val pressBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pressBgRect = RectF()

    // 浏览态全曲像素中心缓存（仅在宽度/歌曲/字体/样式/当前行变化时惰性重算，零逐帧全量测高）
    private var browseLayoutDirty = true
    private var browseCachedWidth = -1
    private var browseCachedSelectedIdx = -1
    private var browseLineHeights = FloatArray(0)
    private var browseLineCentersY = FloatArray(0)
    private var browseMaxScrollPx = 0f

    private val browseController = KaraokeBrowseController(
        context = context,
        requestDisallowIntercept = { disallow -> parent?.requestDisallowInterceptTouchEvent(disallow) },
        requestFrame = { ensureFrameScheduled() },
        requestInvalidate = { invalidate() },
        performClickAction = { performClick() },
        getLineCount = { lines.size },
        getCurrentIndex = { currentIndex.coerceAtLeast(0) },
        getViewportHeight = { height.toFloat().coerceAtLeast(1f) },
        getMaxScrollPx = {
            ensureBrowseLayoutCache()
            browseMaxScrollPx
        },
        getLineCenterYPx = { idx ->
            ensureBrowseLayoutCache()
            if (idx in 0 until lines.size && idx < browseLineCentersY.size) browseLineCentersY[idx] else 0f
        },
        getPlaybackVisualScrollPx = { currentPlaybackVisualScrollPx() },
        onBrowseLineChanged = { idx -> onBrowseLineChanged?.invoke(idx) },
        onBrowseEnded = { onBrowseEnded?.invoke() },
        onPressDown = { _, y -> handlePressDown(y) },
        onPressCancel = { handlePressRelease(triggerSeek = false) },
        onTapLine = { _, _ -> handlePressRelease(triggerSeek = true) },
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
                val lineAdvanced = syncCurrentLineIndex(positionMs)
                val previousInterlude = activeInterlude
                val interludeChanged = refreshInterlude()
                if (interludeChanged && previousInterlude != null && positionMs >= previousInterlude.endMs) {
                    syncCurrentLineIndex(positionMs)
                }
                if (lineAdvanced || interludeChanged) {
                    updateCascadeTarget(animateInterludes)
                }
                needNextFrame = shouldRunContinuousFrame()
            }

            if (browseController.isBrowsing) {
                if (browseController.stepAnimation(dtMs)) {
                    needNextFrame = true
                }
                if (!browseController.isBrowsing) {
                    snapScroll(playbackFocusVisualIndex, playbackSelectedVisualIndex)
                    stateFinishedThisFrame = true
                }
            } else {
                if (wasBrowsing) {
                    snapScroll(playbackFocusVisualIndex, playbackSelectedVisualIndex)
                    stateFinishedThisFrame = true
                }
                val wasCascadeActive = hasActiveScrollAnimation()
                if (stepScroll(dtMs)) {
                    needNextFrame = true
                } else if (wasCascadeActive) {
                    stateFinishedThisFrame = true
                }
            }
            wasBrowsing = browseController.isBrowsing

            if (style.inactiveLineBlurEnabled) {
                val targetBlurFactor = if (browseController.isBrowsing && !browseController.isAutoReturning) 0f else 1f
                if (abs(browseBlurFactor - targetBlurFactor) > 0.005f) {
                    val step = (dtMs / 200f).coerceAtMost(1f)
                    browseBlurFactor = if (browseBlurFactor < targetBlurFactor) {
                        (browseBlurFactor + step).coerceAtMost(targetBlurFactor)
                    } else {
                        (browseBlurFactor - step).coerceAtLeast(targetBlurFactor)
                    }
                    needNextFrame = true
                    stateFinishedThisFrame = true
                } else {
                    browseBlurFactor = targetBlurFactor
                }
            } else {
                browseBlurFactor = 1f
            }

            // 滚动 / 惯性 / 弹簧回弹 / 切行波浪 / 点击按压期间绕过限帧器，跑满原生高刷（如 120Hz）
            val highRefreshActive = browseController.isBrowsing || hasActiveScrollAnimation() || pressAnimator != null
            if (stateFinishedThisFrame || highRefreshActive || (needNextFrame && frameLimiter.shouldDrawNanos(frameTimeNanos))) {
                invalidate()
            }
            if (needNextFrame) {
                ensureFrameScheduled()
            } else if (isPlaying) {
                scheduleBoundaryWake(forceReschedule = false)
            }
        }
    }

    /** 保留浏览状态与三秒恢复计时，仅暂停屏幕帧调度。 */
    fun setRenderingActive(active: Boolean) {
        renderingActive = active
        cancelFrame()
        if (active) {
            resumeRenderingIfReady()
        }
    }

    private fun resumeRenderingIfReady() {
        if (!renderingActive || !isAttachedToWindow || !isShown || windowVisibility != VISIBLE) {
            cancelFrame()
            return
        }
        val nowUptime = SystemClock.uptimeMillis()
        anchorUptimeMs = nowUptime
        lastFrameTimeNanos = 0L
        frameLimiter.reset()
        positionProvider?.takeIf { lines.isNotEmpty() }?.let { provider ->
            positionMs = provider.invoke()
            val activeOutro = outroSpec
            val resolvedIndex = if (activeOutro != null && positionMs >= activeOutro.startTimeMs && lines.isNotEmpty()) {
                lines.lastIndex
            } else {
                LyricParser.findCurrentLine(baseLines, positionMs)?.index ?: currentIndex
            }
            if (resolvedIndex in lines.indices) {
                currentIndex = resolvedIndex
            }
            refreshInterlude()
            if (!browseController.isBrowsing) {
                snapScroll(playbackFocusVisualIndex, playbackSelectedVisualIndex)
            }
            invalidate()
        }
        updateFrameScheduling(forceReschedule = true)
    }

    val browsedLineIndex: Int
        get() = browseController.browsedLineIndex

    /** 更换歌词数据前清理上一首的行号与位移动画，不继承跨歌曲过渡。 */
    fun resetContent() {
        stopAnimations()
        layoutEngine.clearCache()
        SecondaryLyricCanvasDrawer.clearCache()
        renderers.releaseAll()
        inactiveBlurCache.release()
        outroEngine.release()
        baseLines = emptyList()
        lines = emptyList()
        outroSpec = null
        currentIndex = -1
        interludes = emptyList()
        visualTimeline = KaraokeVisualTimeline.EMPTY
        activeInterlude = null
        effectiveSecondaryMode = SecondaryLyricMode.OFF
        browseLayoutDirty = true
        browseCachedSelectedIdx = -1
        browseMaxScrollPx = 0f
        resetScroll(-1)
        invalidate()
    }

    /** 点击歌词行跳转到目标句时平滑滑行居中，不发生瞬移。 */
    fun smoothSeekToLine(index: Int) {
        if (index !in lines.indices) return
        val startVisualPx = if (browseController.isBrowsing) {
            browseController.visualScrollPx
        } else {
            currentPlaybackVisualScrollPx()
        }
        currentIndex = index
        ensureBrowseLayoutCache(allowCompensation = false)
        browseController.smoothReturnToLine(index, startVisualPx)
        ensureFrameScheduled()
        invalidate()
    }

    fun resumeAutoScroll() {
        browseController.finishBrowsing(notify = true)
        snapScroll(playbackFocusVisualIndex, playbackSelectedVisualIndex)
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
        outroSpec: KaraokeOutroSpec? = null,
    ) {
        val normalizedEffect = effectConfig.normalized()
        val linesChanged = this.baseLines !== lines || this.outroSpec != outroSpec
        val styleChanged = this.style != style
        val effectChanged = this.effectConfig != normalizedEffect
        val wordModeChanged = this.useWordTiming != useWordTiming
        val secondaryChanged = this.secondaryMode != secondaryMode
        val interludeDataChanged = (this.baseLines !== lines) || this.interludeFormat != interludeFormat
        val oldSize = this.style.textSizeSp

        if (linesChanged || styleChanged || effectChanged || secondaryChanged) {
            layoutEngine.clearCache()
            outroEngine.clear()
            if (!style.inactiveLineBlurEnabled || linesChanged ||
                (styleChanged && this.style.inactiveLineBlurEnabled != style.inactiveLineBlurEnabled)
            ) {
                inactiveBlurCache.release()
            }
            browseLayoutDirty = true
        }
        if (effectChanged) {
            frameLimiter.setTargetFps(normalizedEffect.fps)
        }

        this.baseLines = lines
        this.outroSpec = outroSpec
        this.lines = if (outroSpec != null) lines + KaraokeOutroRules.toLyricLine(outroSpec) else lines
        this.style = style
        this.effectConfig = normalizedEffect
        this.useWordTiming = useWordTiming
        this.secondaryMode = secondaryMode
        this.effectiveSecondaryMode = LyricParser.resolveEffectiveSecondaryMode(lines, secondaryMode)
        if (interludeDataChanged) {
            this.interludeFormat = interludeFormat
            interludes = KaraokeInterlude.build(lines, interludeFormat)
            visualTimeline = KaraokeVisualTimeline.build(this.lines, interludes)
        } else if (linesChanged) {
            visualTimeline = KaraokeVisualTimeline.build(this.lines, interludes)
        }

        if (this.baseLines !== lines) {
            resetScroll(-1)
        }

        val resolvedCurrent = if (outroSpec != null && positionMs >= outroSpec.startTimeMs && this.lines.isNotEmpty()) {
            this.lines.lastIndex
        } else {
            currentIndex
        }
        val lineChanged = resolvedCurrent != this.currentIndex
        this.currentIndex = resolvedCurrent

        val wasPlaying = this.isPlaying
        this.isPlaying = isPlaying
        val nowUptime = SystemClock.uptimeMillis()
        val predicted = if (wasPlaying) anchorPositionMs + (nowUptime - anchorUptimeMs).coerceAtLeast(0L) else this.positionMs
        val jumped = abs(predicted - positionMs) > POSITION_RESYNC_THRESHOLD_MS

        if (positionProvider != null && isPlaying && wasPlaying && !linesChanged && !jumped) {
            val live = positionProvider?.invoke() ?: positionMs
            val monotonic = maxOf(this.positionMs, live)
            anchorPositionMs = monotonic
            anchorUptimeMs = nowUptime
            this.positionMs = monotonic
        } else if (positionProvider != null || linesChanged || !wasPlaying || !isPlaying || jumped) {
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

        val shouldAnimate = shouldRunContinuousFrame()
        if (shouldAnimate) {
            if (!wasPlaying || effectChanged) {
                frameLimiter.reset()
            }
            if (!frameScheduled) {
                lastFrameTimeNanos = 0L
            }
            clearBoundaryWake()
            ensureFrameScheduled()
        } else {
            removeChoreographerFrame()
            if (renderingActive && isPlaying) {
                scheduleBoundaryWake(
                    forceReschedule = linesChanged || lineChanged || interludeChanged || jumped || !wasPlaying,
                )
            } else {
                clearBoundaryWake()
            }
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
        val focus = playbackFocusVisualIndex
        val visualRows = visualTimeline.rows
        if (focus !in visualRows.indices) {
            resetScroll(-1)
            return
        }
        val radius = estimatedVisibleRadius() + 4
        v2Scroll.updateTarget(
            nextCurrentIndex = focus,
            nextSelectedIndex = playbackSelectedVisualIndex,
            animate = animate && !browseController.isBrowsing,
            totalRows = visualRows.size,
            visibleStart = (focus - radius).coerceAtLeast(0),
            visibleEnd = (focus + radius).coerceAtMost(visualRows.lastIndex),
        )
    }

    /** 供独立预览暂停或静态展示使用，不触发浏览返回动画。 */
    fun stopAnimations() {
        isPlaying = false
        snapScroll(playbackFocusVisualIndex, playbackSelectedVisualIndex)
        browseController.stopAll()
        cancelFrame()
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (lines.isEmpty()) return super.onTouchEvent(event)
        lastRawX = event.rawX
        lastRawY = event.rawY
        val wasBrowsingBefore = browseController.isBrowsing
        val handled = browseController.onTouchEvent(event) || super.onTouchEvent(event)
        if (style.inactiveLineBlurEnabled && browseController.isBrowsing != wasBrowsingBefore) {
            ensureFrameScheduled()
        }
        return handled
    }

    private fun handlePressDown(y: Float) {
        if (suppressTapHighlight?.invoke(lastRawX, lastRawY) == true) {
            pressedLineIndex = -1
            return
        }
        val idx = findLineIndexAtY(y)
        if (idx !in lines.indices) {
            pressedLineIndex = -1
            return
        }
        pressedLineIndex = idx
        animatePressFeedback(targetAlpha = 1f, targetScale = 0.955f, pressed = true)
    }

    private fun handlePressRelease(triggerSeek: Boolean): Boolean {
        val targetIdx = pressedLineIndex
        if (targetIdx !in lines.indices) return false
        val shouldSeek = triggerSeek && suppressTapHighlight?.invoke(lastRawX, lastRawY) != true
        if (shouldSeek) {
            playSoundEffect(SoundEffectConstants.CLICK)
            onLineClick?.invoke(targetIdx)
        }
        animatePressFeedback(targetAlpha = 0f, targetScale = 1f, pressed = false)
        return shouldSeek
    }

    private fun animatePressFeedback(targetAlpha: Float, targetScale: Float, pressed: Boolean) {
        pressAnimator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            pressedBgAlpha = targetAlpha
            pressedScale = targetScale
            if (!pressed && targetAlpha <= 0.005f) pressedLineIndex = -1
            invalidate()
            return
        }
        val startAlpha = pressedBgAlpha
        val startScale = pressedScale
        var cancelled = false
        pressAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (pressed) 110L else 220L
            interpolator = if (pressed) pressDownInterpolator else pressUpInterpolator
            addUpdateListener {
                val f = it.animatedValue as Float
                pressedBgAlpha = startAlpha + (targetAlpha - startAlpha) * f
                pressedScale = startScale + (targetScale - startScale) * f
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: android.animation.Animator) {
                    pressAnimator = null
                    if (!cancelled && !pressed && targetAlpha <= 0.005f) {
                        pressedLineIndex = -1
                        pressedBgAlpha = 0f
                        pressedScale = 1f
                        invalidate()
                    }
                }
            })
            start()
        }
    }

    private fun ensureHitCapacity(needed: Int) {
        if (visibleHitIndices.size < needed) {
            val next = maxOf(needed, visibleHitIndices.size * 2)
            visibleHitIndices = visibleHitIndices.copyOf(next)
            visibleHitTops = visibleHitTops.copyOf(next)
            visibleHitBottoms = visibleHitBottoms.copyOf(next)
        }
    }

    private fun findLineIndexAtY(y: Float): Int {
        var bestIdx = -1
        var bestDist = Float.MAX_VALUE
        for (i in 0 until visibleHitCount) {
            val top = visibleHitTops[i]
            val bottom = visibleHitBottoms[i]
            if (y in top..bottom) {
                val center = (top + bottom) * 0.5f
                val dist = abs(y - center)
                if (dist < bestDist) {
                    bestDist = dist
                    bestIdx = visibleHitIndices[i]
                }
            }
        }
        return bestIdx
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val fontManager = LyricFontManager.getInstance(context)
        val latest = fontManager.currentActiveTypeface()
        if (activeFont.version != latest.version || activeFont.fontId != latest.fontId) {
            activeFont = latest
            layoutEngine.clearCache()
            SecondaryLyricCanvasDrawer.clearCache()
            renderers.releaseAll()
        }
        fontManager.addListener(fontListener)
        resumeRenderingIfReady()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) {
            resumeRenderingIfReady()
        } else {
            cancelFrame()
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            resumeRenderingIfReady()
        } else {
            cancelFrame()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        LyricFontManager.getInstance(context).removeListener(fontListener)
        pressAnimator?.cancel()
        pressAnimator = null
        cancelFrame()
        browseController.onDetached()
        layoutEngine.clearCache()
        SecondaryLyricCanvasDrawer.clearCache()
        renderers.releaseAll()
        inactiveBlurCache.release()
        cachedSoftwareBlurFilter = null
        cachedSoftwareBlurHalfPx = 0
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val visualRows = visualTimeline.rows
        if (lines.isEmpty() || visualRows.isEmpty() || currentIndex !in lines.indices) return
        val maxTextWidth = currentMaxTextWidth()
        if (maxTextWidth <= 0) return

        val density = resources.displayMetrics.density
        val scaledDensity = resources.displayMetrics.scaledDensity
        val currentTextSize = currentTextSizePx()
        val normalTextSize = normalTextSizePx()
        val rowStride = rowStride()
        val wrappedGap = wrappedLineGap()
        val rowGap = lyricRowGap()
        val isBrowsingMode = browseController.isBrowsing
        val interlude = activeInterlude.takeUnless { isBrowsingMode }
        val centerTextSize = if (interlude == null) currentTextSize else normalTextSize
        val effectiveCenterY = height / 2f + verticalCenterOffsetPx
        val centerBaseline = effectiveCenterY - layoutEngine.textCenterOffset(paint, centerTextSize)
        val renderer = renderers.get(effectConfig.styleId)
        val selectedExtraPadding = renderer.extraVerticalPaddingPx(
            config = effectConfig,
            textSizePx = currentTextSize,
            density = density,
        )

        val selectedVisualIndex = playbackSelectedVisualIndex
        val pivotX = alignmentPivotX()
        visibleHitCount = 0

        if (isBrowsingMode) {
            ensureBrowseLayoutCache(allowCompensation = true)
            val scrollPx = browseController.visualScrollPx
            val minDrawY = -rowStride * 2.5f
            val maxDrawY = height + rowStride * 2.5f
            val lineCount = lines.size
            for (index in 0 until lineCount) {
                val rowCenterY = effectiveCenterY + (browseLineCentersY[index] - scrollPx)
                val rowHeight = browseLineHeights[index]
                val rowHalfH = rowHeight * 0.5f
                if (rowCenterY + rowHalfH < minDrawY || rowCenterY - rowHalfH > maxDrawY) continue
                val baseline = rowCenterY - layoutEngine.textCenterOffset(paint, centerTextSize)
                val line = lines[index]
                val vIdx = visualTimeline.lyricToVisualIndex.getOrElse(index) { index }
                val isSelected = vIdx == selectedVisualIndex

                ensureHitCapacity(visibleHitCount + 1)
                visibleHitIndices[visibleHitCount] = index
                visibleHitTops[visibleHitCount] = rowCenterY - rowHalfH - rowGap * 0.35f
                visibleHitBottoms[visibleHitCount] = rowCenterY + rowHalfH + rowGap * 0.35f
                visibleHitCount++

                val isPressedRow = index == pressedLineIndex && (pressedBgAlpha > 0.005f || abs(pressedScale - 1f) > 0.001f)
                if (isPressedRow) {
                    val padX = dp(12f)
                    val padY = dp(10f)
                    val left = (paddingLeft - padX).coerceAtLeast(0f)
                    val right = (width - paddingRight + padX).coerceAtMost(width.toFloat())
                    pressBgRect.set(left, rowCenterY - rowHalfH - padY, right, rowCenterY + rowHalfH + padY)
                    canvas.save()
                    canvas.scale(pressedScale, pressedScale, pressBgRect.centerX(), rowCenterY)
                    if (pressedBgAlpha > 0.005f) {
                        pressBgPaint.color = Color.argb((0x2E * pressedBgAlpha).roundToInt().coerceIn(0, 255), 0xFF, 0xFF, 0xFF)
                        val corner = dp(14f)
                        canvas.drawRoundRect(pressBgRect, corner, corner, pressBgPaint)
                    }
                }

                paint.textSize = if (isSelected) currentTextSize else normalTextSize
                activeFont.applyToPaint(paint, style.allLinesBold || (isSelected && style.currentLineBold))
                paint.shader = null
                paint.clearShadowLayer()

                if (isSelected) {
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
                        wrappedLineGapPx = wrappedGap,
                        effectiveSecondaryMode = effectiveSecondaryMode,
                        density = density,
                        scaledDensity = scaledDensity,
                    )
                    val mainCenterBaseline = baseline + activeBlock.mainCenterShiftY
                    paint.textSize = currentTextSize
                    activeFont.applyToPaint(paint, style.allLinesBold || style.currentLineBold)
                    val layout = layoutEngine.buildCurrentLineEffectLayout(
                        paint = paint,
                        line = line,
                        lineEndMs = lineEndMs,
                        maxTextWidth = maxTextWidth,
                        viewWidth = width,
                        paddingLeft = paddingLeft,
                        paddingRight = paddingRight,
                        wrappedLineGapPx = wrappedGap,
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
                        showProgress = index == currentIndex,
                        centerBaseline = 0f,
                        maxTextWidth = maxTextWidth,
                        viewWidth = width,
                        viewHeight = height,
                        paddingLeft = paddingLeft,
                        paddingRight = paddingRight,
                        wrappedLineGapPx = wrappedGap,
                        density = density,
                    )
                    paint.shader = null
                    paint.clearShadowLayer()
                    paint.color = Color.WHITE
                    canvas.save()
                    canvas.translate(0f, mainCenterBaseline)
                    val activeOutro = outroSpec
                    if (activeOutro != null && index == lines.lastIndex) {
                        paint.textSize = currentTextSize
                        activeFont.applyToPaint(paint, style.allLinesBold || style.currentLineBold)
                        outroEngine.draw(
                            canvas = canvas,
                            basePaint = paint,
                            line = line,
                            spec = activeOutro,
                            positionMs = positionMs,
                            centerBaseline = 0f,
                            wrappedGapPx = wrappedGap,
                            maxTextWidth = maxTextWidth,
                            viewWidth = width,
                            paddingLeft = paddingLeft,
                            paddingRight = paddingRight,
                            alignment = style.alignment,
                            colorArgb = KaraokeOutroRules.resolveHighlightColor(style, effectConfig),
                            density = density,
                            animate = animateInterludes,
                        )
                    } else {
                        renderer.drawCurrentLine(canvas, frame)
                    }
                    canvas.restore()
                    drawSelectedSecondary(
                        canvas = canvas,
                        block = activeBlock,
                        line = line,
                        lineEndMs = lineEndMs,
                        baseline = baseline,
                        maxTextWidth = maxTextWidth,
                        wordMode = wordMode,
                        showProgress = index == currentIndex,
                    )
                } else {
                    drawNormalLine(
                        canvas = canvas,
                        line = line,
                        baseline = baseline,
                        maxTextWidth = maxTextWidth,
                        emphasis = 0f,
                        lineDistance = abs(index - currentIndex),
                        isBrowsingMode = true,
                        currentTextSize = currentTextSize,
                        normalTextSize = normalTextSize,
                        pivotX = pivotX,
                        density = density,
                        scaledDensity = scaledDensity,
                    )
                }
                if (isPressedRow) {
                    canvas.restore()
                }
            }
            return
        }

        val windowAnchorVisual = v2Scroll.anchorIndex(playbackFocusVisualIndex).coerceIn(0, visualRows.lastIndex)
        val visibleRadius = estimatedVisibleRadius() + 3
        val first = (windowAnchorVisual - visibleRadius).coerceAtLeast(0)
        val last = (windowAnchorVisual + visibleRadius).coerceAtMost(visualRows.lastIndex)
        val count = last - first + 1
        ensureLayoutBuffers(count)

        val interludeBaseHeight = max(dp(36f), layoutEngine.textHeight(paint, normalTextSize))
        for (i in 0 until count) {
            val vIdx = first + i
            when (val row = visualRows[vIdx]) {
                is KaraokeVisualRow.Lyric -> {
                    val isRowSelected = vIdx == selectedVisualIndex
                    activeFont.applyToPaint(paint, style.allLinesBold || (isRowSelected && style.currentLineBold))
                    rowExpandsBuf[i] = 1f
                    rowHeightsBuf[i] = layoutEngine.rowVisualHeight(
                        paint = paint,
                        line = row.line,
                        isSelected = isRowSelected,
                        currentTextSize = currentTextSize,
                        normalTextSize = normalTextSize,
                        maxTextWidth = maxTextWidth,
                        wrappedLineGapPx = wrappedGap,
                        selectedExtraVerticalPaddingPx = selectedExtraPadding,
                        effectiveSecondaryMode = effectiveSecondaryMode,
                        density = density,
                        scaledDensity = scaledDensity,
                    )
                }
                is KaraokeVisualRow.Interlude -> {
                    val expand = if (row.interlude === interlude) {
                        row.interlude.visibility(positionMs, animateInterludes)
                    } else {
                        0f
                    }
                    rowExpandsBuf[i] = expand
                    rowHeightsBuf[i] = interludeBaseHeight * expand
                }
            }
        }

        prefixYBuf[0] = 0f
        for (i in 0 until count - 1) {
            val nextRow = visualRows[first + i + 1]
            val gap = if (nextRow is KaraokeVisualRow.Interlude) {
                rowGap * rowExpandsBuf[i + 1]
            } else {
                rowGap
            }
            prefixYBuf[i + 1] = prefixYBuf[i] + (rowHeightsBuf[i] + rowHeightsBuf[i + 1]) * 0.5f + gap
        }

        val fallbackFocusVisual = playbackFocusVisualIndex.coerceIn(first, last)

        for (i in 0 until count) {
            val vIdx = first + i
            val row = visualRows[vIdx]
            val lineCenterPos = scrollPositionForLine(vIdx, fallbackFocusVisual)
            val centerY = interpolatePrefixY(lineCenterPos, first, last, count, rowStride)
            val baseline = centerBaseline + (prefixYBuf[i] - centerY)
            if (baseline < -rowStride * 2f || baseline > height + rowStride * 2f) continue

            if (row is KaraokeVisualRow.Interlude) {
                val expand = rowExpandsBuf[i]
                if (expand > 0.002f) {
                    interludeDots.draw(
                        canvas = canvas,
                        interlude = row.interlude,
                        positionMs = positionMs,
                        visibility = expand,
                        animate = animateInterludes,
                        alignment = style.alignment,
                        anchorX = pivotX,
                        centerY = effectiveCenterY + (baseline - centerBaseline),
                        density = density,
                    )
                }
                continue
            }

            val lyricRow = row as KaraokeVisualRow.Lyric
            val index = lyricRow.lyricIndex
            val line = lyricRow.line
            val rowCenterY = effectiveCenterY + (baseline - centerBaseline)
            val rowHalfH = rowHeightsBuf[i] * 0.5f
            ensureHitCapacity(visibleHitCount + 1)
            visibleHitIndices[visibleHitCount] = index
            visibleHitTops[visibleHitCount] = rowCenterY - rowHalfH - rowGap * 0.35f
            visibleHitBottoms[visibleHitCount] = rowCenterY + rowHalfH + rowGap * 0.35f
            visibleHitCount++

            val isPressedRow = index == pressedLineIndex && (pressedBgAlpha > 0.005f || abs(pressedScale - 1f) > 0.001f)
            if (isPressedRow) {
                val padX = dp(12f)
                val padY = dp(10f)
                val left = (paddingLeft - padX).coerceAtLeast(0f)
                val right = (width - paddingRight + padX).coerceAtMost(width.toFloat())
                pressBgRect.set(left, rowCenterY - rowHalfH - padY, right, rowCenterY + rowHalfH + padY)
                val scalePivotX = pressBgRect.centerX()
                canvas.save()
                canvas.scale(pressedScale, pressedScale, scalePivotX, rowCenterY)
                if (pressedBgAlpha > 0.005f) {
                    pressBgPaint.color = Color.argb((0x2E * pressedBgAlpha).roundToInt().coerceIn(0, 255), 0xFF, 0xFF, 0xFF)
                    val corner = dp(14f)
                    canvas.drawRoundRect(pressBgRect, corner, corner, pressBgPaint)
                }
            }

            val isSelected = vIdx == selectedVisualIndex
            val emphasis = if (isBrowsingMode) {
                if (isSelected) 1f else 0f
            } else {
                emphasisForLine(vIdx, selectedVisualIndex)
            }

            paint.textSize = if (isSelected) currentTextSize else normalTextSize
            activeFont.applyToPaint(paint, style.allLinesBold || (isSelected && style.currentLineBold))
            paint.shader = null
            paint.clearShadowLayer()

            if (isSelected) {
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
                    wrappedLineGapPx = wrappedGap,
                    effectiveSecondaryMode = effectiveSecondaryMode,
                    density = density,
                    scaledDensity = scaledDensity,
                )
                val mainCenterBaseline = baseline + activeBlock.mainCenterShiftY

                paint.textSize = currentTextSize
                activeFont.applyToPaint(paint, style.allLinesBold || style.currentLineBold)
                val layout = layoutEngine.buildCurrentLineEffectLayout(
                    paint = paint,
                    line = line,
                    lineEndMs = lineEndMs,
                    maxTextWidth = maxTextWidth,
                    viewWidth = width,
                    paddingLeft = paddingLeft,
                    paddingRight = paddingRight,
                    wrappedLineGapPx = wrappedGap,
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
                    centerBaseline = 0f,
                    maxTextWidth = maxTextWidth,
                    viewWidth = width,
                    viewHeight = height,
                    paddingLeft = paddingLeft,
                    paddingRight = paddingRight,
                    wrappedLineGapPx = wrappedGap,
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
                canvas.save()
                canvas.translate(0f, mainCenterBaseline)
                val activeOutro = outroSpec
                if (activeOutro != null && index == lines.lastIndex) {
                    paint.textSize = currentTextSize
                    activeFont.applyToPaint(paint, style.allLinesBold || style.currentLineBold)
                    outroEngine.draw(
                        canvas = canvas,
                        basePaint = paint,
                        line = line,
                        spec = activeOutro,
                        positionMs = positionMs,
                        centerBaseline = 0f,
                        wrappedGapPx = wrappedGap,
                        maxTextWidth = maxTextWidth,
                        viewWidth = width,
                        paddingLeft = paddingLeft,
                        paddingRight = paddingRight,
                        alignment = style.alignment,
                        colorArgb = KaraokeOutroRules.resolveHighlightColor(style, effectConfig),
                        density = density,
                        animate = animateInterludes,
                    )
                } else {
                    renderer.drawCurrentLine(canvas, frame)
                }
                canvas.restore()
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
                    line = line,
                    baseline = baseline,
                    maxTextWidth = maxTextWidth,
                    emphasis = emphasis,
                    lineDistance = abs(index - currentIndex),
                    isBrowsingMode = isBrowsingMode || isPressedRow,
                    currentTextSize = currentTextSize,
                    normalTextSize = normalTextSize,
                    pivotX = pivotX,
                    density = density,
                    scaledDensity = scaledDensity,
                )
            }
            if (isPressedRow) {
                canvas.restore()
            }
        }
    }

    private fun hasActiveScrollAnimation(): Boolean = v2Scroll.hasActiveAnimation

    private fun resetScroll(index: Int) {
        v2Scroll.reset(index)
    }

    private fun snapScroll(focus: Int, selected: Int) {
        val total = visualTimeline.rows.size
        val radius = estimatedVisibleRadius() + 4
        v2Scroll.snapTo(
            currentIndex = focus,
            selectedIndex = selected,
            totalRows = total,
            visibleStart = (focus - radius).coerceAtLeast(0),
            visibleEnd = (focus + radius).coerceAtMost((total - 1).coerceAtLeast(0)),
        )
    }

    private fun stepScroll(dtMs: Float): Boolean = v2Scroll.step(dtMs)

    private fun scrollPositionForLine(vIdx: Int, fallback: Int): Float =
        v2Scroll.scrollPositionForLine(vIdx, fallback)

    private fun emphasisForLine(vIdx: Int, selected: Int): Float =
        v2Scroll.emphasisForLine(vIdx, selected)

    private fun interpolatePrefixY(
        lineCenterPos: Float,
        first: Int,
        last: Int,
        count: Int,
        rowStride: Float,
    ): Float {
        if (count <= 0) return 0f
        if (lineCenterPos <= first) {
            return prefixYBuf[0] + (lineCenterPos - first) * rowStride
        }
        if (lineCenterPos >= last) {
            return prefixYBuf[count - 1] + (lineCenterPos - last) * rowStride
        }
        val lower = floor(lineCenterPos).toInt().coerceIn(first, last)
        val upper = (lower + 1).coerceAtMost(last)
        val frac = (lineCenterPos - lower).coerceIn(0f, 1f)
        val lowerY = prefixYBuf[lower - first]
        val upperY = prefixYBuf[upper - first]
        return lowerY + (upperY - lowerY) * frac
    }

    private fun ensureLayoutBuffers(size: Int) {
        if (rowHeightsBuf.size < size) {
            rowHeightsBuf = FloatArray(size)
            prefixYBuf = FloatArray(size)
            rowExpandsBuf = FloatArray(size)
        }
    }

    private fun ensureBrowseLayoutCache(allowCompensation: Boolean = false) {
        val count = lines.size
        val maxTextWidth = currentMaxTextWidth()
        if (count <= 0 || maxTextWidth <= 0) {
            browseMaxScrollPx = 0f
            return
        }
        val selectedIdx = currentIndex.coerceIn(0, count - 1)
        if (!browseLayoutDirty &&
            browseCachedWidth == maxTextWidth &&
            browseCachedSelectedIdx == selectedIdx &&
            browseLineCentersY.size == count
        ) {
            return
        }

        val prevAnchorIdx = browseController.browsedLineIndex.takeIf { it in 0 until browseLineCentersY.size }
        val prevAnchorY = if (prevAnchorIdx != null) browseLineCentersY[prevAnchorIdx] else 0f

        if (browseLineHeights.size < count) {
            browseLineHeights = FloatArray(count)
            browseLineCentersY = FloatArray(count)
        }

        val density = resources.displayMetrics.density
        val scaledDensity = resources.displayMetrics.scaledDensity
        val currentTextSize = currentTextSizePx()
        val normalTextSize = normalTextSizePx()
        val wrappedGap = wrappedLineGap()
        val rowGap = lyricRowGap()
        val selectedExtraPadding = renderers.get(effectConfig.styleId).extraVerticalPaddingPx(
            config = effectConfig,
            textSizePx = currentTextSize,
            density = density,
        )

        for (i in 0 until count) {
            val isRowSelected = i == selectedIdx
            activeFont.applyToPaint(paint, style.allLinesBold || (isRowSelected && style.currentLineBold))
            browseLineHeights[i] = layoutEngine.rowVisualHeight(
                paint = paint,
                line = lines[i],
                isSelected = isRowSelected,
                currentTextSize = currentTextSize,
                normalTextSize = normalTextSize,
                maxTextWidth = maxTextWidth,
                wrappedLineGapPx = wrappedGap,
                selectedExtraVerticalPaddingPx = selectedExtraPadding,
                effectiveSecondaryMode = effectiveSecondaryMode,
                density = density,
                scaledDensity = scaledDensity,
            )
        }

        browseLineCentersY[0] = 0f
        for (i in 1 until count) {
            browseLineCentersY[i] = browseLineCentersY[i - 1] +
                (browseLineHeights[i - 1] + browseLineHeights[i]) * 0.5f +
                rowGap
        }
        browseMaxScrollPx = browseLineCentersY[count - 1].coerceAtLeast(0f)
        browseCachedWidth = maxTextWidth
        browseCachedSelectedIdx = selectedIdx
        browseLayoutDirty = false

        if (allowCompensation && prevAnchorIdx != null && prevAnchorIdx in 0 until count) {
            browseController.adjustScrollOffset(browseLineCentersY[prevAnchorIdx] - prevAnchorY)
        }
    }

    private fun currentPlaybackVisualScrollPx(): Float {
        if (lines.isEmpty()) return 0f
        ensureBrowseLayoutCache(allowCompensation = false)
        val curIdx = currentIndex.coerceIn(0, lines.lastIndex)
        val curVisual = visualTimeline.lyricToVisualIndex.getOrElse(curIdx) { curIdx }
        val scrollVisualPos = v2Scroll.scrollPositionForLine(curVisual, curVisual)
        val maxVisual = (visualTimeline.rows.size - 1).coerceAtLeast(0)
        val loV = floor(scrollVisualPos).toInt().coerceIn(0, maxVisual)
        val hiV = (loV + 1).coerceAtMost(maxVisual)
        val frac = (scrollVisualPos - loV).coerceIn(0f, 1f)
        val loLyric = (visualTimeline.rows[loV] as? KaraokeVisualRow.Lyric)?.lyricIndex ?: curIdx
        val hiLyric = (visualTimeline.rows[hiV] as? KaraokeVisualRow.Lyric)?.lyricIndex ?: loLyric
        val loY = browseLineCentersY[loLyric.coerceIn(0, lines.lastIndex)]
        val hiY = browseLineCentersY[hiLyric.coerceIn(0, lines.lastIndex)]
        return loY + (hiY - loY) * frac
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
        activeFont.applyToPaint(paint, style.allLinesBold || style.currentLineBold)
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
            effectConfig = effectConfig,
            elapsedMs = max(0L, positionMs - line.startTime),
            density = resources.displayMetrics.density,
            wordMode = wordMode,
        )
    }

    private fun drawNormalLine(
        canvas: Canvas,
        line: LyricLine,
        baseline: Float,
        maxTextWidth: Int,
        emphasis: Float,
        lineDistance: Int,
        isBrowsingMode: Boolean,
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
        val blurRadiusPx = computeInactiveBlurRadiusPx(
            lineDistance = lineDistance,
            emphasis = clampedEmphasis,
            isBrowsingMode = isBrowsingMode,
            density = density,
        )
        val useHardwareBlur = blurRadiusPx > 0.4f &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            canvas.isHardwareAccelerated &&
            width > 0 && height > 0

        if (useHardwareBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val isBold = style.allLinesBold || (style.currentLineBold && clampedEmphasis >= 0.5f)
            val maxScale = if (normalTextSize > 0f) currentTextSize / normalTextSize else 1f
            val scale = 1f + (maxScale - 1f) * emphasis.coerceAtLeast(0f)
            val needScale = abs(scale - 1f) > 0.002f
            if (needScale) {
                canvas.save()
                canvas.scale(scale, scale, pivotX, baseline)
            }
            val drew = inactiveBlurCache.drawBlurredLine(
                canvas = canvas,
                line = line,
                block = block,
                paint = paint,
                layoutEngine = layoutEngine,
                activeFont = activeFont,
                baseline = baseline,
                normalColor = normalColor,
                lineColor = lineColor,
                blurRadiusPx = blurRadiusPx,
                currentTextSize = currentTextSize,
                normalTextSize = normalTextSize,
                maxTextWidth = maxTextWidth,
                viewWidth = width,
                paddingLeft = paddingLeft,
                paddingRight = paddingRight,
                wrappedLineGapPx = wrappedLineGap(),
                alignment = style.alignment,
                isBold = isBold,
                allLinesBold = style.allLinesBold,
                secondaryMode = effectiveSecondaryMode,
            )
            if (!drew) {
                drawNormalLineContent(
                    canvas = canvas,
                    block = block,
                    baseline = baseline,
                    maxTextWidth = maxTextWidth,
                    emphasis = 0f,
                    clampedEmphasis = clampedEmphasis,
                    normalColor = normalColor,
                    lineColor = lineColor,
                    currentTextSize = currentTextSize,
                    normalTextSize = normalTextSize,
                    pivotX = pivotX,
                    softwareBlurRadiusPx = 0f,
                )
            }
            if (needScale) {
                canvas.restore()
            }
        } else {
            drawNormalLineContent(
                canvas = canvas,
                block = block,
                baseline = baseline,
                maxTextWidth = maxTextWidth,
                emphasis = emphasis,
                clampedEmphasis = clampedEmphasis,
                normalColor = normalColor,
                lineColor = lineColor,
                currentTextSize = currentTextSize,
                normalTextSize = normalTextSize,
                pivotX = pivotX,
                softwareBlurRadiusPx = if (blurRadiusPx > 0.4f) blurRadiusPx else 0f,
            )
        }
    }

    private fun drawNormalLineContent(
        canvas: Canvas,
        block: RowDualLayout,
        baseline: Float,
        maxTextWidth: Int,
        emphasis: Float,
        clampedEmphasis: Float,
        normalColor: Int,
        lineColor: Int,
        currentTextSize: Float,
        normalTextSize: Float,
        pivotX: Float,
        softwareBlurRadiusPx: Float,
    ) {
        val maxScale = if (normalTextSize > 0f) currentTextSize / normalTextSize else 1f
        val scale = 1f + (maxScale - 1f) * emphasis.coerceAtLeast(0f)
        val needScale = abs(scale - 1f) > 0.002f
        if (needScale) {
            canvas.save()
            canvas.scale(scale, scale, pivotX, baseline)
        }

        val scaleRatio = if (currentTextSize > 0f) normalTextSize / currentTextSize else 1f
        paint.textSize = normalTextSize
        activeFont.applyToPaint(paint, style.allLinesBold || (style.currentLineBold && clampedEmphasis >= 0.5f))
        paint.shader = null
        paint.clearShadowLayer()
        paint.maskFilter = if (softwareBlurRadiusPx > 0.4f) {
            val halfPx = KaraokeInactiveBlurCache.quantizeBlurHalfPx(softwareBlurRadiusPx)
            val cached = cachedSoftwareBlurFilter
            if (cached != null && cachedSoftwareBlurHalfPx == halfPx) {
                cached
            } else {
                BlurMaskFilter(halfPx * 0.5f, BlurMaskFilter.Blur.NORMAL).also {
                    cachedSoftwareBlurFilter = it
                    cachedSoftwareBlurHalfPx = halfPx
                }
            }
        } else {
            null
        }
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
            activeFont.applyToPaint(paint, style.allLinesBold)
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
        paint.maskFilter = null

        if (needScale) {
            canvas.restore()
        }
    }

    private fun computeInactiveBlurRadiusPx(
        lineDistance: Int,
        emphasis: Float,
        isBrowsingMode: Boolean,
        density: Float,
    ): Float {
        if (!style.inactiveLineBlurEnabled || lineDistance <= 0) return 0f
        val browseMult = if (!ValueAnimator.areAnimatorsEnabled()) {
            if (isBrowsingMode) 0f else 1f
        } else {
            browseBlurFactor
        }
        val effectiveFactor = (1f - emphasis).coerceIn(0f, 1f) * browseMult
        if (effectiveFactor <= 0.02f) return 0f
        val strength = style.inactiveLineBlurStrength
            .coerceIn(LyricDisplayStyle.MIN_BLUR_STRENGTH, LyricDisplayStyle.MAX_BLUR_STRENGTH)
        val baseDp = 0.7f + (strength - 1) * 0.45f
        val distFactor = when (lineDistance) {
            1 -> 0.85f
            2 -> 1.55f
            else -> 2.25f
        }
        return (baseDp * distFactor * effectiveFactor * density).coerceAtMost(24f * density)
    }

    private fun syncCurrentLineIndex(timeMs: Long): Boolean {
        val activeOutro = outroSpec
        val resolvedIndex = if (activeOutro != null && timeMs >= activeOutro.startTimeMs && lines.isNotEmpty()) {
            lines.lastIndex
        } else {
            val cur = currentIndex
            if (cur in baseLines.indices) {
                val curStart = baseLines[cur].startTime
                val nextStart = baseLines.getOrNull(cur + 1)?.startTime ?: Long.MAX_VALUE
                if (timeMs >= curStart && timeMs < nextStart) {
                    cur
                } else {
                    val afterNextStart = baseLines.getOrNull(cur + 2)?.startTime ?: Long.MAX_VALUE
                    if (cur + 1 in baseLines.indices && timeMs >= nextStart && timeMs < afterNextStart) {
                        cur + 1
                    } else {
                        LyricParser.findCurrentLine(baseLines, timeMs)?.index ?: cur
                    }
                }
            } else {
                LyricParser.findCurrentLine(baseLines, timeMs)?.index ?: cur
            }
        }
        if (resolvedIndex in lines.indices && resolvedIndex != currentIndex) {
            currentIndex = resolvedIndex
            return true
        }
        return false
    }

    private fun shouldRunContinuousFrame(): Boolean {
        if (!renderingActive || !isShown || windowVisibility != VISIBLE) return false
        val currentLine = lines.getOrNull(currentIndex)
        val lineEndMs = if (currentLine != null) layoutEngine.resolveLineEndTimeMs(lines, currentIndex) else 0L
        val activeOutro = outroSpec
        val isOutroActive = activeOutro != null && positionMs >= activeOutro.startTimeMs
        return LyricIdleFramePolicy.shouldRunContinuousFrame(
            isPlaying = isPlaying,
            isBrowsing = browseController.isBrowsing,
            hasScrollAnimation = hasActiveScrollAnimation() || browseController.hasActiveAnimation,
            hasActiveInterlude = activeInterlude != null,
            isOutroActive = isOutroActive,
            styleId = effectConfig.styleId,
            useWordTiming = useWordTiming,
            currentLine = currentLine,
            lineEndMs = lineEndMs,
            positionMs = positionMs,
        )
    }

    private fun updateFrameScheduling(forceReschedule: Boolean) {
        if (shouldRunContinuousFrame()) {
            clearBoundaryWake()
            ensureFrameScheduled()
        } else {
            removeChoreographerFrame()
            if (renderingActive && isPlaying) {
                scheduleBoundaryWake(forceReschedule)
            } else {
                clearBoundaryWake()
            }
        }
    }

    private fun scheduleBoundaryWake(forceReschedule: Boolean) {
        if (!renderingActive || !isShown || windowVisibility != VISIBLE || !isPlaying) {
            clearBoundaryWake()
            return
        }
        val nowUptimeMs = SystemClock.uptimeMillis()
        val nextBoundary = LyricIdleFramePolicy.findNextWakeBoundaryMs(
            lines = baseLines,
            interludes = interludes,
            outroStartMs = outroSpec?.startTimeMs,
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
        if (!frameScheduled) return
        choreographer.removeFrameCallback(frameCallback)
        frameScheduled = false
    }

    private fun ensureFrameScheduled() {
        if (frameScheduled || !renderingActive || !isShown || windowVisibility != VISIBLE) return
        frameScheduled = true
        choreographer.postFrameCallback(frameCallback)
    }

    private fun cancelFrame() {
        clearBoundaryWake()
        removeChoreographerFrame()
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

    private fun wrappedLineGap() = max(dp(8f), normalTextSizePx() * 0.22f)

    // 行间距随字号等比放大并支持 Apple Music 宽松行距倍率，大字号下依然舒展不拥挤
    private fun lyricRowGap() = max(dp(28f), normalTextSizePx() * 0.92f) * rowGapMultiplier

    private fun dp(value: Float) = value * resources.displayMetrics.density

    private fun sp(value: Float) = value * resources.displayMetrics.scaledDensity

    private companion object {
        const val POSITION_RESYNC_THRESHOLD_MS = 180L
    }
}
