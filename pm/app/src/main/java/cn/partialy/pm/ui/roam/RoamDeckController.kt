package cn.partialy.pm.ui.roam

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Outline
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.player.CompactDiscRenderer
import cn.partialy.pm.ui.player.cdswitcher.ClassicCdArtworkLoader
import cn.partialy.pm.ui.player.cdswitcher.ClassicCoverCdDeckView
import cn.partialy.pm.ui.player.cdswitcher.ClassicCoverFlyingDiscView
import cn.partialy.pm.ui.roam.turntable.RoamTurntableView
import cn.partialy.pm.ui.widget.PmFeatheredGlassView
import cn.partialy.pm.ui.widget.PmFloatingBottomNavView
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import kotlinx.coroutines.CoroutineScope
import kotlin.math.roundToInt

/**
 * 随听选碟台编排器：
 * - 统一采用高质感黑胶样式（不影响播放页 CD 样式）；
 * - 首次丢盘（空唱机）：A 上飞入盘 + 右侧黑胶向左依次平滑补齐；
 * - 同批换碟：旧盘 B 从唱机脱落直飞手机顶部出屏，随后从手机底部滑回 A 原槽位，A 留在唱机上；
 * - 跨批换碟（换一批后）：旧盘 B 直飞顶部出屏销毁，A 入盘 + 新批选碟台向左补齐。
 */
internal class RoamDeckController(
    private val overlayRoot: View,
    private val deckView: ClassicCoverCdDeckView,
    private val flyingDiscView: ClassicCoverFlyingDiscView,
    private val ejectedDiscView: ClassicCoverFlyingDiscView,
    private val turntableView: RoamTurntableView,
    private val hintPill: TextView,
    private val focusTitleView: TextView,
    private val focusArtistView: TextView,
    private val focusSourceTagView: TextView,
    private val refreshOrb: FrameLayout,
    private val refreshOrbGlass: PmFeatheredGlassView,
    private val refreshOrbIcon: ImageView,
    private val artworkLoader: ClassicCdArtworkLoader,
    private val scope: CoroutineScope,
    private val isSongInCurrentBatch: (SongInfo?) -> Boolean,
    private val onRequestCommitPlayback: (index: Int, song: SongInfo) -> Boolean,
    private val onRequestDismissDisc: (song: SongInfo) -> Boolean,
    private val onRequestRefreshBatch: () -> Unit,
    private val isVerticalDeck: Boolean = false,
) {
    private val context = overlayRoot.context
    private val density = context.resources.displayMetrics.density
    private val incomingInterpolator = PathInterpolator(0.22f, 0.68f, 0.36f, 1f)
    private val ejectOutInterpolator = PathInterpolator(0.42f, 0f, 0.65f, 1f)
    private val ejectReturnInterpolator = PathInterpolator(0.18f, 0.72f, 0.24f, 1f)

    private var flightAnimator: ValueAnimator? = null
    private var ejectAnimator: ValueAnimator? = null

    private var fullBatchSongs: List<SongInfo> = emptyList()
    private var shelfSongs: List<SongInfo> = emptyList()
    private var currentBatchId: Long = 0L
    private var activeRoamSong: SongInfo? = null
    private var isPlayingNow: Boolean = false
    private var isForeground: Boolean = false

    private var animationRunning: Boolean = false
    private var pendingBatchSync: Pair<Long, List<SongInfo>>? = null
    private var pendingPlaybackSync: Pair<SongInfo?, Boolean>? = null

    fun attach(backdropSource: View?) {
        deckView.attachDependencies(artworkLoader, scope)
        deckView.setRealisticPresentation(true)
        deckView.setOrientation(
            if (isVerticalDeck) {
                ClassicCoverCdDeckView.Orientation.VERTICAL
            } else {
                ClassicCoverCdDeckView.Orientation.HORIZONTAL
            },
        )
        deckView.setDiscStyle(CompactDiscRenderer.DiscStyle.VINYL)
        flyingDiscView.setDiscStyle(CompactDiscRenderer.DiscStyle.VINYL)
        ejectedDiscView.setDiscStyle(CompactDiscRenderer.DiscStyle.VINYL)
        setupRefreshOrb(backdropSource)

        deckView.onUpwardDragProgressChanged = { progress ->
            turntableView.setDragAnticipation(progress)
        }

        deckView.onFocusSongChanged = { index, song, total ->
            bindFocusInfo(song, index, total)
        }

        deckView.onDragHintChanged = { mode ->
            when (mode) {
                ClassicCoverCdDeckView.DragHintMode.HIDDEN -> {
                    hintPill.isVisible = false
                }
                ClassicCoverCdDeckView.DragHintMode.SWIPE_UP -> {
                    hintPill.setText(
                        if (isVerticalDeck) R.string.roam_deck_swipe_left_hint else R.string.roam_deck_swipe_up_hint,
                    )
                    hintPill.isVisible = true
                }
                ClassicCoverCdDeckView.DragHintMode.RELEASE_READY -> {
                    hintPill.setText(R.string.roam_deck_release_hint)
                    hintPill.isVisible = true
                }
                ClassicCoverCdDeckView.DragHintMode.CURRENT_PLAYING -> {
                    hintPill.setText(R.string.roam_deck_playing_hint)
                    hintPill.isVisible = true
                }
            }
        }

        deckView.onDeleteReadyChanged = { ready ->
            if (ready) {
                hintPill.setText(R.string.roam_deck_delete_hint)
                hintPill.isVisible = true
            } else {
                hintPill.isVisible = false
            }
        }

        deckView.onLaunchSwitchRequested = { shelfIndex, song ->
            handleLaunchDisc(shelfIndex, song, alreadyCommitted = false)
        }

        deckView.onDeleteSongRequested = { shelfIndex, song ->
            val targetKey = songIdentityKey(song)
            val activeKey = activeRoamSong?.let(::songIdentityKey)
            if (activeKey != null && activeKey == targetKey) {
                onRequestDismissDisc(song)
                false
            } else {
                deckView.playDeleteAndShiftIn(
                    deletedQueueIndex = shelfIndex,
                    onFlyOutFinished = {
                        onRequestDismissDisc(song)
                    },
                    onAllFinished = {},
                )
                true
            }
        }
    }

    fun updateBatch(batchId: Long, songs: List<SongInfo>) {
        if (animationRunning) {
            pendingBatchSync = batchId to songs
            return
        }
        applyBatchInternal(batchId, songs)
    }

    fun updatePlaybackState(song: SongInfo?, isPlaying: Boolean) {
        if (animationRunning) {
            pendingPlaybackSync = song to isPlaying
            return
        }
        applyPlaybackStateInternal(song, isPlaying)
    }

    /** 一起听退房确认弹窗通过后直接走同一套飞盘入盘/换碟动画。 */
    fun launchConfirmedDisc(index: Int, song: SongInfo) {
        val targetKey = songIdentityKey(song)
        val shelfIndex = shelfSongs.indexOfFirst { songIdentityKey(it) == targetKey }
            .takeIf { it >= 0 }
            ?: deckView.currentFocusedIndex().coerceAtLeast(0)
        handleLaunchDisc(shelfIndex, song, alreadyCommitted = true)
    }

    fun setForegroundActive(active: Boolean) {
        isForeground = active
        deckView.setOverlayVisible(active)
        if (!active) {
            cancelRunningAnimations()
            turntableView.setDragAnticipation(0f)
        } else {
            refreshOrbGlass.notifyBackdropChanged()
        }
    }

    fun updateBackdropSource(source: View?) {
        refreshOrbGlass.bindBackdropSource(source, refreshOrb)
    }

    private fun applyBatchInternal(batchId: Long, songs: List<SongInfo>) {
        val batchChanged = batchId != currentBatchId
        currentBatchId = batchId
        fullBatchSongs = songs
        shelfSongs = computeShelfSongs(songs, activeRoamSong)
        val currentFocus = deckView.currentFocusedIndex().coerceAtLeast(0)
        deckView.setQueueState(
            newSongs = shelfSongs,
            newPlayingIndex = -1,
            resetFocusToPlaying = batchChanged,
            focusIndex = if (batchChanged) 0 else currentFocus.coerceIn(0, (shelfSongs.size - 1).coerceAtLeast(0)),
        )
        if (shelfSongs.isEmpty()) {
            focusTitleView.text = "--"
            focusArtistView.text = "--"
            focusSourceTagView.isVisible = false
            turntableView.setDeckCursorText("")
        }
    }

    private fun applyPlaybackStateInternal(song: SongInfo?, isPlaying: Boolean) {
        val activeChanged = song?.let(::songIdentityKey) != activeRoamSong?.let(::songIdentityKey)
        activeRoamSong = song
        isPlayingNow = isPlaying
        if (activeChanged) {
            shelfSongs = computeShelfSongs(fullBatchSongs, song)
            val currentFocus = deckView.currentFocusedIndex().coerceAtLeast(0)
            deckView.setQueueState(
                newSongs = shelfSongs,
                newPlayingIndex = -1,
                resetFocusToPlaying = false,
                focusIndex = currentFocus.coerceIn(0, (shelfSongs.size - 1).coerceAtLeast(0)),
            )
        }
        deckView.updatePlayingIndex(-1)
        deckView.setPlaybackPlaying(isPlaying && song != null)
    }

    private fun computeShelfSongs(batch: List<SongInfo>, playingSong: SongInfo?): List<SongInfo> {
        val activeKey = playingSong?.let(::songIdentityKey) ?: return batch
        return batch.filterNot { songIdentityKey(it) == activeKey }
    }

    private fun handleLaunchDisc(
        shelfIndex: Int,
        songA: SongInfo,
        alreadyCommitted: Boolean,
    ): Boolean {
        if (animationRunning) return false
        val targetKey = songIdentityKey(songA)
        val oldSongB = activeRoamSong
        val hadRecord = oldSongB != null && turntableView.hasRecordOnPlatter
        val sameBatchSwap = hadRecord && isSongInCurrentBatch(oldSongB)
        val batchIndex = fullBatchSongs.indexOfFirst { songIdentityKey(it) == targetKey }
            .takeIf { it >= 0 }
            ?: shelfIndex

        // 1. 先捕获带拖拽偏移的 launchA，再复位捕获静止居中槽位 slotDestination 供 B 底部归位
        val launchA = deckView.captureCenterFlightLaunchInfo(overlayRoot)
        if (!alreadyCommitted) {
            val allowed = onRequestCommitPlayback(batchIndex, songA)
            if (!allowed) return false
        }

        val oldArtworkB = if (hadRecord) turntableView.snapshotRecordArtwork() else (null to 0)
        val platterTarget = turntableView.getPlatterTargetInAncestor(overlayRoot)

        hintPill.isVisible = false
        deckView.setInteractionLocked(true)

        val slotDestination = if (sameBatchSwap) {
            deckView.resetDragImmediate()
            deckView.captureCenterFlightLaunchInfo(overlayRoot)
        } else {
            null
        }

        animationRunning = true
        pendingBatchSync = null
        pendingPlaybackSync = null

        val newBatchAfterCommit = if (sameBatchSwap && oldSongB != null) {
            swapSongsInList(fullBatchSongs, oldSongB, songA)
        } else {
            fullBatchSongs
        }
        val shelfAfterCommit = computeShelfSongs(newBatchAfterCommit, songA)
        fullBatchSongs = newBatchAfterCommit
        shelfSongs = shelfAfterCommit
        activeRoamSong = songA
        isPlayingNow = true

        if (hadRecord) {
            turntableView.beginEjectingRecord()
        } else {
            turntableView.beginIncomingRecordFlight()
        }

        if (!ValueAnimator.areAnimatorsEnabled() || launchA == null) {
            turntableView.onRecordLanded(launchA?.bitmap, launchA?.tint, targetKey)
            deckView.resetDragImmediate()
            deckView.setCenterSlotHiddenForFlight(false)
            deckView.setQueueState(
                newSongs = shelfAfterCommit,
                newPlayingIndex = -1,
                resetFocusToPlaying = true,
                focusIndex = shelfIndex.coerceIn(0, (shelfAfterCommit.size - 1).coerceAtLeast(0)),
            )
            finishAllAnimations()
            return true
        }

        if (sameBatchSwap && slotDestination != null) {
            runSameBatchSwapAnimation(
                songA = songA,
                launchA = launchA,
                slotDestination = slotDestination,
                oldArtworkB = oldArtworkB,
                platterTarget = platterTarget,
                shelfAfterSwap = shelfAfterCommit,
                focusIndex = shelfIndex.coerceIn(0, (shelfAfterCommit.size - 1).coerceAtLeast(0)),
            )
        } else {
            runIncomingAndShiftLeftAnimation(
                songA = songA,
                launchA = launchA,
                platterTarget = platterTarget,
                shelfIndex = shelfIndex,
                shelfAfterRemoval = shelfAfterCommit,
                ejectOldDiscOnly = hadRecord,
                oldArtworkB = oldArtworkB,
            )
        }
        return true
    }

    private fun runIncomingAndShiftLeftAnimation(
        songA: SongInfo,
        launchA: ClassicCoverCdDeckView.FlightLaunchInfo,
        platterTarget: RoamTurntableView.PlatterTarget,
        shelfIndex: Int,
        shelfAfterRemoval: List<SongInfo>,
        ejectOldDiscOnly: Boolean,
        oldArtworkB: Pair<android.graphics.Bitmap?, Int>,
    ) {
        var incomingDone = false
        var shiftDone = false
        var ejectDone = !ejectOldDiscOnly

        fun tryFinish() {
            if (incomingDone && shiftDone && ejectDone) {
                finishAllAnimations()
            }
        }

        deckView.playRemoveAndShiftLeft(
            removedIndex = shelfIndex,
            updatedSongs = shelfAfterRemoval,
            onFinished = {
                shiftDone = true
                tryFinish()
            },
        )

        if (ejectOldDiscOnly) {
            animateEjectUpOut(oldArtworkB, platterTarget) {
                ejectedDiscView.isVisible = false
                ejectedDiscView.clearArtwork()
                ejectDone = true
                tryFinish()
            }
        }

        animateIncomingFlight(launchA, platterTarget, songA) {
            incomingDone = true
            tryFinish()
        }
    }

    private fun runSameBatchSwapAnimation(
        songA: SongInfo,
        launchA: ClassicCoverCdDeckView.FlightLaunchInfo,
        slotDestination: ClassicCoverCdDeckView.FlightLaunchInfo,
        oldArtworkB: Pair<android.graphics.Bitmap?, Int>,
        platterTarget: RoamTurntableView.PlatterTarget,
        shelfAfterSwap: List<SongInfo>,
        focusIndex: Int,
    ) {
        var incomingDone = false
        var returnDone = false

        fun tryFinish() {
            if (incomingDone && returnDone) {
                deckView.setCenterSlotHiddenForFlight(false)
                finishAllAnimations()
            }
        }

        // 先切到交换后的选碟台并保持中心槽位隐藏（对应 B），等待 B 从手机底部滑入归位
        deckView.setQueueState(
            newSongs = shelfAfterSwap,
            newPlayingIndex = -1,
            resetFocusToPlaying = true,
            focusIndex = focusIndex,
        )
        deckView.setCenterSlotHiddenForFlight(true)

        // 并行 1：A 飞向唱机落盘
        animateIncomingFlight(launchA, platterTarget, songA) {
            incomingDone = true
            tryFinish()
        }

        // 并行 2：B 从唱机直飞手机顶部出屏，随后从手机底部滑回 A 原槽位
        animateEjectUpOut(oldArtworkB, platterTarget) {
            animateReturnFromBottom(platterTarget, slotDestination) {
                returnDone = true
                tryFinish()
            }
        }
    }

    private fun animateIncomingFlight(
        launchA: ClassicCoverCdDeckView.FlightLaunchInfo,
        target: RoamTurntableView.PlatterTarget,
        songA: SongInfo,
        onDone: () -> Unit,
    ) {
        flightAnimator?.cancel()
        val startSize = launchA.visualDiameterPx.coerceAtLeast(1f)
        val targetSize = target.diameterPx.coerceAtLeast(1f)
        val lp = (flyingDiscView.layoutParams as FrameLayout.LayoutParams).apply {
            width = startSize.roundToInt()
            height = startSize.roundToInt()
        }
        flyingDiscView.layoutParams = lp
        flyingDiscView.setDiscStyle(CompactDiscRenderer.DiscStyle.VINYL)
        flyingDiscView.bindArtwork(launchA.bitmap, launchA.tint)
        flyingDiscView.setOccluder(null)
        flyingDiscView.pivotX = startSize * 0.5f
        flyingDiscView.pivotY = startSize * 0.5f
        flyingDiscView.x = launchA.centerXInAncestor - startSize * 0.5f
        flyingDiscView.y = launchA.centerYInAncestor - startSize * 0.5f
        flyingDiscView.scaleX = 1f
        flyingDiscView.scaleY = 1f
        flyingDiscView.elevation = 16f * density
        flyingDiscView.isVisible = true

        val startX = launchA.centerXInAncestor
        val startY = launchA.centerYInAncestor
        val endX = target.centerXInAncestor
        val endY = target.centerYInAncestor
        val ctrlX = if (isVerticalDeck) (startX + endX) * 0.5f else (startX + endX) * 0.5f + 24f * density
        val ctrlY = if (isVerticalDeck) minOf(startY, endY) - 42f * density else minOf(startY, endY) - 36f * density
        val endScale = targetSize / startSize
        val targetKey = songIdentityKey(songA)

        flightAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = INCOMING_DURATION_MS
            interpolator = incomingInterpolator
            addUpdateListener { va ->
                val t = va.animatedValue as Float
                val inv = 1f - t
                val cx = inv * inv * startX + 2f * inv * t * ctrlX + t * t * endX
                val cy = inv * inv * startY + 2f * inv * t * ctrlY + t * t * endY
                val s = 1f + (endScale - 1f) * t
                flyingDiscView.x = cx - startSize * 0.5f
                flyingDiscView.y = cy - startSize * 0.5f
                flyingDiscView.scaleX = s
                flyingDiscView.scaleY = s
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (flightAnimator === animation) flightAnimator = null
                    flyingDiscView.isVisible = false
                    flyingDiscView.clearArtwork()
                    if (!cancelled) {
                        turntableView.onRecordLanded(launchA.bitmap, launchA.tint, targetKey)
                        onDone()
                    }
                }
            })
            start()
        }
    }

    private fun animateEjectUpOut(
        artwork: Pair<android.graphics.Bitmap?, Int>,
        platterTarget: RoamTurntableView.PlatterTarget,
        onDone: () -> Unit,
    ) {
        ejectAnimator?.cancel()
        val diameter = platterTarget.diameterPx.coerceAtLeast(1f)
        val radius = diameter * 0.5f
        val lp = (ejectedDiscView.layoutParams as FrameLayout.LayoutParams).apply {
            width = diameter.roundToInt()
            height = diameter.roundToInt()
        }
        ejectedDiscView.layoutParams = lp
        ejectedDiscView.setDiscStyle(CompactDiscRenderer.DiscStyle.VINYL)
        ejectedDiscView.bindArtwork(artwork.first, artwork.second)
        ejectedDiscView.setOccluder(null)
        ejectedDiscView.pivotX = radius
        ejectedDiscView.pivotY = radius
        ejectedDiscView.scaleX = 1f
        ejectedDiscView.scaleY = 1f
        ejectedDiscView.x = platterTarget.centerXInAncestor - radius
        ejectedDiscView.y = platterTarget.centerYInAncestor - radius
        ejectedDiscView.elevation = 0f
        ejectedDiscView.isVisible = true

        val startPos = if (isVerticalDeck) platterTarget.centerXInAncestor else platterTarget.centerYInAncestor
        val endPos = -radius - 32f * density
        ejectAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = EJECT_UP_DURATION_MS
            interpolator = ejectOutInterpolator
            addUpdateListener { va ->
                val p = va.animatedValue as Float
                val cur = startPos + (endPos - startPos) * p - radius
                if (isVerticalDeck) {
                    ejectedDiscView.x = cur
                } else {
                    ejectedDiscView.y = cur
                }
                ejectedDiscView.elevation = 14f * density * ((p - 0.12f) / 0.28f).coerceIn(0f, 1f)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (ejectAnimator === animation) ejectAnimator = null
                    if (!cancelled) {
                        ejectedDiscView.visibility = View.INVISIBLE
                        onDone()
                    }
                }
            })
            start()
        }
    }

    private fun animateReturnFromBottom(
        platterTarget: RoamTurntableView.PlatterTarget,
        destination: ClassicCoverCdDeckView.FlightLaunchInfo,
        onDone: () -> Unit,
    ) {
        ejectAnimator?.cancel()
        val diameter = platterTarget.diameterPx.coerceAtLeast(1f)
        val radius = diameter * 0.5f
        val targetScale = (destination.visualDiameterPx / diameter).coerceIn(0.4f, 1.4f)
        val startPos = if (isVerticalDeck) {
            overlayRoot.width + radius + 32f * density
        } else {
            overlayRoot.height + radius + 32f * density
        }
        val endPos = if (isVerticalDeck) destination.centerXInAncestor else destination.centerYInAncestor
        if (isVerticalDeck) {
            ejectedDiscView.x = startPos - radius
            ejectedDiscView.y = destination.centerYInAncestor - radius
        } else {
            ejectedDiscView.x = destination.centerXInAncestor - radius
            ejectedDiscView.y = startPos - radius
        }
        ejectedDiscView.scaleX = 1f
        ejectedDiscView.scaleY = 1f
        ejectedDiscView.elevation = 26f * density
        ejectedDiscView.isVisible = true

        ejectAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = RETURN_BOTTOM_DURATION_MS
            interpolator = ejectReturnInterpolator
            addUpdateListener { va ->
                val p = va.animatedValue as Float
                val s = 1f + (targetScale - 1f) * p
                ejectedDiscView.scaleX = s
                ejectedDiscView.scaleY = s
                val cur = startPos + (endPos - startPos) * p - radius
                if (isVerticalDeck) {
                    ejectedDiscView.x = cur
                } else {
                    ejectedDiscView.y = cur
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (ejectAnimator === animation) ejectAnimator = null
                    ejectedDiscView.isVisible = false
                    ejectedDiscView.clearArtwork()
                    if (!cancelled) {
                        onDone()
                    }
                }
            })
            start()
        }
    }

    private fun finishAllAnimations() {
        animationRunning = false
        deckView.setCenterSlotHiddenForFlight(false)
        deckView.setInteractionLocked(false)
        val batchSync = pendingBatchSync
        pendingBatchSync = null
        val playbackSync = pendingPlaybackSync
        pendingPlaybackSync = null
        if (batchSync != null) {
            applyBatchInternal(batchSync.first, batchSync.second)
        }
        if (playbackSync != null) {
            applyPlaybackStateInternal(playbackSync.first, playbackSync.second)
        }
    }

    private fun cancelRunningAnimations() {
        flightAnimator?.cancel()
        flightAnimator = null
        ejectAnimator?.cancel()
        ejectAnimator = null
        flyingDiscView.isVisible = false
        flyingDiscView.clearArtwork()
        ejectedDiscView.isVisible = false
        ejectedDiscView.clearArtwork()
        turntableView.cancelRecordFlight()
        if (animationRunning) {
            finishAllAnimations()
        }
    }

    private fun swapSongsInList(songs: List<SongInfo>, oldB: SongInfo, newA: SongInfo): List<SongInfo> {
        val keyB = songIdentityKey(oldB)
        val keyA = songIdentityKey(newA)
        val idxB = songs.indexOfFirst { songIdentityKey(it) == keyB }
        val idxA = songs.indexOfFirst { songIdentityKey(it) == keyA }
        if (idxB !in songs.indices || idxA !in songs.indices || idxB == idxA) return songs
        return songs.toMutableList().apply {
            val tmp = this[idxB]
            this[idxB] = this[idxA]
            this[idxA] = tmp
        }
    }

    private fun bindFocusInfo(song: SongInfo, index: Int, total: Int) {
        focusTitleView.text = song.name.ifBlank { "--" }
        focusArtistView.text = song.artist.ifBlank { "未知歌手" }
        SongSourceTagBinder.bind(
            tagView = focusSourceTagView,
            type = song.type,
            surface = SongSourceTagBinder.Surface.ON_DARK,
        )
        turntableView.setDeckCursorText(
            if (total > 0) "${(index + 1).coerceIn(1, total)}/$total" else "",
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupRefreshOrb(backdropSource: View?) {
        refreshOrb.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = (minOf(view.width, view.height) * 0.5f).coerceAtLeast(1f)
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }
        refreshOrb.clipToOutline = true
        refreshOrbGlass.apply {
            useBottomNavLiquidMaterial = true
            liquidGlassEnabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            frostedGlassEnabled = true
            forceDarkSurface = true
            featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
            edgeFeatherEnabled = false
            glassProgress = 1f
            setSurfaceColors(
                PmFloatingBottomNavView.ROAM_DARK_GLASS_TINT,
                PmFloatingBottomNavView.ROAM_DARK_FALLBACK_BG,
            )
            bindBackdropSource(backdropSource, refreshOrb)
        }
        val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        refreshOrb.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        v.animate().cancel()
                        v.animate().scaleX(0.91f).scaleY(0.91f).setDuration(140L).start()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        v.animate().cancel()
                        v.animate().scaleX(1f).scaleY(1f).setDuration(260L)
                            .setInterpolator(PmFloatingBottomNavView.MAC_DOCK_EASE).start()
                    }
                    val inside = event.x >= -slop && event.x <= v.width + slop &&
                        event.y >= -slop && event.y <= v.height + slop
                    if (inside) {
                        v.performHapticFeedback(
                            HapticFeedbackConstants.CLOCK_TICK,
                            HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                        )
                        if (ValueAnimator.areAnimatorsEnabled()) {
                            refreshOrbIcon.animate().cancel()
                            refreshOrbIcon.rotation = 0f
                            refreshOrbIcon.animate()
                                .rotation(360f)
                                .setDuration(520L)
                                .setInterpolator(PmFloatingBottomNavView.MAC_DOCK_EASE)
                                .start()
                        }
                        onRequestRefreshBatch()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        v.animate().cancel()
                        v.animate().scaleX(1f).scaleY(1f).setDuration(220L).start()
                    }
                    true
                }
                else -> false
            }
        }
    }

    fun release() {
        cancelRunningAnimations()
        refreshOrbIcon.animate().cancel()
        refreshOrbGlass.bindBackdropSource(null, null)
        deckView.release()
    }

    companion object {
        private const val INCOMING_DURATION_MS = 500L
        private const val EJECT_UP_DURATION_MS = 380L
        private const val RETURN_BOTTOM_DURATION_MS = 620L
    }
}
