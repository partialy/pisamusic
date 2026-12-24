package cn.partialy.pm.ui.player.controller

import android.animation.ValueAnimator
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.SeekBar
import androidx.core.graphics.Insets
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.player.PlaybackClockSnapshot
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.player.PlayerPagesController
import cn.partialy.pm.ui.player.PlayerPressScale
import cn.partialy.pm.ui.widget.PlaybackButtonStateRenderer
import cn.partialy.pm.utils.SettingsPrefs
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 纯 Kotlin 横屏播放沉浸式状态机（便于 JVM 单元测试）：
 * - 支持自动进入沉浸式（5 秒延迟）与手动轻触空白处切换（即使关闭自动沉浸式仍可手动隐藏/恢复）
 * - 沉浸态操作封面下精简播控不退出沉浸式
 * - 弹窗/队列/进度拖动期间挂起自动计时
 */
internal class LandscapeImmersiveStateMachine(
    autoImmersiveEnabled: Boolean = true,
    showImmersiveControls: Boolean = true,
) {
    var autoImmersiveEnabled: Boolean = autoImmersiveEnabled
        private set
    var showImmersiveControls: Boolean = showImmersiveControls
        private set
    var isImmersive: Boolean = false
        private set

    private var activeBlockers: Int = 0
    private var scrubbing: Boolean = false

    val isSuspended: Boolean
        get() = activeBlockers > 0 || scrubbing

    val shouldScheduleAutoTimer: Boolean
        get() = !isImmersive && autoImmersiveEnabled && !isSuspended

    val shouldShowMiniControlsUnderCover: Boolean
        get() = isImmersive && showImmersiveControls

    fun updateSettings(autoImmersive: Boolean, showControls: Boolean) {
        autoImmersiveEnabled = autoImmersive
        showImmersiveControls = showControls
    }

    fun onAutoTimeout(): Boolean {
        if (!shouldScheduleAutoTimer) return false
        isImmersive = true
        return true
    }

    fun onBlankSpaceTapped(): Boolean {
        if (isSuspended) return false
        isImmersive = !isImmersive
        return true
    }

    fun exitImmersive(): Boolean {
        if (!isImmersive) return false
        isImmersive = false
        return true
    }

    fun setOverlayBlocking(blocking: Boolean) {
        activeBlockers = if (blocking) 1 else 0
    }

    fun setScrubbing(scrubbing: Boolean) {
        this.scrubbing = scrubbing
    }

    /** 沉浸态操作封面下精简播控时保持沉浸态不退出。 */
    fun onImmersiveMiniControlInteraction(): Boolean = isImmersive
}

/**
 * 横屏播放页沉浸式与动画控制器：
 * - 仅在 `layout-land/activity_player.xml`（`landscapeStage != null`）时挂载生效
 * - 歌词区域与封面尺寸完全固定，不随沉浸态切换变化或重排
 * - 顶栏与底栏通过上下滑入/滑出 + 透明过渡显隐；封面编组仅通过 translationY 平滑上下位移；
 *   封面下精简播控仅通过纯 alpha 透明过渡显隐
 */
internal class PlayerLandscapeImmersiveController(
    private val activity: BaseActivity,
    private val binding: ActivityPlayerBinding,
    private val pages: PlayerPagesController,
    private val clock: StateFlow<PlaybackClockSnapshot>,
    private val onRequestSeek: (Long) -> Unit,
    private val onRequestPrevious: () -> Unit,
    private val onRequestTogglePlayPause: () -> Unit,
    private val onRequestNext: () -> Unit,
    private val hasBlockingOverlay: () -> Boolean,
) {
    private val stateMachine = LandscapeImmersiveStateMachine(
        autoImmersiveEnabled = SettingsPrefs.isPlayerLandscapeAutoImmersiveEnabled(activity),
        showImmersiveControls = SettingsPrefs.isPlayerLandscapeImmersiveControlsEnabled(activity),
    )

    private val handler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()
    private val slideInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val fadeInterpolator = PathInterpolator(0.25f, 0.1f, 0.25f, 1f)
    private val density = activity.resources.displayMetrics.density

    private val miniPlayPauseRenderer: PlaybackButtonStateRenderer? =
        pages.cover.immersivePlayPauseButton?.let { PlaybackButtonStateRenderer(it) }

    private var miniScrubbing = false
    private var miniLastSecond = -1L
    private var miniLastDurationSecond = -1L
    private var latestSystemInsets: Insets = Insets.NONE
    private var latestCutoutInsets: Insets = Insets.NONE
    private var lastAppliedImmersive: Boolean? = null
    private var lastAppliedMiniVisible: Boolean? = null
    private var coverTranslationAnimating = false
    private var resumed = false
    private var released = false

    // 触摸识别状态（用于区分空白轻触、常规控件操作与沉浸态封面下精简播控操作）
    private var downX = 0f
    private var downY = 0f
    private var downMoved = false
    private var downInMiniControls = false
    private var downInInteractiveChrome = false
    private val hitRect = Rect()
    private val tempLoc = IntArray(2)

    private val autoImmersiveRunnable = Runnable {
        if (released || !resumed) return@Runnable
        stateMachine.setOverlayBlocking(hasBlockingOverlay())
        if (stateMachine.onAutoTimeout()) {
            applyVisualState(animated = true)
        }
    }

    fun setup() {
        setupMiniControls()
        applyFixedStagePadding()
        applyFixedAdaptiveDimensions()

        binding.playerRoot.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (!released && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                applyFixedStagePadding()
                applyFixedAdaptiveDimensions()
                syncCoverTranslation(animated = false)
            }
        }
        pages.cover.immersiveMiniControls?.addOnLayoutChangeListener { _, _, t, _, b, _, oldT, _, oldB ->
            if (!released && (b - t != oldB - oldT) && !coverTranslationAnimating) {
                syncCoverTranslation(animated = false)
            }
        }
        binding.landscapeBottomChrome?.addOnLayoutChangeListener { _, _, t, _, b, _, oldT, _, oldB ->
            if (!released && (b - t != oldB - oldT) && !coverTranslationAnimating) {
                syncCoverTranslation(animated = false)
            }
        }
        binding.headerBar.addOnLayoutChangeListener { _, _, t, _, b, _, oldT, _, oldB ->
            if (!released && (b - t != oldB - oldT) && !coverTranslationAnimating) {
                syncCoverTranslation(animated = false)
            }
        }

        applyVisualState(animated = false)
    }

    fun applyInsets(systemBars: Insets, cutout: Insets) {
        if (latestSystemInsets == systemBars && latestCutoutInsets == cutout) return
        latestSystemInsets = systemBars
        latestCutoutInsets = cutout

        val leftSafe = maxOf(systemBars.left, cutout.left)
        val rightSafe = maxOf(systemBars.right, cutout.right)
        val topSafe = maxOf(systemBars.top, cutout.top)
        val bottomSafe = maxOf(systemBars.bottom, cutout.bottom)
        val compact = isCompactHeight()
        val headerPadH = dp(if (compact) 8 else 14)
        binding.headerBar.updatePadding(
            left = leftSafe + headerPadH,
            top = topSafe + dp(if (compact) 2 else 6),
            right = rightSafe + headerPadH,
        )

        val bottomPadH = dp(if (compact) 16 else 24)
        binding.landscapeBottomChrome?.updatePadding(
            left = leftSafe + bottomPadH,
            right = rightSafe + bottomPadH,
            bottom = bottomSafe + dp(if (compact) 6 else 12),
        )

        applyFixedStagePadding()
        applyFixedAdaptiveDimensions()
        if (!coverTranslationAnimating) {
            syncCoverTranslation(animated = false)
        }
    }

    fun onResume() {
        resumed = true
        refreshSettings()
    }

    fun onPause() {
        resumed = false
        cancelAutoTimer()
    }

    fun onWindowFocusChanged(hasFocus: Boolean) {
        if (!hasFocus) {
            cancelAutoTimer()
            return
        }
        if (stateMachine.isImmersive || isGlobalLandscapeImmersiveActive()) {
            applySystemBarsVisibility(hidden = true)
        }
        rescheduleAutoTimerIfNeeded()
    }

    fun refreshSettings() {
        val autoEnabled = SettingsPrefs.isPlayerLandscapeAutoImmersiveEnabled(activity)
        val showControls = SettingsPrefs.isPlayerLandscapeImmersiveControlsEnabled(activity)
        stateMachine.updateSettings(autoEnabled, showControls)
        applyVisualState(animated = true)
        rescheduleAutoTimerIfNeeded()
    }

    fun onOverlayBlockingChanged(blocking: Boolean) {
        stateMachine.setOverlayBlocking(blocking)
        if (blocking) {
            cancelAutoTimer()
            if (stateMachine.exitImmersive()) {
                applyVisualState(animated = true)
            }
        } else {
            rescheduleAutoTimerIfNeeded()
        }
    }

    fun onPrimaryScrubbingChanged(scrubbing: Boolean) {
        stateMachine.setScrubbing(scrubbing)
        if (scrubbing) {
            cancelAutoTimer()
        } else {
            rescheduleAutoTimerIfNeeded()
        }
    }

    fun renderPlaybackState(playbackState: Int, isPlaying: Boolean) {
        miniPlayPauseRenderer?.render(playbackState, isPlaying)
    }

    fun renderProgress() {
        val seekBar = pages.cover.immersiveSeekBar ?: return
        val snapshot = clock.value
        val seekable = snapshot.isSeekable && snapshot.durationMs > 0L
        if (seekBar.isEnabled != seekable) seekBar.isEnabled = seekable

        val totalSec = snapshot.durationMs / 1000L
        if (totalSec != miniLastDurationSecond) {
            miniLastDurationSecond = totalSec
            pages.cover.immersiveTotalTimeTextView?.text = formatPlayerTime(snapshot.durationMs)
        }
        if (miniScrubbing) return

        val posMs = snapshot.positionAt(SystemClock.elapsedRealtime())
        val max = snapshot.durationMs.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        if (seekBar.max != max) seekBar.max = max
        val progress = when {
            snapshot.durationMs == 0L -> 0
            snapshot.durationMs == max.toLong() -> posMs.toInt()
            else -> (posMs.toDouble() / snapshot.durationMs * max).roundToLong().toInt()
        }
        if (seekBar.progress != progress) seekBar.progress = progress
        renderMiniCurrentTime(posMs)
    }

    fun setTransitionLocked(locked: Boolean) {
        val alpha = if (locked) 0.4f else 1f
        pages.cover.immersivePreviousButton?.let {
            it.isEnabled = !locked
            it.alpha = alpha
        }
        pages.cover.immersiveNextButton?.let {
            it.isEnabled = !locked
            it.alpha = alpha
        }
    }

    /**
     * 只读触摸旁路（由 PlayerActivity.dispatchTouchEvent 喂入，不拦截任何手势）。
     */
    fun onRootTouchEvent(event: MotionEvent) {
        if (released || !resumed) return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                downMoved = false
                downInMiniControls = stateMachine.shouldShowMiniControlsUnderCover &&
                    isPointInsideView(pages.cover.immersiveMiniControls, downX, downY)
                downInInteractiveChrome = isPointInsideInteractiveViews(downX, downY)
                if (!stateMachine.isImmersive) {
                    rescheduleAutoTimerIfNeeded()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (!downMoved && hypot(event.rawX - downX, event.rawY - downY) > touchSlop) {
                    downMoved = true
                }
            }
            MotionEvent.ACTION_UP -> {
                if (downInMiniControls) {
                    stateMachine.onImmersiveMiniControlInteraction()
                    return
                }
                if (downMoved || downInInteractiveChrome) {
                    if (!stateMachine.isImmersive) {
                        rescheduleAutoTimerIfNeeded()
                    }
                    return
                }
                stateMachine.setOverlayBlocking(hasBlockingOverlay())
                if (stateMachine.onBlankSpaceTapped()) {
                    applyVisualState(animated = true)
                    rescheduleAutoTimerIfNeeded()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                downMoved = false
                downInMiniControls = false
                downInInteractiveChrome = false
            }
        }
    }

    fun release() {
        if (released) return
        released = true
        resumed = false
        cancelAutoTimer()
        coverTranslationAnimating = false
        pages.cover.coverMotionGroup?.animate()?.cancel()
        pages.cover.immersiveMiniControls?.animate()?.cancel()
        binding.headerBar.animate().cancel()
        binding.landscapeBottomChrome?.animate()?.cancel()
        pages.lyrics.secondaryLyricToggle.animate().cancel()
        miniPlayPauseRenderer?.release()
        pages.cover.immersiveSeekBar?.setOnSeekBarChangeListener(null)
        applySystemBarsVisibility(hidden = false)
    }

    private fun setupMiniControls() {
        pages.cover.immersivePreviousButton?.setOnClickListener { onRequestPrevious() }
        pages.cover.immersivePlayPauseButton?.setOnClickListener { onRequestTogglePlayPause() }
        pages.cover.immersiveNextButton?.setOnClickListener { onRequestNext() }
        PlayerPressScale.attach(pages.cover.immersivePreviousButton, pressedScale = 0.88f)
        PlayerPressScale.attach(pages.cover.immersivePlayPauseButton, pressedScale = 0.88f)
        PlayerPressScale.attach(pages.cover.immersiveNextButton, pressedScale = 0.88f)

        pages.cover.immersiveSeekBar?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val snapshot = clock.value
                if (!snapshot.isSeekable || snapshot.durationMs <= 0L) return
                val targetMs = seekPosition(progress, seekBar.max, snapshot.durationMs)
                renderMiniCurrentTime(targetMs)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {
                miniScrubbing = true
                stateMachine.setScrubbing(true)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                val snapshot = clock.value
                val shouldSeek = snapshot.isSeekable && snapshot.durationMs > 0L
                miniScrubbing = false
                stateMachine.setScrubbing(false)
                if (shouldSeek) {
                    val targetMs = seekPosition(seekBar.progress, seekBar.max, snapshot.durationMs)
                    onRequestSeek(targetMs)
                }
                renderProgress()
            }
        })
    }

    private fun applyVisualState(animated: Boolean) {
        val immersive = stateMachine.isImmersive
        val showMini = stateMachine.shouldShowMiniControlsUnderCover
        val canAnimate = animated && ValueAnimator.areAnimatorsEnabled()
        val slideDuration = if (canAnimate) CHROME_SLIDE_DURATION_MS else 0L

        val immersiveChanged = lastAppliedImmersive != immersive
        val miniChanged = lastAppliedMiniVisible != showMini

        if (immersiveChanged) {
            lastAppliedImmersive = immersive
            applySystemBarsVisibility(hidden = immersive)

            val header = binding.headerBar
            val headerShift = -(header.height.takeIf { it > 0 } ?: dp(56)).toFloat()
            animateChromeView(
                view = header,
                visible = !immersive,
                hiddenTranslationY = headerShift,
                durationMs = slideDuration,
            )

            binding.landscapeBottomChrome?.let { bottom ->
                val bottomShift = (bottom.height.takeIf { it > 0 } ?: dp(112)).toFloat()
                animateChromeView(
                    view = bottom,
                    visible = !immersive,
                    hiddenTranslationY = bottomShift,
                    durationMs = slideDuration,
                )
            }

            val toggle = pages.lyrics.secondaryLyricToggle
            toggle.animate().cancel()
            if (canAnimate) {
                toggle.animate()
                    .alpha(if (immersive) 0f else 1f)
                    .setDuration(TOGGLE_FADE_DURATION_MS)
                    .setInterpolator(fadeInterpolator)
                    .start()
            } else {
                toggle.alpha = if (immersive) 0f else 1f
            }
            toggle.isEnabled = !immersive
        }

        if (miniChanged) {
            lastAppliedMiniVisible = showMini
            animateMiniControlsAlpha(visible = showMini, animated = canAnimate)
        }

        if (immersiveChanged || miniChanged || !canAnimate) {
            syncCoverTranslation(animated = canAnimate)
        }
    }

    private fun animateChromeView(
        view: View,
        visible: Boolean,
        hiddenTranslationY: Float,
        durationMs: Long,
    ) {
        view.animate().cancel()
        if (visible) {
            if (view.visibility != View.VISIBLE && durationMs > 0L) {
                view.alpha = 0f
                view.translationY = hiddenTranslationY
            }
            view.visibility = View.VISIBLE
            if (durationMs > 0L) {
                view.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(durationMs)
                    .setInterpolator(slideInterpolator)
                    .start()
            } else {
                view.alpha = 1f
                view.translationY = 0f
            }
        } else {
            if (durationMs > 0L) {
                view.animate()
                    .alpha(0f)
                    .translationY(hiddenTranslationY)
                    .setDuration(durationMs)
                    .setInterpolator(slideInterpolator)
                    .withEndAction {
                        if (stateMachine.isImmersive) {
                            view.visibility = View.INVISIBLE
                        }
                    }
                    .start()
            } else {
                view.alpha = 0f
                view.translationY = hiddenTranslationY
                view.visibility = View.INVISIBLE
            }
        }
    }

    /**
     * 封面下精简播控：仅以纯 alpha 透明过渡显示/消失，保持 INVISIBLE 占位以杜绝任何布局跳动。
     */
    private fun animateMiniControlsAlpha(visible: Boolean, animated: Boolean) {
        val mini = pages.cover.immersiveMiniControls ?: return
        mini.animate().cancel()
        mini.translationY = 0f
        if (visible) {
            renderProgress()
            if (mini.visibility != View.VISIBLE) {
                mini.alpha = 0f
                mini.visibility = View.VISIBLE
            }
            if (animated) {
                mini.animate()
                    .alpha(1f)
                    .setStartDelay(MINI_FADE_IN_DELAY_MS)
                    .setDuration(MINI_FADE_IN_DURATION_MS)
                    .setInterpolator(fadeInterpolator)
                    .start()
            } else {
                mini.alpha = 1f
            }
        } else {
            if (animated && mini.visibility == View.VISIBLE) {
                mini.animate()
                    .alpha(0f)
                    .setStartDelay(0L)
                    .setDuration(MINI_FADE_OUT_DURATION_MS)
                    .setInterpolator(fadeInterpolator)
                    .withEndAction {
                        if (!stateMachine.shouldShowMiniControlsUnderCover) {
                            mini.visibility = View.INVISIBLE
                        }
                    }
                    .start()
            } else {
                mini.alpha = 0f
                mini.visibility = View.INVISIBLE
            }
        }
    }

    /**
     * 仅对左侧封面编组执行垂直 translationY 位移，封面尺寸与右侧歌词均保持绝对不动。
     */
    private fun syncCoverTranslation(animated: Boolean) {
        val group = pages.cover.coverMotionGroup ?: return
        val rootH = binding.playerRoot.height.takeIf { it > 0 } ?: activity.resources.displayMetrics.heightPixels
        val compact = isCompactHeight()
        val headerH = binding.headerBar.height.takeIf { it > 0 }
            ?: (latestSystemInsets.top + dp(if (compact) 44 else 56))
        val bottomH = binding.landscapeBottomChrome?.height?.takeIf { it > 0 }
            ?: (latestSystemInsets.bottom + dp(if (compact) 86 else 110))
        val mini = pages.cover.immersiveMiniControls
        val miniTopMargin = (mini?.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin ?: dp(if (compact) 6 else 10)
        val miniMeasuredH = mini?.height?.takeIf { it > 0 } ?: dp(if (compact) 82 else 94)
        val miniTotalH = miniMeasuredH + miniTopMargin

        val targetTy = PmAdaptiveMetrics.computeLandscapeCoverTranslationY(
            rootHeightPx = rootH,
            headerHeightPx = headerH,
            bottomChromeHeightPx = bottomH,
            miniControlsTotalHeightPx = miniTotalH,
            isImmersive = stateMachine.isImmersive,
            showImmersiveControls = stateMachine.shouldShowMiniControlsUnderCover,
        )

        group.animate().cancel()
        if (!animated || !ValueAnimator.areAnimatorsEnabled()) {
            coverTranslationAnimating = false
            group.translationY = targetTy
            return
        }
        coverTranslationAnimating = true
        group.animate()
            .translationY(targetTy)
            .setDuration(CHROME_SLIDE_DURATION_MS)
            .setInterpolator(slideInterpolator)
            .withEndAction {
                coverTranslationAnimating = false
            }
            .start()
    }

    /**
     * 固定横屏舞台（含歌词区）padding 为收起态恒定值：展开顶底控件时只遮挡边缘，歌词位置与尺寸完全不动。
     */
    private fun applyFixedStagePadding() {
        val stage = binding.landscapeStage ?: return
        val leftSafe = maxOf(latestSystemInsets.left, latestCutoutInsets.left)
        val rightSafe = maxOf(latestSystemInsets.right, latestCutoutInsets.right)
        val compact = isCompactHeight()
        val padH = dp(if (compact) 16 else 28)
        val padV = dp(if (compact) 10 else 20)
        if (stage.paddingLeft != leftSafe + padH ||
            stage.paddingRight != rightSafe + padH ||
            stage.paddingTop != padV ||
            stage.paddingBottom != padV
        ) {
            stage.updatePadding(
                left = leftSafe + padH,
                top = padV,
                right = rightSafe + padH,
                bottom = padV,
            )
        }
    }

    /**
     * 封面与控件尺寸仅随窗口大小确定，不随沉浸态切换变更，彻底消除封面忽大忽小。
     */
    private fun applyFixedAdaptiveDimensions() {
        val rootW = binding.playerRoot.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels
        val rootH = binding.playerRoot.height.takeIf { it > 0 } ?: activity.resources.displayMetrics.heightPixels
        val compact = PmAdaptiveMetrics.isCompactLandscapeHeight(rootH, density)

        val desiredProgressH = dp(if (compact) 38 else 48)
        if (binding.progressContainer.layoutParams.height != desiredProgressH) {
            binding.progressContainer.updateLayoutParams { height = desiredProgressH }
        }
        pages.cover.songTitleTextView.textSize = if (compact) 16f else 20f
        pages.cover.artistTextView.textSize = if (compact) 12f else 13.5f

        val coverColW = binding.landscapeCoverHost?.width?.takeIf { it > 0 } ?: (rootW * 0.42f).roundToInt()
        val coverSizePx = PmAdaptiveMetrics.computeFixedLandscapeCoverSizePx(
            columnWidthPx = coverColW,
            rootHeightPx = rootH,
            density = density,
            isCompactHeight = compact,
        )
        val hostLp = pages.cover.coverStageHost.layoutParams
        if (hostLp != null && hostLp.height != coverSizePx) {
            hostLp.height = coverSizePx
            pages.cover.coverStageHost.layoutParams = hostLp
        }

        pages.cover.immersiveMiniControls?.let { mini ->
            val lp = mini.layoutParams as? ViewGroup.MarginLayoutParams
            val desiredTop = dp(if (compact) 6 else 12)
            if (lp != null && lp.topMargin != desiredTop) {
                lp.topMargin = desiredTop
                mini.layoutParams = lp
            }
        }
    }

    private fun isGlobalLandscapeImmersiveActive(): Boolean =
        SettingsPrefs.isLandscapeImmersiveFullscreenEnabled(activity) &&
            PmAdaptiveMetrics.isLandscape(activity) &&
            !PmAdaptiveMetrics.isTablet(activity)

    private fun applySystemBarsVisibility(hidden: Boolean) {
        val effectiveHidden = hidden || isGlobalLandscapeImmersiveActive()
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (effectiveHidden) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun rescheduleAutoTimerIfNeeded() {
        cancelAutoTimer()
        if (!resumed || released) return
        stateMachine.setOverlayBlocking(hasBlockingOverlay())
        if (stateMachine.shouldScheduleAutoTimer) {
            handler.postDelayed(autoImmersiveRunnable, AUTO_IMMERSIVE_DELAY_MS)
        }
    }

    private fun cancelAutoTimer() {
        handler.removeCallbacks(autoImmersiveRunnable)
    }

    private fun isPointInsideInteractiveViews(rawX: Float, rawY: Float): Boolean {
        val candidates = listOfNotNull(
            binding.headerBar.takeIf { it.isVisible && !stateMachine.isImmersive },
            binding.landscapeBottomChrome?.takeIf { it.isVisible && !stateMachine.isImmersive },
            binding.listenTogetherChip.takeIf { it.isVisible },
            binding.standardBottomSheet.takeIf { it.isVisible && binding.dimOverlay.isVisible },
            pages.cover.coverStage.takeIf { it.isVisible },
            pages.cover.vinylCoverStage.takeIf { it.isVisible },
            pages.cover.artistTextView.takeIf { it.isVisible && it.isClickable },
            pages.cover.songSourceSwitchTagTextView.takeIf { it.isVisible && it.isClickable },
            pages.lyrics.secondaryLyricToggle.takeIf { it.isVisible && !stateMachine.isImmersive },
            pages.lyrics.lyricCenterSeekOverlay.takeIf { it.isVisible },
            pages.lyrics.findLyricButton.takeIf { it.isVisible },
        )
        return candidates.any { isPointInsideView(it, rawX, rawY) }
    }

    private fun isPointInsideView(view: View?, rawX: Float, rawY: Float): Boolean {
        if (view == null || !view.isShown || view.width <= 0 || view.height <= 0) return false
        view.getLocationOnScreen(tempLoc)
        hitRect.set(tempLoc[0], tempLoc[1], tempLoc[0] + view.width, tempLoc[1] + view.height)
        return hitRect.contains(rawX.roundToInt(), rawY.roundToInt())
    }

    private fun renderMiniCurrentTime(positionMs: Long) {
        val second = positionMs / 1000L
        if (second == miniLastSecond) return
        miniLastSecond = second
        pages.cover.immersiveCurrentTimeTextView?.text = formatPlayerTime(positionMs)
    }

    private fun seekPosition(progress: Int, max: Int, durationMs: Long): Long =
        if (durationMs == max.toLong()) progress.toLong()
        else (progress.toDouble() / max * durationMs).roundToLong()

    private fun isCompactHeight(): Boolean {
        val h = binding.playerRoot.height.takeIf { it > 0 } ?: activity.resources.displayMetrics.heightPixels
        return PmAdaptiveMetrics.isCompactLandscapeHeight(h, density)
    }

    private fun dp(value: Int): Int = (value * density).roundToInt()

    companion object {
        const val AUTO_IMMERSIVE_DELAY_MS = 5_000L
        private const val CHROME_SLIDE_DURATION_MS = 520L
        private const val MINI_FADE_IN_DELAY_MS = 60L
        private const val MINI_FADE_IN_DURATION_MS = 440L
        private const val MINI_FADE_OUT_DURATION_MS = 380L
        private const val TOGGLE_FADE_DURATION_MS = 420L
    }
}
