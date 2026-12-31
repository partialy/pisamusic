package cn.partialy.pm.ui.player

import android.animation.ValueAnimator
import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.R
import cn.partialy.pm.activity.PlayerThemeFragment
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.listen.toSongInfo
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.cdswitcher.ClassicCoverCdSwitcherController
import cn.partialy.pm.ui.player.controller.PlayerControlsController
import cn.partialy.pm.ui.player.controller.PlayerLandscapeImmersiveController
import cn.partialy.pm.ui.player.controller.PlayerListenTogetherController
import cn.partialy.pm.ui.player.controller.PlayerLyricsController
import cn.partialy.pm.ui.player.controller.PlayerQueueSheetController
import cn.partialy.pm.ui.player.controller.ProgressVisualObserver
import cn.partialy.pm.ui.player.controller.ProgressVisualState
import cn.partialy.pm.ui.player.theme.engine.PlayerThemeController
import cn.partialy.pm.ui.player.theme.settings.PlayerThemeQuickSheet
import cn.partialy.pm.utils.SongCoverUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 经典/焕新主题播放页 Fragment：完整承接既有经典与横屏沉浸式播放体验。
 */
internal class ClassicPlayerFragment : Fragment(), PlayerPageHostFragment {
    private data class CdQueueSnapshot(
        val songs: List<SongInfo>,
        val currentKey: String?,
        val currentIndex: Int,
        val queueItemIds: List<String>? = null,
    )

    private val host: PlayerHostBridge
        get() = (parentFragment as? PlayerHostBridge) ?: (requireActivity() as PlayerHostBridge)

    private var _binding: ActivityPlayerBinding? = null
    private val binding get() = _binding!!

    private lateinit var pages: PlayerPagesController
    private lateinit var themeController: PlayerThemeController
    private lateinit var queueController: PlayerQueueSheetController
    private lateinit var lyricsController: PlayerLyricsController
    private lateinit var listenTogetherController: PlayerListenTogetherController
    private lateinit var controlsController: PlayerControlsController
    private var cdSwitcherController: ClassicCoverCdSwitcherController? = null
    private var landscapeImmersiveController: PlayerLandscapeImmersiveController? = null
    private var themeQuickSheet: Dialog? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivityPlayerBinding.inflate(inflater, container, false)
        return binding.root
    }

    @OptIn(UnstableApi::class)
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val activity = host.hostActivity
        val musicController = host.hostMusicController
        val listenTogetherManager = host.hostListenTogetherManager
        val viewScope = viewLifecycleOwner.lifecycleScope

        pages = PlayerPagesController(
            host = binding,
            restoredPage = savedInstanceState?.getInt("player_page"),
            onOpenThemeQuickSheet = ::showThemeQuickSheet,
            onClassicCoverLongPress = ::openCdSwitcherFromCover,
        )
        pages.cover.compactLyrics.positionProvider = ::currentPlaybackPositionMs
        pages.lyrics.karaokeLyricsView.positionProvider = ::currentPlaybackPositionMs
        pages.accompanistLyrics.readPositionMs = ::currentPlaybackPositionMs
        pages.accompanistLyrics.onSeek = listenTogetherManager::requestSeek
        pages.setOnSourceSwitchClickListener { showSourceSwitchSheet() }
        pages.setOnArtistClickListener { cn.partialy.pm.ui.artist.ArtistNavigator.openSong(activity, it) }

        queueController = PlayerQueueSheetController(
            activity = activity,
            binding = binding,
            musicController = musicController,
            loveManager = host.hostLoveManager,
            listenTogetherManager = listenTogetherManager,
            onVisibilityChanged = { visible ->
                landscapeImmersiveController?.onOverlayBlockingChanged(visible || hasAnyBlockingOverlay())
            },
        ).apply { setup() }

        lyricsController = PlayerLyricsController(
            activity = activity,
            binding = binding,
            pages = pages,
            musicController = musicController,
            listenTogetherManager = listenTogetherManager,
            lyricRepository = host.hostLyricRepository,
            localLyricMatches = host.hostLocalLyricMatches,
            songSearch = host.hostSongSearch,
            configManager = host.hostConfigManager,
            scope = viewScope,
            lyricScope = LyricSettingsScope.CLASSIC,
        ).apply { setup() }

        listenTogetherController = PlayerListenTogetherController(
            activity = activity,
            binding = binding,
            pages = pages,
            musicController = musicController,
            listenTogetherManager = listenTogetherManager,
            onLaunchScanner = host::requestLaunchListenTogetherScanner,
            onQueueUpdated = { queueController.refreshQueue() },
            onSpacingChanged = { lyricsController.applyListenTogetherSpacing() },
            onTransitionLockChanged = { locked ->
                landscapeImmersiveController?.setTransitionLocked(locked)
            },
            scope = viewScope,
        ).apply { startObserving() }

        controlsController = PlayerControlsController(
            activity = activity,
            binding = binding,
            musicController = musicController,
            loveManager = host.hostLoveManager,
            listenTogetherManager = listenTogetherManager,
            audioEffectsManager = host.hostAudioEffectsManager,
            sleepTimerManager = host.hostSleepTimerManager,
            playlistCollectionManager = host.hostPlaylistCollectionManager,
            kgLiteRepository = host.hostKgLiteRepository,
            onClosePlayer = { host.requestClosePlayer() },
            onToggleOrientation = { host.requestToggleScreenOrientation() },
            onOpenListenTogether = { listenTogetherController.showSheet() },
            onOpenQueue = {
                cdSwitcherController?.close(animated = false)
                queueController.open()
            },
            onLyricSettingsChanged = { lyricsController.onLyricSettingsChanged() },
            onKeepScreenOnChanged = { host.requestUpdateKeepScreenOn() },
            onLandscapeImmersiveSettingsChanged = {
                landscapeImmersiveController?.refreshSettings()
            },
            onPlayerInterfaceStyleChanged = { host.requestSyncPlayerInterfaceStyle() },
            onOpenLyricParser = lyricsController::openLyricParserPicker,
            hasLyricMatch = { song -> lyricsController.hasLyricMatch(song) },
            onOpenLyricMatch = { song -> lyricsController.openLyricMatch(song) },
            onRemoveLyricMatch = { song -> lyricsController.removeLyricMatch(song) },
            onButtonTap = { slot, centerX, centerY ->
                if (::themeController.isInitialized) {
                    themeController.dispatchButtonTap(slot, centerX, centerY)
                }
            },
            scope = viewScope,
        ).apply { setup() }

        if (!pages.isLandscapeSplit) {
            binding.classicCdSwitcherOverlay?.let { overlayBinding ->
                cdSwitcherController = ClassicCoverCdSwitcherController(
                    binding = overlayBinding,
                    coverStage = pages.cover.coverStage,
                    coverImage = pages.cover.coverImage,
                    compactDisc = pages.cover.compactDisc,
                    localMediaCovers = host.hostLocalMediaCovers,
                    scope = viewScope,
                    canSwitchTrack = ::canSwitchTrackFromCdSwitcher,
                    onCrossfadeCoverPreview = pages::crossfadeCoverPreview,
                    onCommitSong = ::commitCdSwitcherSongSelection,
                    onSwapAndPlay = host.hostListenTogetherManager::requestSwapAndPlayCd,
                    onRemoveSong = ::removeCdSwitcherSongSelection,
                    onSwitchDenied = {
                        PmMessage.warning(
                            activity,
                            getString(R.string.player_apple_music_gallery_no_permission),
                        )
                    },
                    onSwapFailed = { PmMessage.warning(activity, getString(R.string.classic_cd_switcher_swap_failed)) },
                    onVisibilityChanged = { visible ->
                        landscapeImmersiveController?.onOverlayBlockingChanged(visible || hasAnyBlockingOverlay())
                    },
                ).apply { setup() }
            }
        }

        if (pages.isLandscapeSplit) {
            landscapeImmersiveController = PlayerLandscapeImmersiveController(
                activity = activity,
                binding = binding,
                pages = pages,
                clock = musicController.playbackClockSnapshot,
                onRequestSeek = listenTogetherManager::requestSeek,
                onRequestPrevious = listenTogetherManager::requestPrevious,
                onRequestTogglePlayPause = listenTogetherManager::requestTogglePlayPause,
                onRequestNext = listenTogetherManager::requestNext,
                hasBlockingOverlay = ::hasAnyBlockingOverlay,
            ).apply { setup() }
        }

        applyInsets()

        themeController = PlayerThemeController(
            activity = activity,
            binding = binding,
            scope = viewScope,
            onProgressTick = {
                controlsController.renderProgress(allowInternalSchedule = false)
                landscapeImmersiveController?.renderProgress()
            },
            readProgressVisualState = { controlsController.currentProgressVisualState() },
            setProgressExternalDriving = { enabled ->
                controlsController.setProgressExternalFrameDriving(enabled)
            },
            onPlanApplied = { plan ->
                pages.applyThemePlan(plan)
                controlsController.applyThemePlan(plan)
            },
            frozenButtonsProvider = { controlsController.frozenButtons() },
            classicCoverViewProvider = {
                if (pages.currentPage == 0 && pages.cover.coverStage.visibility == View.VISIBLE) {
                    pages.cover.coverImage.takeIf { it.isShown }
                } else {
                    null
                }
            },
        ).apply {
            controlsController.setProgressVisualObserver(
                object : ProgressVisualObserver {
                    override fun onProgressVisualState(state: ProgressVisualState) {
                        this@apply.onProgressVisualState(state)
                        landscapeImmersiveController?.renderProgress()
                    }
                    override fun onScrubStarted(fraction: Float, positionMs: Long) {
                        this@apply.onScrubStarted(fraction, positionMs)
                        landscapeImmersiveController?.onPrimaryScrubbingChanged(true)
                    }
                    override fun onScrubMoved(fraction: Float, positionMs: Long) {
                        this@apply.onScrubMoved(fraction, positionMs)
                    }
                    override fun onScrubEnded(fraction: Float, positionMs: Long) {
                        this@apply.onScrubEnded(fraction, positionMs)
                        landscapeImmersiveController?.onPrimaryScrubbingChanged(false)
                    }
                    override fun onScrubCancelled() {
                        this@apply.onScrubCancelled()
                        landscapeImmersiveController?.onPrimaryScrubbingChanged(false)
                    }
                },
            )
            setup()
        }

        observePlaybackState()
    }

    override fun onStart() {
        super.onStart()
        if (!host.isEmbeddedExpanded) return
        if (::themeController.isInitialized) themeController.onStart()
        if (::pages.isInitialized) pages.setStarted(true)
        if (::lyricsController.isInitialized) lyricsController.onStart()
        if (::controlsController.isInitialized) controlsController.setProgressActive(true)
    }

    override fun onResume() {
        super.onResume()
        if (!host.isEmbeddedExpanded) return
        if (::themeController.isInitialized) themeController.onResume()
        if (::lyricsController.isInitialized) lyricsController.onLyricSettingsChanged()
        if (::listenTogetherController.isInitialized) listenTogetherController.onResume()
        landscapeImmersiveController?.onResume()
    }

    override fun onPause() {
        landscapeImmersiveController?.onPause()
        if (::themeController.isInitialized) themeController.onPause()
        super.onPause()
    }

    override fun onStop() {
        onHostPauseActiveRendering()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::pages.isInitialized) outState.putInt("player_page", pages.currentPage)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        themeQuickSheet?.dismiss()
        themeQuickSheet = null
        cdSwitcherController?.release()
        cdSwitcherController = null
        landscapeImmersiveController?.release()
        landscapeImmersiveController = null
        if (::controlsController.isInitialized) controlsController.release()
        if (::lyricsController.isInitialized) lyricsController.release()
        if (::listenTogetherController.isInitialized) listenTogetherController.release()
        if (::queueController.isInitialized) queueController.release()
        if (::themeController.isInitialized) themeController.release()
        if (::pages.isInitialized) pages.release()
        _binding = null
        super.onDestroyView()
    }

    override fun onHostDispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::themeController.isInitialized) themeController.onRootTouchEvent(ev)
        landscapeImmersiveController?.onRootTouchEvent(ev)
        return false
    }

    override fun onHostWindowFocusChanged(hasFocus: Boolean) {
        if (::themeController.isInitialized) themeController.onWindowFocusChanged(hasFocus)
        landscapeImmersiveController?.onWindowFocusChanged(hasFocus)
    }

    override fun onHostJoinRoom(roomId: String) {
        if (::listenTogetherController.isInitialized) {
            listenTogetherController.queueJoin(roomId)
        }
    }

    override fun onHostListenTogetherScanResult(contents: String) {
        if (::listenTogetherController.isInitialized) {
            listenTogetherController.handleScanContent(contents)
        }
    }

    override fun onHostBackPressed(): Boolean =
        (cdSwitcherController?.handleBackPressed() == true) ||
            (::queueController.isInitialized && queueController.handleBackPressed())

    override fun onHostPauseActiveRendering() {
        cdSwitcherController?.onHostStopped()
        if (::themeController.isInitialized) themeController.onStop()
        if (::pages.isInitialized) pages.setStarted(false)
        if (::controlsController.isInitialized) controlsController.setProgressActive(false)
    }

    override fun onHostResumeActiveRendering() {
        if (_binding == null) return
        if (::themeController.isInitialized) {
            themeController.onStart()
            themeController.onResume()
        }
        if (::pages.isInitialized) pages.setStarted(true)
        if (::lyricsController.isInitialized) {
            lyricsController.onStart()
            lyricsController.onLyricSettingsChanged()
        }
        if (::listenTogetherController.isInitialized) listenTogetherController.onResume()
        if (::controlsController.isInitialized) controlsController.setProgressActive(true)
        landscapeImmersiveController?.onResume()
    }

    override fun canStartInteractiveMorphAt(rawX: Float, rawY: Float): Boolean {
        val b = _binding ?: return false
        if (hasAnyBlockingOverlay()) return false
        val isTablet = cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics.isTablet(host.hostActivity)
        if (pages.isLandscapeSplit && !isTablet) return false
        if (isPointInView(b.headerBar, rawX, rawY)) return true
        if (pages.isLandscapeSplit && isTablet) {
            return isPointInView(b.landscapeCoverHost, rawX, rawY)
        }
        return pages.currentPage == 0 && isPointInView(b.lyricsContainer, rawX, rawY)
    }

    override fun applyMorphFrame(
        frame: PlayerJellySpringMath.MorphFrame,
        coverDeltaYPx: Float,
        titleDeltaYPx: Float,
    ) {
        val b = _binding ?: return
        val density = resources.displayMetrics.density
        val isResting = frame.collapseAmount <= 0.0005f
        val bodyShiftY = if (isResting) 0f else frame.cardBounds.top

        b.flowingCoverBackgroundView.alpha = frame.playerBackgroundAlpha
        b.blurredBgImageView.alpha = frame.playerBackgroundAlpha
        b.themeBackgroundView.alpha = frame.playerBackgroundAlpha
        b.themeEffectView.alpha = frame.playerBackgroundAlpha
        b.bgScrim.alpha = frame.playerBackgroundAlpha

        b.headerBar.alpha = frame.topChromeAlpha
        b.headerBar.translationY = bodyShiftY
        b.listenTogetherChip.alpha = frame.topChromeAlpha
        b.listenTogetherChip.translationY = bodyShiftY

        b.actionRow.alpha = frame.bottomUtilityAlpha
        b.actionRow.translationY = if (isResting) 0f else bodyShiftY + 14f * density * (1f - frame.bottomUtilityAlpha)

        val progressShift = if (isResting) 0f else bodyShiftY + 26f * density * (1f - frame.progressBarAlpha)
        b.progressContainer.alpha = frame.progressBarAlpha
        b.progressContainer.translationY = progressShift
        b.playbackTuningLabel.alpha = frame.progressBarAlpha
        b.playbackTuningLabel.translationY = progressShift

        b.controlsLayout.alpha = frame.transportAlpha
        b.controlsLayout.translationY = if (isResting) 0f else bodyShiftY + 20f * density * (1f - frame.transportAlpha)

        if (::pages.isInitialized) {
            pages.cover.compactLyrics.alpha = frame.reflectionAlpha
            pages.cover.compactLyrics.translationY = if (isResting) 0f else coverDeltaYPx * 0.4f
            if (pages.currentPage == 0 || pages.isLandscapeSplit) {
                pages.cover.compactDisc.alpha = frame.sideCoversReveal
            }
            if (!pages.isLandscapeSplit && pages.currentPage == 1) {
                pages.lyrics.root.alpha = frame.lyricsBodyAlpha
                pages.lyrics.root.translationY = bodyShiftY * 0.45f
            }
        }
    }

    override fun provideMorphTargetSnapshot(overlayRoot: ViewGroup): PlayerTargetSnapshot? {
        val b = _binding ?: return null
        if (!::pages.isInitialized) return null
        val density = resources.displayMetrics.density
        val onCoverPage = pages.isLandscapeSplit || pages.currentPage == 0
        val coverView: View? = if (onCoverPage) {
            if (pages.cover.vinylCoverStage.visibility == View.VISIBLE) {
                pages.cover.vinylCoverStage
            } else {
                pages.cover.coverImage
            }
        } else {
            null
        }
        val coverBounds = coverView?.let { measureBoundsInRoot(it, overlayRoot) }
        val coverCornerPx = if (onCoverPage && pages.cover.vinylCoverStage.visibility == View.VISIBLE) {
            coverBounds?.let { minOf(it.width, it.height) * 0.5f } ?: 0f
        } else {
            12f * density
        }
        val titleView: View? = if (onCoverPage) {
            pages.cover.coverSongInfo.takeIf { it.visibility == View.VISIBLE }
        } else {
            pages.lyrics.headerSongInfo.takeIf { it.visibility == View.VISIBLE }
        }
        val titleTextView = if (onCoverPage) pages.cover.songTitleTextView else pages.lyrics.songTitleTextView
        val titleBounds = titleView?.let { measureBoundsInRoot(it, overlayRoot) }
        val titleTextBounds = measureBoundsInRoot(titleTextView, overlayRoot)
        val titleBaselineY = if (titleTextBounds != null && titleTextView.baseline > 0) {
            titleTextBounds.top + titleTextView.baseline * titleTextView.scaleY
        } else if (titleTextBounds != null) {
            titleTextBounds.bottom
        } else {
            0f
        }
        val backdropColor = b.flowingCoverBackgroundView
            .takeIf { it.visibility == View.VISIBLE }
            ?.currentBaseColor()
            ?: PlayerTargetSnapshot.DEFAULT_BACKDROP_COLOR
        return PlayerTargetSnapshot(
            coverView = coverView,
            coverBounds = coverBounds,
            coverCornerRadiusPx = coverCornerPx,
            coverDrawable = pages.cover.coverImage.drawable,
            isGalleryCenterCover = false,
            titleView = titleView,
            titleBounds = titleBounds,
            titleBaselineY = titleBaselineY,
            titleTextSizePx = titleTextView.textSize,
            titleCentered = true,
            backdropColor = backdropColor,
        )
    }

    override fun onMorphStateChanged(morphing: Boolean) {
        val b = _binding ?: return
        if (morphing) {
            b.flowingCoverBackgroundView.stopMotion()
            if (::pages.isInitialized) pages.setStarted(false)
        } else {
            b.flowingCoverBackgroundView.alpha = 1f
            b.blurredBgImageView.alpha = 1f
            b.themeBackgroundView.alpha = 1f
            b.themeEffectView.alpha = 1f
            b.bgScrim.alpha = 1f
            b.headerBar.alpha = 1f
            b.headerBar.translationY = 0f
            b.listenTogetherChip.alpha = 1f
            b.listenTogetherChip.translationY = 0f
            b.actionRow.alpha = 1f
            b.actionRow.translationY = 0f
            b.progressContainer.alpha = 1f
            b.progressContainer.translationY = 0f
            b.playbackTuningLabel.alpha = 1f
            b.playbackTuningLabel.translationY = 0f
            b.controlsLayout.alpha = 1f
            b.controlsLayout.translationY = 0f
            if (::pages.isInitialized) {
                pages.cover.compactLyrics.alpha = 1f
                pages.cover.compactLyrics.translationY = 0f
                pages.cover.compactDisc.alpha = 1f
                pages.lyrics.root.alpha = 1f
                pages.lyrics.root.translationY = 0f
            }
            if (host.isEmbeddedExpanded) {
                if (::pages.isInitialized) pages.setStarted(true)
                if (b.flowingCoverBackgroundView.visibility == View.VISIBLE) {
                    b.flowingCoverBackgroundView.startMotion()
                }
            }
        }
    }

    private fun isPointInView(view: View?, rawX: Float, rawY: Float): Boolean {
        if (view == null || !view.isShown || view.width <= 0 || view.height <= 0) return false
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX <= loc[0] + view.width &&
            rawY >= loc[1] && rawY <= loc[1] + view.height
    }

    private fun measureBoundsInRoot(
        view: View,
        overlayRoot: ViewGroup,
    ): PlayerJellySpringMath.RectBounds? {
        if (!view.isAttachedToWindow || view.width <= 0 || view.height <= 0) return null
        val rootLoc = IntArray(2)
        val viewLoc = IntArray(2)
        overlayRoot.getLocationInWindow(rootLoc)
        view.getLocationInWindow(viewLoc)
        val w = view.width * view.scaleX
        val h = view.height * view.scaleY
        if (w <= 1f || h <= 1f) return null
        val left = (viewLoc[0] - rootLoc[0]).toFloat()
        val top = (viewLoc[1] - rootLoc[1]).toFloat()
        return PlayerJellySpringMath.RectBounds(left, top, left + w, top + h)
    }


    private fun observePlaybackState() {
        val musicController = host.hostMusicController
        val configManager = host.hostConfigManager
        val localMediaCovers = host.hostLocalMediaCovers

        viewLifecycleOwner.lifecycleScope.launch {
            combine(
                musicController.playbackState,
                musicController.isPlaying,
            ) { playbackState, isPlaying -> playbackState to isPlaying }
                .collect { (playbackState, isPlaying) ->
                    controlsController.renderPlaybackState(playbackState, isPlaying)
                    landscapeImmersiveController?.renderPlaybackState(playbackState, isPlaying)
                    pages.setPlayback(isPlaying)
                    cdSwitcherController?.setPlaybackState(isPlaying)
                    themeController.onPlaybackStateChanged(
                        isPlaying = isPlaying,
                        isBuffering = playbackState == Player.STATE_BUFFERING,
                    )
                    lyricsController.updateTime(currentPlaybackPositionMs())
                }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            combine(musicController.currentSong, configManager.runtimeChanges, localMediaCovers.versions) { song, runtime, versions ->
                Triple(song, runtime, song?.takeIf { it.type == SongType.LOCAL }?.let { versions[it.id] } ?: 0L)
            }.distinctUntilChanged()
                .collectLatest { (song, _, coverVersion) ->
                    controlsController.onSongChanged(song)

                    if (song == null) {
                        queueController.setCurrentPlayingSong(null)
                        pages.bindSong(null)
                        themeController.bindSong(songKey = "empty", coverModel = null, durationMs = 0L)
                        return@collectLatest
                    }

                    val songKey = songIdentityKey(song)
                    queueController.setCurrentPlayingSong(song)
                    val displaySong = if (song.type == SongType.LOCAL) {
                        song.copy(embeddedCoverArt = null)
                    } else {
                        applyLocalMediaFallbacks(song)
                        song
                    }
                    if (musicController.currentSong.value?.let(::songIdentityKey) != songKey ||
                        (song.type == SongType.LOCAL && localMediaCovers.version(song.id) != coverVersion)
                    ) return@collectLatest
                    cdSwitcherController?.onCurrentSongBinding(displaySong)
                    pages.bindSong(displaySong)
                    val coverModel = if (song.type == SongType.LOCAL) {
                        SongCoverUrl.buildLocalCoverUrl(song.id, coverVersion)
                    } else {
                        SongCoverUrl.getSongCoverData(displaySong, SongCoverUrl.SIZE_XLARGE)
                    }
                    themeController.bindSong(
                        songKey = if (song.type == SongType.LOCAL) "$songKey:cover:$coverVersion" else songKey,
                        coverModel = coverModel,
                        durationMs = (displaySong.duration ?: 0).coerceAtLeast(0).toLong() * 1000L,
                    )
                }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            combine(musicController.currentSong, musicController.activePlaybackSource) { song, active ->
                val expectedMediaId = song?.let { "${it.type}_${it.id}" }
                expectedMediaId != null &&
                    active != null &&
                    active.mediaId == expectedMediaId &&
                    active.isSwitched
            }.collect { switched ->
                pages.bindSourceSwitch(switched)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val offlineIndex = cn.partialy.pm.localmedia.OfflineSongIndex.from(requireContext())
            musicController.currentSong.collectLatest { song ->
                if (song == null || song.type != SongType.LOCAL) return@collectLatest
                offlineIndex.observeLinkedSource(song).collect { linked ->
                    pages.bindLinkedLocalSource(linked)
                }
            }
        }

        cdSwitcherController?.let { switcher ->
            viewLifecycleOwner.lifecycleScope.launch {
                combine(
                    musicController.playList,
                    musicController.currentIndex,
                    musicController.currentSong,
                    host.hostListenTogetherManager.state,
                ) { playList, currentIdx, currentSong, ltState ->
                    if (ltState.enabled && ltState.room != null) {
                        val queueItems = ltState.queue.items.mapNotNull { item ->
                            item.song.toSongInfo()?.let { item.queueItemId to it }
                        }
                        val roomIndex = queueItems.indexOfFirst { it.first == ltState.queue.currentItemId }
                        val roomSongKey = queueItems.getOrNull(roomIndex)?.second?.let(::songIdentityKey)
                        CdQueueSnapshot(queueItems.map { it.second }, roomSongKey ?: currentSong?.let(::songIdentityKey),
                            roomIndex, queueItems.map { it.first })
                    } else {
                        CdQueueSnapshot(playList, currentSong?.let(::songIdentityKey), currentIdx)
                    }
                }.collect { snapshot ->
                    switcher.submitQueue(snapshot.songs, snapshot.currentKey, snapshot.currentIndex, snapshot.queueItemIds)
                }
            }
            viewLifecycleOwner.lifecycleScope.launch {
                localMediaCovers.versions.collect { versions ->
                    switcher.onLocalCoverVersionsChanged(versions)
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var lastPlaying: Boolean? = null
                musicController.playbackClockSnapshot.collect { snapshot ->
                    controlsController.renderProgress()
                    landscapeImmersiveController?.renderProgress()
                    if (!snapshot.isPlaying || lastPlaying != snapshot.isPlaying ||
                        !ValueAnimator.areAnimatorsEnabled()
                    ) {
                        lyricsController.updateTime(snapshot.positionAt())
                    }
                    lastPlaying = snapshot.isPlaying
                }
            }
        }
    }

    private fun showSourceSwitchSheet() {
        val activity = host.hostActivity
        val musicController = host.hostMusicController
        val song = musicController.currentSong.value ?: return
        val active = musicController.activePlaybackSource.value ?: return
        val expectedMediaId = "${song.type}_${song.id}"
        if (active.mediaId != expectedMediaId || !active.isSwitched) return

        val sourceLabel = song.type.name
        PmBottomSheet.showConfirmSheet(
            activity = activity,
            title = getString(R.string.player_source_switch_sheet_title),
            message = getString(R.string.player_source_switch_sheet_message, sourceLabel),
            cancelText = getString(R.string.player_source_switch_cancel_action),
            confirmText = getString(R.string.player_source_switch_revert_action),
            onConfirm = {
                if (!musicController.isOriginalSourceEnabled(song)) {
                    PmMessage.warning(activity, getString(R.string.player_source_switch_original_unavailable))
                    return@showConfirmSheet
                }
                if (!musicController.replayCurrentWithOriginalSource()) {
                    PmMessage.warning(activity, getString(R.string.player_source_switch_original_unavailable))
                }
            },
        )
    }

    private fun showThemeQuickSheet() {
        val activity = host.hostActivity
        if (activity.isFinishing || activity.isDestroyed || themeQuickSheet?.isShowing == true) return
        landscapeImmersiveController?.onOverlayBlockingChanged(true)
        themeQuickSheet = PlayerThemeQuickSheet.show(
            activity,
            onClosed = {
                themeQuickSheet = null
                landscapeImmersiveController?.onOverlayBlockingChanged(hasAnyBlockingOverlay())
            },
            onMore = { PlayerThemeFragment.start(activity) },
        )
    }

    private fun openCdSwitcherFromCover(): Boolean {
        if (pages.isLandscapeSplit || pages.currentPage != 0) return false
        if (hasAnyBlockingOverlay()) return false
        return cdSwitcherController?.open() == true
    }

    private fun canSwitchTrackFromCdSwitcher(): Boolean {
        if (host.hostMusicController.currentSong.value == null) return false
        if (!binding.previousButton.isEnabled || !binding.nextButton.isEnabled) return false
        val ltState = host.hostListenTogetherManager.state.value
        if (ltState.enabled) {
            val room = ltState.room ?: return false
            if (!ltState.socketConnected) return false
            if (room.hostUserId != ltState.currentUserId && !room.memberOperation) return false
        }
        return true
    }

    private fun commitCdSwitcherSongSelection(song: SongInfo) {
        val ltState = host.hostListenTogetherManager.state.value
        if (ltState.enabled && ltState.room != null) {
            val queueItemId = ltState.queue.items.firstOrNull {
                it.song.toSongInfo()?.let(::songIdentityKey) == songIdentityKey(song)
            }?.queueItemId
            if (queueItemId != null) {
                host.hostListenTogetherManager.requestPlayQueueItem(queueItemId)
            }
        } else {
            host.hostListenTogetherManager.requestPlaySong(song)
        }
    }

    private fun removeCdSwitcherSongSelection(
        deletedSong: SongInfo,
        wasPlaying: Boolean,
        replacementSong: SongInfo?,
        selectedQueueItemId: String?,
    ) {
        val ltState = host.hostListenTogetherManager.state.value
        if (ltState.enabled && ltState.room != null) {
            val queueItemId = ltState.queue.items.firstOrNull {
                (selectedQueueItemId == null || selectedQueueItemId == it.queueItemId) &&
                    it.song.toSongInfo()?.let(::songIdentityKey) == songIdentityKey(deletedSong)
            }?.queueItemId
            if (queueItemId != null) {
                host.hostListenTogetherManager.requestRemoveQueueItem(queueItemId)
            }
            return
        }
        host.hostMusicController.removeFromPlayList(deletedSong)
        if (wasPlaying && replacementSong != null) {
            val currentKey = host.hostMusicController.currentSong.value?.let(::songIdentityKey)
            if (currentKey != songIdentityKey(replacementSong)) {
                host.hostListenTogetherManager.requestPlaySong(replacementSong)
            }
        }
    }

    private fun hasAnyBlockingOverlay(): Boolean {
        val queueOpen = ::queueController.isInitialized && queueController.isOpen
        val controlsOpen = ::controlsController.isInitialized && controlsController.hasOpenDialogs()
        val themeOpen = themeQuickSheet?.isShowing == true
        val cdSwitcherOpen = cdSwitcherController?.isOpen == true
        return queueOpen || controlsOpen || themeOpen || cdSwitcherOpen
    }

    private fun currentPlaybackPositionMs(): Long =
        host.hostMusicController.currentSmoothPositionMs()

    private suspend fun applyLocalMediaFallbacks(song: SongInfo) {
        if (song.coverUrl.isNotBlank()) {
            withContext(Dispatchers.IO) {
                host.hostMediaIndexDb.upsertCover(song, source = "remote_url", value = song.coverUrl)
            }
        }
    }

    private fun applyInsets() {
        val landscapeController = landscapeImmersiveController
        if (landscapeController != null) {
            ViewCompat.setOnApplyWindowInsetsListener(binding.playerRoot) { _, windowInsets ->
                val globalImmersive = (activity as? cn.partialy.pm.activity.base.BaseActivity)
                    ?.isGlobalLandscapeImmersiveActive() == true
                val bars = if (globalImmersive) {
                    windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
                } else {
                    windowInsets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars())
                }
                val cutout = windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout())
                landscapeController.applyInsets(bars, cutout)
                windowInsets
            }
            ViewCompat.requestApplyInsets(binding.playerRoot)
            return
        }
        binding.playerRoot.applySystemBarsInsets { insets ->
            binding.headerBar.updatePadding(top = insets.top)
            val density = resources.displayMetrics.density
            val labelBottomGap = (density * 24).toInt()
            val labelMinSpace = (density * 16).toInt()
            val labelSpace = maxOf(labelMinSpace, binding.playbackTuningLabel.lineHeight + (density * 3).toInt())
            binding.controlsLayout.updatePadding(bottom = insets.bottom + labelSpace)
            binding.playbackTuningLabel.layoutParams = (binding.playbackTuningLabel.layoutParams as ViewGroup.MarginLayoutParams).apply {
                bottomMargin = insets.bottom + labelBottomGap
            }
            binding.standardBottomSheet.updatePadding(bottom = insets.bottom)
            cdSwitcherController?.applyBottomInset(insets.bottom)
        }
    }
}
