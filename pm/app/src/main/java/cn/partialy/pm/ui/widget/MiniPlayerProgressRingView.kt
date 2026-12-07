package cn.partialy.pm.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.media3.common.Player
import cn.partialy.pm.R
import cn.partialy.pm.player.PlaybackClockSnapshot
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 迷你播放器环形进度与 195° 彗星缓冲流光纯状态机，可在 JVM 单测独立验证。
 */
internal class MiniPlayerProgressRingState {
    var mediaGeneration: Long = -1L
        private set
    var fraction: Float = 0f
        private set
    var shimmerAlpha: Float = 0f
        private set
    var shimmerHeadDeg: Float = -90f
        private set
    var bufferingActive: Boolean = false
        private set

    private var bufferingCandidateSinceMs: Long = -1L
    private var lastStepMs: Long = -1L
    private var lastDrawnSweepDeg: Float = -1f
    private var lastDrawnShimmerAlpha: Float = 0f
    private var wasPreviewMode: Boolean = false

    fun updateFromSnapshot(
        snapshot: PlaybackClockSnapshot,
        playbackState: Int,
        playWhenReady: Boolean,
        nowMs: Long,
        reduceMotion: Boolean,
    ): Boolean {
        wasPreviewMode = false
        if (snapshot.mediaGeneration != mediaGeneration) {
            mediaGeneration = snapshot.mediaGeneration
            bufferingCandidateSinceMs = -1L
            bufferingActive = false
            shimmerAlpha = 0f
            shimmerHeadDeg = -90f
            lastDrawnSweepDeg = -1f
            lastDrawnShimmerAlpha = 0f
            lastStepMs = nowMs
        }

        val shouldBuffer = playbackState == Player.STATE_BUFFERING && playWhenReady
        if (shouldBuffer) {
            if (bufferingCandidateSinceMs < 0L) {
                bufferingCandidateSinceMs = nowMs
            }
            if (!bufferingActive && nowMs - bufferingCandidateSinceMs >= BUFFER_DEBOUNCE_MS) {
                bufferingActive = true
            }
        } else {
            bufferingCandidateSinceMs = -1L
            bufferingActive = false
        }

        fraction = computeFraction(snapshot.positionAt(nowMs), snapshot.durationMs)
        return stepShimmer(nowMs, reduceMotion)
    }

    fun setPreview(
        previewFraction: Float,
        buffering: Boolean,
        nowMs: Long,
        reduceMotion: Boolean,
    ): Boolean {
        if (!wasPreviewMode) {
            wasPreviewMode = true
            lastStepMs = nowMs
            lastDrawnSweepDeg = -1f
        }
        fraction = previewFraction.coerceIn(0f, 1f)
        if (buffering) {
            if (bufferingCandidateSinceMs < 0L) bufferingCandidateSinceMs = nowMs
            if (!bufferingActive && nowMs - bufferingCandidateSinceMs >= BUFFER_DEBOUNCE_MS) {
                bufferingActive = true
            }
        } else {
            bufferingCandidateSinceMs = -1L
            bufferingActive = false
        }
        return stepShimmer(nowMs, reduceMotion)
    }

    fun advanceFrame(
        snapshot: PlaybackClockSnapshot?,
        playbackState: Int,
        playWhenReady: Boolean,
        nowMs: Long,
        reduceMotion: Boolean,
    ): Boolean {
        if (wasPreviewMode) {
            return stepShimmer(nowMs, reduceMotion)
        }
        val currentSnapshot = snapshot ?: return false
        return updateFromSnapshot(currentSnapshot, playbackState, playWhenReady, nowMs, reduceMotion)
    }

    fun needsNextFrame(
        snapshot: PlaybackClockSnapshot?,
        nowMs: Long,
        reduceMotion: Boolean,
    ): Boolean {
        if (reduceMotion) {
            // 禁动效时仅在 160ms 防抖等待期需要补一帧进入静态缓冲态
            return bufferingCandidateSinceMs >= 0L && !bufferingActive
        }
        val waitingDebounce = bufferingCandidateSinceMs >= 0L && !bufferingActive
        val shimmerRunning = bufferingActive || shimmerAlpha > 0.002f
        val clockAdvancing = !wasPreviewMode && snapshot?.isAdvancingAt(nowMs) == true
        return waitingDebounce || shimmerRunning || clockAdvancing
    }

    fun shouldRedraw(): Boolean {
        val sweepDeg = fraction * 360f
        val shimmerVisible = shimmerAlpha > 0.002f || lastDrawnShimmerAlpha > 0.002f
        if (shimmerVisible) {
            return true
        }
        if (lastDrawnSweepDeg < 0f || abs(sweepDeg - lastDrawnSweepDeg) >= REDRAW_MIN_DEG_DELTA) {
            return true
        }
        // 零进度或满进度边界确保立即刷新
        if ((sweepDeg == 0f && lastDrawnSweepDeg > 0f) || (sweepDeg >= 360f && lastDrawnSweepDeg < 360f)) {
            return true
        }
        return false
    }

    fun markDrawn() {
        lastDrawnSweepDeg = fraction * 360f
        lastDrawnShimmerAlpha = shimmerAlpha
    }

    fun resetTimers() {
        lastStepMs = -1L
        bufferingCandidateSinceMs = -1L
        bufferingActive = false
        shimmerAlpha = 0f
    }

    private fun stepShimmer(nowMs: Long, reduceMotion: Boolean): Boolean {
        val dtSec = if (lastStepMs < 0L) {
            0f
        } else {
            ((nowMs - lastStepMs).coerceAtLeast(0L) / 1000f).coerceAtMost(0.05f)
        }
        lastStepMs = nowMs

        if (reduceMotion) {
            val target = if (bufferingActive) 0.85f else 0f
            val changed = abs(shimmerAlpha - target) > 0.001f
            shimmerAlpha = target
            return changed
        }

        val prevAlpha = shimmerAlpha
        shimmerAlpha = if (bufferingActive) {
            (shimmerAlpha + dtSec / SHIMMER_FADE_IN_SEC).coerceAtMost(1f)
        } else {
            (shimmerAlpha - dtSec / SHIMMER_FADE_OUT_SEC).coerceAtLeast(0f)
        }

        if (shimmerAlpha > 0.002f) {
            shimmerHeadDeg = (shimmerHeadDeg + (360f / SHIMMER_CYCLE_SEC) * dtSec) % 360f
            return true
        }
        return abs(prevAlpha - shimmerAlpha) > 0.001f
    }

    companion object {
        const val BUFFER_DEBOUNCE_MS = 160L
        const val SHIMMER_FADE_IN_SEC = 0.22f
        const val SHIMMER_FADE_OUT_SEC = 0.26f
        const val SHIMMER_CYCLE_SEC = 1.02f
        const val REDRAW_MIN_DEG_DELTA = 0.15f

        fun computeFraction(positionMs: Long, durationMs: Long): Float {
            if (durationMs <= 0L) return 0f
            return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        }
    }
}

/**
 * 42dp 环形播放进度与 195° 彗星缓冲流光视图（只读展示，不拦截点击/拖拽）。
 */
class MiniPlayerProgressRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val progressStrokePx = 2.2f * density
    private val shimmerStrokePx = 2.45f * density
    private val ringBounds = RectF()
    private val shimmerMatrix = Matrix()

    private var primaryColor: Int = ContextCompat.getColor(context, R.color.mini_player_accent_primary)
    private var lightColor: Int = ContextCompat.getColor(context, R.color.mini_player_accent_light)
    private var headColor: Int = ContextCompat.getColor(context, R.color.mini_player_accent_head)
    private var trackColor: Int = ContextCompat.getColor(context, R.color.mini_player_ring_track)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = progressStrokePx
        color = trackColor
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = progressStrokePx
    }
    private val shimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = shimmerStrokePx
    }
    private var shimmerShader: SweepGradient? = null

    private val state = MiniPlayerProgressRingState()
    private var latestSnapshot: PlaybackClockSnapshot? = null
    private var latestPlaybackState: Int = Player.STATE_IDLE
    private var latestPlayWhenReady: Boolean = false
    private var isPreviewMode: Boolean = false
    private var previewFraction: Float = 0f
    private var previewBuffering: Boolean = false

    private var active: Boolean = false
    private var frameScheduled: Boolean = false
    private val choreographer = Choreographer.getInstance()

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled = false
            if (!canAnimateFrames()) return
            val nowMs = SystemClock.elapsedRealtime()
            val reduceMotion = !ValueAnimator.areAnimatorsEnabled()
            val shimmerChanged = state.advanceFrame(
                snapshot = latestSnapshot,
                playbackState = latestPlaybackState,
                playWhenReady = latestPlayWhenReady,
                nowMs = nowMs,
                reduceMotion = reduceMotion,
            )
            if (shimmerChanged || state.shouldRedraw()) {
                invalidate()
            }
            scheduleNextFrameIfNeeded(nowMs, reduceMotion)
        }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setAccentColors(
        @ColorInt primary: Int,
        @ColorInt light: Int,
        @ColorInt head: Int,
        isNightMode: Boolean = isNightTheme(),
    ) {
        val nextTrack = if (isNightMode) {
            ColorUtils.setAlphaComponent(light, 56)
        } else {
            ColorUtils.setAlphaComponent(primary, 41)
        }
        if (primaryColor == primary && lightColor == light && headColor == head && trackColor == nextTrack) {
            return
        }
        primaryColor = primary
        lightColor = light
        headColor = head
        trackColor = nextTrack
        trackPaint.color = trackColor
        rebuildShaders()
        invalidate()
    }

    fun setPlaybackSnapshot(
        snapshot: PlaybackClockSnapshot,
        playbackState: Int,
        playWhenReady: Boolean,
    ) {
        isPreviewMode = false
        latestSnapshot = snapshot
        latestPlaybackState = playbackState
        latestPlayWhenReady = playWhenReady
        val nowMs = SystemClock.elapsedRealtime()
        val reduceMotion = !ValueAnimator.areAnimatorsEnabled()
        val shimmerChanged = state.updateFromSnapshot(
            snapshot = snapshot,
            playbackState = playbackState,
            playWhenReady = playWhenReady,
            nowMs = nowMs,
            reduceMotion = reduceMotion,
        )
        if (shimmerChanged || state.shouldRedraw()) {
            invalidate()
        }
        scheduleNextFrameIfNeeded(nowMs, reduceMotion)
    }

    fun setPreviewFraction(fraction: Float, buffering: Boolean) {
        isPreviewMode = true
        previewFraction = fraction.coerceIn(0f, 1f)
        previewBuffering = buffering
        val nowMs = SystemClock.elapsedRealtime()
        val reduceMotion = !ValueAnimator.areAnimatorsEnabled()
        state.setPreview(previewFraction, previewBuffering, nowMs, reduceMotion)
        invalidate()
        scheduleNextFrameIfNeeded(nowMs, reduceMotion)
    }

    fun setActive(active: Boolean) {
        if (this.active == active) return
        this.active = active
        if (!active) {
            stopFrameLoop()
            state.resetTimers()
            invalidate()
        } else {
            val nowMs = SystemClock.elapsedRealtime()
            val reduceMotion = !ValueAnimator.areAnimatorsEnabled()
            if (isPreviewMode) {
                state.setPreview(previewFraction, previewBuffering, nowMs, reduceMotion)
            } else {
                latestSnapshot?.let {
                    state.updateFromSnapshot(it, latestPlaybackState, latestPlayWhenReady, nowMs, reduceMotion)
                }
            }
            invalidate()
            scheduleNextFrameIfNeeded(nowMs, reduceMotion)
        }
    }

    fun release() {
        active = false
        stopFrameLoop()
        state.resetTimers()
        latestSnapshot = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (active) {
            scheduleNextFrameIfNeeded(SystemClock.elapsedRealtime(), !ValueAnimator.areAnimatorsEnabled())
        }
    }

    override fun onDetachedFromWindow() {
        stopFrameLoop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) {
            stopFrameLoop()
        } else if (active) {
            scheduleNextFrameIfNeeded(SystemClock.elapsedRealtime(), !ValueAnimator.areAnimatorsEnabled())
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val inset = max(progressStrokePx, shimmerStrokePx) * 0.5f + 0.5f * density
        ringBounds.set(
            inset,
            inset,
            (w - inset).coerceAtLeast(inset + 1f),
            (h - inset).coerceAtLeast(inset + 1f),
        )
        rebuildShaders()
    }

    override fun onDraw(canvas: Canvas) {
        if (ringBounds.isEmpty) return
        val cx = ringBounds.centerX()
        val cy = ringBounds.centerY()
        val radius = minOf(ringBounds.width(), ringBounds.height()) * 0.5f
        if (radius <= 0f) return

        // 1. 底轨
        canvas.drawCircle(cx, cy, radius, trackPaint)

        // 2. 实际播放进度弧（流光显示时退至 44% 透明度）
        val fraction = state.fraction
        val shimmerAlpha = state.shimmerAlpha
        if (fraction > 0.001f) {
            val progressAlphaMul = (1f - 0.56f * shimmerAlpha).coerceIn(0f, 1f)
            progressPaint.alpha = (progressAlphaMul * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawArc(ringBounds, -90f, 360f * fraction, false, progressPaint)
        }

        // 3. 195° 彗星缓冲流光
        if (shimmerAlpha > 0.005f) {
            val shader = shimmerShader
            if (shader != null) {
                shimmerMatrix.setRotate(state.shimmerHeadDeg - SHIMMER_ARC_DEG, cx, cy)
                shader.setLocalMatrix(shimmerMatrix)
                shimmerPaint.alpha = (shimmerAlpha * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawArc(
                    ringBounds,
                    state.shimmerHeadDeg - SHIMMER_ARC_DEG,
                    SHIMMER_ARC_DEG,
                    false,
                    shimmerPaint,
                )
            }
        }
        state.markDrawn()
    }

    private fun rebuildShaders() {
        if (ringBounds.isEmpty) return
        val cx = ringBounds.centerX()
        val cy = ringBounds.centerY()
        progressPaint.shader = LinearGradient(
            cx,
            ringBounds.top,
            cx,
            ringBounds.bottom,
            lightColor,
            primaryColor,
            Shader.TileMode.CLAMP,
        )
        // 195° 流光分布：0° 透明尾 -> 主色 -> 亮色 -> 亮头 -> 尖端微收透明 -> 剩余圆周全透明
        val arcSpan = SHIMMER_ARC_DEG / 360f
        val tailStop = 0f
        val bodyStop = arcSpan * 0.48f
        val brightStop = arcSpan * 0.80f
        val headStop = arcSpan * 0.92f
        val tipStop = arcSpan
        val colors = intArrayOf(
            Color.TRANSPARENT,
            ColorUtils.setAlphaComponent(primaryColor, 175),
            ColorUtils.setAlphaComponent(lightColor, 235),
            headColor,
            ColorUtils.setAlphaComponent(headColor, 90),
            Color.TRANSPARENT,
            Color.TRANSPARENT,
        )
        val positions = floatArrayOf(
            tailStop,
            bodyStop,
            brightStop,
            headStop,
            tipStop,
            (tipStop + 0.01f).coerceAtMost(0.99f),
            1f,
        )
        shimmerShader = SweepGradient(cx, cy, colors, positions).also {
            shimmerPaint.shader = it
        }
    }

    private fun scheduleNextFrameIfNeeded(nowMs: Long, reduceMotion: Boolean) {
        if (!canAnimateFrames()) return
        if (!state.needsNextFrame(latestSnapshot, nowMs, reduceMotion)) return
        if (!frameScheduled) {
            frameScheduled = true
            choreographer.postFrameCallback(frameCallback)
        }
    }

    private fun stopFrameLoop() {
        if (frameScheduled) {
            frameScheduled = false
            choreographer.removeFrameCallback(frameCallback)
        }
    }

    private fun canAnimateFrames(): Boolean =
        active && isAttachedToWindow && isShown

    private fun isNightTheme(): Boolean {
        val uiMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return uiMode == Configuration.UI_MODE_NIGHT_YES
    }

    private companion object {
        const val SHIMMER_ARC_DEG = 195f
    }
}
