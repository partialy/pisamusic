package cn.partialy.pm.ui.player.apple

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.RectF
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.AudioEffectsActivity
import cn.partialy.pm.activity.LanLinkActivity
import cn.partialy.pm.activity.PlayerActivity
import cn.partialy.pm.activity.ShareDetailActivity
import cn.partialy.pm.activity.StatusBarLyricSettingsActivity
import cn.partialy.pm.databinding.FragmentPlayerAppleMusicBinding
import cn.partialy.pm.listen.supportsListenTogether
import cn.partialy.pm.listen.toSongInfo
import cn.partialy.pm.model.MusicQualityAccessPolicy
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSong
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.network.auth.GuestPlaybackQuotaException
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.dialog.GuestPlaybackQuotaDialog
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.SongOnlineAction
import cn.partialy.pm.ui.dialog.SleepTimerBottomSheet
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.displayPlaybackQualityChoice
import cn.partialy.pm.ui.dialog.formatQualityOptionLabel
import cn.partialy.pm.ui.dialog.readMusicQualityAccessState
import cn.partialy.pm.ui.dialog.showDownloadQualityPicker
import cn.partialy.pm.ui.dialog.showKgLitePlaybackQualityPicker
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.AccompanistLyricsHost
import cn.partialy.pm.ui.player.LyricSettingsScope
import cn.partialy.pm.ui.player.LyricSettingsSheet
import cn.partialy.pm.ui.player.PlaybackSettingsSheet
import cn.partialy.pm.ui.player.PlaybackTuningSheet
import cn.partialy.pm.ui.player.PlayerActionGrid
import cn.partialy.pm.ui.player.PlayerBehindScaleCoordinator
import cn.partialy.pm.ui.player.PlayerHostBridge
import cn.partialy.pm.ui.player.PlayerJellySpringMath
import cn.partialy.pm.ui.player.PlayerPageHostFragment
import cn.partialy.pm.ui.player.PlayerPressScale
import cn.partialy.pm.ui.player.PlayerTargetSnapshot
import cn.partialy.pm.ui.player.SongCoverRequestBinder
import cn.partialy.pm.ui.player.background.DynamicBackgroundSettingsSheet
import cn.partialy.pm.ui.player.background.PlayerBackgroundController
import cn.partialy.pm.ui.player.controller.PlayerListenTogetherController
import cn.partialy.pm.ui.player.controller.PlayerListenTogetherViews
import cn.partialy.pm.ui.player.controller.PlayerLyricsController
import cn.partialy.pm.ui.player.controller.PlayerLyricsViews
import cn.partialy.pm.ui.player.controller.PlayerQueueSheetController
import cn.partialy.pm.ui.player.controller.formatPlayerTime
import cn.partialy.pm.ui.settings.SettingsRegistry
import cn.partialy.pm.ui.widget.PlaybackButtonStateRenderer
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.SongCoverUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 类 Apple Music 播放页 Fragment：
 * - 强制锁定流光封面底盘（支持独立调参）
 * - 独立歌词持久化域 [LyricSettingsScope.APPLE_MUSIC]
 * - 竖屏/横屏记忆封面与歌词态；横屏分栏常驻不隐藏；竖屏歌词态 5 秒自动动画进入纯歌词，轻触下半区动画恢复
 * - 播放/暂停封面平滑缩放动画
 * - 进度条与音量条禁用点击跳转，按下缓慢放大，仅左右拖动生效
 * - 半透明暗色卡片四宫格「更多」菜单
 */
internal class AppleMusicPlayerFragment : Fragment(), PlayerPageHostFragment {

    private val host: PlayerHostBridge
        get() = (parentFragment as? PlayerHostBridge) ?: (requireActivity() as PlayerHostBridge)

    private var _binding: FragmentPlayerAppleMusicBinding? = null
    private val binding get() = _binding!!

    private lateinit var backgroundController: PlayerBackgroundController
    private lateinit var queueController: PlayerQueueSheetController
    private lateinit var lyricsController: PlayerLyricsController
    private lateinit var listenTogetherController: PlayerListenTogetherController
    private lateinit var accompanistHost: AccompanistLyricsHost
    private lateinit var coverRequestBinder: SongCoverRequestBinder
    private lateinit var playbackButtonStateRenderer: PlaybackButtonStateRenderer
    private lateinit var pullDismissController: ApplePullDismissController
    private lateinit var titleSwipeSwitchController: AppleTitleSwipeSwitchController
    private var coverGalleryController: AppleCoverGalleryController? = null

    private val handler = Handler(Looper.getMainLooper())
    private val progressHandler = Handler(Looper.getMainLooper())
    private val smoothInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val pureLyricsInterpolator = PathInterpolator(0.28f, 0.08f, 0.28f, 1.0f)
    private val silkyInterpolator = PathInterpolator(0.33f, 0.05f, 0.35f, 1f)
    private val coverSpringInterpolator = PathInterpolator(0.2f, 0.9f, 0.25f, 1.04f)
    private val coverEntranceInterpolator = OvershootInterpolator(1.55f)

    private var isLandscapeLayout = false
    private var lyricsExpanded = false
    private var isPureLyricsMode = false
    private var galleryModeEnabled = false
    private var pendingEnterGalleryAfterLyricsCollapse = false
    private var remainingTimeMode = true
    private var started = false
    private var progressFrameScheduled = false
    private var scrubbingProgress = false
    private var scrubPreviewMs = 0L
    private var lastRenderedSecond = -1L
    private var lastRenderedDurationSec = -1L
    private var lastSongKey: String? = null
    private var lastSongQueueIndex: Int = -1
    private var coverPlayingApplied: Boolean? = null

    private var navBottomInsetPx = 0
    private var topBarInsetPx = 0
    private var bottomPanelMeasuredHeightPx = 0
    private var lastAlignedPortraitWidthPx = 0
    private var lastLandscapeContainerWidthPx = 0
    private var lastLandscapeContainerHeightPx = 0
    private var pureLyricsAnimator: ValueAnimator? = null
    private var pureLyricsProgress: Float = 0f
    private var coverElevationAnimator: ValueAnimator? = null
    private var galleryTransitionAnimator: ValueAnimator? = null
    private var galleryTransitionProgress: Float = 0f
    private var galleryTransitionRunning = false
    private var pendingEntranceCoverAnimation = false
    private var coverEntranceAnimator: ValueAnimator? = null
    private var portraitTransitionAnimator: ValueAnimator? = null
    private var portraitTransitionProgress: Float = 0f
    private var portraitTransitionRunning = false
    private var portraitTransitionApplier: ((Float) -> Unit)? = null
    private var portraitTransitionGeneration = 0
    private var lastPortraitReflectionTy = 0f
    private var morphActive = false

    private var actionsDialog: Dialog? = null
    private var openingActions: Job? = null
    private var playbackSettingsDialog: Dialog? = null
    private var playbackTuningDialog: Dialog? = null
    private var activeDialogsCount = 0

    private var audioManager: AudioManager? = null
    private var volumeReceiverRegistered = false
    private var sliderTouchActive = false

    // 竖屏纯歌词恢复手势追踪
    private var tapDownX = 0f
    private var tapDownY = 0f
    private var tapTracking = false
    private var tapMoved = false
    private var touchSlopPx = 24f
    private var appliedSideTransportButtons: Boolean? = null

    private val pureLyricsAutoRunnable = Runnable {
        if (canEnterPureLyricsMode()) {
            setPureLyricsMode(true, animated = true)
        }
    }

    private val progressTickRunnable = Runnable {
        progressFrameScheduled = false
        if (started && _binding != null && !scrubbingProgress && isBottomProgressVisible()) {
            renderProgress(allowSchedule = true)
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == VOLUME_CHANGED_ACTION) {
                syncVolumeSliderFromSystem()
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentPlayerAppleMusicBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val activity = host.hostActivity
        val musicController = host.hostMusicController
        val listenTogetherManager = host.hostListenTogetherManager
        val viewScope = viewLifecycleOwner.lifecycleScope

        touchSlopPx = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()
        audioManager = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        isLandscapeLayout = binding.landscapeLyricsColumn != null
        lyricsExpanded = SettingsPrefs.isAppleMusicLyricsExpanded(activity)
        remainingTimeMode = SettingsPrefs.isAppleMusicRemainingTimeMode(activity)

        // 1. 强制锁定流光封面底盘
        backgroundController = PlayerBackgroundController(
            legacyBackground = binding.blurredBgImageView,
            flowingBackground = binding.flowingCoverBackgroundView,
            scope = viewScope,
            scrim = binding.bgScrim,
        ).apply {
            setDynamicEnabled(true)
            setConfig(SettingsPrefs.getPlayerFlowBackgroundConfig(activity))
        }

        // 2. 封面加载器（同步竖屏歌词态顶部小封面与大封面底边倒影，克隆独立 Drawable 外壳共享同一 Bitmap，避免 Callback 互抢导致闪烁）
        coverRequestBinder = SongCoverRequestBinder(binding.coverImageView) { drawable ->
            if (_binding != null) {
                binding.lyricsSmallCover?.setImageDrawable(
                    drawable?.constantState?.newDrawable(resources)?.mutate() ?: drawable,
                )
                binding.coverReflectionView?.setCoverDrawable(drawable)
            }
        }

        // 3. 播放队列抽屉（竖屏底部 / 横屏侧栏）
        queueController = PlayerQueueSheetController(
            activity = activity,
            standardBottomSheet = binding.standardBottomSheet,
            dimOverlay = binding.dimOverlay,
            playlistBottomSheet = binding.playlistBottomSheet,
            musicController = musicController,
            loveManager = host.hostLoveManager,
            listenTogetherManager = listenTogetherManager,
            onVisibilityChanged = { visible ->
                if (visible) cancelPureLyricsTimer() else schedulePureLyricsTimerIfEligible()
            },
        ).apply { setup() }

        // 4. 歌词控制器（独立 APPLE_MUSIC 配置域）
        accompanistHost = AccompanistLyricsHost(binding.accompanistLyrics).apply {
            readPositionMs = ::currentPlaybackPositionMs
            onSeek = listenTogetherManager::requestSeek
            suppressLineTap = { isPureLyricsMode }
        }
        binding.karaokeLyricsView.positionProvider = ::currentPlaybackPositionMs
        binding.karaokeLyricsView.rowGapMultiplier = 1.28f
        binding.karaokeLyricsView.suppressTapHighlight = { _, _ -> isPureLyricsMode }
        lyricsController = PlayerLyricsController(
            activity = activity,
            views = PlayerLyricsViews(
                lyricsRecyclerView = binding.lyricsRecyclerView,
                karaokeLyricsView = binding.karaokeLyricsView,
                accompanistLyrics = binding.accompanistLyrics,
                accompanistLyricsHost = accompanistHost,
                lyricCenterSeekOverlay = binding.lyricCenterSeekOverlay,
                lyricCenterSeekTimeText = binding.lyricCenterSeekTimeText,
                secondaryLyricToggle = binding.secondaryLyricToggle,
                findLyricButton = binding.findLyricButton,
                compactLyrics = null,
                listenTogetherChip = binding.listenTogetherChip,
            ),
            musicController = musicController,
            listenTogetherManager = listenTogetherManager,
            lyricRepository = host.hostLyricRepository,
            localLyricMatches = host.hostLocalLyricMatches,
            songSearch = host.hostSongSearch,
            configManager = host.hostConfigManager,
            scope = viewScope,
            lyricScope = LyricSettingsScope.APPLE_MUSIC,
        ).apply { setup() }

        // 5. 一起听控制器
        listenTogetherController = PlayerListenTogetherController(
            activity = activity,
            views = PlayerListenTogetherViews(
                chip = binding.listenTogetherChip,
                peopleText = binding.listenTogetherChipPeopleText,
                latencyText = binding.listenTogetherChipLatencyText,
                statusDot = binding.listenTogetherChipStatusDot,
                avatarFirst = binding.listenTogetherAvatarFirst,
                avatarSecondContainer = binding.listenTogetherAvatarSecondContainer,
                avatarSecond = binding.listenTogetherAvatarSecond,
                avatarMoreBadge = binding.listenTogetherAvatarMoreBadge,
                previousButton = binding.previousButton,
                nextButton = binding.nextButton,
            ),
            musicController = musicController,
            listenTogetherManager = listenTogetherManager,
            onLaunchScanner = host::requestLaunchListenTogetherScanner,
            onQueueUpdated = { queueController.refreshQueue() },
            onSpacingChanged = { lyricsController.applyListenTogetherSpacing() },
            scope = viewScope,
        ).apply { startObserving() }

        // 6. 整页下拉跟手收起控制器（独立 PlayerActivity 模式下生效；嵌入模式由外层统一交互形变手势接管）
        pullDismissController = ApplePullDismissController(
            cardView = binding.applePlayerRoot,
            backdropView = binding.pullDismissBackdrop,
            isEnabled = { !host.isEmbeddedOverlay && (!isLandscapeLayout || PmAdaptiveMetrics.isTablet(activity)) },
            canStartAt = ::canStartPullDismissAt,
            onDragStateChanged = { dragging ->
                if (dragging) cancelPureLyricsTimer() else schedulePureLyricsTimerIfEligible()
            },
            onPullProgressChanged = { dismissProgress ->
                host.onPlayerPullProgressChanged(dismissProgress)
            },
            onDismissRequested = { offsetY, cornerPx ->
                host.requestPullDismissCollapse(offsetY, cornerPx)
            },
            onDismissCompleted = {
                if (!host.isEmbeddedOverlay) {
                    PlayerBehindScaleCoordinator.restoreImmediate()
                }
                host.finishPlayerImmediately()
            },
        )

        // 7. 大封面态左右滑动标题+歌手区切歌控制器（竖屏大封面态 + 横屏生效）
        titleSwipeSwitchController = AppleTitleSwipeSwitchController(
            container = binding.coverSongTextContainer,
            isEnabled = {
                _binding != null &&
                    !hasBlockingOverlay() &&
                    !sliderTouchActive &&
                    !scrubbingProgress &&
                    !portraitTransitionRunning &&
                    !galleryTransitionRunning &&
                    !pullDismissController.isClosing &&
                    (isLandscapeLayout || !lyricsExpanded)
            },
            canSwitch = { canSwipeSwitchTrack() },
            onSwitch = { direction ->
                when (direction) {
                    AppleTitleSwipeSwitchController.Direction.PREVIOUS -> listenTogetherManager.requestPrevious()
                    AppleTitleSwipeSwitchController.Direction.NEXT -> listenTogetherManager.requestNext()
                }
            },
        )

        // 8. 竖屏 3D 内凹弧面大封面画廊切歌控制器（仅竖屏播放页）
        val galleryPager = binding.coverGalleryPager
        val counterChip = binding.galleryCounterChip
        if (!isLandscapeLayout && galleryPager != null && counterChip != null) {
            coverGalleryController = AppleCoverGalleryController(
                pager = galleryPager,
                counterChip = counterChip,
                canSwitchTrack = ::canSwipeSwitchTrack,
                onCommitSong = ::commitGallerySongSelection,
                onSwitchDenied = {
                    PmMessage.warning(
                        activity,
                        getString(R.string.player_apple_music_gallery_no_permission),
                    )
                },
                onDoubleTapCenter = { setGalleryModeEnabled(false, animated = true) },
                onLongPressCenter = { setGalleryModeEnabled(false, animated = true) },
            )
        }

        // 9. 播控与交互接线
        playbackButtonStateRenderer = PlaybackButtonStateRenderer(binding.playPauseButton)
        setupInteractions()
        setupResponsiveAlignmentObservers()
        applyPhoneLandscapeLayoutOverrides()
        applyTransportLayoutMode(force = true)
        applyInsets()
        val shouldAnimateCoverEntrance = savedInstanceState == null &&
            !host.isEmbeddedOverlay &&
            ValueAnimator.areAnimatorsEnabled() &&
            musicController.isPlaying.value &&
            (isLandscapeLayout || !lyricsExpanded)
        if (shouldAnimateCoverEntrance) {
            pendingEntranceCoverAnimation = true
            coverPlayingApplied = true
            binding.coverCard.scaleX = COVER_ENTRANCE_START_SCALE
            binding.coverCard.scaleY = COVER_ENTRANCE_START_SCALE
            binding.coverCard.cardElevation = 6f * resources.displayMetrics.density
            syncPortraitCoverReflection(COVER_ENTRANCE_START_SCALE)
        }
        updateGalleryModeIcon(false)
        applyLyricsExpandedState(expanded = lyricsExpanded, animated = false)
        syncVolumeSliderFromSystem()
        observeState()
        scheduleEntranceCoverAnimationIfNeeded()

        listenTogetherController.consumePendingJoin(activity.intent, PlayerActivity.EXTRA_LISTEN_TOGETHER_ROOM_ID)
    }

    private fun setupInteractions() {
        val activity = host.hostActivity
        val musicController = host.hostMusicController
        val listenTogetherManager = host.hostListenTogetherManager

        binding.topGrabberContainer.setOnClickListener {
            if (!host.isEmbeddedOverlay && pullDismissController.isInteractiveEnabled()) {
                pullDismissController.triggerDismiss()
            } else {
                host.requestClosePlayer()
            }
        }
        binding.collapsePlayerButton?.setOnClickListener {
            host.requestClosePlayer()
        }

        binding.listenTogetherChip.setOnClickListener { listenTogetherController.showSheet() }
        binding.listenTogetherButton.setOnClickListener { listenTogetherController.showSheet() }
        binding.sleepTimerButton?.setOnClickListener {
            SleepTimerBottomSheet.show(activity, host.hostSleepTimerManager)
        }
        binding.queueButton.setOnClickListener { queueController.open() }
        binding.coverMoreButton.setOnClickListener { openMoreActionsSheet() }
        binding.lyricsMoreButton?.setOnClickListener { openMoreActionsSheet() }

        PlayerPressScale.attach(binding.playModeButton, pressedScale = 0.86f)
        PlayerPressScale.attach(binding.previousButton, pressedScale = 0.86f)
        PlayerPressScale.attach(binding.playPauseButton, pressedScale = 0.86f)
        PlayerPressScale.attach(binding.nextButton, pressedScale = 0.86f)
        PlayerPressScale.attach(binding.loveButton, pressedScale = 0.86f)
        PlayerPressScale.attach(binding.collapsePlayerButton, pressedScale = 0.88f)
        PlayerPressScale.attach(binding.listenTogetherButton, pressedScale = 0.88f)
        PlayerPressScale.attach(binding.galleryModeButton, pressedScale = 0.88f)
        PlayerPressScale.attach(binding.sleepTimerButton, pressedScale = 0.88f)
        PlayerPressScale.attach(binding.lyricsToggleButton, pressedScale = 0.88f)
        PlayerPressScale.attach(binding.queueButton, pressedScale = 0.88f)
        PlayerPressScale.attach(binding.coverMoreButton, pressedScale = 0.88f)
        PlayerPressScale.attach(binding.lyricsMoreButton, pressedScale = 0.88f)
        PlayerPressScale.attach(binding.qualityBadgeTextView, pressedScale = 0.92f)
        PlayerPressScale.attach(binding.totalTimeTextView, pressedScale = 0.92f)
        PlayerPressScale.attach(binding.listenTogetherChip, pressedScale = 0.92f)

        binding.galleryModeButton?.setOnClickListener {
            if (isLandscapeLayout || portraitTransitionRunning) return@setOnClickListener
            if (galleryModeEnabled) {
                setGalleryModeEnabled(false, animated = true)
            } else if (lyricsExpanded) {
                pendingEnterGalleryAfterLyricsCollapse = true
                setLyricsExpandedFromUser(false)
            } else {
                setGalleryModeEnabled(true, animated = true)
            }
        }

        binding.lyricsToggleButton.setOnClickListener {
            pendingEnterGalleryAfterLyricsCollapse = false
            if (!lyricsExpanded && galleryModeEnabled) {
                setGalleryModeEnabled(false, animated = false)
            }
            setLyricsExpandedFromUser(!lyricsExpanded)
        }

        // 竖屏态：双击大封面展开歌词、长按大封面进入 Cover Flow；歌词态双击左上角小封面隐藏歌词
        AppleCoverDoubleTapHelper.attach(
            view = binding.coverCard,
            isEnabled = {
                _binding != null &&
                    !isLandscapeLayout &&
                    !lyricsExpanded &&
                    !galleryModeEnabled &&
                    !galleryTransitionRunning &&
                    !portraitTransitionRunning &&
                    !hasBlockingOverlay()
            },
            onDoubleTap = { setLyricsExpandedFromUser(true) },
            onLongPress = { setGalleryModeEnabled(true, animated = true) },
        )
        AppleCoverDoubleTapHelper.attach(
            view = binding.lyricsSmallCover,
            isEnabled = {
                _binding != null &&
                    !isLandscapeLayout &&
                    lyricsExpanded &&
                    !portraitTransitionRunning &&
                    !hasBlockingOverlay()
            },
            onDoubleTap = { setLyricsExpandedFromUser(false) },
        )

        binding.qualityBadgeTextView.setOnClickListener { openPlaybackQualityPicker() }
        binding.totalTimeTextView.setOnClickListener {
            remainingTimeMode = !remainingTimeMode
            SettingsPrefs.setAppleMusicRemainingTimeMode(activity, remainingTimeMode)
            lastRenderedSecond = -1L
            lastRenderedDurationSec = -1L
            renderProgress(allowSchedule = false)
        }

        binding.playModeButton.setOnClickListener {
            musicController.togglePlayMode()
            updatePlayModeIcon()
        }
        binding.previousButton.setOnClickListener {
            if (::titleSwipeSwitchController.isInitialized) {
                titleSwipeSwitchController.hintSongChangeDirection(AppleTitleSwipeSwitchController.RollDirection.DOWN)
            }
            listenTogetherManager.requestPrevious()
        }
        binding.playPauseButton.setOnClickListener { listenTogetherManager.requestTogglePlayPause() }
        binding.playPauseButton.setOnLongClickListener {
            openPlaybackTuning()
            true
        }
        binding.nextButton.setOnClickListener {
            if (::titleSwipeSwitchController.isInitialized) {
                titleSwipeSwitchController.hintSongChangeDirection(AppleTitleSwipeSwitchController.RollDirection.UP)
            }
            listenTogetherManager.requestNext()
        }
        binding.loveButton.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                musicController.currentSong.value
                    ?.takeIf { MusicSourceRuntime.can(it.type, MusicCapability.FAVORITE) }
                    ?.let { song ->
                        host.hostLoveManager.toggleLikeStatus(song)
                        syncLoveButton(song)
                    }
            }
        }

        // 进度条：禁用点击跳转，按下放大，左右拖动调进度
        binding.appleProgressSlider.listener = object : AppleCapsuleSliderView.Listener {
            override fun onTouchActiveChanged(active: Boolean) {
                sliderTouchActive = active
                if (active) cancelPureLyricsTimer() else schedulePureLyricsTimerIfEligible()
            }

            override fun onScrubStart(fraction: Float) {
                scrubbingProgress = true
                cancelProgressFrame()
                val snapshot = musicController.playbackClockSnapshot.value
                scrubPreviewMs = (fraction * snapshot.durationMs).roundToLong().coerceIn(0L, snapshot.durationMs)
                renderTimeLabels(scrubPreviewMs, snapshot.durationMs, force = true)
            }

            override fun onScrubMove(fraction: Float) {
                val snapshot = musicController.playbackClockSnapshot.value
                scrubPreviewMs = (fraction * snapshot.durationMs).roundToLong().coerceIn(0L, snapshot.durationMs)
                renderTimeLabels(scrubPreviewMs, snapshot.durationMs, force = true)
            }

            override fun onScrubEnd(fraction: Float) {
                val snapshot = musicController.playbackClockSnapshot.value
                val targetMs = (fraction * snapshot.durationMs).roundToLong().coerceIn(0L, snapshot.durationMs)
                scrubbingProgress = false
                if (snapshot.isSeekable && snapshot.durationMs > 0L) {
                    listenTogetherManager.requestSeek(targetMs)
                }
                renderProgress(allowSchedule = true)
            }

            override fun onScrubCancel() {
                scrubbingProgress = false
                renderProgress(allowSchedule = true)
            }
        }

        // 系统媒体音量条：禁用点击跳转，按下放大，左右拖动调音量
        binding.appleVolumeSlider.listener = object : AppleCapsuleSliderView.Listener {
            override fun onTouchActiveChanged(active: Boolean) {
                sliderTouchActive = active
                if (active) cancelPureLyricsTimer() else schedulePureLyricsTimerIfEligible()
            }

            override fun onScrubMove(fraction: Float) {
                applySystemVolumeFraction(fraction)
            }

            override fun onScrubEnd(fraction: Float) {
                applySystemVolumeFraction(fraction)
            }
        }

        binding.bottomControlsPanel.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.height > 0 && v.height != bottomPanelMeasuredHeightPx) {
                bottomPanelMeasuredHeightPx = v.height
                if (!isLandscapeLayout && lyricsExpanded) {
                    applyPureLyricsProgress(pureLyricsProgress)
                } else if (isLandscapeLayout) {
                    applyLandscapeGeometry(expanded = lyricsExpanded, animated = false)
                }
            }
        }

        updatePlayModeIcon()
    }

    private fun observeState() {
        val activity = host.hostActivity
        val musicController = host.hostMusicController
        val configManager = host.hostConfigManager
        val localMediaCovers = host.hostLocalMediaCovers
        val viewScope = viewLifecycleOwner.lifecycleScope

        viewScope.launch {
            combine(
                musicController.playbackState,
                musicController.isPlaying,
            ) { state, isPlaying -> state to isPlaying }
                .collect { (playbackState, isPlaying) ->
                    playbackButtonStateRenderer.render(playbackState, isPlaying)
                    accompanistHost.setPlaying(isPlaying)
                    applyCoverPlaybackScale(isPlaying = isPlaying, animated = coverPlayingApplied != null)
                    lyricsController.updateTime(currentPlaybackPositionMs())
                    renderProgress(allowSchedule = true)
                }
        }

        viewScope.launch {
            combine(musicController.currentSong, configManager.runtimeChanges, localMediaCovers.versions) { song, runtime, versions ->
                Triple(song, runtime, song?.takeIf { it.type == SongType.LOCAL }?.let { versions[it.id] } ?: 0L)
            }.distinctUntilChanged()
                .collectLatest { (song, _, coverVersion) ->
                    if (song == null) {
                        queueController.setCurrentPlayingSong(null)
                        bindSongUi(null)
                        backgroundController.bindFallback("apple-empty")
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

                    bindSongUi(displaySong)
                    val bgKey = if (song.type == SongType.LOCAL) "$songKey:cover:$coverVersion" else songKey
                    val bgModel = if (song.type == SongType.LOCAL) {
                        SongCoverUrl.buildLocalCoverUrl(song.id, coverVersion)
                    } else {
                        SongCoverUrl.getSongCoverData(displaySong, SongCoverUrl.SIZE_XLARGE)
                    }
                    backgroundController.bind(
                        songKey = bgKey,
                        model = bgModel,
                    )
                }
        }

        viewScope.launch {
            combine(musicController.currentSong, musicController.activePlaybackSource) { song, active ->
                val expectedMediaId = song?.let { "${it.type}_${it.id}" }
                expectedMediaId != null &&
                    active != null &&
                    active.mediaId == expectedMediaId &&
                    active.isSwitched
            }.collect { switched ->
                bindSourceSwitchTag(switched)
            }
        }

        viewScope.launch {
            musicController.playbackTuningState.collect { state ->
                val adjustment = state.activeAdjustment()
                val label = adjustment?.let { (speed, pitch) ->
                    val speedText = if (speed == 10) null else activity.getString(R.string.playback_tuning_label_speed, speed / 10, speed % 10)
                    val pitchText = when {
                        pitch > 0 -> activity.getString(R.string.playback_tuning_label_raise, pitch)
                        pitch < 0 -> activity.getString(R.string.playback_tuning_label_lower, -pitch)
                        else -> null
                    }
                    when {
                        speedText != null && pitchText != null -> activity.getString(R.string.playback_tuning_label_combined, speedText, pitchText)
                        else -> speedText ?: pitchText
                    }
                }
                binding.playbackTuningLabel.text = label.orEmpty()
                binding.playbackTuningLabel.visibility = if (label == null) View.GONE else View.VISIBLE
            }
        }

        viewScope.launch {
            host.hostLoveManager.loveListFlow.collect {
                musicController.currentSong.value?.let { syncLoveButton(it) }
            }
        }

        viewScope.launch {
            host.hostListenTogetherManager.state.collect { state ->
                val active = state.room != null
                binding.listenTogetherButton.imageTintList = ColorStateList.valueOf(
                    if (active) Color.parseColor("#34D399") else Color.parseColor("#CCFFFFFF"),
                )
            }
        }

        viewScope.launch {
            host.hostSleepTimerManager.state.collect { state ->
                binding.sleepTimerButton?.imageTintList = ColorStateList.valueOf(
                    if (state.active) Color.parseColor("#34D399") else Color.parseColor("#CCFFFFFF"),
                )
            }
        }

        if (!isLandscapeLayout && coverGalleryController != null) {
            viewScope.launch {
                combine(
                    musicController.playList,
                    musicController.currentIndex,
                    musicController.currentSong,
                    host.hostListenTogetherManager.state,
                ) { playList, currentIdx, currentSong, ltState ->
                    val queueSongs = if (ltState.enabled && ltState.room != null) {
                        ltState.queue.items.mapNotNull { it.song.toSongInfo() }
                    } else {
                        playList
                    }
                    Triple(queueSongs, currentSong?.let(::songIdentityKey), currentIdx)
                }.collect { (queueSongs, currentKey, currentIdx) ->
                    coverGalleryController?.submitQueue(queueSongs, currentKey, currentIdx)
                }
            }
            viewScope.launch {
                localMediaCovers.versions.collect { versions ->
                    coverGalleryController?.onLocalCoverVersionsChanged(versions)
                }
            }
        }

        viewScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var lastPlaying: Boolean? = null
                musicController.playbackClockSnapshot.collect { snapshot ->
                    renderProgress(allowSchedule = true)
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

    private fun bindSongUi(song: SongInfo?) {
        val activity = host.hostActivity
        val key = song?.let { "${it.type}:${it.id}" }
        val hadPrevious = lastSongKey != null
        val changed = key != lastSongKey
        lastSongKey = key

        val currentIdx = host.hostMusicController.currentIndex.value
        val totalCount = host.hostMusicController.playList.value.size
        val fallbackDirection = AppleTitleSwipeSwitchController.resolveRollDirection(
            previousIndex = lastSongQueueIndex,
            currentIndex = currentIdx,
            totalCount = totalCount,
        )
        if (currentIdx >= 0) {
            lastSongQueueIndex = currentIdx
        }

        val title = song?.name ?: getString(R.string.song_name)
        val artist = song?.artist ?: getString(R.string.singer)
        val canOpenArtist = song != null && cn.partialy.pm.ui.artist.ArtistNavigator.canOpen(song)
        val artistClick = if (canOpenArtist) {
            View.OnClickListener { song?.let { cn.partialy.pm.ui.artist.ArtistNavigator.openSong(activity, it) } }
        } else {
            null
        }

        val applyTextAndTags: () -> Unit = {
            binding.coverSongTitle.text = title
            binding.coverArtistText.text = artist
            binding.coverArtistText.setOnClickListener(artistClick)
            binding.coverArtistText.isClickable = canOpenArtist

            binding.lyricsSongTitle?.text = title
            binding.lyricsArtistText?.text = artist
            binding.lyricsArtistText?.setOnClickListener(artistClick)
            binding.lyricsArtistText?.isClickable = canOpenArtist

            if (song == null) {
                SongSourceTagBinder.hide(binding.songSourceTagTextView)
                binding.lyricsSongSourceTagTextView?.let(SongSourceTagBinder::hide)
                bindSourceSwitchTag(false)
            } else {
                SongSourceTagBinder.bind(binding.songSourceTagTextView, song.type, SongSourceTagBinder.Surface.ON_DARK)
                binding.lyricsSongSourceTagTextView?.let {
                    SongSourceTagBinder.bind(it, song.type, SongSourceTagBinder.Surface.ON_DARK)
                }
            }
        }

        if (changed && hadPrevious && song != null && !portraitTransitionRunning && ::titleSwipeSwitchController.isInitialized) {
            titleSwipeSwitchController.transitionSongText(
                secondaryContainer = binding.lyricsSongTextContainer,
                fallbackDirection = fallbackDirection,
                applyNewContent = applyTextAndTags,
            )
        } else {
            applyTextAndTags()
        }

        coverRequestBinder.bind(song, crossfade = changed)

        val canFav = song != null && MusicSourceRuntime.can(song.type, MusicCapability.FAVORITE)
        binding.loveButton.isEnabled = canFav
        binding.loveButton.alpha = if (canFav) 1f else 0.35f
        if (song != null) syncLoveButton(song)

        updateQualityBadge(song)
    }

    private fun bindSourceSwitchTag(switched: Boolean) {
        val coverTag = binding.songSourceSwitchTagTextView
        val lyricsTag = binding.lyricsSongSourceSwitchTagTextView
        if (switched) {
            SongSourceTagBinder.bindSwitchTag(coverTag, SongSourceTagBinder.Surface.ON_DARK)
            coverTag.setOnClickListener { showSourceSwitchSheet() }
            lyricsTag?.let {
                SongSourceTagBinder.bindSwitchTag(it, SongSourceTagBinder.Surface.ON_DARK)
                it.setOnClickListener { showSourceSwitchSheet() }
            }
        } else {
            SongSourceTagBinder.hide(coverTag)
            coverTag.setOnClickListener(null)
            coverTag.isClickable = false
            lyricsTag?.let {
                SongSourceTagBinder.hide(it)
                it.setOnClickListener(null)
                it.isClickable = false
            }
        }
    }

    private fun updateQualityBadge(song: SongInfo?) {
        val activity = host.hostActivity
        val badge = binding.qualityBadgeTextView
        if (song == null) {
            badge.visibility = View.INVISIBLE
            return
        }
        if (song.type == SongType.LOCAL) {
            badge.visibility = View.VISIBLE
            badge.text = "本地"
            badge.isClickable = false
            return
        }
        if (!MusicSourceRuntime.can(song.type, MusicCapability.QUALITY)) {
            badge.visibility = View.INVISIBLE
            return
        }
        val access = activity.readMusicQualityAccessState()
        val choice = displayPlaybackQualityChoice(activity, song.type, access)
        val rawLabel = formatQualityOptionLabel(activity, song.type, choice)
            .substringBefore("(")
            .substringBefore("（")
            .trim()
        badge.visibility = View.VISIBLE
        badge.text = rawLabel.ifBlank { getString(R.string.player_apple_music_quality_default) }
        badge.isClickable = true
    }

    private fun setupResponsiveAlignmentObservers() {
        binding.coverCard.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.width > 0 && v.height > 0) {
                v.pivotX = v.width * 0.5f
                v.pivotY = v.height * 0.5f
            }
        }
        if (isLandscapeLayout) {
            binding.landscapeMainContainer?.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (v.width > 0 && v.height > 0 &&
                    (v.width != lastLandscapeContainerWidthPx || v.height != lastLandscapeContainerHeightPx)
                ) {
                    lastLandscapeContainerWidthPx = v.width
                    lastLandscapeContainerHeightPx = v.height
                    applyLandscapeGeometry(expanded = lyricsExpanded, animated = false)
                }
            }
        } else {
            val relayoutPortrait = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                applyPortraitAlignedGeometry()
            }
            binding.contentLayout.addOnLayoutChangeListener(relayoutPortrait)
            binding.coverArtworkWrapper.addOnLayoutChangeListener(relayoutPortrait)
        }
    }

    private fun applyPortraitAlignedGeometry() {
        if (_binding == null || isLandscapeLayout || portraitTransitionRunning || galleryTransitionRunning) return
        val rootW = binding.contentLayout.width
        val rootH = binding.contentLayout.height
        if (rootW <= 0 || rootH <= 0) return

        val density = resources.displayMetrics.density
        val minSideMargin = (28f * density).roundToInt()
        val maxByWidth = (rootW - minSideMargin * 2).coerceAtLeast((180f * density).roundToInt())
        val maxTabletWidth = (460f * density).roundToInt()
        val wrapperH = binding.coverArtworkWrapper.height.takeIf { it > 0 }
            ?: (rootH - topBarInsetPx - navBottomInsetPx - (bottomPanelMeasuredHeightPx.takeIf { it > 0 } ?: (236f * density).roundToInt()) - (112f * density).roundToInt())
        val maxByHeight = (wrapperH - (14f * density).roundToInt()).coerceAtLeast((180f * density).roundToInt())
        val alignedWidth = minOf(maxByWidth, maxTabletWidth, maxByHeight)

        coverGalleryController?.updateGeometry(alignedWidth, rootW, wrapperH)

        if (alignedWidth == lastAlignedPortraitWidthPx && binding.coverCard.layoutParams.width == alignedWidth) {
            return
        }
        lastAlignedPortraitWidthPx = alignedWidth

        val sidePad = ((rootW - alignedWidth) / 2).coerceAtLeast(minSideMargin)
        binding.coverCard.updateLayoutParams {
            width = alignedWidth
            height = alignedWidth
        }
        binding.coverCard.pivotX = alignedWidth * 0.5f
        binding.coverCard.pivotY = alignedWidth * 0.5f

        val reflectionHeight = (alignedWidth * AppleCoverGalleryMath.GALLERY_REFLECTION_HEIGHT_RATIO).roundToInt()
            .coerceAtLeast((44f * density).roundToInt())
        binding.coverReflectionView?.updateLayoutParams {
            width = alignedWidth
            height = reflectionHeight
        }
        syncPortraitCoverReflection(binding.coverCard.scaleX, binding.coverCard.translationY)

        binding.coverSongInfoRow.updateLayoutParams {
            width = alignedWidth
        }
        binding.bottomControlsPanel.updatePadding(left = sidePad, right = sidePad)
    }

    private data class LandscapeMetrics(
        val coverSizePx: Int,
        val leftColumnWidthPx: Int,
        val lyricsWidthPx: Int,
        val coverToControlsGapPx: Int,
        val expandedLeftTx: Float,
        val collapsedLeftTx: Float,
        val expandedLyricsTx: Float,
    )

    private fun isPhoneLandscape(): Boolean =
        isLandscapeLayout && !PmAdaptiveMetrics.isTablet(host.hostActivity)

    /** 手机横屏空间紧凑：隐藏顶部把手与左侧「一起听 / 闹钟」，让左侧封面与 5 键播控拥有完整纵向高度。 */
    private fun applyPhoneLandscapeLayoutOverrides() {
        if (!isPhoneLandscape()) return
        val density = resources.displayMetrics.density
        binding.topGrabberContainer.visibility = View.GONE
        binding.landscapeLeftUtilityGroup?.visibility = View.GONE
        binding.collapsePlayerButton?.visibility = View.VISIBLE

        binding.landscapeMainContainer?.updateLayoutParams<androidx.constraintlayout.widget.ConstraintLayout.LayoutParams> {
            bottomToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
            bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
        }
        binding.coverSongInfoRow.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            bottomMargin = (4f * density).roundToInt()
        }
        binding.transportRow.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            height = (44f * density).roundToInt()
            topMargin = (4f * density).roundToInt()
        }
        binding.volumeRow.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            height = (24f * density).roundToInt()
            topMargin = (4f * density).roundToInt()
        }
        binding.landscapeLyricsColumn?.setPadding(
            0,
            (4f * density).roundToInt(),
            0,
            (44f * density).roundToInt(),
        )
    }

    /**
     * 根据「播控两侧显示收藏与播放模式」开关动态调整播控区与底部功能行：
     * - 开启（默认）：播放模式与收藏留在主播控左右两侧，底部保持原 4 键布局；
     * - 关闭：隐藏主播控两侧按键并放大三大金刚键，将播放模式与收藏移至底部功能行（竖屏 6 键均匀排布，
     *   横屏同步并入底部工具组），同时略微上抬进度条与大封面、紧凑歌词底距。
     */
    private fun applyTransportLayoutMode(force: Boolean = false) {
        if (_binding == null) return
        val showSide = SettingsPrefs.isAppleMusicSideTransportButtonsEnabled(host.hostActivity)
        if (!force && appliedSideTransportButtons == showSide) return
        appliedSideTransportButtons = showSide

        val density = resources.displayMetrics.density
        fun dp(value: Float): Int = (value * density).roundToInt()
        fun detach(view: View?) {
            (view?.parent as? ViewGroup)?.removeView(view)
        }
        fun makeSpacer(): android.widget.Space = android.widget.Space(requireContext()).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        }

        val transport = binding.transportRow
        val playMode = binding.playModeButton
        val prev = binding.previousButton
        val playPause = binding.playPauseButton
        val next = binding.nextButton
        val love = binding.loveButton

        detach(playMode)
        detach(prev)
        detach(playPause)
        detach(next)
        detach(love)
        transport.removeAllViews()

        if (!isLandscapeLayout) {
            if (showSide) {
                transport.setPadding(0, 0, 0, 0)
                transport.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    height = dp(64f)
                    topMargin = dp(12f)
                }
                playMode.setPadding(dp(11f), dp(11f), dp(11f), dp(11f))
                prev.setPadding(dp(9f), dp(9f), dp(9f), dp(9f))
                playPause.setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
                next.setPadding(dp(9f), dp(9f), dp(9f), dp(9f))
                love.setPadding(dp(11f), dp(11f), dp(11f), dp(11f))

                transport.addView(playMode, LinearLayout.LayoutParams(0, dp(44f), 1f))
                transport.addView(prev, LinearLayout.LayoutParams(0, dp(50f), 1.15f))
                transport.addView(playPause, LinearLayout.LayoutParams(0, dp(60f), 1.3f))
                transport.addView(next, LinearLayout.LayoutParams(0, dp(50f), 1.15f))
                transport.addView(love, LinearLayout.LayoutParams(0, dp(44f), 1f))

                binding.volumeRow.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    topMargin = dp(10f)
                }
                binding.bottomUtilityRow.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    height = dp(44f)
                    topMargin = dp(10f)
                }
                binding.topGrabberContainer.updatePadding(bottom = dp(12f))
                binding.coverSongInfoRow.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    bottomMargin = dp(8f)
                }

                val util = binding.bottomUtilityRow
                val lt = binding.listenTogetherButton
                val gallery = binding.galleryModeButton
                val lyrics = binding.lyricsToggleButton
                val queue = binding.queueButton
                detach(lt)
                detach(gallery)
                detach(lyrics)
                detach(queue)
                util.removeAllViews()

                lt.visibility = View.VISIBLE
                lt.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
                gallery?.setPadding(dp(7f), dp(7f), dp(7f), dp(7f))
                lyrics.setPadding(dp(7f), dp(7f), dp(7f), dp(7f))
                queue.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))

                util.addView(lt, LinearLayout.LayoutParams(dp(40f), dp(40f)))
                if (gallery != null) {
                    util.addView(makeSpacer())
                    util.addView(gallery, LinearLayout.LayoutParams(dp(38f), dp(38f)))
                }
                util.addView(makeSpacer())
                util.addView(lyrics, LinearLayout.LayoutParams(dp(38f), dp(38f)))
                util.addView(makeSpacer())
                util.addView(queue, LinearLayout.LayoutParams(dp(40f), dp(40f)))
            } else {
                transport.setPadding(dp(10f), 0, dp(10f), 0)
                transport.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    height = dp(82f)
                    topMargin = dp(18f)
                }
                prev.setPadding(dp(9f), dp(9f), dp(9f), dp(9f))
                playPause.setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
                next.setPadding(dp(9f), dp(9f), dp(9f), dp(9f))

                transport.addView(prev, LinearLayout.LayoutParams(0, dp(70f), 1f))
                transport.addView(playPause, LinearLayout.LayoutParams(0, dp(78f), 1.18f))
                transport.addView(next, LinearLayout.LayoutParams(0, dp(70f), 1f))

                binding.volumeRow.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    topMargin = dp(14f)
                }
                binding.bottomUtilityRow.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    height = dp(46f)
                    topMargin = dp(14f)
                }
                binding.topGrabberContainer.updatePadding(bottom = dp(4f))
                binding.coverSongInfoRow.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    bottomMargin = dp(4f)
                }

                val util = binding.bottomUtilityRow
                val lt = binding.listenTogetherButton
                val gallery = binding.galleryModeButton
                val lyrics = binding.lyricsToggleButton
                val queue = binding.queueButton
                detach(lt)
                detach(gallery)
                detach(lyrics)
                detach(queue)
                util.removeAllViews()

                val btnSize = dp(38f)
                val showListenTogether = PmAdaptiveMetrics.isTablet(host.hostActivity)
                lt.visibility = if (showListenTogether) View.VISIBLE else View.GONE
                lt.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
                playMode.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
                love.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
                gallery?.setPadding(dp(7f), dp(7f), dp(7f), dp(7f))
                lyrics.setPadding(dp(7f), dp(7f), dp(7f), dp(7f))
                queue.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))

                if (showListenTogether) {
                    util.addView(lt, LinearLayout.LayoutParams(btnSize, btnSize))
                    util.addView(makeSpacer())
                }
                util.addView(playMode, LinearLayout.LayoutParams(btnSize, btnSize))
                util.addView(makeSpacer())
                util.addView(love, LinearLayout.LayoutParams(btnSize, btnSize))
                if (gallery != null) {
                    util.addView(makeSpacer())
                    util.addView(gallery, LinearLayout.LayoutParams(btnSize, btnSize))
                }
                util.addView(makeSpacer())
                util.addView(lyrics, LinearLayout.LayoutParams(btnSize, btnSize))
                util.addView(makeSpacer())
                util.addView(queue, LinearLayout.LayoutParams(btnSize, btnSize))
            }

            binding.bottomControlsPanel.post {
                if (_binding == null) return@post
                bottomPanelMeasuredHeightPx = binding.bottomControlsPanel.height
                lastAlignedPortraitWidthPx = 0
                applyPortraitAlignedGeometry()
                if (lyricsExpanded) {
                    applyPureLyricsProgress(pureLyricsProgress)
                }
            }
            return
        }

        // 横屏模式（平板横屏 & 手机横屏）
        val phoneLandscape = isPhoneLandscape()
        val leftGroup = binding.landscapeLeftUtilityGroup
        val rightGroup = binding.landscapeRightUtilityGroup
        val lt = binding.listenTogetherButton
        val sleep = binding.sleepTimerButton
        val collapse = binding.collapsePlayerButton
        val lyrics = binding.lyricsToggleButton
        val queue = binding.queueButton

        detach(lt)
        detach(sleep)
        detach(collapse)
        detach(lyrics)
        detach(queue)
        leftGroup?.removeAllViews()
        rightGroup?.removeAllViews()

        if (showSide) {
            transport.setPadding(0, 0, 0, 0)
            transport.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                height = dp(if (phoneLandscape) 44f else 48f)
                topMargin = dp(if (phoneLandscape) 4f else 8f)
            }
            playMode.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            prev.setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            playPause.setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            next.setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            love.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))

            transport.addView(playMode, LinearLayout.LayoutParams(0, dp(38f), 1f))
            transport.addView(prev, LinearLayout.LayoutParams(0, dp(42f), 1.15f))
            transport.addView(playPause, LinearLayout.LayoutParams(0, dp(48f), 1.3f))
            transport.addView(next, LinearLayout.LayoutParams(0, dp(42f), 1.15f))
            transport.addView(love, LinearLayout.LayoutParams(0, dp(38f), 1f))

            lt.visibility = View.VISIBLE
            lt.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            sleep?.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            leftGroup?.addView(lt, LinearLayout.LayoutParams(dp(40f), dp(40f)))
            if (sleep != null) {
                leftGroup?.addView(makeSpacer())
                leftGroup?.addView(sleep, LinearLayout.LayoutParams(dp(40f), dp(40f)))
            }

            if (collapse != null) {
                collapse.visibility = if (phoneLandscape) View.VISIBLE else View.GONE
                collapse.setPadding(dp(7f), dp(7f), dp(7f), dp(7f))
                rightGroup?.addView(collapse, LinearLayout.LayoutParams(dp(38f), dp(38f)))
            }
            lyrics.setPadding(dp(7f), dp(7f), dp(7f), dp(7f))
            rightGroup?.addView(
                lyrics,
                LinearLayout.LayoutParams(dp(38f), dp(38f)).apply {
                    marginStart = if (phoneLandscape) dp(12f) else 0
                },
            )
            queue.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            rightGroup?.addView(
                queue,
                LinearLayout.LayoutParams(dp(40f), dp(40f)).apply {
                    marginStart = dp(16f)
                },
            )
        } else {
            transport.setPadding(dp(10f), 0, dp(10f), 0)
            transport.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                height = dp(if (phoneLandscape) 54f else 62f)
                topMargin = dp(if (phoneLandscape) 4f else 10f)
            }
            val sideH = dp(if (phoneLandscape) 50f else 58f)
            val centerH = dp(if (phoneLandscape) 54f else 62f)
            prev.setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            playPause.setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            next.setPadding(dp(6f), dp(6f), dp(6f), dp(6f))

            transport.addView(prev, LinearLayout.LayoutParams(0, sideH, 1f))
            transport.addView(playPause, LinearLayout.LayoutParams(0, centerH, 1.18f))
            transport.addView(next, LinearLayout.LayoutParams(0, sideH, 1f))

            val btnSize = dp(38f)
            lt.visibility = View.VISIBLE
            lt.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            playMode.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            love.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            sleep?.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            lyrics.setPadding(dp(7f), dp(7f), dp(7f), dp(7f))
            queue.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))

            if (phoneLandscape) {
                leftGroup?.addView(lt, LinearLayout.LayoutParams(btnSize, btnSize))
                if (sleep != null) {
                    leftGroup?.addView(makeSpacer())
                    leftGroup?.addView(sleep, LinearLayout.LayoutParams(btnSize, btnSize))
                }
                if (collapse != null) {
                    collapse.visibility = View.VISIBLE
                    collapse.setPadding(dp(7f), dp(7f), dp(7f), dp(7f))
                    rightGroup?.addView(collapse, LinearLayout.LayoutParams(btnSize, btnSize))
                }
                rightGroup?.addView(playMode, LinearLayout.LayoutParams(btnSize, btnSize).apply { marginStart = dp(10f) })
                rightGroup?.addView(love, LinearLayout.LayoutParams(btnSize, btnSize).apply { marginStart = dp(10f) })
                rightGroup?.addView(lyrics, LinearLayout.LayoutParams(btnSize, btnSize).apply { marginStart = dp(10f) })
                rightGroup?.addView(queue, LinearLayout.LayoutParams(btnSize, btnSize).apply { marginStart = dp(10f) })
            } else {
                leftGroup?.addView(lt, LinearLayout.LayoutParams(btnSize, btnSize))
                leftGroup?.addView(makeSpacer())
                leftGroup?.addView(playMode, LinearLayout.LayoutParams(btnSize, btnSize))
                leftGroup?.addView(makeSpacer())
                leftGroup?.addView(love, LinearLayout.LayoutParams(btnSize, btnSize))
                if (sleep != null) {
                    leftGroup?.addView(makeSpacer())
                    leftGroup?.addView(sleep, LinearLayout.LayoutParams(btnSize, btnSize))
                }

                if (collapse != null) {
                    collapse.visibility = View.GONE
                    rightGroup?.addView(collapse, LinearLayout.LayoutParams(btnSize, btnSize))
                }
                rightGroup?.addView(lyrics, LinearLayout.LayoutParams(btnSize, btnSize))
                rightGroup?.addView(queue, LinearLayout.LayoutParams(dp(40f), dp(40f)).apply { marginStart = dp(16f) })
            }
        }

        binding.landscapeMainContainer?.post {
            if (_binding != null) {
                applyLandscapeGeometry(expanded = lyricsExpanded, animated = false)
            }
        }
    }

    private fun computeLandscapeMetrics(): LandscapeMetrics? {
        val container = binding.landscapeMainContainer ?: return null
        val usableW = container.width - container.paddingLeft - container.paddingRight
        val usableH = container.height - container.paddingTop - container.paddingBottom
        if (usableW <= 0 || usableH <= 0) return null

        val density = resources.displayMetrics.density
        val phoneLandscape = isPhoneLandscape()
        val isCompactHeight = usableH < (420f * density).roundToInt()
        val coverToControlsGapPx = when {
            phoneLandscape -> (8f * density).roundToInt()
            isCompactHeight -> (10f * density).roundToInt()
            else -> (usableH * 0.036f).roundToInt().coerceIn((16f * density).roundToInt(), (26f * density).roundToInt())
        }
        val bottomPanelH = binding.bottomControlsPanel.height
            .takeIf { it > 0 }
            ?: ((if (phoneLandscape) 156f else 184f) * density).roundToInt()
        val verticalBreathingPx = ((if (phoneLandscape || isCompactHeight) 4f else 8f) * density).roundToInt()
        val availCoverH = (usableH - bottomPanelH - coverToControlsGapPx - verticalBreathingPx)
            .coerceAtLeast(((if (phoneLandscape) 96f else 136f) * density).roundToInt())
        val maxCoverByW = minOf((usableW * (if (phoneLandscape) 0.42f else 0.44f)).roundToInt(), (480f * density).roundToInt())
            .coerceAtLeast(((if (phoneLandscape) 140f else 180f) * density).roundToInt())
        val coverSizePx = minOf(maxCoverByW, availCoverH)
        val leftColumnWidthPx = if (phoneLandscape) {
            maxOf(coverSizePx, minOf((usableW * 0.42f).roundToInt(), (268f * density).roundToInt()))
        } else {
            maxOf(coverSizePx, minOf(maxCoverByW, (256f * density).roundToInt()))
        }
        val gapPx = (usableW * 0.072f).roundToInt().coerceIn((32f * density).roundToInt(), (78f * density).roundToInt())
        val rawLyricsW = (usableW - leftColumnWidthPx - gapPx).coerceAtLeast((220f * density).roundToInt())

        // 超宽横屏黄金比例平衡：适度收拢左右两栏，避免左侧偏小、右侧歌词过宽
        val idealMaxLyricsW = maxOf((leftColumnWidthPx * 1.48f).roundToInt(), (460f * density).roundToInt())
        val excessW = (rawLyricsW - idealMaxLyricsW).coerceAtLeast(0)
        val stageInsetX = excessW * 0.38f
        val lyricsWidthPx = (rawLyricsW - (stageInsetX * 2f).roundToInt())
            .coerceAtLeast((240f * density).roundToInt())
        val expandedLeftTx = stageInsetX
        val collapsedLeftTx = ((usableW - leftColumnWidthPx) * 0.5f).coerceAtLeast(0f)
        val expandedLyricsTx = -stageInsetX
        return LandscapeMetrics(
            coverSizePx = coverSizePx,
            leftColumnWidthPx = leftColumnWidthPx,
            lyricsWidthPx = lyricsWidthPx,
            coverToControlsGapPx = coverToControlsGapPx,
            expandedLeftTx = expandedLeftTx,
            collapsedLeftTx = collapsedLeftTx,
            expandedLyricsTx = expandedLyricsTx,
        )
    }

    private fun applyLandscapeGeometry(expanded: Boolean, animated: Boolean) {
        val lyricsCol = binding.landscapeLyricsColumn ?: return
        val leftCol = binding.landscapeLeftColumn ?: return
        val metrics = computeLandscapeMetrics() ?: return
        val density = resources.displayMetrics.density

        if (leftCol.layoutParams.width != metrics.leftColumnWidthPx) {
            leftCol.updateLayoutParams { width = metrics.leftColumnWidthPx }
        }
        if (binding.coverArtworkWrapper.layoutParams.height != metrics.coverSizePx) {
            binding.coverArtworkWrapper.updateLayoutParams { height = metrics.coverSizePx }
        }
        if (binding.coverCard.layoutParams.width != metrics.coverSizePx ||
            binding.coverCard.layoutParams.height != metrics.coverSizePx
        ) {
            binding.coverCard.updateLayoutParams {
                width = metrics.coverSizePx
                height = metrics.coverSizePx
            }
            binding.coverCard.pivotX = metrics.coverSizePx * 0.5f
            binding.coverCard.pivotY = metrics.coverSizePx * 0.5f
        }
        val panelParams = binding.bottomControlsPanel.layoutParams as? ViewGroup.MarginLayoutParams
        if (binding.bottomControlsPanel.layoutParams.width != metrics.leftColumnWidthPx ||
            (panelParams != null && panelParams.topMargin != metrics.coverToControlsGapPx)
        ) {
            binding.bottomControlsPanel.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                width = metrics.leftColumnWidthPx
                topMargin = metrics.coverToControlsGapPx
            }
        }
        if (lyricsCol.layoutParams.width != metrics.lyricsWidthPx) {
            lyricsCol.updateLayoutParams { width = metrics.lyricsWidthPx }
        }

        val targetLeftTx = if (expanded) metrics.expandedLeftTx else metrics.collapsedLeftTx
        val targetLyricsTx = metrics.expandedLyricsTx
        val hiddenLyricsTx = targetLyricsTx + 24f * density
        val iconPadPx = (8f * density).roundToInt()
        val leftUtilityGroup = binding.landscapeLeftUtilityGroup
        val rightUtilityGroup = binding.landscapeRightUtilityGroup
        val targetLeftUtilityW = metrics.leftColumnWidthPx + iconPadPx * 2
        if (leftUtilityGroup != null && leftUtilityGroup.layoutParams.width != targetLeftUtilityW) {
            leftUtilityGroup.updateLayoutParams { width = targetLeftUtilityW }
        }
        val targetLeftUtilityTx = if (expanded || metrics.collapsedLeftTx < 116f * density) {
            metrics.expandedLeftTx - iconPadPx
        } else {
            metrics.collapsedLeftTx - iconPadPx
        }
        val targetRightUtilityTx = metrics.expandedLyricsTx + iconPadPx
        rightUtilityGroup?.translationX = targetRightUtilityTx

        val canAnimate = animated && ValueAnimator.areAnimatorsEnabled()

        leftCol.animate().cancel()
        lyricsCol.animate().cancel()
        leftUtilityGroup?.animate()?.cancel()

        if (!canAnimate) {
            leftCol.translationX = targetLeftTx
            leftUtilityGroup?.translationX = targetLeftUtilityTx
            if (expanded) {
                lyricsCol.visibility = View.VISIBLE
                lyricsCol.alpha = 1f
                lyricsCol.translationX = targetLyricsTx
            } else {
                lyricsCol.alpha = 0f
                lyricsCol.translationX = hiddenLyricsTx
                lyricsCol.visibility = View.INVISIBLE
            }
            return
        }

        leftCol.animate()
            .translationX(targetLeftTx)
            .setDuration(520L)
            .setInterpolator(silkyInterpolator)
            .start()
        leftUtilityGroup?.animate()
            ?.translationX(targetLeftUtilityTx)
            ?.setDuration(520L)
            ?.setInterpolator(silkyInterpolator)
            ?.start()

        if (expanded) {
            if (lyricsCol.visibility != View.VISIBLE) {
                lyricsCol.alpha = 0f
                lyricsCol.translationX = hiddenLyricsTx
                lyricsCol.visibility = View.VISIBLE
            }
            lyricsCol.animate()
                .alpha(1f)
                .translationX(targetLyricsTx)
                .setStartDelay(90L)
                .setDuration(400L)
                .setInterpolator(silkyInterpolator)
                .start()
        } else {
            lyricsCol.animate()
                .alpha(0f)
                .translationX(hiddenLyricsTx)
                .setStartDelay(0L)
                .setDuration(300L)
                .setInterpolator(silkyInterpolator)
                .withEndAction {
                    if (_binding != null && !lyricsExpanded) {
                        lyricsCol.visibility = View.INVISIBLE
                    }
                }
                .start()
        }
    }

    private fun scheduleEntranceCoverAnimationIfNeeded() {
        if (!pendingEntranceCoverAnimation || _binding == null) return
        binding.coverCard.doOnPreDraw {
            val b = _binding ?: return@doOnPreDraw
            if (!pendingEntranceCoverAnimation || !host.hostMusicController.isPlaying.value || portraitTransitionRunning) {
                return@doOnPreDraw
            }
            val card = b.coverCard
            if (card.width > 0 && card.height > 0) {
                card.pivotX = card.width * 0.5f
                card.pivotY = card.height * 0.5f
            }
            val density = resources.displayMetrics.density
            val startElevation = 6f * density
            val targetElevation = 18f * density
            coverEntranceAnimator?.cancel()
            var cancelled = false
            coverEntranceAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                startDelay = COVER_ENTRANCE_DELAY_MS
                duration = COVER_ENTRANCE_DURATION_MS
                interpolator = coverEntranceInterpolator
                addUpdateListener {
                    val cur = _binding ?: return@addUpdateListener
                    val v = it.animatedValue as Float
                    val scale = COVER_ENTRANCE_START_SCALE + (1f - COVER_ENTRANCE_START_SCALE) * v
                    cur.coverCard.scaleX = scale
                    cur.coverCard.scaleY = scale
                    cur.coverCard.cardElevation = lerp(startElevation, targetElevation, v.coerceIn(0f, 1f))
                    syncPortraitCoverReflection(scale)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }

                    override fun onAnimationEnd(animation: Animator) {
                        coverEntranceAnimator = null
                        if (!cancelled) {
                            pendingEntranceCoverAnimation = false
                        }
                    }
                })
                start()
            }
        }
    }

    private fun cancelEntranceCoverAnimation() {
        pendingEntranceCoverAnimation = false
        coverEntranceAnimator?.cancel()
        coverEntranceAnimator = null
    }

    private fun applyCoverPlaybackScale(isPlaying: Boolean, animated: Boolean) {
        if (portraitTransitionRunning || galleryModeEnabled || galleryTransitionRunning) {
            coverPlayingApplied = isPlaying
            return
        }
        if (pendingEntranceCoverAnimation && isPlaying && !animated) {
            coverPlayingApplied = true
            return
        }
        if (coverPlayingApplied == isPlaying && animated) return
        cancelEntranceCoverAnimation()
        coverPlayingApplied = isPlaying
        val targetScale = if (isPlaying) 1.0f else COVER_PAUSED_SCALE
        val targetElevation = (if (isPlaying) 18f else 6f) * resources.displayMetrics.density
        val card = binding.coverCard
        if (card.width > 0 && card.height > 0) {
            card.pivotX = card.width * 0.5f
            card.pivotY = card.height * 0.5f
        }

        card.animate().cancel()
        coverElevationAnimator?.cancel()

        if (!animated || !ValueAnimator.areAnimatorsEnabled()) {
            card.scaleX = targetScale
            card.scaleY = targetScale
            card.cardElevation = targetElevation
            syncPortraitCoverReflection(targetScale)
            return
        }

        val startScale = card.scaleX
        val startElevation = card.cardElevation
        coverElevationAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 460L
            interpolator = if (isPlaying) coverSpringInterpolator else silkyInterpolator
            addUpdateListener {
                if (_binding != null) {
                    val v = it.animatedValue as Float
                    val curScale = lerp(startScale, targetScale, v)
                    binding.coverCard.scaleX = curScale
                    binding.coverCard.scaleY = curScale
                    binding.coverCard.cardElevation = lerp(startElevation, targetElevation, v.coerceIn(0f, 1f))
                    if (!galleryModeEnabled) {
                        syncPortraitCoverReflection(curScale)
                    }
                }
            }
            start()
        }
    }

    private fun setLyricsExpandedFromUser(expanded: Boolean) {
        if (lyricsExpanded == expanded) return
        lyricsExpanded = expanded
        SettingsPrefs.setAppleMusicLyricsExpanded(host.hostActivity, lyricsExpanded)
        applyLyricsExpandedState(expanded = lyricsExpanded, animated = true)
    }

    private fun syncPortraitCoverReflection(coverScale: Float, coverTranslationY: Float = 0f) {
        if (_binding == null || isLandscapeLayout) return
        val reflection = binding.coverReflectionView ?: return
        val coverSize = binding.coverCard.height.takeIf { it > 0 }
            ?: binding.coverCard.layoutParams.height.takeIf { it > 0 }
            ?: return
        val reflectionH = reflection.height.takeIf { it > 0 }
            ?: reflection.layoutParams.height.takeIf { it > 0 }
            ?: return
        val density = resources.displayMetrics.density
        val gapPx = AppleCoverGalleryMath.REFLECTION_GAP_DP * density
        reflection.pivotX = (reflection.width.takeIf { it > 0 } ?: reflection.layoutParams.width) * 0.5f
        reflection.pivotY = 0f
        reflection.scaleX = coverScale
        reflection.scaleY = coverScale
        reflection.translationY = coverTranslationY + coverSize * 0.5f * coverScale + reflectionH * 0.5f + gapPx
        lastPortraitReflectionTy = reflection.translationY
        if (!galleryModeEnabled && !galleryTransitionRunning && !portraitTransitionRunning && !morphActive) {
            val playFraction = ((coverScale - COVER_PAUSED_SCALE) / (1f - COVER_PAUSED_SCALE)).coerceIn(0f, 1f)
            reflection.alpha = lerp(0.72f, 0.96f, playFraction)
            if (reflection.visibility != View.VISIBLE) {
                reflection.visibility = View.VISIBLE
            }
        }
    }

    private fun updateGalleryModeIcon(active: Boolean) {
        val btn = binding.galleryModeButton ?: return
        if (active) {
            btn.setBackgroundResource(R.drawable.bg_apple_lyrics_btn_active)
            btn.setImageResource(R.drawable.ic_apple_gallery_fill_24)
            btn.imageTintList = ColorStateList.valueOf(Color.parseColor("#CC14161B"))
        } else {
            btn.setBackgroundResource(0)
            btn.setImageResource(R.drawable.ic_apple_gallery_outline_24)
            btn.imageTintList = ColorStateList.valueOf(Color.parseColor("#CCFFFFFF"))
        }
    }

    private fun setGalleryModeEnabled(enabled: Boolean, animated: Boolean) {
        if (_binding == null || isLandscapeLayout) return
        val pager = binding.coverGalleryPager ?: return
        val counter = binding.galleryCounterChip ?: return
        val galleryController = coverGalleryController ?: return
        val reflection = binding.coverReflectionView
        val card = binding.coverCard

        if (galleryModeEnabled == enabled && !galleryTransitionRunning && animated) return
        galleryModeEnabled = enabled
        updateGalleryModeIcon(enabled)

        val density = resources.displayMetrics.density
        val baseRadiusPx = 14f * density
        val bigW = card.width.takeIf { it > 0 } ?: card.layoutParams.width.takeIf { it > 0 } ?: (300f * density).roundToInt()
        val targetScale = (galleryController.cardSizePx.toFloat() / bigW.toFloat()).coerceIn(0.45f, 1f)
        val targetTy = galleryController.galleryCenterOffsetYPx
        val isPlaying = host.hostMusicController.isPlaying.value
        val restScale = if (isPlaying) 1.0f else COVER_PAUSED_SCALE
        val restElevation = (if (isPlaying) 18f else 6f) * density
        val targetElevation = 16f * density
        val restReflectionAlpha = if (isPlaying) 0.96f else 0.72f
        val hasCounter = counter.text?.isNotBlank() == true
        val endProgress = if (enabled) 1f else 0f

        galleryTransitionAnimator?.cancel()
        galleryTransitionAnimator = null
        card.animate().cancel()
        coverElevationAnimator?.cancel()
        cancelEntranceCoverAnimation()

        val canAnimate = animated && ValueAnimator.areAnimatorsEnabled()
        if (!canAnimate) {
            galleryTransitionRunning = false
            galleryTransitionProgress = endProgress
            card.translationZ = 0f
            reflection?.translationZ = 0f
            if (enabled) {
                galleryController.setGalleryActive(true)
                galleryController.setTransitionState(centerHidden = false, sideReveal = 1f)
                pager.visibility = View.VISIBLE
                pager.alpha = 1f
                card.visibility = View.INVISIBLE
                reflection?.visibility = View.INVISIBLE
                counter.visibility = if (hasCounter) View.VISIBLE else View.GONE
                counter.alpha = if (hasCounter) 1f else 0f
                counter.translationY = 0f
            } else {
                galleryController.setGalleryActive(false)
                galleryController.setTransitionState(centerHidden = false, sideReveal = 1f)
                pager.visibility = View.INVISIBLE
                counter.visibility = View.GONE
                counter.alpha = 0f
                counter.translationY = 0f
                card.visibility = View.VISIBLE
                card.alpha = 1f
                card.translationY = 0f
                card.scaleX = restScale
                card.scaleY = restScale
                card.radius = baseRadiusPx
                card.cardElevation = restElevation
                reflection?.visibility = View.VISIBLE
                reflection?.setCornerRadiusPx(baseRadiusPx)
                syncPortraitCoverReflection(restScale, 0f)
            }
            return
        }

        val startProgress = if (galleryTransitionRunning) galleryTransitionProgress else (if (enabled) 0f else 1f)
        galleryTransitionRunning = true

        // 复用 coverCard + coverReflectionView 本体，浮于两侧 3D 折页之上无缝缩放位移动画，零淡入割裂
        card.translationZ = 36f * density
        reflection?.translationZ = 34f * density
        card.visibility = View.VISIBLE
        card.alpha = 1f
        reflection?.visibility = View.VISIBLE
        pager.visibility = View.VISIBLE
        pager.alpha = 1f
        if (hasCounter) {
            counter.visibility = View.VISIBLE
        }
        if (enabled) {
            galleryController.setGalleryActive(true)
        }

        val applyFrame: (Float) -> Unit = { p ->
            galleryTransitionProgress = p
            val s = lerp(restScale, targetScale, p)
            val ty = lerp(0f, targetTy, p)
            val r = lerp(baseRadiusPx, baseRadiusPx / targetScale, p)
            card.scaleX = s
            card.scaleY = s
            card.translationY = ty
            card.radius = r
            card.cardElevation = lerp(restElevation, targetElevation, p)
            reflection?.setCornerRadiusPx(r)
            reflection?.alpha = lerp(restReflectionAlpha, 1f, p)
            syncPortraitCoverReflection(s, ty)
            galleryController.setTransitionState(centerHidden = true, sideReveal = p)
            if (hasCounter) {
                counter.alpha = p
                counter.translationY = (1f - p) * (-8f * density)
            }
        }

        applyFrame(startProgress)

        val durationMs = (380f * abs(endProgress - startProgress).coerceAtLeast(0.35f)).roundToLong()
        galleryTransitionAnimator = ValueAnimator.ofFloat(startProgress, endProgress).apply {
            duration = durationMs
            interpolator = silkyInterpolator
            addUpdateListener { anim ->
                if (_binding != null) {
                    applyFrame(anim.animatedValue as Float)
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    galleryTransitionAnimator = null
                    if (cancelled || _binding == null) return
                    galleryTransitionRunning = false
                    galleryTransitionProgress = endProgress
                    card.translationZ = 0f
                    reflection?.translationZ = 0f

                    if (galleryModeEnabled) {
                        // 像素级对齐后同帧交棒给画廊居中卡，肉眼零闪烁
                        galleryController.setTransitionState(centerHidden = false, sideReveal = 1f)
                        card.visibility = View.INVISIBLE
                        reflection?.visibility = View.INVISIBLE
                        if (hasCounter) {
                            counter.alpha = 1f
                            counter.translationY = 0f
                        }
                    } else {
                        galleryController.setGalleryActive(false)
                        galleryController.setTransitionState(centerHidden = false, sideReveal = 1f)
                        pager.visibility = View.INVISIBLE
                        counter.visibility = View.GONE
                        counter.alpha = 0f
                        counter.translationY = 0f
                        card.visibility = View.VISIBLE
                        card.alpha = 1f
                        card.translationY = 0f
                        card.radius = baseRadiusPx
                        reflection?.visibility = View.VISIBLE
                        reflection?.setCornerRadiusPx(baseRadiusPx)
                        applyCoverPlaybackScale(
                            isPlaying = host.hostMusicController.isPlaying.value,
                            animated = false,
                        )
                    }
                }
            })
            start()
        }
    }

    private fun commitGallerySongSelection(song: SongInfo) {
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

    private fun canSwipeSwitchTrack(): Boolean {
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

    private fun applyLyricsExpandedState(expanded: Boolean, animated: Boolean) {
        updateLyricsToggleIcon(expanded)
        updateLyricsRenderingActive()

        if (isLandscapeLayout) {
            // 横屏模式下：展开为左右双栏常驻（左移 + 歌词渐显），收起为居中大封面（右移居中 + 歌词渐隐），永不进纯歌词隐藏
            cancelPureLyricsTimer()
            isPureLyricsMode = false
            val container = binding.landscapeMainContainer ?: return
            if (container.width > 0 && container.height > 0) {
                applyLandscapeGeometry(expanded = expanded, animated = animated)
            } else {
                container.post {
                    if (_binding != null) {
                        applyLandscapeGeometry(expanded = lyricsExpanded, animated = false)
                    }
                }
            }
            return
        }

        // 竖屏模式：封面 + 标题（含音源标）+ 更多按钮整体线性联动飞行
        applyPortraitLyricsTransition(expanded = expanded, animated = animated)
    }

    private fun pureLyricsBottomPadPx(): Int =
        navBottomInsetPx + (16f * resources.displayMetrics.density).roundToInt()

    private fun applyPortraitLyricsTransition(expanded: Boolean, animated: Boolean) {
        if (::titleSwipeSwitchController.isInitialized) {
            titleSwipeSwitchController.resetImmediate()
        }
        val coverStage = binding.coverModeStage ?: return
        val lyricsStage = binding.lyricsModeStage ?: return
        val lyricsHeader = binding.lyricsTopHeader ?: return
        val smallCover = binding.lyricsSmallCover ?: return
        val lyricsText = binding.lyricsSongTextContainer ?: return
        val lyricsMore = binding.lyricsMoreButton ?: return
        val coverText = binding.coverSongTextContainer
        val coverMore = binding.coverMoreButton
        val coverCard = binding.coverCard
        val lyricsViewport = binding.lyricsViewportContainer

        if (!expanded) {
            cancelPureLyricsTimer()
            if (isPureLyricsMode || pureLyricsProgress > 0.001f) {
                setPureLyricsMode(false, animated = false)
            }
        }

        val canAnimate = animated && ValueAnimator.areAnimatorsEnabled()
        val endProgress = if (expanded) 1f else 0f

        if (!canAnimate) {
            portraitTransitionGeneration++
            portraitTransitionAnimator?.cancel()
            portraitTransitionAnimator = null
            portraitTransitionApplier = null
            portraitTransitionRunning = false
            portraitTransitionProgress = endProgress
            resetPortraitCoverFlightTransforms()
            coverCard.visibility = View.VISIBLE
            binding.coverSongInfoRow.visibility = View.VISIBLE
            lyricsHeader.visibility = View.VISIBLE
            smallCover.visibility = View.VISIBLE
            lyricsViewport.alpha = 1f
            lyricsViewport.translationY = 0f
            if (expanded) {
                lyricsStage.visibility = View.VISIBLE
                lyricsStage.alpha = 1f
                coverStage.visibility = View.INVISIBLE
                coverStage.alpha = 1f
                applyPureLyricsProgress(if (isPureLyricsMode) 1f else 0f)
                schedulePureLyricsTimerIfEligible()
            } else {
                coverStage.visibility = View.VISIBLE
                coverStage.alpha = 1f
                lyricsStage.visibility = View.INVISIBLE
                lyricsStage.alpha = 1f
                applyCoverPlaybackScale(isPlaying = host.hostMusicController.isPlaying.value, animated = false)
            }
            return
        }

        // 若正在飞行途中被反向打断，直接沿用当前坐标系反向平滑过渡，零闪跳
        val existingApplier = portraitTransitionApplier
        if (portraitTransitionRunning && existingApplier != null) {
            portraitTransitionAnimator?.cancel()
            startPortraitFlightAnimator(
                startProgress = portraitTransitionProgress,
                endProgress = endProgress,
                applyFrame = existingApplier,
            )
            return
        }

        val token = ++portraitTransitionGeneration
        portraitTransitionAnimator?.cancel()
        portraitTransitionAnimator = null
        portraitTransitionApplier = null

        coverStage.animate().cancel()
        lyricsStage.animate().cancel()
        coverCard.animate().cancel()
        coverElevationAnimator?.cancel()
        cancelEntranceCoverAnimation()

        // 双舞台常驻 INVISIBLE/VISIBLE，避免 GONE 造成过期/零坐标；已有有效尺寸时同帧同步起飞，杜绝首帧闪烁
        val bigCoverNow = measureUnscaledBoundsInContent(coverCard)
        val smallCoverNow = measureUnscaledBoundsInContent(smallCover)
        val startFlight: () -> Unit = startFlight@{
            if (_binding == null || token != portraitTransitionGeneration) return@startFlight

            val bigCoverRect = measureUnscaledBoundsInContent(coverCard)
            val smallCoverRect = measureUnscaledBoundsInContent(smallCover)
            val bigTextRect = measureUnscaledBoundsInContent(coverText)
            val smallTextRect = measureUnscaledBoundsInContent(lyricsText)
            val bigMoreRect = measureUnscaledBoundsInContent(coverMore)
            val smallMoreRect = measureUnscaledBoundsInContent(lyricsMore)

            if (bigCoverRect.width() <= 0f || smallCoverRect.width() <= 0f ||
                bigTextRect.width() <= 0f || smallTextRect.width() <= 0f
            ) {
                applyPortraitLyricsTransition(expanded = lyricsExpanded, animated = false)
                return@startFlight
            }

            val density = resources.displayMetrics.density
            val isPlaying = host.hostMusicController.isPlaying.value
            val bigW = bigCoverRect.width()
            val bigH = bigCoverRect.height()
            val coverStartScale = if (isPlaying) 1.0f else COVER_PAUSED_SCALE
            val coverEndScale = (smallCoverRect.width() / bigW).coerceIn(0.08f, 1f)
            val coverStartRadius = 14f * density
            val coverEndRadius = (12f * density) / coverEndScale
            val coverStartElevation = (if (isPlaying) 18f else 6f) * density
            val coverEndElevation = 0f

            val coverTargetTx = smallCoverRect.centerX() - bigCoverRect.centerX()
            val coverTargetTy = smallCoverRect.centerY() - bigCoverRect.centerY()
            val textTargetTx = smallTextRect.left - bigTextRect.left
            val textTargetTy = smallTextRect.centerY() - bigTextRect.centerY()
            val textEndScale = 16.5f / 21f
            val moreTargetTx = smallMoreRect.centerX() - bigMoreRect.centerX()
            val moreTargetTy = smallMoreRect.centerY() - bigMoreRect.centerY()

            coverCard.pivotX = bigW * 0.5f
            coverCard.pivotY = bigH * 0.5f
            coverText.pivotX = 0f
            coverText.pivotY = bigTextRect.height() * 0.5f

            coverStage.clipChildren = false
            coverStage.clipToPadding = false
            binding.coverSongInfoRow.clipChildren = false
            binding.coverSongInfoRow.clipToPadding = false
            coverStage.translationZ = 4f * density
            binding.bottomControlsPanel.translationZ = 6f * density

            val applyFrame: (Float) -> Unit = { p ->
                portraitTransitionProgress = p

                val cs = lerp(coverStartScale, coverEndScale, p)
                coverCard.translationX = coverTargetTx * p
                coverCard.translationY = coverTargetTy * p
                coverCard.scaleX = cs
                coverCard.scaleY = cs
                coverCard.radius = lerp(coverStartRadius, coverEndRadius, p)
                coverCard.cardElevation = lerp(coverStartElevation, coverEndElevation, p)

                val ts = lerp(1f, textEndScale, p)
                coverText.scaleX = ts
                coverText.scaleY = ts
                coverText.translationX = textTargetTx * p
                coverText.translationY = textTargetTy * p

                coverMore.translationX = moreTargetTx * p
                coverMore.translationY = moreTargetTy * p

                val lyricAlpha = ((p - 0.18f) / 0.82f).coerceIn(0f, 1f)
                lyricsViewport.alpha = lyricAlpha
                lyricsViewport.translationY = (1f - lyricAlpha) * (20f * density)

                binding.coverReflectionView?.let { refl ->
                    refl.alpha = (1f - p * 4f).coerceIn(0f, 1f)
                }
                binding.coverGlassOverlay?.alpha = (1f - p * 1.4f).coerceIn(0f, 1f)
            }

            if (expanded) {
                applyPureLyricsProgress(0f)
            }
            val startProgress = if (expanded) 0f else 1f
            // 直接飞行 coverCard 本体：先落位到起始帧，再同帧切换舞台可见性，零空白帧闪烁
            applyFrame(startProgress)
            coverCard.visibility = View.VISIBLE
            binding.coverSongInfoRow.visibility = View.VISIBLE
            coverStage.visibility = View.VISIBLE
            coverStage.alpha = 1f
            lyricsStage.visibility = View.VISIBLE
            lyricsStage.alpha = 1f
            lyricsHeader.visibility = View.INVISIBLE

            portraitTransitionApplier = applyFrame
            portraitTransitionRunning = true
            startPortraitFlightAnimator(
                startProgress = startProgress,
                endProgress = endProgress,
                applyFrame = applyFrame,
            )
        }

        if (bigCoverNow.width() > 0f && smallCoverNow.width() > 0f) {
            startFlight()
        } else {
            coverStage.visibility = View.VISIBLE
            lyricsStage.visibility = View.VISIBLE
            binding.contentLayout.doOnPreDraw { startFlight() }
        }
    }

    private fun startPortraitFlightAnimator(
        startProgress: Float,
        endProgress: Float,
        applyFrame: (Float) -> Unit,
    ) {
        val durationMs = (540f * abs(endProgress - startProgress).coerceAtLeast(0.38f)).roundToLong()
        var cancelled = false
        portraitTransitionAnimator = ValueAnimator.ofFloat(startProgress, endProgress).apply {
            duration = durationMs
            interpolator = silkyInterpolator
            addUpdateListener {
                if (_binding != null) {
                    applyFrame(it.animatedValue as Float)
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled || _binding == null) return
                    portraitTransitionRunning = false
                    portraitTransitionAnimator = null
                    portraitTransitionApplier = null
                    portraitTransitionProgress = endProgress

                    binding.coverCard.visibility = View.VISIBLE
                    binding.coverSongInfoRow.visibility = View.VISIBLE
                    binding.lyricsSmallCover?.visibility = View.VISIBLE
                    binding.lyricsTopHeader?.visibility = View.VISIBLE
                    binding.lyricsViewportContainer.alpha = 1f
                    binding.lyricsViewportContainer.translationY = 0f

                    if (lyricsExpanded) {
                        binding.coverModeStage?.visibility = View.INVISIBLE
                        binding.lyricsModeStage?.visibility = View.VISIBLE
                        resetPortraitCoverFlightTransforms()
                        schedulePureLyricsTimerIfEligible()
                    } else {
                        binding.lyricsModeStage?.visibility = View.INVISIBLE
                        binding.coverModeStage?.visibility = View.VISIBLE
                        resetPortraitCoverFlightTransforms()
                        applyCoverPlaybackScale(
                            isPlaying = host.hostMusicController.isPlaying.value,
                            animated = false,
                        )
                        if (pendingEnterGalleryAfterLyricsCollapse) {
                            pendingEnterGalleryAfterLyricsCollapse = false
                            setGalleryModeEnabled(true, animated = true)
                        }
                    }
                }
            })
            start()
        }
    }

    private fun measureUnscaledBoundsInContent(view: View): RectF {
        var x = view.left.toFloat()
        var y = view.top.toFloat()
        var p = view.parent
        while (p is View && p !== binding.contentLayout) {
            x += p.left.toFloat()
            y += p.top.toFloat()
            p = p.parent
        }
        return RectF(x, y, x + view.width, y + view.height)
    }

    private fun lerp(start: Float, end: Float, fraction: Float): Float =
        start + (end - start) * fraction

    private fun resetPortraitCoverFlightTransforms() {
        val density = resources.displayMetrics.density
        binding.coverCard.translationX = 0f
        binding.coverCard.translationY = 0f
        binding.coverCard.radius = 14f * density
        binding.coverGlassOverlay?.alpha = 1f
        binding.coverSongTextContainer.let {
            it.translationX = 0f
            it.translationY = 0f
            it.scaleX = 1f
            it.scaleY = 1f
        }
        binding.coverMoreButton.translationX = 0f
        binding.coverMoreButton.translationY = 0f
        binding.coverModeStage?.translationZ = 0f
        binding.bottomControlsPanel.translationZ = 0f
    }

    private fun updateLyricsToggleIcon(expanded: Boolean) {
        val btn = binding.lyricsToggleButton
        if (expanded) {
            btn.setBackgroundResource(R.drawable.bg_apple_lyrics_btn_active)
            btn.setImageResource(R.drawable.ic_apple_lyrics_fill_24)
            btn.imageTintList = ColorStateList.valueOf(Color.parseColor("#CC14161B"))
        } else {
            btn.setBackgroundResource(0)
            btn.setImageResource(R.drawable.ic_apple_lyrics_outline_24)
            btn.imageTintList = ColorStateList.valueOf(Color.parseColor("#CCFFFFFF"))
        }
    }

    private fun canEnterPureLyricsMode(): Boolean {
        if (_binding == null || isLandscapeLayout || !lyricsExpanded || isPureLyricsMode || !started) return false
        if (hasBlockingOverlay() || sliderTouchActive || scrubbingProgress) return false
        return true
    }

    private fun schedulePureLyricsTimerIfEligible() {
        cancelPureLyricsTimer()
        if (canEnterPureLyricsMode()) {
            handler.postDelayed(pureLyricsAutoRunnable, PURE_LYRICS_IDLE_MS)
        }
    }

    private fun cancelPureLyricsTimer() {
        handler.removeCallbacks(pureLyricsAutoRunnable)
    }

    private fun resolveBottomPanelHeightPx(): Int =
        bottomPanelMeasuredHeightPx
            .takeIf { it > 0 }
            ?: binding.bottomControlsPanel.height.takeIf { it > 0 }
            ?: (230f * resources.displayMetrics.density).roundToInt()

    /** 单一进度值驱动纯歌词态全部 GPU 属性，零 requestLayout / 零 padding 动画，保证丝滑线性过渡。 */
    private fun applyPureLyricsProgress(progress: Float) {
        if (_binding == null || isLandscapeLayout) return
        val p = progress.coerceIn(0f, 1f)
        pureLyricsProgress = p
        val panel = binding.bottomControlsPanel
        val secondaryToggle = binding.secondaryLyricToggle
        val panelHeight = resolveBottomPanelHeightPx()
        val purePad = pureLyricsBottomPadPx()
        val insetSpan = (panelHeight - purePad).coerceAtLeast(0).toFloat()
        val currentInset = insetSpan * (1f - p)

        panel.translationY = (panelHeight * 0.65f) * p
        panel.alpha = (1f - p).coerceIn(0f, 1f)

        secondaryToggle.translationY = -currentInset
        secondaryToggle.alpha = (1f - p * 1.35f).coerceIn(0f, 1f)
        binding.findLyricButton.translationY = -currentInset

        binding.lyricsFadeLayout.dynamicBottomInsetPx = currentInset
        binding.karaokeLyricsView.verticalCenterOffsetPx = -currentInset * 0.5f
        binding.lyricCenterSeekOverlay.translationY = -currentInset * 0.5f
    }

    private fun setPureLyricsMode(pure: Boolean, animated: Boolean) {
        if (isLandscapeLayout) return
        if (isPureLyricsMode == pure && animated) return
        isPureLyricsMode = pure
        if (pure) cancelPureLyricsTimer()

        val panel = binding.bottomControlsPanel
        val secondaryToggle = binding.secondaryLyricToggle
        val targetProgress = if (pure) 1f else 0f

        pureLyricsAnimator?.cancel()
        pureLyricsAnimator = null
        panel.animate().cancel()
        secondaryToggle.animate().cancel()

        val canAnimate = animated && ValueAnimator.areAnimatorsEnabled()

        if (!pure) {
            panel.visibility = View.VISIBLE
            panel.isEnabled = true
            secondaryToggle.visibility = View.VISIBLE
            secondaryToggle.isEnabled = true
            schedulePureLyricsTimerIfEligible()
        } else {
            panel.isEnabled = false
            secondaryToggle.isEnabled = false
        }

        if (!canAnimate || abs(pureLyricsProgress - targetProgress) < 0.001f) {
            panel.setLayerType(View.LAYER_TYPE_NONE, null)
            applyPureLyricsProgress(targetProgress)
            if (pure) {
                panel.visibility = View.INVISIBLE
                secondaryToggle.visibility = View.INVISIBLE
                cancelProgressFrame()
            } else {
                renderProgress(allowSchedule = true)
            }
            return
        }

        val startProgress = pureLyricsProgress
        val durationMs = (460f * abs(targetProgress - startProgress).coerceAtLeast(0.3f)).roundToLong()
        panel.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        var cancelled = false
        pureLyricsAnimator = ValueAnimator.ofFloat(startProgress, targetProgress).apply {
            duration = durationMs
            interpolator = pureLyricsInterpolator
            addUpdateListener {
                if (_binding != null) {
                    applyPureLyricsProgress(it.animatedValue as Float)
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (_binding == null) return
                    binding.bottomControlsPanel.setLayerType(View.LAYER_TYPE_NONE, null)
                    pureLyricsAnimator = null
                    if (cancelled) return
                    applyPureLyricsProgress(targetProgress)
                    if (isPureLyricsMode) {
                        binding.bottomControlsPanel.visibility = View.INVISIBLE
                        binding.secondaryLyricToggle.visibility = View.INVISIBLE
                        cancelProgressFrame()
                    } else {
                        renderProgress(allowSchedule = true)
                    }
                }
            })
            start()
        }
    }

    private fun isPointInView(view: View?, rawX: Float, rawY: Float): Boolean {
        if (view == null || !view.isShown || view.width <= 0 || view.height <= 0) return false
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX <= loc[0] + view.width &&
            rawY >= loc[1] && rawY <= loc[1] + view.height
    }

    private fun canStartPullDismissAt(rawX: Float, rawY: Float): Boolean {
        if (_binding == null || hasBlockingOverlay() || sliderTouchActive || scrubbingProgress || portraitTransitionRunning || galleryTransitionRunning) {
            return false
        }
        if (::titleSwipeSwitchController.isInitialized && titleSwipeSwitchController.isDragging) {
            return false
        }
        // 顶部把手区域：竖屏（含歌词态/纯歌词态）及大屏横屏始终可拉动
        if (isPointInView(binding.topGrabberContainer, rawX, rawY)) {
            return true
        }
        // 竖屏无歌词状态：封面及四周空白区域均可拉动（避开更多按钮与一起听胶囊）
        if (!isLandscapeLayout && !lyricsExpanded) {
            if (isPointInView(binding.coverMoreButton, rawX, rawY) ||
                isPointInView(binding.listenTogetherChip, rawX, rawY)
            ) {
                return false
            }
            return isPointInView(binding.coverModeStage, rawX, rawY)
        }
        // 大屏横屏状态：左侧封面与空白区域可拉动（避开右侧歌词区与所有交互控件）
        if (isLandscapeLayout && PmAdaptiveMetrics.isTablet(host.hostActivity)) {
            if (isPointInView(binding.coverArtworkWrapper, rawX, rawY)) {
                return true
            }
            if (!isPointInView(binding.landscapeMainContainer, rawX, rawY)) {
                return false
            }
            if (isPointInView(binding.landscapeLyricsColumn, rawX, rawY) ||
                isPointInView(binding.appleProgressSlider, rawX, rawY) ||
                isPointInView(binding.appleVolumeSlider, rawX, rawY) ||
                isPointInView(binding.transportRow, rawX, rawY) ||
                isPointInView(binding.bottomUtilityRow, rawX, rawY) ||
                isPointInView(binding.coverMoreButton, rawX, rawY) ||
                isPointInView(binding.qualityBadgeTextView, rawX, rawY) ||
                isPointInView(binding.totalTimeTextView, rawX, rawY) ||
                isPointInView(binding.listenTogetherChip, rawX, rawY)
            ) {
                return false
            }
            return true
        }
        return false
    }

    override fun onHostDispatchTouchEvent(ev: MotionEvent): Boolean {
        if (_binding == null) return false
        if (::titleSwipeSwitchController.isInitialized && titleSwipeSwitchController.onDispatchTouchEvent(ev)) {
            return true
        }
        if (::pullDismissController.isInitialized && pullDismissController.onDispatchTouchEvent(ev)) {
            return true
        }
        if (isLandscapeLayout || !lyricsExpanded) return false

        if (isPureLyricsMode) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    tapDownX = ev.rawX
                    tapDownY = ev.rawY
                    tapTracking = !hasBlockingOverlay() && isInLyricsViewport(ev.rawX, ev.rawY)
                    tapMoved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (tapTracking && hypot(ev.rawX - tapDownX, ev.rawY - tapDownY) > touchSlopPx) {
                        tapMoved = true
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val shouldRestoreControls = tapTracking && !tapMoved &&
                        !hasBlockingOverlay() && isInLyricsViewport(ev.rawX, ev.rawY)
                    tapTracking = false
                    if (shouldRestoreControls) {
                        setPureLyricsMode(false, animated = true)
                        return true
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    tapTracking = false
                }
            }
            return false
        } else {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> cancelPureLyricsTimer()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> schedulePureLyricsTimerIfEligible()
            }
            return false
        }
    }

    private fun isInLyricsViewport(rawX: Float, rawY: Float): Boolean {
        val container = binding.lyricsViewportContainer
        if (!container.isShown || container.width <= 0 || container.height <= 0) return false
        val loc = IntArray(2)
        container.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX <= loc[0] + container.width &&
            rawY >= loc[1] && rawY <= loc[1] + container.height
    }

    override fun onStart() {
        super.onStart()
        if (host.isEmbeddedOverlay && !host.isEmbeddedExpanded) return
        started = true
        backgroundController.onStart()
        updateLyricsRenderingActive()
        lyricsController.onStart()
        registerVolumeReceiver()
        syncVolumeSliderFromSystem()
        renderProgress(allowSchedule = true)
        schedulePureLyricsTimerIfEligible()
    }

    override fun onResume() {
        super.onResume()
        if (host.isEmbeddedOverlay && !host.isEmbeddedExpanded) return
        backgroundController.setConfig(SettingsPrefs.getPlayerFlowBackgroundConfig(host.hostActivity))
        lyricsController.onLyricSettingsChanged()
        listenTogetherController.onResume()
        syncVolumeSliderFromSystem()
        updatePlayModeIcon()
        applyTransportLayoutMode()
        schedulePureLyricsTimerIfEligible()
    }

    override fun onPause() {
        cancelPureLyricsTimer()
        super.onPause()
    }

    override fun onStop() {
        onHostPauseActiveRendering()
        unregisterVolumeReceiver()
        super.onStop()
    }

    override fun onHostPauseActiveRendering() {
        started = false
        cancelPureLyricsTimer()
        cancelProgressFrame()
        unregisterVolumeReceiver()
        if (::backgroundController.isInitialized) backgroundController.onStop()
        updateLyricsRenderingActive()
    }

    override fun onHostResumeActiveRendering() {
        if (_binding == null) return
        started = true
        backgroundController.setConfig(SettingsPrefs.getPlayerFlowBackgroundConfig(host.hostActivity))
        backgroundController.onStart()
        updateLyricsRenderingActive()
        lyricsController.onStart()
        lyricsController.onLyricSettingsChanged()
        listenTogetherController.onResume()
        registerVolumeReceiver()
        syncVolumeSliderFromSystem()
        updatePlayModeIcon()
        applyTransportLayoutMode()
        renderProgress(allowSchedule = true)
        schedulePureLyricsTimerIfEligible()
    }

    override fun canStartInteractiveMorphAt(rawX: Float, rawY: Float): Boolean {
        if (_binding == null) return false
        if (isLandscapeLayout && !PmAdaptiveMetrics.isTablet(host.hostActivity)) return false
        return canStartPullDismissAt(rawX, rawY)
    }

    override fun applyMorphFrame(
        frame: PlayerJellySpringMath.MorphFrame,
        coverDeltaYPx: Float,
        titleDeltaYPx: Float,
    ) {
        val b = _binding ?: return
        val density = resources.displayMetrics.density
        val isResting = frame.collapseAmount <= 0.0005f
        val isLyricsPortrait = !isLandscapeLayout && lyricsExpanded
        val bodyShiftY = if (isResting) 0f else frame.cardBounds.top

        // 实底迷你模式下背景保持 1.0 不透明，由上层 miniSurfaceView 连续混合；仅玻璃/水波尾段让出透明度。
        b.flowingCoverBackgroundView.alpha = frame.playerBackgroundAlpha
        b.blurredBgImageView.alpha = frame.playerBackgroundAlpha
        b.bgScrim.alpha = frame.playerBackgroundAlpha

        // 顶部装饰跟随卡片顶边下沉。
        b.topGrabberContainer.alpha = frame.topChromeAlpha
        b.topGrabberContainer.translationY = bodyShiftY
        b.galleryCounterChip?.alpha = frame.topChromeAlpha
        b.galleryCounterChip?.translationY = bodyShiftY
        b.listenTogetherChip.alpha = frame.topChromeAlpha
        b.listenTogetherChip.translationY = bodyShiftY

        // 右侧更多按钮与歌名区同步下移并柔和淡出，不再悬停原地。
        b.coverMoreButton.alpha = frame.moreButtonAlpha
        b.coverMoreButton.translationY = if (isResting) 0f else titleDeltaYPx
        b.lyricsMoreButton?.alpha = frame.moreButtonAlpha
        b.lyricsMoreButton?.translationY = if (isResting) 0f else titleDeltaYPx

        // 画廊模式：仅隐藏居中封面本体，倒影独立淡出、两侧 3D 封面随主图自然下沉退场。
        if (!isLandscapeLayout && galleryModeEnabled) {
            coverGalleryController?.setMorphState(
                morphing = !isResting,
                sideReveal = frame.sideCoversReveal,
                centerReflectionAlpha = frame.reflectionAlpha,
            )
            b.coverGalleryPager?.alpha = 1f
            b.coverGalleryPager?.translationY = if (isResting) 0f else coverDeltaYPx * 0.72f
        } else if (!isLandscapeLayout) {
            b.coverReflectionView?.let { reflection ->
                if (!galleryTransitionRunning && !portraitTransitionRunning) {
                    val coverScale = if (isResting) b.coverCard.scaleX else frame.coverScale
                    val playFraction = ((b.coverCard.scaleX - COVER_PAUSED_SCALE) / (1f - COVER_PAUSED_SCALE)).coerceIn(0f, 1f)
                    val baseReflectionAlpha = lerp(0.72f, 0.96f, playFraction)
                    reflection.alpha = baseReflectionAlpha * frame.reflectionAlpha
                    if (isResting) {
                        reflection.scaleX = coverScale
                        reflection.scaleY = coverScale
                        reflection.translationX = 0f
                        reflection.translationY = lastPortraitReflectionTy
                    } else {
                        val cb = frame.coverBounds
                        val targetCoverW = (b.coverCard.width * b.coverCard.scaleX).coerceAtLeast(1f)
                        val targetCoverH = (b.coverCard.height * b.coverCard.scaleY).coerceAtLeast(1f)
                        if (cb != null) {
                            val reflW = reflection.width.takeIf { it > 0 } ?: reflection.layoutParams.width
                            val reflH = reflection.height.takeIf { it > 0 } ?: reflection.layoutParams.height
                            val gapPx = AppleCoverGalleryMath.REFLECTION_GAP_DP * density
                            val baseCenterX = (b.coverCard.left + b.coverCard.width * 0.5f)
                            val appliedScale = (cb.width / b.coverCard.width.coerceAtLeast(1)).coerceAtLeast(0.05f)
                            reflection.pivotX = reflW * 0.5f
                            reflection.pivotY = 0f
                            reflection.scaleX = appliedScale
                            reflection.scaleY = appliedScale
                            reflection.translationX = cb.centerX - baseCenterX
                            reflection.translationY = lastPortraitReflectionTy + coverDeltaYPx -
                                (targetCoverH - cb.height) * 0.5f +
                                (reflH * (appliedScale - b.coverCard.scaleY) * 0.1f) +
                                (gapPx * (appliedScale - 1f) * 0.2f)
                        } else {
                            reflection.translationY = lastPortraitReflectionTy + coverDeltaYPx
                        }
                    }
                }
            }
        }

        // 竖屏歌词主体在早段退场并跟随主体下沉。
        if (isLyricsPortrait) {
            b.lyricsViewportContainer.alpha = frame.lyricsBodyAlpha
            b.lyricsViewportContainer.translationY = bodyShiftY * 0.45f
        }

        // 底部控件先继承统一主体位移 bodyShiftY，再叠加轻量错峰下沉自然滑出底边，彻底杜绝文字穿插。
        val basePanelAlpha = if (isLyricsPortrait) (1f - pureLyricsProgress).coerceIn(0f, 1f) else 1f
        b.bottomControlsPanel.alpha = basePanelAlpha

        b.bottomUtilityRow.alpha = frame.bottomUtilityAlpha
        b.bottomUtilityRow.translationY = if (isResting) 0f else bodyShiftY + 12f * density * (1f - frame.bottomUtilityAlpha)

        b.volumeRow.alpha = frame.volumeAlpha
        b.volumeRow.translationY = if (isResting) 0f else bodyShiftY + 16f * density * (1f - frame.volumeAlpha)

        b.transportRow.alpha = frame.transportAlpha
        b.transportRow.translationY = if (isResting) 0f else bodyShiftY + 22f * density * (1f - frame.transportAlpha)

        val progressShift = if (isResting) 0f else bodyShiftY + 28f * density * (1f - frame.progressBarAlpha)
        b.appleProgressSlider.alpha = frame.progressBarAlpha
        b.appleProgressSlider.translationY = progressShift
        b.timeQualityRow.alpha = frame.progressBarAlpha
        b.timeQualityRow.translationY = progressShift
        b.playbackTuningLabel.alpha = frame.progressBarAlpha
        b.playbackTuningLabel.translationY = progressShift
    }

    override fun provideMorphTargetSnapshot(overlayRoot: ViewGroup): PlayerTargetSnapshot? {
        val b = _binding ?: return null
        val density = resources.displayMetrics.density
        val isLyricsPortrait = !isLandscapeLayout && lyricsExpanded
        val isGalleryPortrait = !isLandscapeLayout && !lyricsExpanded && galleryModeEnabled

        val coverView: View?
        val coverCornerPx: Float
        val coverDrawable: android.graphics.drawable.Drawable?
        val isGalleryCenterCover: Boolean

        if (isGalleryPortrait) {
            val center = coverGalleryController?.findCenterCardSnapshot()
            if (center != null) {
                coverView = center.cardView
                coverCornerPx = center.cornerRadiusPx
                coverDrawable = center.drawable ?: b.coverImageView.drawable
                isGalleryCenterCover = true
            } else {
                coverView = b.coverCard
                coverCornerPx = 14f * density
                coverDrawable = b.coverImageView.drawable
                isGalleryCenterCover = false
            }
        } else if (isLyricsPortrait) {
            coverView = b.lyricsSmallCover
            coverCornerPx = 12f * density
            coverDrawable = b.lyricsSmallCover?.drawable ?: b.coverImageView.drawable
            isGalleryCenterCover = false
        } else {
            coverView = b.coverCard
            coverCornerPx = 14f * density
            coverDrawable = b.coverImageView.drawable
            isGalleryCenterCover = false
        }

        val titleView: View? = if (isLyricsPortrait) b.lyricsSongTextContainer else b.coverSongTextContainer
        val titleTextView: android.widget.TextView? = if (isLyricsPortrait) b.lyricsSongTitle else b.coverSongTitle
        val coverBounds = coverView?.let { measureBoundsInRoot(it, overlayRoot) }
        val titleBounds = titleView?.let { measureBoundsInRoot(it, overlayRoot) }
        val titleTextBounds = titleTextView?.let { measureBoundsInRoot(it, overlayRoot) }
        val titleBaselineY = if (titleTextView != null && titleTextBounds != null && titleTextView.baseline > 0) {
            titleTextBounds.top + titleTextView.baseline * titleTextView.scaleY
        } else if (titleTextBounds != null) {
            titleTextBounds.bottom
        } else {
            0f
        }

        return PlayerTargetSnapshot(
            coverView = coverView,
            coverBounds = coverBounds,
            coverCornerRadiusPx = coverCornerPx,
            coverDrawable = coverDrawable,
            isGalleryCenterCover = isGalleryCenterCover,
            titleView = titleView,
            titleBounds = titleBounds,
            titleBaselineY = titleBaselineY,
            titleTextSizePx = titleTextView?.textSize ?: 0f,
            titleCentered = false,
            backdropColor = b.flowingCoverBackgroundView.currentBaseColor(),
        )
    }

    override fun onMorphStateChanged(morphing: Boolean) {
        val b = _binding ?: return
        morphActive = morphing
        if (morphing) {
            // 形变期间放开根背景，由 playerMorphBackdrop 与背景图层统一淡出以露出下层真玻璃
            b.applePlayerRoot.setBackgroundColor(Color.TRANSPARENT)
            cancelPureLyricsTimer()
            cancelProgressFrame()
            if (::backgroundController.isInitialized) backgroundController.onStop()
        } else {
            b.applePlayerRoot.setBackgroundColor(0xFF0B0C10.toInt())
            coverGalleryController?.setMorphState(morphing = false, sideReveal = 1f, centerReflectionAlpha = 1f)
            b.coverGalleryPager?.translationY = 0f
            b.topGrabberContainer.translationY = 0f
            b.galleryCounterChip?.translationY = 0f
            b.listenTogetherChip.translationY = 0f
            b.coverMoreButton.translationY = 0f
            b.lyricsMoreButton?.translationY = 0f
            b.lyricsViewportContainer.translationY = 0f
            b.coverReflectionView?.let { reflection ->
                if (!galleryModeEnabled && !galleryTransitionRunning && !portraitTransitionRunning) {
                    reflection.translationX = 0f
                    reflection.scaleX = b.coverCard.scaleX
                    reflection.scaleY = b.coverCard.scaleY
                    reflection.translationY = lastPortraitReflectionTy
                    val playFraction = ((b.coverCard.scaleX - COVER_PAUSED_SCALE) / (1f - COVER_PAUSED_SCALE)).coerceIn(0f, 1f)
                    reflection.alpha = lerp(0.72f, 0.96f, playFraction)
                }
            }
            b.bottomUtilityRow.translationY = 0f
            b.volumeRow.translationY = 0f
            b.transportRow.translationY = 0f
            b.appleProgressSlider.translationY = 0f
            b.timeQualityRow.translationY = 0f
            b.playbackTuningLabel.translationY = 0f
            b.flowingCoverBackgroundView.alpha = 1f
            b.blurredBgImageView.alpha = 1f
            b.bgScrim.alpha = 1f
            b.topGrabberContainer.alpha = 1f
            b.galleryCounterChip?.alpha = if (galleryModeEnabled) 1f else 0f
            b.listenTogetherChip.alpha = 1f
            b.coverMoreButton.alpha = 1f
            b.lyricsMoreButton?.alpha = 1f
            b.bottomUtilityRow.alpha = 1f
            b.volumeRow.alpha = 1f
            b.transportRow.alpha = 1f
            b.appleProgressSlider.alpha = 1f
            b.timeQualityRow.alpha = 1f
            b.playbackTuningLabel.alpha = 1f
            if (!isLandscapeLayout && lyricsExpanded) {
                b.lyricsViewportContainer.alpha = 1f
                b.bottomControlsPanel.alpha = (1f - pureLyricsProgress).coerceIn(0f, 1f)
            } else {
                b.bottomControlsPanel.alpha = 1f
            }
            if (host.isEmbeddedExpanded && started) {
                if (::backgroundController.isInitialized) backgroundController.onStart()
                renderProgress(allowSchedule = true)
                schedulePureLyricsTimerIfEligible()
            }
        }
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

    override fun onHostWindowFocusChanged(hasFocus: Boolean) {
        if (hasFocus) {
            schedulePureLyricsTimerIfEligible()
        } else {
            cancelPureLyricsTimer()
        }
    }

    override fun onHostNewIntent(intent: Intent) {
        if (::listenTogetherController.isInitialized) {
            listenTogetherController.consumePendingJoin(intent, PlayerActivity.EXTRA_LISTEN_TOGETHER_ROOM_ID)
        }
    }

    override fun onHostListenTogetherScanResult(contents: String) {
        if (::listenTogetherController.isInitialized) {
            listenTogetherController.handleScanContent(contents)
        }
    }

    override fun onHostBackPressed(): Boolean {
        if (::pullDismissController.isInitialized && pullDismissController.isClosing) return true
        if (::queueController.isInitialized && queueController.handleBackPressed()) return true
        if (!isLandscapeLayout && galleryModeEnabled) {
            setGalleryModeEnabled(false, animated = true)
            return true
        }
        // 手机横屏按返回键回归竖屏；大屏横屏与竖屏仍收起整个播放界面
        if (isPhoneLandscape()) {
            host.requestToggleScreenOrientation()
            return true
        }
        return false
    }

    override fun onHostFinishRequested(): Boolean {
        if (host.isEmbeddedOverlay) return false
        if (!::pullDismissController.isInitialized) return false
        if (pullDismissController.isClosing) return true
        if (pullDismissController.isInteractiveEnabled()) {
            pullDismissController.triggerDismiss()
            return true
        }
        return false
    }

    override fun onDestroyView() {
        cancelPureLyricsTimer()
        cancelProgressFrame()
        unregisterVolumeReceiver()
        pureLyricsAnimator?.cancel()
        pureLyricsAnimator = null
        _binding?.bottomControlsPanel?.setLayerType(View.LAYER_TYPE_NONE, null)
        coverElevationAnimator?.cancel()
        coverElevationAnimator = null
        galleryTransitionAnimator?.cancel()
        galleryTransitionAnimator = null
        galleryTransitionRunning = false
        cancelEntranceCoverAnimation()
        portraitTransitionGeneration++
        portraitTransitionAnimator?.cancel()
        portraitTransitionAnimator = null
        portraitTransitionApplier = null
        portraitTransitionRunning = false
        dismissDialogs()
        coverGalleryController?.release()
        coverGalleryController = null
        _binding?.coverReflectionView?.clearReflection()
        if (::titleSwipeSwitchController.isInitialized) titleSwipeSwitchController.release()
        if (::pullDismissController.isInitialized) pullDismissController.release()
        if (::playbackButtonStateRenderer.isInitialized) playbackButtonStateRenderer.release()
        if (::lyricsController.isInitialized) lyricsController.release()
        if (::listenTogetherController.isInitialized) listenTogetherController.release()
        if (::queueController.isInitialized) queueController.release()
        if (::accompanistHost.isInitialized) accompanistHost.release()
        if (::coverRequestBinder.isInitialized) coverRequestBinder.dispose()
        if (::backgroundController.isInitialized) backgroundController.release()
        _binding = null
        super.onDestroyView()
    }

    private fun updateLyricsRenderingActive() {
        if (_binding == null) return
        val active = started && lyricsExpanded
        binding.karaokeLyricsView.setRenderingActive(active)
        if (::accompanistHost.isInitialized) {
            accompanistHost.setRenderingActive(active)
        }
    }

    private fun isBottomProgressVisible(): Boolean {
        val b = _binding ?: return false
        return isLandscapeLayout || !isPureLyricsMode || b.bottomControlsPanel.visibility == View.VISIBLE
    }

    private fun renderProgress(allowSchedule: Boolean) {
        if (_binding == null || !started) return
        val snapshot = host.hostMusicController.playbackClockSnapshot.value
        val seekable = snapshot.isSeekable && snapshot.durationMs > 0L
        binding.appleProgressSlider.scrubbingEnabled = seekable
        if (scrubbingProgress) return

        val nowMs = SystemClock.elapsedRealtime()
        val positionMs = snapshot.positionAt(nowMs)
        val fraction = if (snapshot.durationMs <= 0L) {
            0f
        } else {
            (positionMs.toFloat() / snapshot.durationMs.toFloat()).coerceIn(0f, 1f)
        }
        binding.appleProgressSlider.setFraction(fraction)
        renderTimeLabels(positionMs, snapshot.durationMs, force = false)

        if (allowSchedule && isBottomProgressVisible() && snapshot.durationMs > 0L &&
            snapshot.isAdvancingAt(nowMs) && ValueAnimator.areAnimatorsEnabled() && !progressFrameScheduled
        ) {
            progressFrameScheduled = true
            progressHandler.postDelayed(progressTickRunnable, PROGRESS_TICK_INTERVAL_MS)
        }
    }

    private fun renderTimeLabels(positionMs: Long, durationMs: Long, force: Boolean) {
        val posSec = (positionMs.coerceAtLeast(0L)) / 1000L
        val durSec = (durationMs.coerceAtLeast(0L)) / 1000L
        if (!force && posSec == lastRenderedSecond && durSec == lastRenderedDurationSec) return
        lastRenderedSecond = posSec
        lastRenderedDurationSec = durSec
        binding.currentTimeTextView.text = formatPlayerTime(positionMs)
        binding.totalTimeTextView.text = if (remainingTimeMode && durationMs > 0L) {
            val remaining = (durationMs - positionMs).coerceAtLeast(0L)
            "-${formatPlayerTime(remaining)}"
        } else {
            formatPlayerTime(durationMs)
        }
    }

    private fun cancelProgressFrame() {
        if (!progressFrameScheduled) return
        progressHandler.removeCallbacks(progressTickRunnable)
        progressFrameScheduled = false
    }

    private fun syncVolumeSliderFromSystem() {
        if (_binding == null) return
        val am = audioManager ?: return
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
        binding.appleVolumeSlider.setFraction(curVol.toFloat() / maxVol.toFloat())
    }

    private fun applySystemVolumeFraction(fraction: Float) {
        val am = audioManager ?: return
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = (fraction.coerceIn(0f, 1f) * maxVol).roundToInt().coerceIn(0, maxVol)
        val current = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (current != target) {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        }
    }

    private fun registerVolumeReceiver() {
        if (volumeReceiverRegistered) return
        val filter = IntentFilter(VOLUME_CHANGED_ACTION)
        val activity = host.hostActivity
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.registerReceiver(volumeReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            activity.registerReceiver(volumeReceiver, filter)
        }
        volumeReceiverRegistered = true
    }

    private fun unregisterVolumeReceiver() {
        if (!volumeReceiverRegistered) return
        runCatching { host.hostActivity.unregisterReceiver(volumeReceiver) }
        volumeReceiverRegistered = false
    }

    private fun updatePlayModeIcon() {
        val mode = host.hostMusicController.getPlayMode()
        val icon = when (mode) {
            SettingsPrefs.PlayMode.Order -> R.drawable.ic_repeat_24
            SettingsPrefs.PlayMode.Shuffle -> R.drawable.ic_shuffle_24
            SettingsPrefs.PlayMode.Single -> R.drawable.ic_repeat_one_24
        }
        binding.playModeButton.setImageResource(icon)
    }

    private fun syncLoveButton(song: SongInfo) {
        val liked = host.hostLoveManager.isSongInLoveList(song)
        binding.loveButton.setImageResource(if (liked) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24)
        binding.loveButton.imageTintList = ColorStateList.valueOf(
            if (liked) Color.parseColor("#FF5C6C") else Color.parseColor("#CCFFFFFF"),
        )
    }

    private fun openMoreActionsSheet() {
        if (openingActions?.isActive == true) return
        val activity = host.hostActivity
        val musicController = host.hostMusicController
        val song = musicController.currentSong.value
        if (song == null) {
            PmMessage.warning(activity, R.string.toast_no_current_song)
            return
        }
        openingActions = viewLifecycleOwner.lifecycleScope.launch {
            val original = host.resolveOnlineSong(song)
            if (isCurrentSong(song) && viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                showMoreActionsSheet(song, original)
            }
        }
    }

    private fun isCurrentSong(song: SongInfo): Boolean =
        view?.isAttachedToWindow == true &&
            host.hostMusicController.currentSong.value?.let(::songIdentityKey) == songIdentityKey(song)

    private fun showMoreActionsSheet(song: SongInfo, original: SongInfo?) {
        val activity = host.hostActivity
        val musicController = host.hostMusicController
        fun runOnlineAction(action: SongOnlineAction) {
            host.runOnlineSongAction(song, action, original) { isCurrentSong(song) }
        }
        val liked = host.hostLoveManager.isSongInLoveList(song)
        val can = { capability: MusicCapability -> MusicSourceRuntime.can(song.type, capability) }
        val section1 = listOf(
            PlayerActionGrid.Item(
                if (liked) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24,
                if (liked) R.string.song_more_cancel_favorite else R.string.song_more_favorite,
                can(MusicCapability.FAVORITE),
                liked,
            ) {
                val nowLiked = host.hostLoveManager.toggleLikeStatus(song)
                musicController.currentSong.value?.let(::syncLoveButton)
                PmMessage.success(activity, if (nowLiked) R.string.share_favorited else R.string.share_unfavorited)
            },
            PlayerActionGrid.Item(
                R.drawable.ic_listen_together_24,
                R.string.listen_together_title,
                song.supportsListenTogether() && can(MusicCapability.PLAY),
            ) { listenTogetherController.showSheet() },
            PlayerActionGrid.Item(
                R.drawable.ic_add_to_playlist_24,
                R.string.song_more_add_to_playlist,
                can(MusicCapability.PLAYLIST),
            ) {
                SongMoreMenu.showAddToTargets(activity, song, musicController, host.hostPlaylistCollectionManager)
            },
            PlayerActionGrid.Item(
                R.drawable.ic_alarm_24,
                R.string.sleep_timer_sheet_title,
            ) { SleepTimerBottomSheet.show(activity, host.hostSleepTimerManager) },
            PlayerActionGrid.Item(
                R.drawable.ic_download_24,
                R.string.download,
                SongOnlineAction.DOWNLOAD.isAvailable(original),
            ) { runOnlineAction(SongOnlineAction.DOWNLOAD) },
            PlayerActionGrid.Item(
                R.drawable.ic_play_speed_24,
                R.string.player_pitch_placeholder,
            ) { openPlaybackTuning() },
            PlayerActionGrid.Item(
                R.drawable.ic_equalizer_24,
                R.string.player_actions_effects,
            ) { AudioEffectsActivity.start(activity) },
            PlayerActionGrid.Item(
                R.drawable.ic_audio_quality_24,
                R.string.player_actions_quality,
                can(MusicCapability.QUALITY),
            ) {
                if (musicController.currentSong.value?.let(::songIdentityKey) == songIdentityKey(song)) {
                    openPlaybackQualityPicker()
                }
            },
        )
        val playbackSettings = SettingsRegistry.playbackHome
        val section2 = listOf(
            PlayerActionGrid.Item(
                R.drawable.ic_detail_24,
                R.string.song_more_detail,
            ) { ShareDetailActivity.startSongDetail(activity, song.toCanonicalSong()) },
            PlayerActionGrid.Item(
                R.drawable.ic_share_24,
                R.string.song_more_share,
                SongOnlineAction.SHARE.isAvailable(original),
            ) { runOnlineAction(SongOnlineAction.SHARE) },
            PlayerActionGrid.Item(
                R.drawable.ic_status_bar_lyric_24,
                R.string.settings_status_bar_lyric_title,
            ) { StatusBarLyricSettingsActivity.start(activity) },
            PlayerActionGrid.Item(
                R.drawable.ic_lyric_setting,
                R.string.player_actions_lyric_settings,
            ) { openLyricSettings() },
            PlayerActionGrid.Item(
                R.drawable.ic_settings_24,
                R.string.player_lyric_parser,
            ) { lyricsController.openLyricParserPicker(song) },
            PlayerActionGrid.Item(
                playbackSettings.icon,
                playbackSettings.title,
                tintIcon = true,
            ) { openPlaybackSettings() },
            PlayerActionGrid.Item(
                R.drawable.ic_sider_feedback_24,
                R.string.view_song_comments,
                SongOnlineAction.COMMENTS.isAvailable(original),
            ) { runOnlineAction(SongOnlineAction.COMMENTS) },
            PlayerActionGrid.Item(
                R.drawable.ic_link_device_24,
                R.string.lan_link_title,
            ) { LanLinkActivity.start(activity) },
        )
        val section3 = buildList {
            add(
                PlayerActionGrid.Item(
                    R.drawable.ic_sider_theme_24,
                    R.string.player_apple_music_flow_bg_action,
                ) { openFlowBackgroundSettings() },
            )
            add(
                PlayerActionGrid.Item(
                    R.drawable.ic_rotate_screen_24,
                    R.string.player_rotate_screen,
                ) { host.requestToggleScreenOrientation() },
            )
            if (song.availableForPlayback) {
                val matched = lyricsController.hasLyricMatch(song)
                val isLocal = song.type == SongType.LOCAL
                val localMode = MusicSourceRuntime.isLocalMode()
                if (!localMode) {
                    add(
                        PlayerActionGrid.Item(
                            R.drawable.ic_search_24,
                            if (isLocal || matched) R.string.lyric_match_rematch else R.string.lyric_match_title,
                        ) { lyricsController.openLyricMatch(song) },
                    )
                }
                if (matched) {
                    add(
                        PlayerActionGrid.Item(
                            R.drawable.ic_close_24dp,
                            if (isLocal) R.string.lyric_match_remove else R.string.lyric_match_restore_original,
                            emphasis = true,
                        ) { lyricsController.removeLyricMatch(song) },
                    )
                }
            }
        }

        actionsDialog?.dismiss()
        onDialogOpened()
        actionsDialog = PlayerAppleActionSheet.show(
            activity = activity,
            song = song,
            sections = listOf(section1, section2, section3),
            onDismissed = {
                actionsDialog = null
                onDialogClosed()
            },
        )
    }

    private fun openLyricSettings() {
        val activity = host.hostActivity
        onDialogOpened()
        LyricSettingsSheet.show(
            activity = activity,
            onDismiss = ::onDialogClosed,
            scope = LyricSettingsScope.APPLE_MUSIC,
        ) {
            lyricsController.onLyricSettingsChanged()
        }
    }

    private fun openFlowBackgroundSettings() {
        val activity = host.hostActivity
        onDialogOpened()
        DynamicBackgroundSettingsSheet.show(
            activity = activity,
            song = host.hostMusicController.currentSong.value,
            onSaved = {
                backgroundController.setConfig(SettingsPrefs.getPlayerFlowBackgroundConfig(activity))
            },
            onDismiss = ::onDialogClosed,
        )
    }

    private fun openPlaybackTuning() {
        val activity = host.hostActivity
        if (activity.isFinishing || activity.isDestroyed || playbackTuningDialog?.isShowing == true) return
        onDialogOpened()
        playbackTuningDialog = PlaybackTuningSheet.show(activity, host.hostMusicController) {
            playbackTuningDialog = null
            onDialogClosed()
        }
    }

    private fun openPlaybackSettings() {
        val activity = host.hostActivity
        if (activity.isFinishing || activity.isDestroyed || playbackSettingsDialog?.isShowing == true) return
        onDialogOpened()
        playbackSettingsDialog = PlaybackSettingsSheet.show(
            activity = activity,
            musicController = host.hostMusicController,
            onKeepScreenOnChanged = { host.requestUpdateKeepScreenOn() },
            onPlayerInterfaceStyleChanged = { host.requestSyncPlayerInterfaceStyle() },
            onAppleSideButtonsChanged = { applyTransportLayoutMode() },
        ) {
            playbackSettingsDialog = null
            onDialogClosed()
        }
    }

    private fun openPlaybackQualityPicker() {
        val activity = host.hostActivity
        val musicController = host.hostMusicController
        val song = musicController.currentSong.value
        if (song == null) {
            PmMessage.warning(activity, R.string.toast_no_current_song)
            return
        }
        if (song.type == SongType.LOCAL) {
            PmMessage.warning(activity, R.string.local_song_no_online_quality)
            return
        }
        if (!MusicSourceRuntime.can(song.type, MusicCapability.QUALITY)) return

        viewLifecycleOwner.lifecycleScope.launch {
            onDialogOpened()
            try {
                val access = activity.readMusicQualityAccessState()
                val options = MusicQualityAccessPolicy.playbackOptions(song.type, access)
                if (options.isEmpty()) {
                    PmMessage.warning(activity, R.string.toast_playback_quality_no_options)
                    return@launch
                }
                val currentQualityKey = if ((song.type == SongType.KGL || song.type.isPlaybackTrial) &&
                    !(!access.vipActive && MusicSourceRuntime.lowestQualityRouteEnabled() &&
                        SettingsPrefs.getPlaybackQualityKey(activity, song.type)?.isNotBlank() == true)
                ) {
                    musicController.currentTrialQualityKey()
                        ?.takeIf { it != "auto" }
                        ?: displayPlaybackQualityChoice(activity, song.type, access)?.toPlaybackQualityKey()
                } else {
                    displayPlaybackQualityChoice(activity, song.type, access)?.toPlaybackQualityKey()
                }
                val selected = if (song.type == SongType.KGL) {
                    showKgLitePlaybackQualityPicker(
                        context = activity,
                        baseOptions = options,
                        selectedQualityKey = currentQualityKey,
                        isStillCurrentSong = {
                            val active = musicController.currentSong.value
                            active != null && active.id == song.id && active.type == song.type
                        },
                        loadQualities = { host.hostKgLiteRepository.fetchSongQualities(song) },
                    )
                } else {
                    showDownloadQualityPicker(
                        context = activity,
                        songSubtitle = activity.getString(R.string.common_song_subtitle, song.artist, song.name),
                        options = options,
                        selectedQualityKey = currentQualityKey,
                        song = song,
                    )
                } ?: return@launch

                val current = musicController.currentSong.value
                if (current == null || current.id != song.id || current.type != song.type) return@launch

                val stillAllowed = MusicQualityAccessPolicy.isPlaybackSelectionAllowed(
                    song.type,
                    selected.choice,
                    activity.readMusicQualityAccessState(),
                )
                if (!stillAllowed) {
                    PmMessage.warning(activity, activity.getString(R.string.download_quality_unavailable_reselect))
                    return@launch
                }

                PmMessage.info(activity, R.string.toast_playback_quality_switching)
                val success = try {
                    musicController.switchCurrentSongQuality(selected.choice)
                } catch (e: GuestPlaybackQuotaException) {
                    GuestPlaybackQuotaDialog.handle(e)
                    return@launch
                }
                if (success) {
                    PmMessage.success(activity, R.string.toast_playback_quality_changed)
                    updateQualityBadge(musicController.currentSong.value)
                } else {
                    val message = if (!song.type.isPlaybackTrial) {
                        R.string.toast_playback_quality_failed
                    } else {
                        R.string.toast_music_service_quality_unavailable
                    }
                    PmMessage.error(activity, message)
                }
            } finally {
                onDialogClosed()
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

        PmBottomSheet.showConfirmSheet(
            activity = activity,
            title = getString(R.string.player_source_switch_sheet_title),
            message = getString(R.string.player_source_switch_sheet_message, song.type.name),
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

    private fun onDialogOpened() {
        activeDialogsCount++
        cancelPureLyricsTimer()
    }

    private fun onDialogClosed() {
        activeDialogsCount = (activeDialogsCount - 1).coerceAtLeast(0)
        schedulePureLyricsTimerIfEligible()
    }

    private fun hasBlockingOverlay(): Boolean =
        activeDialogsCount > 0 ||
            actionsDialog?.isShowing == true ||
            playbackSettingsDialog?.isShowing == true ||
            playbackTuningDialog?.isShowing == true ||
            (::queueController.isInitialized && queueController.isOpen)

    private fun dismissDialogs() {
        actionsDialog?.dismiss()
        actionsDialog = null
        playbackSettingsDialog?.dismiss()
        playbackSettingsDialog = null
        playbackTuningDialog?.dismiss()
        playbackTuningDialog = null
        activeDialogsCount = 0
        if (::lyricsController.isInitialized) lyricsController.dismissDialogs()
        if (::listenTogetherController.isInitialized) listenTogetherController.dismissDialogs()
    }

    private fun applyInsets() {
        val density = resources.displayMetrics.density
        ViewCompat.setOnApplyWindowInsetsListener(binding.applePlayerRoot) { _, windowInsets ->
            val bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout())
            topBarInsetPx = maxOf(bars.top, cutout.top)
            navBottomInsetPx = bars.bottom
            val leftSafe = maxOf(bars.left, cutout.left)
            val rightSafe = maxOf(bars.right, cutout.right)

            binding.topGrabberContainer.updatePadding(
                top = topBarInsetPx + (10f * density).roundToInt(),
            )
            if (isLandscapeLayout) {
                val baseSide = (resources.displayMetrics.widthPixels * 0.064f).roundToInt()
                    .coerceIn((28f * density).roundToInt(), (80f * density).roundToInt())
                val phoneLandscape = isPhoneLandscape()
                binding.landscapeMainContainer?.updatePadding(
                    left = baseSide + leftSafe,
                    top = if (phoneLandscape) topBarInsetPx + (6f * density).roundToInt() else (4f * density).roundToInt(),
                    right = baseSide + rightSafe,
                    bottom = if (phoneLandscape) navBottomInsetPx + (6f * density).roundToInt() else 0,
                )
                binding.bottomUtilityRow.updatePadding(
                    left = baseSide + leftSafe,
                    right = baseSide + rightSafe,
                    bottom = navBottomInsetPx + (4f * density).roundToInt(),
                )
                binding.landscapeMainContainer?.post {
                    if (_binding != null) {
                        applyLandscapeGeometry(expanded = lyricsExpanded, animated = false)
                    }
                }
            } else {
                binding.galleryCounterChip?.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    topMargin = topBarInsetPx + (2f * density).roundToInt()
                }
                binding.bottomControlsPanel.updatePadding(
                    bottom = navBottomInsetPx + (12f * density).roundToInt(),
                )
                binding.lyricsViewportContainer.updatePadding(bottom = pureLyricsBottomPadPx())
                binding.standardBottomSheet.updatePadding(bottom = navBottomInsetPx)
                binding.contentLayout.post {
                    if (_binding != null) {
                        applyPortraitAlignedGeometry()
                        if (lyricsExpanded) {
                            applyPureLyricsProgress(pureLyricsProgress)
                        }
                    }
                }
            }
            windowInsets
        }
        ViewCompat.requestApplyInsets(binding.applePlayerRoot)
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

    companion object {
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private const val PURE_LYRICS_IDLE_MS = 5_000L
        private const val PROGRESS_TICK_INTERVAL_MS = 80L
        private const val COVER_PAUSED_SCALE = 0.86f
        private const val COVER_ENTRANCE_START_SCALE = 0.82f
        private const val COVER_ENTRANCE_DELAY_MS = 280L
        private const val COVER_ENTRANCE_DURATION_MS = 600L
    }
}
