package cn.partialy.pm.ui.player.cdswitcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.TransitionDrawable
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import cn.partialy.pm.databinding.LayoutClassicCdSwitcherOverlayBinding
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.player.CompactDiscView
import cn.partialy.pm.ui.player.PlayerCoverStageLayout
import cn.partialy.pm.utils.SettingsPrefs
import com.google.android.material.imageview.ShapeableImageView
import kotlinx.coroutines.CoroutineScope
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 经典播放页竖屏「长按封面弹出 40% 圆形唱片切歌卡片」控制器：
 * - 无全屏暗遮罩，保持上方原封面区域完全亮堂；
 * - 卡片高度约占可用屏幕 40%，包含「播放队列 (x/N)」、通用 [cn.partialy.pm.ui.widget.PmSwitch] 自动收起开关、
 *   5 槽位动态复用（3 可见 + ±2 预载）的 0° 正向圆形唱片舞台及底部歌名/歌手展示；
 * - 居中唱片上滑松手触发三段式联动动画：
 *   1. 旧 CD 左移收起 + 原封面右移居中 + 缺口闭合，同时下方 CD 沿柔和弧线上飞贴合；
 *   2. 飞盘贴合居中封面后渐隐消失，封面交叉切换为目标曲目并提交切歌；
 *   3. 新封面左移回经典位、缺口打开、新取色 CD 从右侧抽出。
 */
internal class ClassicCoverCdSwitcherController(
    private val binding: LayoutClassicCdSwitcherOverlayBinding,
    private val coverStage: PlayerCoverStageLayout,
    private val coverImage: ShapeableImageView,
    private val compactDisc: CompactDiscView,
    localMediaCovers: LocalMediaCoverRepository,
    private val scope: CoroutineScope,
    private val canSwitchTrack: () -> Boolean,
    private val onCommitSong: (SongInfo) -> Unit,
    private val onSwitchDenied: () -> Unit,
    private val onVisibilityChanged: (Boolean) -> Unit = {},
) {
    private val context = binding.root.context
    private val density = context.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val smoothInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val artworkLoader = ClassicCdArtworkLoader(context, localMediaCovers)

    private val baseFooterBottomPadPx = (18f * density).roundToInt()
    private var bottomInsetPx = 0
    private var baseCardHeightPx = computeBaseCardHeightPx()

    private var songs: List<SongInfo> = emptyList()
    private var songKeys: List<String> = emptyList()
    private var playingIndex: Int = -1
    private var autoClose: Boolean = SettingsPrefs.isClassicCdSwitcherAutoClose(context)
    private var currentHintMode = ClassicCoverCdDeckView.DragHintMode.HIDDEN

    private var sheetOpen = false
    private var flightRunning = false
    private var released = false

    private var sheetAnimator: ValueAnimator? = null
    private var flightAnimator: ValueAnimator? = null
    private var fadeAnimator: ValueAnimator? = null
    private var lastRootHeightPx = 0

    val isOpen: Boolean
        get() = sheetOpen || flightRunning

    fun setup() {
        applyCardDimensions()
        binding.classicCdDeckView.attachDependencies(artworkLoader, scope)

        binding.classicCdAutoCloseSwitch.isChecked = autoClose
        binding.classicCdAutoCloseSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (autoClose == isChecked) return@setOnCheckedChangeListener
            autoClose = isChecked
            SettingsPrefs.setClassicCdSwitcherAutoClose(context, isChecked)
        }
        binding.classicCdAutoCloseRow.setOnClickListener {
            binding.classicCdAutoCloseSwitch.toggle()
        }

        binding.classicCdOutsideHit.setOnClickListener {
            if (sheetOpen) close(animated = true)
        }
        binding.classicCdSheetCard.setOnClickListener { }

        setupHandleDragDismiss()
        setupDeckCallbacks()

        binding.root.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val newH = bottom - top
            if (newH > 0 && newH != lastRootHeightPx) {
                lastRootHeightPx = newH
                baseCardHeightPx = computeBaseCardHeightPx(newH)
                applyCardDimensions()
            }
        }
    }

    fun applyBottomInset(insetBottomPx: Int) {
        if (bottomInsetPx == insetBottomPx) return
        bottomInsetPx = insetBottomPx.coerceAtLeast(0)
        applyCardDimensions()
    }

    fun submitQueue(
        newSongs: List<SongInfo>,
        currentSongKey: String?,
        fallbackIndex: Int,
    ) {
        if (released) return
        val newKeys = newSongs.map(::songIdentityKey)
        val listChanged = newKeys != songKeys
        songs = newSongs
        songKeys = newKeys
        playingIndex = resolvePlayingIndex(newKeys, currentSongKey, fallbackIndex)

        if (songs.isEmpty()) {
            if (sheetOpen) close(animated = false)
            binding.classicCdDeckView.setQueueState(emptyList(), -1, resetFocusToPlaying = true)
            return
        }

        if (sheetOpen) {
            if (listChanged) {
                binding.classicCdDeckView.setQueueState(songs, playingIndex, resetFocusToPlaying = false)
            } else {
                binding.classicCdDeckView.updatePlayingIndex(playingIndex)
            }
        }
    }

    fun onLocalCoverVersionsChanged(versions: Map<String, Long>) {
        if (released) return
        binding.classicCdDeckView.onLocalCoverVersionsChanged(versions)
    }

    fun setPlaybackState(isPlaying: Boolean) {
        if (released) return
        binding.classicCdDeckView.setPlaybackPlaying(isPlaying)
    }

    /** 长按经典封面时调用；队列为空或动画进行中时忽略。 */
    fun open(): Boolean {
        if (released || songs.isEmpty()) return false
        if (flightRunning) return true
        if (sheetOpen) return true

        sheetOpen = true
        autoClose = SettingsPrefs.isClassicCdSwitcherAutoClose(context)
        binding.classicCdAutoCloseSwitch.isChecked = autoClose

        binding.classicCdDeckView.setInteractionLocked(false)
        binding.classicCdDeckView.setCenterSlotHiddenForFlight(false)
        binding.classicCdDeckView.setQueueState(songs, playingIndex, resetFocusToPlaying = true)
        binding.classicCdDeckView.setOverlayVisible(true)
        updateHintPill(ClassicCoverCdDeckView.DragHintMode.HIDDEN, animated = false)

        binding.root.visibility = View.VISIBLE
        binding.classicCdOutsideHit.visibility = View.VISIBLE
        binding.classicCdSheetCard.visibility = View.VISIBLE

        val startTy = (baseCardHeightPx + bottomInsetPx).toFloat()
        sheetAnimator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            binding.classicCdSheetCard.translationY = 0f
            binding.classicCdSheetCard.alpha = 1f
        } else {
            binding.classicCdSheetCard.translationY = startTy
            binding.classicCdSheetCard.alpha = 0f
            sheetAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SHEET_OPEN_DURATION_MS
                interpolator = smoothInterpolator
                addUpdateListener {
                    val p = it.animatedValue as Float
                    binding.classicCdSheetCard.translationY = startTy * (1f - p)
                    binding.classicCdSheetCard.alpha = (p * 1.4f).coerceAtMost(1f)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (sheetAnimator === animation) sheetAnimator = null
                        if (sheetOpen) {
                            binding.classicCdSheetCard.translationY = 0f
                            binding.classicCdSheetCard.alpha = 1f
                        }
                    }
                })
                start()
            }
        }

        coverStage.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onVisibilityChanged(true)
        return true
    }

    fun close(animated: Boolean = true) {
        if (!sheetOpen) return
        sheetOpen = false
        binding.classicCdDeckView.setOverlayVisible(false)
        updateHintPill(ClassicCoverCdDeckView.DragHintMode.HIDDEN, animated = false)
        binding.classicCdOutsideHit.visibility = View.GONE
        binding.classicCdDeckView.resetDragImmediate()

        val endTy = (baseCardHeightPx + bottomInsetPx).toFloat()
        sheetAnimator?.cancel()
        if (!animated || !ValueAnimator.areAnimatorsEnabled()) {
            binding.classicCdSheetCard.translationY = endTy
            binding.classicCdSheetCard.alpha = 0f
            binding.classicCdSheetCard.visibility = View.INVISIBLE
            hideRootIfIdle()
            onVisibilityChanged(flightRunning)
            return
        }

        val startTy = binding.classicCdSheetCard.translationY
        val startAlpha = binding.classicCdSheetCard.alpha
        sheetAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SHEET_CLOSE_DURATION_MS
            interpolator = smoothInterpolator
            addUpdateListener {
                val p = it.animatedValue as Float
                binding.classicCdSheetCard.translationY = startTy + (endTy - startTy) * p
                binding.classicCdSheetCard.alpha = startAlpha * (1f - p)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (sheetAnimator === animation) sheetAnimator = null
                    if (!sheetOpen) {
                        binding.classicCdSheetCard.visibility = View.INVISIBLE
                        hideRootIfIdle()
                        onVisibilityChanged(flightRunning)
                    }
                }
            })
            start()
        }
    }

    fun handleBackPressed(): Boolean {
        if (!sheetOpen) return false
        close(animated = true)
        return true
    }

    fun onHostStopped() {
        if (flightRunning) {
            cancelFlightAndRestoreStage()
        }
        if (sheetOpen) {
            close(animated = false)
        }
    }

    fun release() {
        released = true
        sheetAnimator?.cancel()
        sheetAnimator = null
        cancelFlightAndRestoreStage()
        sheetOpen = false
        binding.classicCdDeckView.release()
        binding.classicCdFlyingDisc.clearArtwork()
        artworkLoader.clear()
        binding.root.visibility = View.GONE
    }

    private fun setupDeckCallbacks() {
        binding.classicCdDeckView.onFocusSongChanged = { queueIndex, song, total ->
            binding.classicCdCursor.text = ClassicCdDeckMath.formatCursor(queueIndex, total)
            binding.classicCdSongTitle.text = song.name
            binding.classicCdSongArtist.text = song.artist
        }

        binding.classicCdDeckView.onDragHintChanged = { mode ->
            updateHintPill(mode, animated = true)
        }

        binding.classicCdDeckView.onLaunchSwitchRequested = { queueIndex, song ->
            handleLaunchSwitchRequest(queueIndex, song)
        }

        binding.classicCdDeckView.onSwitchBlocked = {
            onSwitchDenied()
        }
    }

    private fun handleLaunchSwitchRequest(queueIndex: Int, song: SongInfo): Boolean {
        if (released || flightRunning || queueIndex !in songs.indices) return false
        if (queueIndex == playingIndex) return false
        if (!canSwitchTrack()) return false

        val launchInfo = binding.classicCdDeckView.captureCenterFlightLaunchInfo(binding.root)
            ?: return false

        startFlightSwitchAnimation(launchInfo)
        return true
    }

    private fun startFlightSwitchAnimation(launch: ClassicCoverCdDeckView.FlightLaunchInfo) {
        flightRunning = true
        binding.classicCdDeckView.setInteractionLocked(true)
        updateHintPill(ClassicCoverCdDeckView.DragHintMode.HIDDEN, animated = false)

        val rootLoc = IntArray(2)
        val stageLoc = IntArray(2)
        binding.root.getLocationInWindow(rootLoc)
        coverStage.getLocationInWindow(stageLoc)

        val stageContentW = (coverStage.width - coverStage.paddingLeft - coverStage.paddingRight).coerceAtLeast(1)
        val stageContentH = (coverStage.height - coverStage.paddingTop - coverStage.paddingBottom).coerceAtLeast(1)
        val targetX = (stageLoc[0] - rootLoc[0]) + coverStage.paddingLeft + stageContentW * 0.5f
        val targetY = (stageLoc[1] - rootLoc[1]) + coverStage.paddingTop + stageContentH * 0.5f
        val targetDiameter = compactDisc.width
            .takeIf { it > 0 }
            ?: (coverImage.width * 0.90f).roundToInt().coerceAtLeast((156f * density).roundToInt())

        val flying = binding.classicCdFlyingDisc
        flying.updateLayoutParams {
            width = targetDiameter
            height = targetDiameter
        }
        flying.bindArtwork(launch.bitmap, launch.tint)

        val halfTarget = targetDiameter * 0.5f
        val startScale = (launch.visualDiameterPx / targetDiameter.toFloat()).coerceIn(0.6f, 1.35f)
        val startX = launch.centerXInAncestor
        val startY = launch.centerYInAncestor

        flying.pivotX = halfTarget
        flying.pivotY = halfTarget
        flying.scaleX = startScale
        flying.scaleY = startScale
        flying.translationX = startX - halfTarget
        flying.translationY = startY - halfTarget
        flying.alpha = 1f
        flying.visibility = View.VISIBLE

        binding.classicCdDeckView.setCenterSlotHiddenForFlight(true)
        binding.classicCdDeckView.resetDragImmediate()
        val confirmHaptic = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        binding.root.performHapticFeedback(confirmHaptic)

        if (autoClose) {
            close(animated = true)
        }

        // 抑制内置 3 秒切歌动画，改由本次三段式抛飞链路接管
        coverStage.setSongChangeAnimationSuppressed(true)

        if (!ValueAnimator.areAnimatorsEnabled()) {
            commitSongAndPreviewCover(launch)
            flying.visibility = View.GONE
            flying.clearArtwork()
            coverStage.markExternalSongChangeCompleted()
            coverStage.setSongChangeAnimationSuppressed(false)
            finishFlightState()
            return
        }

        // 阶段 1：并行执行「顶部旧 CD 左移收起 + 封面居中」与「下方 CD 弧线上飞贴合」
        coverStage.animateCloseToCenter(durationMs = FLIGHT_DURATION_MS)
        val arcLiftPx = 18f * density

        flightAnimator?.cancel()
        flightAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = FLIGHT_DURATION_MS
            interpolator = smoothInterpolator
            addUpdateListener { anim ->
                val p = anim.animatedValue as Float
                val curX = startX + (targetX - startX) * p
                val curY = startY + (targetY - startY) * p - (sin(p * PI).toFloat() * arcLiftPx)
                val curScale = startScale + (1f - startScale) * p
                flying.translationX = curX - halfTarget
                flying.translationY = curY - halfTarget
                flying.scaleX = curScale
                flying.scaleY = curScale
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (flightAnimator === animation) flightAnimator = null
                    if (cancelled || released) return
                    runFadeSwapAndExtract(launch, targetX - halfTarget, targetY - halfTarget)
                }
            })
            start()
        }
    }

    /** 阶段 2 + 阶段 3：飞盘贴合渐隐消失 + 封面切换目标歌曲 → 新封面左移回位、新 CD 从右侧抽出。 */
    private fun runFadeSwapAndExtract(
        launch: ClassicCoverCdDeckView.FlightLaunchInfo,
        landedTx: Float,
        landedTy: Float,
    ) {
        val flying = binding.classicCdFlyingDisc
        flying.translationX = landedTx
        flying.translationY = landedTy

        commitSongAndPreviewCover(launch)

        fadeAnimator?.cancel()
        fadeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = FADE_SWAP_DURATION_MS
            interpolator = smoothInterpolator
            addUpdateListener { anim ->
                val p = anim.animatedValue as Float
                flying.alpha = (1f - p).coerceIn(0f, 1f)
                val settleScale = 1f - 0.04f * p
                flying.scaleX = settleScale
                flying.scaleY = settleScale
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (fadeAnimator === animation) fadeAnimator = null
                    flying.visibility = View.GONE
                    flying.alpha = 1f
                    flying.clearArtwork()
                    if (cancelled || released) return

                    coverStage.markExternalSongChangeCompleted()
                    coverStage.animateOpenFromCenter(
                        durationMs = EXTRACT_DURATION_MS,
                        delayMs = EXTRACT_HOLD_DELAY_MS,
                        onEnd = {
                            if (!released) {
                                coverStage.markExternalSongChangeCompleted()
                                coverStage.setSongChangeAnimationSuppressed(false)
                                finishFlightState()
                            }
                        },
                    )
                }
            })
            start()
        }
    }

    private fun commitSongAndPreviewCover(launch: ClassicCoverCdDeckView.FlightLaunchInfo) {
        playingIndex = launch.queueIndex
        binding.classicCdDeckView.updatePlayingIndex(playingIndex)

        // 利用卡片里已解码的目标封面与主色立即交叉换面，避免等待网络高清图期间出现旧图停顿
        val targetBitmap = launch.bitmap
        if (targetBitmap != null) {
            val nextDrawable = BitmapDrawable(context.resources, targetBitmap)
            val prevDrawable = coverImage.drawable
            if (prevDrawable != null) {
                val transition = TransitionDrawable(arrayOf(prevDrawable, nextDrawable)).apply {
                    isCrossFadeEnabled = true
                }
                coverImage.setImageDrawable(transition)
                transition.startTransition(220)
            } else {
                coverImage.setImageDrawable(nextDrawable)
            }
            compactDisc.setArtworkWithTint(targetBitmap, launch.tint)
        }

        onCommitSong(launch.song)
    }

    private fun finishFlightState() {
        flightRunning = false
        binding.classicCdDeckView.setCenterSlotHiddenForFlight(false)
        binding.classicCdDeckView.setInteractionLocked(false)
        hideRootIfIdle()
        onVisibilityChanged(sheetOpen)
    }

    private fun cancelFlightAndRestoreStage() {
        flightAnimator?.cancel()
        flightAnimator = null
        fadeAnimator?.cancel()
        fadeAnimator = null
        if (flightRunning) {
            flightRunning = false
            binding.classicCdFlyingDisc.visibility = View.GONE
            binding.classicCdFlyingDisc.clearArtwork()
            coverStage.setSongChangeAnimationSuppressed(false)
            coverStage.resetTransition()
            binding.classicCdDeckView.setCenterSlotHiddenForFlight(false)
            binding.classicCdDeckView.setInteractionLocked(false)
            hideRootIfIdle()
        }
    }

    private fun hideRootIfIdle() {
        if (!sheetOpen && !flightRunning) {
            binding.root.visibility = View.GONE
        }
    }

    private fun updateHintPill(mode: ClassicCoverCdDeckView.DragHintMode, animated: Boolean) {
        if (mode == currentHintMode && animated) return
        currentHintMode = mode
        val pill = binding.classicCdHintPill
        pill.animate().cancel()

        if (mode == ClassicCoverCdDeckView.DragHintMode.HIDDEN) {
            if (!animated) {
                pill.alpha = 0f
                pill.translationY = 6f * density
                pill.visibility = View.INVISIBLE
            } else {
                pill.animate()
                    .alpha(0f)
                    .translationY(6f * density)
                    .setDuration(140L)
                    .withEndAction {
                        if (currentHintMode == ClassicCoverCdDeckView.DragHintMode.HIDDEN) {
                            pill.visibility = View.INVISIBLE
                        }
                    }
                    .start()
            }
            return
        }

        val (textRes, bgRes) = when (mode) {
            ClassicCoverCdDeckView.DragHintMode.SWIPE_UP ->
                R.string.classic_cd_switcher_hint_swipe_up to R.drawable.bg_classic_cd_hint_pill
            ClassicCoverCdDeckView.DragHintMode.RELEASE_READY ->
                R.string.classic_cd_switcher_hint_release to R.drawable.bg_classic_cd_hint_pill_ready
            ClassicCoverCdDeckView.DragHintMode.CURRENT_PLAYING ->
                R.string.classic_cd_switcher_hint_playing to R.drawable.bg_classic_cd_hint_pill
            ClassicCoverCdDeckView.DragHintMode.HIDDEN -> return
        }
        pill.setText(textRes)
        pill.setBackgroundResource(bgRes)
        if (pill.visibility != View.VISIBLE) {
            pill.alpha = 0f
            pill.translationY = 6f * density
            pill.visibility = View.VISIBLE
        }
        if (!animated) {
            pill.alpha = 1f
            pill.translationY = 0f
        } else {
            pill.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(160L)
                .start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupHandleDragDismiss() {
        var dragging = false
        var startRawY = 0f
        var currentDy = 0f
        var tracker: VelocityTracker? = null

        binding.classicCdHandleZone.setOnTouchListener { _, event ->
            if (!sheetOpen) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = false
                    startRawY = event.rawY
                    currentDy = 0f
                    tracker?.recycle()
                    tracker = VelocityTracker.obtain().apply { addMovement(event) }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    tracker?.addMovement(event)
                    val dy = (event.rawY - startRawY).coerceAtLeast(0f)
                    if (!dragging && dy > touchSlop) {
                        dragging = true
                        sheetAnimator?.cancel()
                    }
                    if (dragging) {
                        currentDy = dy
                        binding.classicCdSheetCard.translationY = dy
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tracker?.addMovement(event)
                    tracker?.computeCurrentVelocity(1000)
                    val vy = tracker?.yVelocity ?: 0f
                    tracker?.recycle()
                    tracker = null
                    val shouldDismiss = event.actionMasked == MotionEvent.ACTION_UP &&
                        (currentDy > 82f * density || (currentDy > 24f * density && vy > 650f * density))
                    dragging = false
                    if (shouldDismiss) {
                        close(animated = true)
                    } else if (currentDy > 0f) {
                        binding.classicCdSheetCard.animate()
                            .translationY(0f)
                            .setDuration(220L)
                            .setInterpolator(smoothInterpolator)
                            .start()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun computeBaseCardHeightPx(containerHeightPx: Int = context.resources.displayMetrics.heightPixels): Int {
        val raw = (containerHeightPx * SHEET_HEIGHT_FRACTION).roundToInt()
        val minPx = (284f * density).roundToInt()
        val maxPx = (392f * density).roundToInt()
        return raw.coerceIn(minPx, maxPx)
    }

    private fun applyCardDimensions() {
        val totalHeight = baseCardHeightPx + bottomInsetPx
        if (binding.classicCdSheetCard.layoutParams.height != totalHeight) {
            binding.classicCdSheetCard.updateLayoutParams { height = totalHeight }
        }
        binding.classicCdFooter.updatePadding(bottom = baseFooterBottomPadPx + bottomInsetPx)
    }

    private fun resolvePlayingIndex(
        keys: List<String>,
        currentSongKey: String?,
        fallbackIndex: Int,
    ): Int {
        if (keys.isEmpty()) return -1
        if (currentSongKey != null) {
            val matched = keys.indexOf(currentSongKey)
            if (matched >= 0) return matched
        }
        return fallbackIndex.coerceIn(0, keys.lastIndex)
    }

    companion object {
        private const val SHEET_HEIGHT_FRACTION = 0.40f
        private const val SHEET_OPEN_DURATION_MS = 300L
        private const val SHEET_CLOSE_DURATION_MS = 240L
        private const val FLIGHT_DURATION_MS = 440L
        private const val FADE_SWAP_DURATION_MS = 260L
        private const val EXTRACT_HOLD_DELAY_MS = 100L
        private const val EXTRACT_DURATION_MS = 480L
    }
}
