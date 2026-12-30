package cn.partialy.pm.ui.home

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.doOnAttach
import androidx.core.view.isVisible
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import cn.partialy.pm.R
import cn.partialy.pm.activity.PlayerActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.HomeMiniPlayerBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.dialog.PlayerQueueBottomSheet
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.background.CoverFlowPaletteExtractor
import cn.partialy.pm.ui.widget.MiniPlayerAccentPalette
import cn.partialy.pm.ui.widget.MiniPlayerAppearanceConfig
import cn.partialy.pm.ui.widget.MiniPlayerBackdropMode
import cn.partialy.pm.ui.widget.MiniPlayerWaterPalette
import cn.partialy.pm.ui.widget.MiniPlayerWaterTintMode
import cn.partialy.pm.ui.widget.PlaybackButtonStateRenderer
import cn.partialy.pm.ui.widget.PmFeatheredGlassView
import cn.partialy.pm.ui.widget.PmFloatingBottomNavView
import cn.partialy.pm.ui.widget.PmGlassLightController
import cn.partialy.pm.ui.widget.PmLeftNavRailView
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.SongCoverUrl
import coil.dispose
import coil.load
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 全站共享 52dp 迷你播放器（黑胶封面、42dp 环形进度、500ms AVD 播放键、队列键、气泡水底盘）。
 */
class HomeMiniPlayerBinder internal constructor(
    private val activity: BaseActivity,
    private val mini: HomeMiniPlayerBinding,
    private val musicController: MusicController,
    transitionCompanionsProvider: () -> List<MiniPlayerPageTransition.CompanionTarget> = { emptyList() },
    bounceOnEnter: Boolean = true,
    private val restingTranslationYProvider: () -> Float = { activity.resources.getDimension(R.dimen.home_mini_player_overlap) },
    private val cardVisibleProvider: () -> Boolean = { true },
    private val floatingNavView: PmFloatingBottomNavView? = null,
    private val leftNavRailView: PmLeftNavRailView? = null,
    private val isLeftRailDockModeProvider: () -> Boolean = { false },
    private val onCoverDockToggleClick: (() -> Unit)? = null,
    private val onUserInteraction: (() -> Unit)? = null,
    private val onCollapseClick: (() -> Unit)? = null,
    private val loveManager: cn.partialy.pm.utils.loveUtil.LoveManager? = null,
    private val onMoreSongClick: ((SongInfo) -> Unit)? = null,
) {
    constructor(
        activity: BaseActivity,
        mini: HomeMiniPlayerBinding,
        musicController: MusicController,
    ) : this(activity, mini, musicController, { emptyList() }, true)

    private val pageTransition = activity.bindMiniPlayerPage(
        card = mini.miniPlayerCard,
        companionsProvider = transitionCompanionsProvider,
        bounceOnEnter = bounceOnEnter,
        cardRestingYProvider = restingTranslationYProvider,
        cardVisibleProvider = cardVisibleProvider,
    )
    private val density = activity.resources.displayMetrics.density

    private val isWideTabletBar: Boolean
        get() = mini.miniPlayerPlayModeButton != null
    private var currentLoveState: Boolean = false

    private val localMediaCovers = cn.partialy.pm.localmedia.LocalMediaCoverRepository.from(activity)
    private val coverMotion = MiniPlayerCoverMotion(mini.miniPlayerCover)
    private val playbackButtonStateRenderer = PlaybackButtonStateRenderer(
        imageView = mini.miniPlayerPlayButton,
        animated = true,
        bufferingStyle = PlaybackButtonStateRenderer.BufferingStyle.EXTERNAL_RING,
    )
    private val playPressFeedback = MiniPlayerPressFeedback.attach(
        touchTarget = mini.miniPlayerPlayHost,
        visualTarget = mini.miniPlayerPlayVisual,
        pressedScale = 0.88f,
        pressedAlpha = 0.85f,
    )
    private val queuePressFeedback = MiniPlayerPressFeedback.attach(
        touchTarget = mini.miniPlayerQueueHost,
        visualTarget = mini.miniPlayerQueueButton,
        pressedScale = 0.88f,
        pressedAlpha = 0.80f,
    )
    private val cardPressFeedback = MiniPlayerPressFeedback.attach(
        touchTarget = mini.miniPlayerCard,
        visualTarget = mini.miniPlayerCard,
        pressedScale = 0.972f,
        pressedAlpha = 1f,
        applyAlpha = false,
        downStiffness = 720f,
    )
    private val vinylPressFeedback = MiniPlayerPressFeedback.attach(
        touchTarget = mini.miniPlayerVinylHost,
        visualTarget = mini.miniPlayerCard,
        pressedScale = 0.972f,
        pressedAlpha = 1f,
        applyAlpha = false,
        downStiffness = 720f,
    )
    private val paletteExtractor = CoverFlowPaletteExtractor()

    private var appearanceConfig = SettingsPrefs.getMiniPlayerAppearanceConfig(activity)
    private var currentCoverPalette: MiniPlayerAccentPalette? = null
    private var coverPaletteGeneration = 0L
    private var coverReadJob: Job? = null
    private var coverPaletteJob: Job? = null
    private var observeJob: Job? = null
    private var queueSheetDialog: BottomSheetDialog? = null

    private var lastSongKey: String? = null
    private var hostResumed: Boolean = false
    private var embeddedPlayerOccluded: Boolean = activity.isEmbeddedPlayerOccluded()
    private val isHostEffectivelyActive: Boolean
        get() = hostResumed && !embeddedPlayerOccluded
    private val embeddedOcclusionListener: (Boolean) -> Unit = ::setEmbeddedPlayerOccluded
    private var viewVisible: Boolean = mini.miniPlayerCard.isShown
    private var liquidLightRegistered: Boolean = false
    private val liquidLightListener = PmGlassLightController.Listener { lx, ly ->
        if (isMiniSensorHighlightActive()) {
            mini.miniPlayerGlassView.updateLiquidLightDirection(lx, ly)
        }
    }

    private var observedOwner: LifecycleOwner? = null
    private val hostLifecycleObserver = object : DefaultLifecycleObserver {
        override fun onResume(owner: LifecycleOwner) {
            hostResumed = true
            floatingNavView?.setHostActive(isHostEffectivelyActive)
            leftNavRailView?.setHostActive(isHostEffectivelyActive)
            applyMiniPlayerAppearance()
            syncPlaybackButtonState(animateAllowed = false)
            syncPlayModeIcon()
            syncAnimationActive()
            if (isHostEffectivelyActive) {
                reconcileCoverMotion()
            }
        }

        override fun onPause(owner: LifecycleOwner) {
            hostResumed = false
            floatingNavView?.setHostActive(false)
            leftNavRailView?.setHostActive(false)
            syncLiquidLightSensor()
            syncAnimationActive()
            playbackButtonStateRenderer.stopAnimationsAndResetCache()
            playPressFeedback.resetImmediate()
            queuePressFeedback.resetImmediate()
            cardPressFeedback.resetImmediate()
            vinylPressFeedback.resetImmediate()
        }

        override fun onStop(owner: LifecycleOwner) {
            coverReadJob?.cancel()
            coverReadJob = null
            coverPaletteJob?.cancel()
            coverPaletteJob = null
        }
    }

    init {
        mini.miniPlayerVinylHost.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.width > 0 && v.height > 0) {
                val originX = v.left + v.width * 0.5f + (v.parent as? View)?.left.let { it ?: 0 }
                val originY = v.top + v.height * 0.5f + (v.parent as? View)?.top.let { it ?: 0 }
                mini.miniPlayerWaterView.setAutoRippleOrigin(originX, originY)
            }
        }
        mini.miniPlayerCard.onVisibilityAggregatedListener = { visible ->
            viewVisible = visible
            syncLiquidLightSensor()
            syncAnimationActive()
            if (visible) {
                reconcileCoverMotion()
            }
        }
        mini.miniPlayerWaterView.onPaletteInterpolated = { palette ->
            if (appearanceConfig.backdropMode.isWaterEnabled) {
                applyAccentPalette(palette)
            }
        }
        activity.addEmbeddedPlayerOcclusionListener(embeddedOcclusionListener)
        applyMiniPlayerAppearance()
        if (!mini.miniPlayerCard.isAttachedToWindow) {
            mini.miniPlayerCard.doOnAttach {
                applyMiniPlayerAppearance()
                syncAnimationActive()
            }
        }
    }

    fun setupClicks() {
        mini.miniPlayerLoveButton?.isVisible = loveManager != null
        mini.miniPlayerMoreButton?.isVisible = onMoreSongClick != null
        mini.miniPlayerVinylHost.setOnClickListener {
            if (!pageTransition.acceptsClicks) return@setOnClickListener
            if (isLeftRailDockModeProvider()) {
                onCoverDockToggleClick?.invoke()
            } else {
                launchPlayerFromMini()
            }
        }
        mini.miniPlayerCard.setOnClickListener {
            if (!pageTransition.acceptsClicks) return@setOnClickListener
            if (isLeftRailDockModeProvider() && mini.miniPlayerCard.visibleWidthPx() <= mini.miniPlayerCard.height + 4) {
                onCoverDockToggleClick?.invoke()
                return@setOnClickListener
            }
            launchPlayerFromMini()
        }
        mini.miniPlayerPlayHost.setOnClickListener {
            if (!pageTransition.acceptsClicks) return@setOnClickListener
            onUserInteraction?.invoke()
            if (appearanceConfig.backdropMode.isWaterEnabled) {
                mini.miniPlayerWaterView.triggerRippleAtViewCenter(mini.miniPlayerPlayHost)
            }
            activity.lifecycleScope.launch {
                if (musicController.currentSong.value == null) {
                    PmMessage.warning(activity, R.string.home_no_playable_song)
                    return@launch
                }
                musicController.togglePlayPause()
            }
        }
        mini.miniPlayerQueueHost.setOnClickListener {
            if (!pageTransition.acceptsClicks) return@setOnClickListener
            onUserInteraction?.invoke()
            if (appearanceConfig.backdropMode.isWaterEnabled) {
                mini.miniPlayerWaterView.triggerRippleAtViewCenter(mini.miniPlayerQueueHost)
            }
            openQueueBottomSheet()
        }
        mini.miniPlayerCollapseHost.setOnClickListener {
            if (!pageTransition.acceptsClicks) return@setOnClickListener
            onCollapseClick?.invoke()
        }
        mini.miniPlayerPrevButton?.setOnClickListener {
            if (!pageTransition.acceptsClicks) return@setOnClickListener
            if (musicController.currentSong.value == null) {
                PmMessage.warning(activity, R.string.home_no_playable_song)
                return@setOnClickListener
            }
            musicController.previous(auto = false)
        }
        mini.miniPlayerNextButton?.setOnClickListener {
            if (!pageTransition.acceptsClicks) return@setOnClickListener
            if (musicController.currentSong.value == null) {
                PmMessage.warning(activity, R.string.home_no_playable_song)
                return@setOnClickListener
            }
            musicController.next(auto = false)
        }
        mini.miniPlayerPlayModeButton?.setOnClickListener {
            if (!pageTransition.acceptsClicks) return@setOnClickListener
            val mode = musicController.togglePlayMode()
            renderPlayModeIcon(mode)
            val label = when (mode) {
                SettingsPrefs.PlayMode.Order -> "顺序播放"
                SettingsPrefs.PlayMode.Shuffle -> "随机播放"
                SettingsPrefs.PlayMode.Single -> "单曲循环"
            }
            PmMessage.info(activity, "播放模式：$label")
        }
        mini.miniPlayerLoveButton?.setOnClickListener {
            if (!pageTransition.acceptsClicks) return@setOnClickListener
            val song = musicController.currentSong.value ?: run {
                PmMessage.warning(activity, R.string.home_no_playable_song)
                return@setOnClickListener
            }
            val manager = loveManager ?: return@setOnClickListener
            if (!MusicSourceRuntime.can(song.type, MusicCapability.FAVORITE)) {
                PmMessage.warning(activity, R.string.share_detail_favorite_unavailable)
                return@setOnClickListener
            }
            val liked = manager.toggleLikeStatus(song)
            renderLoveIcon(liked)
            PmMessage.success(activity, if (liked) "已加入我的收藏" else "已取消收藏")
        }
        mini.miniPlayerMoreButton?.setOnClickListener {
            if (!pageTransition.acceptsClicks) return@setOnClickListener
            val song = musicController.currentSong.value ?: run {
                PmMessage.warning(activity, R.string.home_no_playable_song)
                return@setOnClickListener
            }
            onMoreSongClick?.invoke(song)
        }
        syncPlayModeIcon()
    }

    fun startObserving(owner: LifecycleOwner) {
        observeJob?.cancel()
        observedOwner?.lifecycle?.removeObserver(hostLifecycleObserver)
        observedOwner = owner
        owner.lifecycle.addObserver(hostLifecycleObserver)

        observeJob = owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(musicController.currentSong,localMediaCovers.versions) { song, versions ->
                        song to (song?.takeIf { it.type == SongType.LOCAL }?.let { versions[it.id] } ?: 0L)
                    }.distinctUntilChanged().collect { (song, _) ->
                        handleSongChanged(song)
                    }
                }
                if (loveManager != null && mini.miniPlayerLoveButton != null) {
                    launch {
                        loveManager.loveListFlow.collect {
                            syncLoveButtonForCurrentSong(musicController.currentSong.value)
                        }
                    }
                }
                launch {
                    combine(
                        musicController.playbackState,
                        musicController.isPlaying,
                        musicController.playWhenReadyFlow,
                    ) { playbackState, isPlaying, playWhenReady ->
                        Triple(playbackState, isPlaying, playWhenReady)
                    }.collect { (playbackState, isPlaying, playWhenReady) ->
                        playbackButtonStateRenderer.render(
                            playbackState = playbackState,
                            isPlaying = isPlaying,
                            playWhenReady = playWhenReady,
                            animateAllowed = isHostEffectivelyActive && viewVisible,
                        )
                        updatePlayButtonContentDescription(playbackState, isPlaying, playWhenReady)
                        mini.miniPlayerWaterView.setPlaybackState(
                            playing = isPlaying,
                            buffering = playbackState == Player.STATE_BUFFERING,
                            playWhenReady = playWhenReady,
                        )
                        mini.miniPlayerProgressRing.setPlaybackSnapshot(
                            snapshot = musicController.playbackClockSnapshot.value,
                            playbackState = playbackState,
                            playWhenReady = playWhenReady,
                        )
                        mini.miniPlayerCoverProgressRing.setPlaybackSnapshot(
                            snapshot = musicController.playbackClockSnapshot.value,
                            playbackState = playbackState,
                            playWhenReady = playWhenReady,
                        )
                        floatingNavView?.updatePlaybackState(
                            songKey = lastSongKey,
                            isPlaying = isPlaying,
                            playbackState = playbackState,
                            playWhenReady = playWhenReady,
                            snapshot = musicController.playbackClockSnapshot.value,
                        )
                        reconcileCoverMotion()
                    }
                }
                launch {
                    musicController.playbackClockSnapshot.collect { snapshot ->
                        mini.miniPlayerProgressRing.setPlaybackSnapshot(
                            snapshot = snapshot,
                            playbackState = musicController.playbackState.value,
                            playWhenReady = musicController.playWhenReadyFlow.value,
                        )
                        mini.miniPlayerCoverProgressRing.setPlaybackSnapshot(
                            snapshot = snapshot,
                            playbackState = musicController.playbackState.value,
                            playWhenReady = musicController.playWhenReadyFlow.value,
                        )
                        floatingNavView?.updatePlaybackClock(snapshot)
                    }
                }
            }
        }
    }

    fun onDestroy() {
        activity.removeEmbeddedPlayerOcclusionListener(embeddedOcclusionListener)
        observeJob?.cancel()
        observeJob = null
        observedOwner?.lifecycle?.removeObserver(hostLifecycleObserver)
        observedOwner = null
        coverReadJob?.cancel()
        coverReadJob = null
        coverPaletteJob?.cancel()
        coverPaletteJob = null
        queueSheetDialog?.dismiss()
        queueSheetDialog = null
        mini.miniPlayerCard.onTouchDownListener = null
        mini.miniPlayerCard.onVisibilityAggregatedListener = null
        if (liquidLightRegistered) {
            liquidLightRegistered = false
            PmGlassLightController.unregister(liquidLightListener)
        }
        mini.miniPlayerGlassView.bindBackdropSource(null, null)
        mini.miniPlayerCover.dispose()
        mini.miniPlayerCollapseRing.cancelCountdown()
        mini.miniPlayerCoverCountdownRing.cancelCountdown()
        coverMotion.release()
        playPressFeedback.release()
        queuePressFeedback.release()
        cardPressFeedback.release()
        vinylPressFeedback.release()
        playbackButtonStateRenderer.release()
        mini.miniPlayerProgressRing.release()
        mini.miniPlayerCoverProgressRing.release()
        mini.miniPlayerWaterView.release()
        floatingNavView?.release()
        leftNavRailView?.release()
    }

    private fun openQueueBottomSheet() {
        if (queueSheetDialog?.isShowing == true) return
        PmImeActions.hide(activity, clearFocus = true)
        val dialog = PlayerQueueBottomSheet.show(
            activity = activity,
            musicController = musicController,
            loveManager = activity.loveManager,
            listenTogetherManager = activity.baseListenTogetherManager,
        )
        queueSheetDialog = dialog
        dialog.setOnDismissListener(null)
        // 使用 LifecycleOwner 或直接监听已由 PlayerQueueBottomSheet 内部处理；补充清理引用
        activity.lifecycleScope.launch {
            while (dialog.isShowing) {
                kotlinx.coroutines.delay(250L)
            }
            if (queueSheetDialog === dialog) {
                queueSheetDialog = null
            }
        }
    }

    private fun launchPlayerFromMini() {
        activity.openEmbeddedPlayer(sourceAnchor = mini.miniPlayerCard)
        PmImeActions.hide(activity, clearFocus = true)
    }

    private fun handleSongChanged(song: SongInfo?) {
        val nextKey = song?.let(::songIdentityKey)
        val isNewTrack = nextKey != lastSongKey
        lastSongKey = nextKey

        if (song == null) {
            coverReadJob?.cancel()
            coverReadJob = null
            coverPaletteJob?.cancel()
            coverPaletteJob = null
            currentCoverPalette = null
            mini.miniPlayerSongTitle.text = activity.getString(R.string.home_mini_player_hint)
            mini.miniPlayerSongArtist?.apply {
                text = ""
                visibility = View.GONE
            }
            if (currentLoveState) renderLoveIcon(false)
            mini.miniPlayerCover.load(R.drawable.default_music_cover)
            floatingNavView?.clearCoverArtwork()
            syncWaterTargetPalette(animate = true)
            reconcileCoverMotion()
            return
        }

        if (isWideTabletBar) {
            mini.miniPlayerSongTitle.text = song.name
            mini.miniPlayerSongArtist?.apply {
                text = song.artist
                visibility = if (song.artist.isBlank()) View.GONE else View.VISIBLE
            }
            syncLoveButtonForCurrentSong(song)
        } else {
            mini.miniPlayerSongTitle.text = buildSongArtistText(song.name, song.artist)
        }

        if (isNewTrack) {
            coverReadJob?.cancel()
            coverReadJob = null
            coverPaletteJob?.cancel()
            coverPaletteJob = null
            currentCoverPalette = null
            coverPaletteGeneration++
        }

        if (song.type == SongType.LOCAL) {
            coverReadJob?.cancel()
            val version = localMediaCovers.version(song.id)
            val data = song.embeddedCoverArt ?: SongCoverUrl.buildLocalCoverUrl(song.id, version)
            loadCover(
                data = data,
                keepPrevious = !isNewTrack,
                songKey = nextKey,
                generation = coverPaletteGeneration,
            )
        } else {
            loadCover(
                data = SongCoverUrl.getSongCoverData(song, SongCoverUrl.SIZE_SMALL),
                keepPrevious = false,
                songKey = nextKey,
                generation = coverPaletteGeneration,
            )
        }

        // 无缝切歌可能不重新发出播放状态事件，主动同步旋转与流光
        reconcileCoverMotion()
    }

    private fun loadCover(
        data: Any?,
        keepPrevious: Boolean,
        songKey: String?,
        generation: Long,
    ) {
        floatingNavView?.updateCoverArtwork(data, keepPrevious)
        val previous = mini.miniPlayerCover.drawable.takeIf { keepPrevious }
        mini.miniPlayerCover.load(data) {
            if (previous != null) placeholder(previous) else placeholder(R.drawable.default_music_cover)
            error(R.drawable.default_music_cover)
            fallback(R.drawable.default_music_cover)
            listener(
                onSuccess = { _, result ->
                    extractCoverPaletteIfNeeded(result.drawable, songKey, generation)
                },
                onError = { _, _ ->
                    if (generation == coverPaletteGeneration) {
                        currentCoverPalette = null
                        syncWaterTargetPalette(animate = true)
                    }
                },
            )
        }
    }

    private fun extractCoverPaletteIfNeeded(
        drawable: Drawable,
        songKey: String?,
        generation: Long,
    ) {
        if (!appearanceConfig.backdropMode.isWaterEnabled ||
            appearanceConfig.tintMode != MiniPlayerWaterTintMode.FOLLOW_COVER
        ) {
            return
        }
        coverPaletteJob?.cancel()
        coverPaletteJob = activity.lifecycleScope.launch {
            val colors = paletteExtractor.extractColors(drawable)
            if (generation != coverPaletteGeneration || lastSongKey != songKey) return@launch
            currentCoverPalette = colors.firstOrNull()?.let { primary ->
                MiniPlayerWaterPalette.deriveFromPrimary(primary)
            }
            syncWaterTargetPalette(animate = true)
        }
    }

    fun refreshAppearance() {
        applyMiniPlayerAppearance()
    }

    private fun isMiniSensorHighlightActive(): Boolean {
        if (!appearanceConfig.backdropMode.isFollowBottomNav) return false
        val navEffect = SettingsPrefs.getBottomNavEffect(activity)
        return navEffect == SettingsPrefs.BottomNavEffect.Frosted ||
            (navEffect == SettingsPrefs.BottomNavEffect.LiquidGlass &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
    }

    fun setEmbeddedPlayerOccluded(occluded: Boolean) {
        if (embeddedPlayerOccluded == occluded) return
        embeddedPlayerOccluded = occluded
        floatingNavView?.setHostActive(isHostEffectivelyActive)
        leftNavRailView?.setHostActive(isHostEffectivelyActive)
        mini.miniPlayerGlassView.setBackdropRecordingPaused(occluded)
        syncLiquidLightSensor()
        syncAnimationActive()
        if (occluded) {
            playbackButtonStateRenderer.stopAnimationsAndResetCache()
        } else if (hostResumed) {
            syncPlaybackButtonState(animateAllowed = false)
            reconcileCoverMotion()
        }
    }

    private fun syncLiquidLightSensor() {
        val shouldListen = isHostEffectivelyActive &&
            viewVisible &&
            isMiniSensorHighlightActive() &&
            SettingsPrefs.isBottomNavLiquidSensorHighlightEnabled(activity)
        if (shouldListen) {
            if (!liquidLightRegistered) {
                liquidLightRegistered = true
                PmGlassLightController.register(
                    context = activity,
                    listener = liquidLightListener,
                    displayRotationProvider = { mini.miniPlayerCard.display?.rotation ?: Surface.ROTATION_0 },
                )
            }
        } else {
            if (liquidLightRegistered) {
                liquidLightRegistered = false
                PmGlassLightController.unregister(liquidLightListener)
            }
            mini.miniPlayerGlassView.updateLiquidLightDirection(
                PmGlassLightController.DEFAULT_X,
                PmGlassLightController.DEFAULT_Y,
            )
        }
    }

    private fun applyMiniPlayerAppearance() {
        appearanceConfig = SettingsPrefs.getMiniPlayerAppearanceConfig(activity)
        val mode = appearanceConfig.backdropMode
        val navEffect = SettingsPrefs.getBottomNavEffect(activity)
        val glass = mini.miniPlayerGlassView
        val water = mini.miniPlayerWaterView
        val card = mini.miniPlayerCard

        val useLiquid = mode.isFollowBottomNav &&
            navEffect == SettingsPrefs.BottomNavEffect.LiquidGlass &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val useFollowFrosted = mode.isFollowBottomNav &&
            (navEffect == SettingsPrefs.BottomNavEffect.Frosted ||
                (navEffect == SettingsPrefs.BottomNavEffect.LiquidGlass &&
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU))
        val useWater = mode.isWaterEnabled
        glass.frostedLensTintOverride = if (isWideTabletBar && useFollowFrosted) {
            ContextCompat.getColor(activity, R.color.home_mini_player_tablet_frosted_tint)
        } else {
            null
        }

        when {
            useLiquid -> {
                card.setCardBackgroundColor(Color.TRANSPARENT)
                card.cardElevation = 0f
                card.useLiquidShadowInset = true
                card.foreground = null
                glass.featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
                glass.edgeFeatherEnabled = false
                glass.useBottomNavLiquidMaterial = true
                glass.liquidGlassEnabled = true
                glass.frostedLensEnabled = false
                glass.frostedLensChromeEnabled = true
                glass.frostedGlassEnabled = true
                glass.setSurfaceColors(
                    tintColor = ContextCompat.getColor(activity, R.color.floating_nav_glass_surface),
                    fallbackColor = ContextCompat.getColor(activity, R.color.floating_nav_solid_surface),
                )
                glass.glassProgress = 1f
                glass.visibility = View.VISIBLE
                val (source, excludeBranch) = findBackdropSourceAndExclude(card)
                glass.bindBackdropSource(source, excludeBranch)
                glass.notifyBackdropChanged()
            }
            useFollowFrosted -> {
                card.setCardBackgroundColor(Color.TRANSPARENT)
                card.cardElevation = 0f
                card.useLiquidShadowInset = false
                card.foreground = null
                glass.featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
                glass.edgeFeatherEnabled = false
                glass.useBottomNavLiquidMaterial = false
                glass.liquidGlassEnabled = false
                glass.frostedLensEnabled = true
                glass.frostedLensChromeEnabled = true
                glass.frostedGlassEnabled = true
                glass.setSurfaceColors(
                    tintColor = ContextCompat.getColor(activity, R.color.floating_nav_glass_surface),
                    fallbackColor = ContextCompat.getColor(activity, R.color.floating_nav_solid_surface),
                )
                glass.glassProgress = 1f
                glass.visibility = View.VISIBLE
                val (source, excludeBranch) = findBackdropSourceAndExclude(card)
                glass.bindBackdropSource(source, excludeBranch)
                glass.notifyBackdropChanged()
            }
            useWater -> {
                card.setCardBackgroundColor(Color.TRANSPARENT)
                card.cardElevation = 0f
                card.useLiquidShadowInset = false
                card.foreground = ContextCompat.getDrawable(activity, R.drawable.bg_mini_player_water_stroke)?.mutate()
                glass.featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
                glass.edgeFeatherEnabled = false
                glass.useBottomNavLiquidMaterial = false
                glass.liquidGlassEnabled = false
                glass.frostedLensEnabled = true
                glass.frostedLensChromeEnabled = false
                glass.frostedGlassEnabled = true
                glass.setSurfaceColors(
                    tintColor = ContextCompat.getColor(activity, R.color.mini_player_water_glass_surface),
                    fallbackColor = ContextCompat.getColor(activity, R.color.home_mini_player_bg),
                )
                glass.glassProgress = 1f
                glass.visibility = View.VISIBLE
                val (source, excludeBranch) = findBackdropSourceAndExclude(card)
                glass.bindBackdropSource(source, excludeBranch)
                glass.notifyBackdropChanged()
            }
            else -> {
                glass.useBottomNavLiquidMaterial = false
                glass.liquidGlassEnabled = false
                glass.frostedLensEnabled = false
                glass.frostedLensChromeEnabled = true
                glass.bindBackdropSource(null, null)
                glass.glassProgress = 0f
                glass.visibility = View.GONE
                card.setCardBackgroundColor(ContextCompat.getColor(activity, R.color.home_mini_player_bg))
                card.cardElevation = 0f
                card.useLiquidShadowInset = false
                card.foreground = null
            }
        }

        water.drawSolidFallbackBackground = false
        if (useWater) {
            water.applyConfig(appearanceConfig)
            water.setPlaybackState(
                playing = musicController.isPlaying.value,
                buffering = musicController.playbackState.value == Player.STATE_BUFFERING,
                playWhenReady = musicController.playWhenReadyFlow.value,
            )
            if (appearanceConfig.tintMode == MiniPlayerWaterTintMode.FOLLOW_COVER && currentCoverPalette == null) {
                mini.miniPlayerCover.drawable?.let { drawable ->
                    extractCoverPaletteIfNeeded(drawable, lastSongKey, coverPaletteGeneration)
                }
            }
            syncWaterTargetPalette(animate = false)
        } else {
            water.applyConfig(appearanceConfig)
            applyAccentPalette(MiniPlayerWaterPalette.DEFAULT_BRAND)
        }
        syncLiquidLightSensor()
    }

    private fun syncWaterTargetPalette(animate: Boolean) {
        if (!appearanceConfig.backdropMode.isWaterEnabled) return
        val target = when (appearanceConfig.tintMode) {
            MiniPlayerWaterTintMode.FOLLOW_COVER -> currentCoverPalette ?: MiniPlayerWaterPalette.ICE_BLUE
            else -> MiniPlayerWaterPalette.resolveStatic(appearanceConfig)
        }
        mini.miniPlayerWaterView.setTargetPalette(target, animate = animate)
        if (!animate) {
            applyAccentPalette(target)
        }
    }

    private fun applyAccentPalette(palette: MiniPlayerAccentPalette) {
        val isNight = isNightTheme()
        mini.miniPlayerProgressRing.setAccentColors(
            primary = palette.primary,
            light = palette.light,
            head = palette.ringHead,
            isNightMode = isNight,
        )
        mini.miniPlayerCoverProgressRing.setAccentColors(
            primary = palette.primary,
            light = palette.light,
            head = palette.ringHead,
            isNightMode = isNight,
        )
        mini.miniPlayerCollapseRing.setAccentColors(
            primary = palette.primary,
            light = palette.light,
            isNightMode = isNight,
        )
        mini.miniPlayerCoverCountdownRing.setAccentColors(
            primary = palette.primary,
            light = palette.light,
            isNightMode = isNight,
        )
        floatingNavView?.applyAccentColors(
            primary = palette.primary,
            light = palette.light,
            head = palette.ringHead,
        )
        if (!isWideTabletBar) {
            (mini.miniPlayerPlayButton.background.mutate() as? GradientDrawable)?.setColor(palette.buttonPrimary)
            mini.miniPlayerPlayButton.imageTintList = ColorStateList.valueOf(Color.WHITE)

            val queueBgColor = if (isNight) {
                0x1AFFFFFF
            } else {
                ColorUtils.setAlphaComponent(palette.primary, 28)
            }
            val queueIconColor = if (isNight) {
                ColorUtils.blendARGB(palette.light, Color.WHITE, 0.72f)
            } else {
                palette.primary
            }
            (mini.miniPlayerQueueButton.background.mutate() as? GradientDrawable)?.setColor(queueBgColor)
            mini.miniPlayerQueueButton.imageTintList = ColorStateList.valueOf(queueIconColor)
        }

        if (appearanceConfig.backdropMode.isWaterEnabled) {
            val strokeColor = if (isNight) {
                ColorUtils.setAlphaComponent(palette.light, 56)
            } else {
                ColorUtils.setAlphaComponent(palette.primary, 41)
            }
            val strokePx = (1f * density).roundToInt().coerceAtLeast(1)
            (mini.miniPlayerCard.foreground as? GradientDrawable)?.setStroke(strokePx, strokeColor)
        }
    }

    private fun syncPlaybackButtonState(animateAllowed: Boolean) {
        val playbackState = musicController.playbackState.value
        val isPlaying = musicController.isPlaying.value
        val playWhenReady = musicController.playWhenReadyFlow.value
        playbackButtonStateRenderer.render(
            playbackState = playbackState,
            isPlaying = isPlaying,
            playWhenReady = playWhenReady,
            animateAllowed = animateAllowed,
        )
        updatePlayButtonContentDescription(playbackState, isPlaying, playWhenReady)
    }

    private fun updatePlayButtonContentDescription(
        playbackState: Int,
        isPlaying: Boolean,
        playWhenReady: Boolean,
    ) {
        val descRes = when {
            playbackState == Player.STATE_BUFFERING && playWhenReady -> R.string.mini_player_action_buffering
            playbackState == Player.STATE_BUFFERING -> R.string.mini_player_action_play
            isPlaying -> R.string.mini_player_action_pause
            else -> R.string.mini_player_action_play
        }
        mini.miniPlayerPlayHost.contentDescription = activity.getString(descRes)
    }

    private fun reconcileCoverMotion() {
        if (!isWideTabletBar) {
            coverMotion.reconcile(
                songKey = lastSongKey,
                isPlaying = musicController.isPlaying.value,
            )
        }
        floatingNavView?.updatePlaybackState(
            songKey = lastSongKey,
            isPlaying = musicController.isPlaying.value,
            playbackState = musicController.playbackState.value,
            playWhenReady = musicController.playWhenReadyFlow.value,
            snapshot = musicController.playbackClockSnapshot.value,
        )
    }

    private fun syncAnimationActive() {
        val active = isHostEffectivelyActive && viewVisible
        coverMotion.setActive(active && !isWideTabletBar)
        mini.miniPlayerProgressRing.setActive(active && !isWideTabletBar)
        mini.miniPlayerCoverProgressRing.setActive(active && isLeftRailDockModeProvider())
        mini.miniPlayerWaterView.setActive(active)
    }

    private fun syncPlayModeIcon() {
        if (mini.miniPlayerPlayModeButton == null) return
        renderPlayModeIcon(musicController.getPlayMode())
    }

    private fun renderPlayModeIcon(mode: SettingsPrefs.PlayMode) {
        val btn = mini.miniPlayerPlayModeButton ?: return
        val iconRes = when (mode) {
            SettingsPrefs.PlayMode.Order -> R.drawable.ic_repeat_24
            SettingsPrefs.PlayMode.Shuffle -> R.drawable.ic_shuffle_24
            SettingsPrefs.PlayMode.Single -> R.drawable.ic_repeat_one_24
        }
        btn.setImageResource(iconRes)
    }

    private fun syncLoveButtonForCurrentSong(song: SongInfo?) {
        val manager = loveManager ?: return
        val liked = song != null && manager.isSongInLoveList(song)
        if (currentLoveState != liked) renderLoveIcon(liked)
    }

    private fun renderLoveIcon(liked: Boolean) {
        currentLoveState = liked
        val btn = mini.miniPlayerLoveButton ?: return
        btn.setImageResource(if (liked) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24)
        val color = if (liked) {
            Color.parseColor("#F43F5E")
        } else {
            ContextCompat.getColor(activity, R.color.home_mini_player_subtitle)
        }
        btn.imageTintList = ColorStateList.valueOf(color)
    }

    private fun findBackdropSourceAndExclude(card: View): Pair<View?, View?> {
        var branch: View = card
        var parent = card.parent as? ViewGroup
        // 跳过仅包裹 miniPlayerCard 的单子层（如 miniPlayerHost），找到真实含背景兄弟内容的根容器。
        while (parent != null && parent.childCount <= 1) {
            branch = parent
            parent = parent.parent as? ViewGroup
        }
        return parent to branch
    }

    private fun isNightTheme(): Boolean {
        val uiMode = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return uiMode == Configuration.UI_MODE_NIGHT_YES
    }

    private fun buildSongArtistText(songName: String, artistName: String): CharSequence {
        val separator = " - "
        val text = "$songName$separator$artistName"
        val titleColor = ContextCompat.getColor(activity, R.color.home_mini_player_title)
        val subtitleColor = ContextCompat.getColor(activity, R.color.home_mini_player_subtitle)

        return SpannableStringBuilder(text).apply {
            setSpan(ForegroundColorSpan(titleColor), 0, songName.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(StyleSpan(Typeface.BOLD), 0, songName.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(
                ForegroundColorSpan(subtitleColor),
                songName.length + separator.length,
                text.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }
}
