package cn.partialy.pm.activity

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import android.widget.ImageView
import androidx.activity.addCallback
import androidx.annotation.OptIn
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.audioeffect.AudioEffectsManager
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.lyric.LocalLyricMatchRepository
import cn.partialy.pm.lyric.LyricRepository
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.search.SongSearchRepository
import cn.partialy.pm.player.SleepTimerManager
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.PlayerCoverTransitionController
import cn.partialy.pm.ui.player.PlayerCoverTransitionSpec
import cn.partialy.pm.ui.player.PlayerPagesController
import cn.partialy.pm.ui.player.controller.PlayerControlsController
import cn.partialy.pm.ui.player.controller.PlayerLandscapeImmersiveController
import cn.partialy.pm.ui.player.controller.PlayerListenTogetherController
import cn.partialy.pm.ui.player.controller.PlayerLyricsController
import cn.partialy.pm.ui.player.controller.PlayerQueueSheetController
import cn.partialy.pm.ui.player.controller.ProgressVisualObserver
import cn.partialy.pm.ui.player.controller.ProgressVisualState
import cn.partialy.pm.ui.player.theme.data.ThemeConfigRepository
import cn.partialy.pm.ui.player.theme.engine.PlayerThemeController
import cn.partialy.pm.ui.player.theme.settings.PlayerThemeQuickSheet
import com.google.android.material.bottomsheet.BottomSheetDialog
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.SongCoverUrl
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import com.journeyapps.barcodescanner.ScanContract
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class PlayerActivity : BaseDownloadActivity() {
    protected override val defaultActivityTransitionEnabled: Boolean = false

    @Inject lateinit var mediaIndexDb: LocalMediaIndexDbStore
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var lyricRepository: LyricRepository
    @Inject lateinit var localLyricMatches: LocalLyricMatchRepository
    @Inject lateinit var localMediaCovers: cn.partialy.pm.localmedia.LocalMediaCoverRepository
    @Inject lateinit var songSearch: SongSearchRepository
    @Inject lateinit var kgLiteRepository: cn.partialy.pm.network.repository.KgLiteRepository
    @Inject lateinit var configManager: ConfigManager
    @Inject lateinit var listenTogetherManager: ListenTogetherManager
    @Inject lateinit var audioEffectsManager: AudioEffectsManager
    @Inject lateinit var sleepTimerManager: SleepTimerManager

    private lateinit var binding: ActivityPlayerBinding
    private lateinit var pages: PlayerPagesController
    private lateinit var themeController: PlayerThemeController
    private lateinit var queueController: PlayerQueueSheetController
    private lateinit var lyricsController: PlayerLyricsController
    private lateinit var listenTogetherController: PlayerListenTogetherController
    private lateinit var controlsController: PlayerControlsController
    private var landscapeImmersiveController: PlayerLandscapeImmersiveController? = null
    private var coverTransitionController: PlayerCoverTransitionController? = null
    private var finishedViaCoverTransition: Boolean = false
    private var themeQuickSheet: Dialog? = null

    private val listenTogetherScanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (contents.isNullOrBlank()) {
            PmMessage.info(this, R.string.drawer_scan_cancelled)
        } else {
            listenTogetherController.handleScanContent(contents)
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        musicController.ensurePlaybackService()
        try {
            binding = ActivityPlayerBinding.inflate(layoutInflater)
            setContentView(binding.root)

            pages = PlayerPagesController(binding, savedInstanceState?.getInt("player_page"), ::showThemeQuickSheet)
            pages.cover.compactLyrics.positionProvider = ::currentPlaybackPositionMs
            pages.lyrics.karaokeLyricsView.positionProvider = ::currentPlaybackPositionMs
            pages.accompanistLyrics.readPositionMs = ::currentPlaybackPositionMs
            pages.accompanistLyrics.onSeek = listenTogetherManager::requestSeek
            pages.setOnSourceSwitchClickListener { showSourceSwitchSheet() }
            pages.setOnArtistClickListener { cn.partialy.pm.ui.artist.ArtistNavigator.openSong(this, it) }

            enableEdgeToEdgeSystemBars(lightStatusBarIcons = false, lightNavigationBarIcons = false)

            queueController = PlayerQueueSheetController(
                activity = this,
                binding = binding,
                musicController = musicController,
                loveManager = loveManager,
                listenTogetherManager = listenTogetherManager,
                onVisibilityChanged = { visible ->
                    landscapeImmersiveController?.onOverlayBlockingChanged(visible || hasAnyBlockingOverlay())
                },
            ).apply { setup() }

            lyricsController = PlayerLyricsController(
                activity = this,
                binding = binding,
                pages = pages,
                musicController = musicController,
                listenTogetherManager = listenTogetherManager,
                lyricRepository = lyricRepository,
                localLyricMatches = localLyricMatches,
                songSearch = songSearch,
                configManager = configManager,
            ).apply { setup() }

            listenTogetherController = PlayerListenTogetherController(
                activity = this,
                binding = binding,
                pages = pages,
                musicController = musicController,
                listenTogetherManager = listenTogetherManager,
                onLaunchScanner = { options -> listenTogetherScanLauncher.launch(options) },
                onQueueUpdated = { queueController.refreshQueue() },
                onSpacingChanged = { lyricsController.applyListenTogetherSpacing() },
                onTransitionLockChanged = { locked ->
                    landscapeImmersiveController?.setTransitionLocked(locked)
                },
            ).apply { startObserving() }

            controlsController = PlayerControlsController(
                activity = this,
                binding = binding,
                musicController = musicController,
                loveManager = loveManager,
                listenTogetherManager = listenTogetherManager,
                audioEffectsManager = audioEffectsManager,
                sleepTimerManager = sleepTimerManager,
                playlistCollectionManager = playlistCollectionManager,
                kgLiteRepository = kgLiteRepository,
                onClosePlayer = { finish() },
                onToggleOrientation = ::toggleScreenOrientation,
                onOpenListenTogether = { listenTogetherController.showSheet() },
                onOpenQueue = { queueController.open() },
                onDownloadSong = { song -> onDownloadClick(song) },
                onLyricSettingsChanged = { lyricsController.onLyricSettingsChanged() },
                onKeepScreenOnChanged = ::updateKeepScreenOn,
                onLandscapeImmersiveSettingsChanged = {
                    landscapeImmersiveController?.refreshSettings()
                },
                onOpenLyricParser = lyricsController::openLyricParserPicker,
                hasLyricMatch = { song -> lyricsController.hasLyricMatch(song) },
                onOpenLyricMatch = { song -> lyricsController.openLyricMatch(song) },
                onRemoveLyricMatch = { song -> lyricsController.removeLyricMatch(song) },
                onButtonTap = { slot, centerX, centerY ->
                    if (::themeController.isInitialized) {
                        themeController.dispatchButtonTap(slot, centerX, centerY)
                    }
                },
            ).apply { setup() }

            if (pages.isLandscapeSplit) {
                landscapeImmersiveController = PlayerLandscapeImmersiveController(
                    activity = this,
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
                activity = this,
                binding = binding,
                scope = lifecycleScope,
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
            listenTogetherController.consumePendingJoin(intent, EXTRA_LISTEN_TOGETHER_ROOM_ID)

            coverTransitionController = PlayerCoverTransitionController(
                binding = binding,
                pages = pages,
                spec = if (!pages.isLandscapeSplit && ThemeConfigRepository.isCoverLinkageAllowed(this)) {
                    PlayerCoverTransitionSpec.fromIntent(intent)
                } else {
                    null
                },
            ).also { it.playEnterIfEligible(savedInstanceState) }

            onBackPressedDispatcher.addCallback(this) {
                if (!queueController.handleBackPressed()) {
                    finish()
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            finish()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::listenTogetherController.isInitialized) {
            listenTogetherController.consumePendingJoin(intent, EXTRA_LISTEN_TOGETHER_ROOM_ID)
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::themeController.isInitialized) {
            themeController.onRootTouchEvent(ev)
        }
        landscapeImmersiveController?.onRootTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        updateKeepScreenOn()
        if (::themeController.isInitialized) {
            themeController.onResume()
        }
        if (::lyricsController.isInitialized) lyricsController.onLyricSettingsChanged()
        if (::listenTogetherController.isInitialized) {
            listenTogetherController.onResume()
        }
        landscapeImmersiveController?.onResume()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (::themeController.isInitialized) {
            themeController.onWindowFocusChanged(hasFocus)
        }
        landscapeImmersiveController?.onWindowFocusChanged(hasFocus)
    }

    override fun onStart() {
        super.onStart()
        if (::themeController.isInitialized) themeController.onStart()
        if (::pages.isInitialized) pages.setStarted(true)
        if (::lyricsController.isInitialized) lyricsController.onStart()
        if (::controlsController.isInitialized) controlsController.setProgressActive(true)
    }

    override fun onPause() {
        window.clearFlags(FLAG_KEEP_SCREEN_ON)
        landscapeImmersiveController?.onPause()
        if (::themeController.isInitialized) themeController.onPause()
        if (isFinishing) pauseActiveRendering()
        super.onPause()
    }

    private fun updateKeepScreenOn() {
        if (SettingsPrefs.isPlayerKeepScreenOnEnabled(this)) {
            window.addFlags(FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun onStop() {
        pauseActiveRendering()
        super.onStop()
    }

    private fun pauseActiveRendering() {
        if (::themeController.isInitialized) themeController.onStop()
        if (::pages.isInitialized) pages.setStarted(false)
        if (::controlsController.isInitialized) controlsController.setProgressActive(false)
    }

    private fun observePlaybackState() {
        lifecycleScope.launch {
            combine(
                musicController.playbackState,
                musicController.isPlaying,
            ) { playbackState, isPlaying -> playbackState to isPlaying }
                .collect { (playbackState, isPlaying) ->
                    controlsController.renderPlaybackState(playbackState, isPlaying)
                    landscapeImmersiveController?.renderPlaybackState(playbackState, isPlaying)
                    pages.setPlayback(isPlaying)
                    themeController.onPlaybackStateChanged(
                        isPlaying = isPlaying,
                        isBuffering = playbackState == Player.STATE_BUFFERING,
                    )
                    lyricsController.updateTime(currentPlaybackPositionMs())
                }
        }

        lifecycleScope.launch {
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
                        song.copy(embeddedCoverArt = localMediaCovers.read(song))
                    } else {
                        applyLocalMediaFallbacks(song)
                        song
                    }
                    if (musicController.currentSong.value?.let(::songIdentityKey) != songKey ||
                        (song.type == SongType.LOCAL && localMediaCovers.version(song.id) != coverVersion)
                    ) return@collectLatest
                    pages.bindSong(displaySong)
                    themeController.bindSong(
                        songKey = if (song.type == SongType.LOCAL) "$songKey:cover:$coverVersion" else songKey,
                        coverModel = SongCoverUrl.getSongCoverData(displaySong, SongCoverUrl.SIZE_XLARGE),
                        durationMs = (displaySong.duration ?: 0).coerceAtLeast(0).toLong() * 1000L,
                    )
                }
        }

        lifecycleScope.launch {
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

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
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
        val song = musicController.currentSong.value ?: return
        val active = musicController.activePlaybackSource.value ?: return
        val expectedMediaId = "${song.type}_${song.id}"
        if (active.mediaId != expectedMediaId || !active.isSwitched) return

        val sourceLabel = song.type.name
        PmBottomSheet.showConfirmSheet(
            activity = this,
            title = getString(R.string.player_source_switch_sheet_title),
            message = getString(R.string.player_source_switch_sheet_message, sourceLabel),
            cancelText = getString(R.string.player_source_switch_cancel_action),
            confirmText = getString(R.string.player_source_switch_revert_action),
            onConfirm = {
                if (!musicController.isOriginalSourceEnabled(song)) {
                    PmMessage.warning(this, getString(R.string.player_source_switch_original_unavailable))
                    return@showConfirmSheet
                }
                if (!musicController.replayCurrentWithOriginalSource()) {
                    PmMessage.warning(this, getString(R.string.player_source_switch_original_unavailable))
                }
            },
        )
    }

    private fun currentPlaybackPositionMs(): Long =
        musicController.currentSmoothPositionMs()

    override fun onSaveInstanceState(outState: Bundle) {
        if (::pages.isInitialized) outState.putInt("player_page", pages.currentPage)
        super.onSaveInstanceState(outState)
    }

    private fun showThemeQuickSheet() {
        if (isFinishing || isDestroyed || themeQuickSheet?.isShowing == true) return
        landscapeImmersiveController?.onOverlayBlockingChanged(true)
        themeQuickSheet = PlayerThemeQuickSheet.show(
            this,
            onClosed = {
                themeQuickSheet = null
                landscapeImmersiveController?.onOverlayBlockingChanged(hasAnyBlockingOverlay())
            },
            onMore = { PlayerThemeActivity.start(this) },
        )
    }

    private fun toggleScreenOrientation() {
        val isLandscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (isLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun hasAnyBlockingOverlay(): Boolean {
        val queueOpen = ::queueController.isInitialized && queueController.isOpen
        val controlsOpen = ::controlsController.isInitialized && controlsController.hasOpenDialogs()
        val themeOpen = themeQuickSheet?.isShowing == true
        return queueOpen || controlsOpen || themeOpen
    }

    override fun onDestroy() {
        themeQuickSheet?.dismiss()
        themeQuickSheet = null
        landscapeImmersiveController?.release()
        landscapeImmersiveController = null
        if (::controlsController.isInitialized) controlsController.release()
        if (::lyricsController.isInitialized) lyricsController.release()
        if (::listenTogetherController.isInitialized) listenTogetherController.release()
        if (::queueController.isInitialized) queueController.release()
        coverTransitionController?.cancel()
        coverTransitionController = null
        if (::themeController.isInitialized) themeController.release()
        if (::pages.isInitialized) pages.release()
        super.onDestroy()
    }

    private suspend fun applyLocalMediaFallbacks(song: SongInfo) {
        if (song.coverUrl.isNotBlank()) {
            withContext(Dispatchers.IO) {
                mediaIndexDb.upsertCover(song, source = "remote_url", value = song.coverUrl)
            }
        }

    }

    private fun applyInsets() {
        val landscapeController = landscapeImmersiveController
        if (landscapeController != null) {
            ViewCompat.setOnApplyWindowInsetsListener(binding.playerRoot) { _, windowInsets ->
                // 使用 ignoringVisibility 避免系统栏显隐时顶底控件发生二次 padding 跳动。
                val bars = windowInsets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars())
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
            // 复用播放控制栏下方的留白，放大字体时仍不与播放键重叠。
            val labelSpace = maxOf(labelMinSpace, binding.playbackTuningLabel.lineHeight + (density * 3).toInt())
            binding.controlsLayout.updatePadding(bottom = insets.bottom + labelSpace)
            binding.playbackTuningLabel.layoutParams = (binding.playbackTuningLabel.layoutParams as android.view.ViewGroup.MarginLayoutParams).apply {
                bottomMargin = insets.bottom + labelBottomGap
            }
            binding.standardBottomSheet.updatePadding(bottom = insets.bottom)
        }
    }

    override fun finish() {
        if (!finishedViaCoverTransition &&
            (!::themeController.isInitialized || themeController.isCoverLinkageAllowed())
        ) {
            val handled = coverTransitionController?.playExitIfEligible(
                onBeforeStart = {
                    pauseActiveRendering()
                    if (::controlsController.isInitialized) controlsController.dismissDialogs()
                    if (::lyricsController.isInitialized) lyricsController.dismissDialogs()
                    if (::listenTogetherController.isInitialized) listenTogetherController.dismissDialogs()
                },
                onComplete = {
                    finishedViaCoverTransition = true
                    super.finish()
                    overridePendingTransition(0, 0)
                },
            ) == true
            if (handled) return
        }
        pauseActiveRendering()
        super.finish()
        if (finishedViaCoverTransition) {
            overridePendingTransition(0, 0)
        } else {
            AppActivityTransitions.applyPlayerBack(this)
        }
    }

    companion object {
        private const val EXTRA_LISTEN_TOGETHER_ROOM_ID =
            "cn.partialy.pm.extra.LISTEN_TOGETHER_ROOM_ID"

        fun createLaunchIntent(context: Context): Intent =
            Intent(context, PlayerActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }

        fun start(context: Context) {
            val intent = createLaunchIntent(context)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            AppActivityTransitions.applyPlayerForward(context)
        }

        fun startFromMiniCover(
            context: Context,
            coverView: ImageView,
            miniCardView: View? = null,
            decorViews: List<View> = emptyList(),
        ) {
            if (!ThemeConfigRepository.isCoverLinkageAllowed(context)) {
                start(context)
                return
            }
            val spec = PlayerCoverTransitionSpec.captureFrom(
                coverView = coverView,
                miniCardView = miniCardView,
                decorViews = decorViews,
            )
            if (spec != null && context is Activity && ValueAnimator.areAnimatorsEnabled()) {
                PlayerCoverTransitionSpec.onMiniHostLiftOff(coverView, miniCardView, decorViews)
                val intent = createLaunchIntent(context).apply {
                    spec.writeToIntent(this)
                }
                context.startActivity(intent)
                context.overridePendingTransition(0, 0)
            } else {
                start(context)
            }
        }

        fun startForListenTogetherJoin(context: Context, roomId: String) {
            val intent = createLaunchIntent(context).apply {
                putExtra(EXTRA_LISTEN_TOGETHER_ROOM_ID, roomId)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            AppActivityTransitions.applyPlayerForward(context)
        }
    }
}
