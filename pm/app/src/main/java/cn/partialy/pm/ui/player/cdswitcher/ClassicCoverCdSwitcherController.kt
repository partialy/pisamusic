package cn.partialy.pm.ui.player.cdswitcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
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
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * 经典播放页竖屏「长按封面弹出 40% 圆形唱片切歌卡片」控制器：
 * - 无全屏暗遮罩，保持上方原封面区域完全亮堂；
 * - 卡片高度约占可用屏幕 40%，包含「播放队列 (x/N)」、通用 [cn.partialy.pm.ui.widget.PmSwitch] 自动收起开关、
 *   5 槽位动态复用（3 可见 + ±2 预载）的 0° 正向圆形唱片舞台及底部歌名/歌手展示；
 * - 居中唱片上滑松手触发联动动画：
 *   1. 旧 CD 左移收起 + 原封面右移居中 + 缺口闭合，同时下方 CD 上飞并从封面底边被吞入背后；
 *   2. CD 刚进入封面底边时，封面实时同步线性放大并微顶起，随 CD 深入在完全没入时恰好平滑缩小还原，零半拍割裂感；
 *   3. 吞入完成后，封面平滑淡入切换为目标曲目并提交切歌，同时新封面左移回经典位、新取色 CD 从右侧抽出。
 */
internal class ClassicCoverCdSwitcherController(
    private val binding: LayoutClassicCdSwitcherOverlayBinding,
    private val coverStage: PlayerCoverStageLayout,
    private val coverImage: ShapeableImageView,
    private val compactDisc: CompactDiscView,
    localMediaCovers: LocalMediaCoverRepository,
    private val scope: CoroutineScope,
    private val canSwitchTrack: () -> Boolean,
    private val onCrossfadeCoverPreview: (Drawable, Long) -> Unit,
    private val onCommitSong: (SongInfo) -> Unit,
    private val onSwapAndPlay: (SongInfo, SongInfo, String?, String?, (Boolean) -> Unit) -> Boolean,
    private val onRemoveSong: (deletedSong: SongInfo, wasPlaying: Boolean, replacementSong: SongInfo?, queueItemId: String?) -> Unit,
    private val onSwitchDenied: () -> Unit,
    private val onSwapFailed: () -> Unit,
    private val onVisibilityChanged: (Boolean) -> Unit = {},
) {
    private val context = binding.root.context
    private val density = context.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val smoothInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val flightInterpolator = PathInterpolator(0.22f, 0.68f, 0.36f, 1f)
    private val flyingBaseElevationPx = 14f * density
    private val artworkLoader = ClassicCdArtworkLoader(context, localMediaCovers)
    private val ejection = ClassicCdEjectionAnimation(binding.classicCdEjectedDisc, binding.root)

    private val baseFooterBottomPadPx = (18f * density).roundToInt()
    private var bottomInsetPx = 0
    private var baseCardHeightPx = computeBaseCardHeightPx()

    private var songs: List<SongInfo> = emptyList()
    private var songKeys: List<String> = emptyList()
    private var queueItemIds: List<String>? = null
    private var playingIndex: Int = -1
    private var deckSongs: List<SongInfo> = emptyList()
    private var realistic = false
    private var autoClose: Boolean = SettingsPrefs.isClassicCdSwitcherAutoClose(context)
    private var currentHintMode = ClassicCoverCdDeckView.DragHintMode.HIDDEN

    private var sheetOpen = false
    private var flightRunning = false
    private var deleteRunning = false
    private var deleteBadgeVisible = false
    private var released = false

    private var sheetAnimator: ValueAnimator? = null
    private var flightAnimator: ValueAnimator? = null
    private var pendingCommitSongRunnable: Runnable? = null
    private var swapTimeout: Runnable? = null
    private var swapFlight: SwapFlight? = null
    private var lastRootHeightPx = 0

    private class SwapFlight(
        val oldSong: SongInfo,
        val launch: ClassicCoverCdDeckView.FlightLaunchInfo,
        val originalKeys: List<String>,
        val expectedKeys: List<String>,
        val destination: ClassicCoverCdDeckView.FlightLaunchInfo,
        val currentQueueItemId: String?,
        val targetQueueItemId: String?,
    ) {
        var ejectionStarted = false
        var ejectionDone = false
        var requested = false
        var confirmed = false
        var completionStarted = false
        var stageDone = false
        var returnDone = false
        var previewApplied = false
    }

    val isOpen: Boolean
        get() = sheetOpen || flightRunning || deleteRunning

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
        binding.classicCdFooter.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val footerH = bottom - top
            if (footerH > 0) {
                binding.classicCdDeckView.setBottomTravelExtensionPx(footerH)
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
        newQueueItemIds: List<String>? = null,
    ) {
        if (released) return
        val identityKeys = newSongs.map(::songIdentityKey)
        val newKeys = newQueueItemIds ?: identityKeys
        val listChanged = newKeys != songKeys
        songs = newSongs
        songKeys = newKeys
        queueItemIds = newQueueItemIds
        playingIndex = resolvePlayingIndex(identityKeys, currentSongKey, fallbackIndex)

        swapFlight?.let { swap ->
            if (swap.requested && !swap.completionStarted &&
                newKeys == swap.expectedKeys && currentSongKey == songIdentityKey(swap.launch.song) &&
                (swap.targetQueueItemId == null || newKeys.getOrNull(playingIndex) == swap.targetQueueItemId)
            ) {
                swap.confirmed = true
                completeSwapWhenReady(swap)
            }
            return
        }

        if (songs.isEmpty()) {
            if (!deleteRunning) {
                if (sheetOpen) close(animated = false)
                binding.classicCdDeckView.setQueueState(emptyList(), -1, resetFocusToPlaying = true)
            }
            return
        }

        if (sheetOpen && !deleteRunning) {
            if (realistic) {
                refreshRealisticDeck()
            } else if (listChanged) {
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

    fun onCurrentSongBinding(song: SongInfo) {
        val swap = swapFlight ?: return
        if (swap.requested && !swap.previewApplied && songIdentityKey(song) == songIdentityKey(swap.launch.song)) {
            swap.previewApplied = true
            previewCover(swap.launch)
        }
    }

    /** 长按经典封面时调用；队列为空或动画进行中时忽略。 */
    fun open(): Boolean {
        if (released || songs.isEmpty()) return false
        if (flightRunning) return true
        if (sheetOpen) return true

        sheetOpen = true
        realistic = SettingsPrefs.isRealisticCdPlayerEnabled(context)
        binding.classicCdDeckView.setRealisticPresentation(realistic)
        autoClose = SettingsPrefs.isClassicCdSwitcherAutoClose(context)
        binding.classicCdAutoCloseSwitch.isChecked = autoClose

        binding.classicCdDeckView.setInteractionLocked(false)
        binding.classicCdDeckView.setCenterSlotHiddenForFlight(false)
        if (realistic) refreshRealisticDeck(resetFocus = true)
        else binding.classicCdDeckView.setQueueState(songs, playingIndex, resetFocusToPlaying = true)
        binding.classicCdDeckView.setOverlayVisible(true)
        updateHintPill(ClassicCoverCdDeckView.DragHintMode.HIDDEN, animated = false)
        updateDeleteBadge(visible = false, animated = false)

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
        swapFlight?.takeIf { it.completionStarted }?.let { swap ->
            ejection.clear()
            swap.returnDone = true
            finishSwapIfComplete(swap)
        }
        binding.classicCdDeckView.setOverlayVisible(false)
        updateHintPill(ClassicCoverCdDeckView.DragHintMode.HIDDEN, animated = false)
        updateDeleteBadge(visible = false, animated = false)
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
        ejection.clear()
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

        binding.classicCdDeckView.onDeleteReadyChanged = { ready ->
            updateDeleteBadge(visible = ready, animated = true)
        }

        binding.classicCdDeckView.onLaunchSwitchRequested = { queueIndex, song ->
            handleLaunchSwitchRequest(queueIndex, song)
        }

        binding.classicCdDeckView.onDeleteSongRequested = { queueIndex, song ->
            handleDeleteSongRequest(queueIndex, song)
        }

        binding.classicCdDeckView.onSwitchBlocked = {
            onSwitchDenied()
        }
    }

    private fun handleDeleteSongRequest(queueIndex: Int, song: SongInfo): Boolean {
        val actualIndex = resolveDeckQueueIndex(queueIndex)
        if (released || flightRunning || deleteRunning || actualIndex !in songs.indices) return false
        if (!canSwitchTrack()) return false
        val queueItemId = queueItemIds?.getOrNull(actualIndex)

        val wasPlaying = actualIndex == playingIndex
        val replacementSong = if (songs.size > 1) {
            songs[ClassicCdDeckMath.wrapIndex(actualIndex + 1, songs.size)]
        } else {
            null
        }

        deleteRunning = true
        updateDeleteBadge(visible = false, animated = true)
        updateHintPill(ClassicCoverCdDeckView.DragHintMode.HIDDEN, animated = false)

        binding.classicCdDeckView.playDeleteAndShiftIn(
            deletedQueueIndex = queueIndex,
            onFlyOutFinished = {
                if (!released) {
                    onRemoveSong(song, wasPlaying, replacementSong, queueItemId)
                }
            },
            onAllFinished = {
                deleteRunning = false
                if (released) return@playDeleteAndShiftIn
                if (songs.isEmpty()) {
                    if (sheetOpen) close(animated = true)
                } else if (sheetOpen && realistic) {
                    refreshRealisticDeck()
                } else if (sheetOpen) {
                    binding.classicCdDeckView.setQueueState(songs, playingIndex, resetFocusToPlaying = false)
                }
            },
        )
        return true
    }

    private fun updateDeleteBadge(visible: Boolean, animated: Boolean) {
        if (deleteBadgeVisible == visible && animated) return
        deleteBadgeVisible = visible
        val badge = binding.classicCdDeleteBadge
        badge.animate().cancel()

        if (!visible) {
            if (!animated || !ValueAnimator.areAnimatorsEnabled()) {
                badge.alpha = 0f
                badge.visibility = View.INVISIBLE
            } else {
                badge.animate()
                    .alpha(0f)
                    .setDuration(DELETE_BADGE_FADE_OUT_MS)
                    .withEndAction {
                        if (!deleteBadgeVisible) {
                            badge.visibility = View.INVISIBLE
                        }
                    }
                    .start()
            }
            return
        }

        val badgeH = badge.height.takeIf { it > 0 } ?: (34f * density).roundToInt()
        badge.translationY = binding.classicCdDeckView.computeDeleteBadgeTopY(badgeH)
        if (badge.visibility != View.VISIBLE) {
            badge.alpha = 0f
            badge.visibility = View.VISIBLE
        }
        if (!animated || !ValueAnimator.areAnimatorsEnabled()) {
            badge.alpha = 1f
        } else {
            badge.animate()
                .alpha(1f)
                .setDuration(DELETE_BADGE_FADE_IN_MS)
                .start()
        }
    }

    private fun handleLaunchSwitchRequest(queueIndex: Int, song: SongInfo): Boolean {
        val actualIndex = resolveDeckQueueIndex(queueIndex)
        if (released || flightRunning || deleteRunning || actualIndex !in songs.indices) return false
        if (actualIndex == playingIndex) return false
        if (!canSwitchTrack()) return false

        val launchInfo = binding.classicCdDeckView.captureCenterFlightLaunchInfo(binding.root)
            ?: return false

        if (realistic) {
            val current = songs.getOrNull(playingIndex) ?: return false
            binding.classicCdDeckView.resetDragImmediate()
            val destination = binding.classicCdDeckView.captureCenterFlightLaunchInfo(binding.root) ?: return false
            val expected = songKeys.toMutableList().apply {
                val oldKey = this[playingIndex]
                this[playingIndex] = this[actualIndex]
                this[actualIndex] = oldKey
            }
            swapFlight = SwapFlight(current, launchInfo, songKeys, expected, destination,
                queueItemIds?.getOrNull(playingIndex), queueItemIds?.getOrNull(actualIndex))
        }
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

        val swap = swapFlight
        val oldArtwork = compactDisc.snapshotArtwork()
        fun ejectOldDisc() {
            if (swap == null || swap.ejectionStarted) return
            swap.ejectionStarted = true
            ejection.eject(oldArtwork, coverImage, targetX, targetY, targetDiameter) {
                if (swapFlight === swap) {
                    swap.ejectionDone = true
                    completeSwapWhenReady(swap)
                }
            }
        }

        val flying = binding.classicCdFlyingDisc
        flying.updateLayoutParams {
            width = targetDiameter
            height = targetDiameter
        }
        flying.bindArtwork(launch.bitmap, launch.tint)
        flying.setOccluder(coverImage, cornerRadiusDp = 12f)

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
        flying.elevation = flyingBaseElevationPx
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

        // 抑制内置 3 秒切歌动画，改由本次三段式抛飞吞入链路接管
        coverStage.setSongChangeAnimationSuppressed(true)

        if (!ValueAnimator.areAnimatorsEnabled()) {
            flying.visibility = View.GONE
            flying.clearArtwork()
            if (swap != null) {
                swap.ejectionDone = true
                requestRealisticSwap(swap)
                return
            }
            commitSongAndPreviewCover(launch)
            coverStage.markExternalSongChangeCompleted()
            coverStage.setSongChangeAnimationSuppressed(false)
            finishFlightState()
            return
        }

        // 阶段 1：旧 CD 左移收起 + 封面居中（提前到位）与下方 CD 上飞吞入并行。
        // 飞行后半程放慢拉长，让 CD 刚触及封面底边（penetration >= 2%）就开始舒缓呼吸式放大与微顶起，
        // 深入至 ~48% 达柔和峰值，后半段优雅缓慢缩小，至 CD 完全没入（100%）时封面恰好稳稳还原。
        coverStage.animateCloseToCenter(durationMs = COVER_CLOSE_DURATION_MS)
        val coverHeight = coverImage.height.takeIf { it > 0 }?.toFloat()
            ?: (targetDiameter / 0.90f)
        val coverBottomY = targetY + coverHeight * 0.5f
        val swallowEndY = (targetY + (coverHeight - targetDiameter) * 0.5f - 2f * density)
            .coerceAtMost(targetY)
        val swallowLiftPx = -6.0f * density
        var swallowHapticTriggered = false

        if (coverImage.width > 0 && coverImage.height > 0) {
            coverImage.pivotX = coverImage.width * 0.5f
            coverImage.pivotY = coverImage.height * 0.62f
        }

        flightAnimator?.cancel()
        flightAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = FLIGHT_DURATION_MS
            interpolator = flightInterpolator
            addUpdateListener { anim ->
                val p = anim.animatedValue as Float
                val curX = startX + (targetX - startX) * p
                val curY = startY + (swallowEndY - startY) * p
                val curScale = startScale + (1f - startScale) * p
                flying.translationX = curX - halfTarget
                flying.translationY = curY - halfTarget
                flying.scaleX = curScale
                flying.scaleY = curScale

                // 实时几何穿透进度：0 = 刚触及封面底边，1 = CD 完整没入封面背后
                val curRadius = halfTarget * curScale
                val discTopY = curY - curRadius
                val curDiameter = (curRadius * 2f).coerceAtLeast(1f)
                val penetration = ((coverBottomY - discTopY) / curDiameter).coerceIn(0f, 1f)

                if (penetration >= SWALLOW_START_RATIO && !swallowHapticTriggered) {
                    swallowHapticTriggered = true
                    coverStage.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                if (penetration >= SWALLOW_START_RATIO && coverStage.currentCloseProgress() >= 0.995f) {
                    ejectOldDisc()
                }

                // 使用余弦半波 (1 - cos(u * π)) / 2：起点、峰值、终点三处导数均为 0，缩放圆润优雅不闪烁
                val impactFactor = when {
                    penetration <= SWALLOW_START_RATIO -> 0f
                    penetration <= SWALLOW_PEAK_RATIO -> {
                        val growU = ((penetration - SWALLOW_START_RATIO) / (SWALLOW_PEAK_RATIO - SWALLOW_START_RATIO))
                            .coerceIn(0f, 1f)
                        (1f - cos(growU * PI).toFloat()) * 0.5f
                    }
                    else -> {
                        val shrinkU = ((penetration - SWALLOW_PEAK_RATIO) / (1f - SWALLOW_PEAK_RATIO))
                            .coerceIn(0f, 1f)
                        (1f + cos(shrinkU * PI).toFloat()) * 0.5f
                    }
                }
                coverImage.translationY = swallowLiftPx * impactFactor
                val coverScale = 1f + SWALLOW_MAX_SCALE_DELTA * impactFactor
                coverImage.scaleX = coverScale
                coverImage.scaleY = coverScale

                // 刚触及封面底边起迅速衰减飞盘阴影，防止阴影浮在封面前面
                val shadowFade = 1f - (penetration / 0.25f).coerceIn(0f, 1f)
                flying.elevation = flyingBaseElevationPx * shadowFade
                // 实时刷新 clipOutPath，同步跟随放大/缩小的封面边缘裁切
                flying.invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (flightAnimator === animation) flightAnimator = null
                    flying.visibility = View.GONE
                    flying.elevation = flyingBaseElevationPx
                    flying.clearArtwork()
                    resetCoverImpactTransform()
                    if (cancelled || released) return

                    if (swap != null) {
                        ejectOldDisc()
                        requestRealisticSwap(swap)
                        return
                    }

                    // 阶段 2：CD 完全进入且封面缩回原位后，再平滑淡入切换封面并右侧滑出新 CD
                    commitSongAndPreviewCover(launch)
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

    private fun resetCoverImpactTransform() {
        coverImage.translationY = 0f
        coverImage.scaleX = 1f
        coverImage.scaleY = 1f
        if (coverImage.width > 0 && coverImage.height > 0) {
            coverImage.pivotX = coverImage.width * 0.5f
            coverImage.pivotY = coverImage.height * 0.5f
        }
    }

    private fun commitSongAndPreviewCover(launch: ClassicCoverCdDeckView.FlightLaunchInfo) {
        playingIndex = launch.queueIndex
        binding.classicCdDeckView.updatePlayingIndex(playingIndex)

        previewCover(launch)

        // 将切歌提交放到下一帧，避免与封面淡入首帧争抢主线程导致起手掉帧
        pendingCommitSongRunnable?.let { binding.root.removeCallbacks(it) }
        val commitRunnable = Runnable {
            pendingCommitSongRunnable = null
            if (!released) {
                onCommitSong(launch.song)
            }
        }
        pendingCommitSongRunnable = commitRunnable
        binding.root.post(commitRunnable)
    }

    private fun previewCover(launch: ClassicCoverCdDeckView.FlightLaunchInfo) {
        // 先通过 SongCoverRequestBinder 发起统一平滑淡入，避免与后续 Coil 高清回调冲突重启过渡
        val targetBitmap = launch.bitmap
        if (targetBitmap != null) {
            val nextDrawable = BitmapDrawable(context.resources, targetBitmap)
            onCrossfadeCoverPreview(nextDrawable, COVER_CROSSFADE_DURATION_MS)
            compactDisc.setArtworkWithTint(targetBitmap, launch.tint)
        }
    }

    private fun requestRealisticSwap(swap: SwapFlight) {
        if (swapFlight !== swap || released) return
        if (songKeys != swap.originalKeys || songs.getOrNull(playingIndex)?.let(::songIdentityKey) != songIdentityKey(swap.oldSong) ||
            (swap.currentQueueItemId != null && queueItemIds?.getOrNull(playingIndex) != swap.currentQueueItemId)
        ) {
            beginSwapCompletion(swap, success = false)
            return
        }
        swap.requested = true
        val timeout = Runnable {
            if (swapFlight === swap && !swap.confirmed) beginSwapCompletion(swap, success = false)
        }
        swapTimeout = timeout
        binding.root.postDelayed(timeout, SWAP_CONFIRM_TIMEOUT_MS)
        val accepted = onSwapAndPlay(swap.oldSong, swap.launch.song, swap.currentQueueItemId, swap.targetQueueItemId) { success ->
            if (!success && swapFlight === swap && !swap.confirmed) beginSwapCompletion(swap, success = false)
        }
        if (!accepted && swapFlight === swap) beginSwapCompletion(swap, success = false)
    }

    private fun completeSwapWhenReady(swap: SwapFlight) {
        if (swap.confirmed && swap.ejectionDone) beginSwapCompletion(swap, success = true)
    }

    private fun beginSwapCompletion(swap: SwapFlight, success: Boolean) {
        if (swapFlight !== swap || swap.completionStarted || released) return
        swap.completionStarted = true
        swapTimeout?.let(binding.root::removeCallbacks)
        swapTimeout = null
        if (success && !swap.previewApplied && swap.launch.bitmap != null) {
            compactDisc.setArtworkWithTint(swap.launch.bitmap, swap.launch.tint)
        }
        if (success && sheetOpen) {
            refreshRealisticDeck(preferredIndex = swap.launch.queueIndex)
            binding.classicCdDeckView.setCenterSlotHiddenForFlight(true)
        }

        if (success && sheetOpen && ValueAnimator.areAnimatorsEnabled()) {
            ejection.returnToDeck(swap.destination) {
                if (swapFlight === swap) {
                    swap.returnDone = true
                    binding.classicCdDeckView.setCenterSlotHiddenForFlight(false)
                    finishSwapIfComplete(swap)
                }
            }
        } else {
            ejection.clear()
            swap.returnDone = true
        }
        if (!success) onSwapFailed()
        coverStage.markExternalSongChangeCompleted()
        coverStage.animateOpenFromCenter(EXTRACT_DURATION_MS, EXTRACT_HOLD_DELAY_MS) {
            if (swapFlight === swap) {
                swap.stageDone = true
                finishSwapIfComplete(swap)
            }
        }
    }

    private fun finishSwapIfComplete(swap: SwapFlight) {
        if (swapFlight !== swap || !swap.stageDone || !swap.returnDone) return
        swapFlight = null
        coverStage.markExternalSongChangeCompleted()
        coverStage.setSongChangeAnimationSuppressed(false)
        if (sheetOpen) refreshRealisticDeck(preferredIndex = swap.launch.queueIndex)
        finishFlightState()
    }

    private fun resolveDeckQueueIndex(deckIndex: Int): Int =
        if (realistic && playingIndex >= 0 && deckIndex >= playingIndex) deckIndex + 1 else deckIndex

    private fun refreshRealisticDeck(resetFocus: Boolean = false, preferredIndex: Int? = null) {
        val deck = binding.classicCdDeckView
        val oldFocus = deckSongs.getOrNull(deck.currentFocusedIndex())
        val newSongs = songs.filterIndexed { index, _ -> index != playingIndex }
        val focusKey = oldFocus.takeUnless { resetFocus }?.let(::songIdentityKey)
        val focusIndex = preferredIndex ?: newSongs.indexOfFirst { songIdentityKey(it) == focusKey }
            .takeIf { it >= 0 } ?: playingIndex.coerceIn(0, newSongs.lastIndex.coerceAtLeast(0))
        val shouldFocus = resetFocus || preferredIndex != null || deckSongs != newSongs
        deckSongs = newSongs
        deck.setQueueState(newSongs, -1, resetFocusToPlaying = shouldFocus, focusIndex = focusIndex)
        if (newSongs.isEmpty()) {
            binding.classicCdCursor.text = ""
            binding.classicCdSongTitle.setText(R.string.playlist_empty_hint)
            binding.classicCdSongArtist.text = ""
        }
    }

    private fun finishFlightState() {
        flightRunning = false
        binding.classicCdDeckView.setCenterSlotHiddenForFlight(false)
        binding.classicCdDeckView.setInteractionLocked(false)
        hideRootIfIdle()
        onVisibilityChanged(sheetOpen)
    }

    private fun cancelFlightAndRestoreStage() {
        swapTimeout?.let(binding.root::removeCallbacks)
        swapTimeout = null
        swapFlight = null
        ejection.clear()
        pendingCommitSongRunnable?.let { binding.root.removeCallbacks(it) }
        pendingCommitSongRunnable = null
        flightAnimator?.cancel()
        flightAnimator = null
        deleteRunning = false
        updateDeleteBadge(visible = false, animated = false)
        resetCoverImpactTransform()
        if (flightRunning) {
            flightRunning = false
            binding.classicCdFlyingDisc.visibility = View.GONE
            binding.classicCdFlyingDisc.elevation = flyingBaseElevationPx
            binding.classicCdFlyingDisc.clearArtwork()
            coverStage.setSongChangeAnimationSuppressed(false)
            coverStage.resetTransition()
            binding.classicCdDeckView.setCenterSlotHiddenForFlight(false)
            binding.classicCdDeckView.setInteractionLocked(false)
            if (sheetOpen && realistic) refreshRealisticDeck()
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
            if (keys.getOrNull(fallbackIndex) == currentSongKey) return fallbackIndex
            val matched = keys.indexOf(currentSongKey)
            if (matched >= 0) return matched
        }
        return fallbackIndex.coerceIn(0, keys.lastIndex)
    }

    companion object {
        private const val SHEET_HEIGHT_FRACTION = 0.40f
        private const val SHEET_OPEN_DURATION_MS = 300L
        private const val SHEET_CLOSE_DURATION_MS = 240L
        private const val COVER_CLOSE_DURATION_MS = 260L
        private const val FLIGHT_DURATION_MS = 860L
        private const val SWALLOW_START_RATIO = 0.02f
        private const val SWALLOW_PEAK_RATIO = 0.48f
        private const val SWALLOW_MAX_SCALE_DELTA = 0.056f
        private const val COVER_CROSSFADE_DURATION_MS = 400L
        private const val EXTRACT_HOLD_DELAY_MS = 80L
        private const val EXTRACT_DURATION_MS = 500L
        private const val DELETE_BADGE_FADE_IN_MS = 160L
        private const val DELETE_BADGE_FADE_OUT_MS = 140L
        private const val SWAP_CONFIRM_TIMEOUT_MS = 8_000L
    }
}
