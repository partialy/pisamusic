package cn.partialy.pm.lockscreen

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityLockScreenBinding
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import cn.partialy.pm.lyric.LyricContent
import cn.partialy.pm.lyric.LyricFormat
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.lyric.LyricRepository
import cn.partialy.pm.lyric.LyricWord
import cn.partialy.pm.lyric.SecondaryLyricMode
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.player.CompactLyricRules
import cn.partialy.pm.ui.player.LyricSettingsScope
import cn.partialy.pm.ui.player.SongCoverRequestBinder
import cn.partialy.pm.ui.player.apple.AppleCapsuleSliderView
import cn.partialy.pm.ui.player.apple.AppleCoverDoubleTapHelper
import cn.partialy.pm.ui.player.apple.AppleTitleSwipeSwitchController
import cn.partialy.pm.ui.player.background.PlayerBackgroundController
import cn.partialy.pm.ui.player.controller.formatPlayerTime
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectConfigRepository
import cn.partialy.pm.utils.LyricDisplayPrefs
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.SongCoverUrl
import cn.partialy.pm.utils.loveUtil.LoveManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * 类 Apple Music 独立锁屏 Activity：
 * - 手机端竖屏支持封面主视图 ↔ 沉浸歌词双态切换；
 * - 平板横屏（layout-land）自动切换左封面播控 + 右常驻大歌词双栏；
 * - 共享 LyricSettingsScope.APPLE_MUSIC 歌词样式与全局字体；
 * - 息屏/不可见时严格停帧（时钟、进度、流光背景、歌词 Choreographer 全停）。
 */
@UnstableApi
@AndroidEntryPoint
class LockScreenActivity : AppCompatActivity() {

    @Inject lateinit var lockScreenPrefs: LockScreenPrefs
    @Inject lateinit var lockScreenController: LockScreenController
    @Inject lateinit var musicController: MusicController
    @Inject lateinit var lyricRepository: LyricRepository
    @Inject lateinit var loveManager: LoveManager
    @Inject lateinit var localMediaCovers: LocalMediaCoverRepository

    private lateinit var binding: ActivityLockScreenBinding
    private lateinit var backgroundController: PlayerBackgroundController
    private lateinit var coverRequestBinder: SongCoverRequestBinder
    private lateinit var titleSwipeSwitchController: AppleTitleSwipeSwitchController

    private val mainHandler = Handler(Looper.getMainLooper())
    private val smoothInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val coverSpringInterpolator = PathInterpolator(0.2f, 0.9f, 0.25f, 1.04f)
    private val hitRect = Rect()

    private var isPreviewMode = false
    private var isLandscapeLayout = false
    private var lyricsExpanded = false
    private var isRenderActive = false
    private var scrubbing = false
    private var scrubPreviewMs = 0L

    private var currentConfig = LockScreenConfig()
    private var currentSongKey: String? = null
    private var lastSongQueueIndex: Int = -1
    private var currentLyricContent: LyricContent = LyricContent.noLyrics()
    private var lyricLoadJob: Job? = null

    private var baseContentPaddingLeft = 0
    private var baseContentPaddingTop = 0
    private var baseContentPaddingRight = 0
    private var baseContentPaddingBottom = 0

    private val clockTicker = object : Runnable {
        override fun run() {
            if (!isRenderActive) return
            updateClockText()
            val delayMs = if (currentConfig.showSeconds) 500L else 10_000L
            mainHandler.postDelayed(this, delayMs)
        }
    }

    private val progressTicker = object : Runnable {
        override fun run() {
            if (!isRenderActive) return
            refreshProgressUi()
            if (musicController.isPlaying.value && !scrubbing) {
                mainHandler.postDelayed(this, 250L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isPreviewMode = intent.getBooleanExtra(EXTRA_PREVIEW, false)
        if (!PmAdaptiveMetrics.isTablet(this)) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        if (!isPreviewMode) {
            setShowWhenLocked(true)
            setTurnScreenOn(false)
            lockScreenController.attachActivity(this)
        }

        configureSystemBars()
        binding = ActivityLockScreenBinding.inflate(layoutInflater)
        setContentView(binding.root)

        isLandscapeLayout = binding.landscapeStage != null
        currentConfig = lockScreenPrefs.current()
        lyricsExpanded = if (isLandscapeLayout) {
            true
        } else {
            currentConfig.defaultView == LockScreenDefaultView.LYRICS
        }

        setupInsets()
        setupBackgroundAndCover()
        setupControls()
        setupSwipeDismiss()
        setupBackBehavior()
        observeState()

        applyConfig(currentConfig)
        updateClockText()
        refreshProgressUi()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        isPreviewMode = intent.getBooleanExtra(EXTRA_PREVIEW, false)
        binding.lockScreenSwipeRoot.resetPositionAnimated()
    }

    override fun onResume() {
        super.onResume()
        updateRenderGate()
    }

    override fun onPause() {
        super.onPause()
        setRenderActive(false)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        updateRenderGate()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::titleSwipeSwitchController.isInitialized && titleSwipeSwitchController.onDispatchTouchEvent(ev)) {
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onDestroy() {
        setRenderActive(false)
        lyricLoadJob?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        if (::titleSwipeSwitchController.isInitialized) titleSwipeSwitchController.release()
        coverRequestBinder.dispose()
        backgroundController.release()
        if (!isPreviewMode) {
            lockScreenController.detachActivity(this)
        }
        super.onDestroy()
    }

    internal fun onSystemScreenOff() {
        mainHandler.post { setRenderActive(false) }
    }

    internal fun onSystemUserUnlocked() {
        if (!isPreviewMode && !isFinishing && !isDestroyed) {
            mainHandler.post { finishSilently() }
        }
    }

    private fun configureSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }

    private fun setupInsets() {
        baseContentPaddingLeft = binding.contentLayout.paddingLeft
        baseContentPaddingTop = binding.contentLayout.paddingTop
        baseContentPaddingRight = binding.contentLayout.paddingRight
        baseContentPaddingBottom = binding.contentLayout.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.contentLayout) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.updatePadding(
                left = baseContentPaddingLeft + bars.left,
                top = baseContentPaddingTop + bars.top,
                right = baseContentPaddingRight + bars.right,
                bottom = baseContentPaddingBottom + bars.bottom,
            )
            insets
        }
        ViewCompat.requestApplyInsets(binding.contentLayout)
    }

    private fun setupBackgroundAndCover() {
        backgroundController = PlayerBackgroundController(
            legacyBackground = binding.blurredBgImageView,
            flowingBackground = binding.flowingCoverBackgroundView,
            scope = lifecycleScope,
            scrim = null,
        )
        backgroundController.setConfig(SettingsPrefs.getPlayerFlowBackgroundConfig(this))
        backgroundController.setDynamicEnabled(true)

        // 克隆独立 Drawable 外壳共享同一 Bitmap，避免 lyricsSmallCover 抢占 coverImageView 的 Callback 与 bounds 导致切歌封面空白/不刷新
        coverRequestBinder = SongCoverRequestBinder(binding.coverImageView) { drawable ->
            if (!isDestroyed) {
                binding.lyricsSmallCover?.setImageDrawable(
                    drawable?.constantState?.newDrawable(resources)?.mutate() ?: drawable,
                )
            }
        }
    }

    private fun setupControls() {
        if (isLandscapeLayout) {
            binding.coverCard.setOnClickListener { musicController.togglePlayPause() }
        } else {
            AppleCoverDoubleTapHelper.attach(
                view = binding.coverCard,
                isEnabled = { !isLandscapeLayout && !lyricsExpanded },
                onDoubleTap = { setLyricsExpanded(true) },
            )
            AppleCoverDoubleTapHelper.attach(
                view = binding.lyricsSmallCover,
                isEnabled = { !isLandscapeLayout && lyricsExpanded },
                onDoubleTap = { setLyricsExpanded(false) },
            )
        }
        binding.compactLyricsView?.setOnClickListener { setLyricsExpanded(true) }

        titleSwipeSwitchController = AppleTitleSwipeSwitchController(
            container = binding.coverSongTextContainer,
            isEnabled = { !scrubbing && (isLandscapeLayout || !lyricsExpanded) },
            canSwitch = { musicController.currentSong.value != null },
            onSwitch = { direction ->
                when (direction) {
                    AppleTitleSwipeSwitchController.Direction.PREVIOUS -> musicController.previous(auto = false)
                    AppleTitleSwipeSwitchController.Direction.NEXT -> musicController.next(auto = false)
                }
            },
        )

        binding.playPauseButton.setOnClickListener { musicController.togglePlayPause() }
        binding.previousButton.setOnClickListener {
            if (::titleSwipeSwitchController.isInitialized) {
                titleSwipeSwitchController.hintSongChangeDirection(AppleTitleSwipeSwitchController.RollDirection.DOWN)
            }
            musicController.previous(auto = false)
        }
        binding.nextButton.setOnClickListener {
            if (::titleSwipeSwitchController.isInitialized) {
                titleSwipeSwitchController.hintSongChangeDirection(AppleTitleSwipeSwitchController.RollDirection.UP)
            }
            musicController.next(auto = false)
        }
        binding.loveButton.setOnClickListener {
            val song = musicController.currentSong.value ?: return@setOnClickListener
            loveManager.toggleLikeStatus(song)
            updateLoveButton(song)
        }
        binding.lyricsToggleButton.setOnClickListener {
            setLyricsExpanded(!lyricsExpanded)
        }

        binding.lockProgressSlider.listener = object : AppleCapsuleSliderView.Listener {
            override fun onScrubStart(fraction: Float) {
                scrubbing = true
                val dur = currentDurationMs()
                scrubPreviewMs = (dur * fraction).toLong()
                updateTimeLabels(scrubPreviewMs, dur)
            }

            override fun onScrubMove(fraction: Float) {
                val dur = currentDurationMs()
                scrubPreviewMs = (dur * fraction).toLong()
                updateTimeLabels(scrubPreviewMs, dur)
            }

            override fun onScrubEnd(fraction: Float) {
                scrubbing = false
                val dur = currentDurationMs()
                if (dur > 0L && musicController.currentSong.value != null) {
                    musicController.seekToPositionMs((dur * fraction).toLong())
                }
                refreshProgressUi()
            }

            override fun onScrubCancel() {
                scrubbing = false
                refreshProgressUi()
            }
        }

        binding.karaokeLyricsView.positionProvider = { currentDisplayPositionMs() }
        binding.compactLyricsView?.positionProvider = { currentDisplayPositionMs() }
        binding.karaokeLyricsView.onLineClick = { index ->
            val targetMs = currentLyricContent.displayLines.getOrNull(index)?.startTime
            if (targetMs != null && musicController.currentSong.value != null) {
                musicController.seekToPositionMs(targetMs)
                binding.karaokeLyricsView.smoothSeekToLine(index)
            }
        }
    }

    private fun setupSwipeDismiss() {
        binding.lockScreenSwipeRoot.shouldIgnoreGestureAt = { rawX, rawY ->
            val inSlider = binding.progressContainer.isVisible && isPointInView(binding.lockProgressSlider, rawX, rawY)
            val inLyrics = currentConfig.swipeDirection == LockScreenSwipeDirection.UP &&
                lyricsExpanded &&
                binding.lyricsViewportContainer.isVisible &&
                isPointInView(binding.lyricsViewportContainer, rawX, rawY)
            val inTitleSwipe = currentConfig.swipeDirection == LockScreenSwipeDirection.RIGHT &&
                (isLandscapeLayout || !lyricsExpanded) &&
                isPointInView(binding.coverSongTextContainer, rawX, rawY)
            inSlider || inLyrics || inTitleSwipe
        }
        binding.lockScreenSwipeRoot.onDismissTriggered = ::handleSwipeDismissed
    }

    private fun setupBackBehavior() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isPreviewMode) {
                    finishSilently()
                }
            }
        })
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    lockScreenPrefs.config.collectLatest { cfg ->
                        currentConfig = cfg
                        applyConfig(cfg)
                    }
                }
                launch {
                    combine(musicController.currentSong, localMediaCovers.versions) { song, versions ->
                        val coverVersion = song?.takeIf { it.type == SongType.LOCAL }?.let { versions[it.id] } ?: 0L
                        song to coverVersion
                    }.distinctUntilChanged().collectLatest { (song, coverVersion) ->
                        if (song == null) {
                            bindSong(null, coverVersion = 0L, songChanged = currentSongKey != null)
                            return@collectLatest
                        }
                        val songKey = songIdentityKey(song)
                        val displaySong = if (song.type == SongType.LOCAL) {
                            song.copy(embeddedCoverArt = null)
                        } else {
                            song
                        }
                        if (musicController.currentSong.value?.let(::songIdentityKey) != songKey ||
                            (song.type == SongType.LOCAL && localMediaCovers.version(song.id) != coverVersion)
                        ) {
                            return@collectLatest
                        }
                        val songChanged = songKey != currentSongKey
                        bindSong(displaySong, coverVersion = coverVersion, songChanged = songChanged)
                    }
                }
                launch {
                    musicController.isPlaying.collectLatest { playing ->
                        updatePlaybackVisuals(playing)
                        rebindLyrics()
                        if (isRenderActive) {
                            mainHandler.removeCallbacks(progressTicker)
                            mainHandler.post(progressTicker)
                        }
                    }
                }
                launch {
                    musicController.playbackClockSnapshot.collectLatest {
                        if (!scrubbing) {
                            refreshProgressUi()
                            rebindLyrics()
                        }
                    }
                }
                launch {
                    loveManager.loveListFlow.collectLatest {
                        updateLoveButton(musicController.currentSong.value)
                    }
                }
            }
        }
    }

    private fun updateRenderGate() {
        val power = getSystemService(PowerManager::class.java)
        val interactive = runCatching { power?.isInteractive != false }.getOrDefault(true)
        val active = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            interactive &&
            (hasWindowFocus() || isPreviewMode) &&
            !isFinishing &&
            !isDestroyed
        setRenderActive(active)
    }

    private fun setRenderActive(active: Boolean) {
        if (isRenderActive == active) return
        isRenderActive = active
        mainHandler.removeCallbacks(clockTicker)
        mainHandler.removeCallbacks(progressTicker)
        if (active) {
            backgroundController.onStart()
            updateClockText()
            mainHandler.postDelayed(clockTicker, if (currentConfig.showSeconds) 500L else 10_000L)
            refreshProgressUi()
            mainHandler.post(progressTicker)
        } else {
            backgroundController.onStop()
        }
        syncLyricsRenderingGate()
    }

    private fun syncLyricsRenderingGate() {
        val coverActive = isRenderActive && !isLandscapeLayout && !lyricsExpanded && currentConfig.showCompactLyrics
        val fullActive = isRenderActive && lyricsExpanded
        binding.compactLyricsView?.setRenderingActive(coverActive)
        binding.karaokeLyricsView.setRenderingActive(fullActive)
    }

    private fun applyConfig(cfg: LockScreenConfig) {
        val anyDate = cfg.showDate || cfg.showLunar
        val anyClock = cfg.showTime || anyDate
        binding.clockSection.isVisible = anyClock
        binding.clockTimeRow.isVisible = cfg.showTime
        binding.clockDateRow.isVisible = anyDate
        binding.solarDateText.isVisible = cfg.showDate
        binding.lunarDateText.isVisible = cfg.showLunar
        binding.dateSeparator.isVisible = cfg.showDate && cfg.showLunar
        binding.clockSecText.isVisible = cfg.showTime && cfg.showSeconds

        val typeface = when (cfg.clockWeight) {
            LockScreenClockWeight.LIGHT -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            LockScreenClockWeight.SEMIBOLD -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        binding.clockHmText.typeface = typeface
        binding.clockSecText.typeface = typeface

        if (isLandscapeLayout) {
            val centered = cfg.tabletClockAlign == LockScreenTabletClockAlign.CENTER
            binding.clockSection.orientation = if (centered) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            binding.clockSection.gravity = if (centered) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
            binding.clockSplitSpacer?.isVisible = !centered
        }

        binding.compactLyricsView?.isVisible = cfg.showCompactLyrics
        binding.progressContainer.isVisible = cfg.showProgress
        binding.loveButton.isVisible = cfg.showAuxButtons
        binding.lyricsToggleButton.isVisible = cfg.showAuxButtons
        binding.auxSpacerLeft.isVisible = cfg.showAuxButtons
        binding.auxSpacerRight.isVisible = cfg.showAuxButtons

        binding.lockScreenSwipeRoot.swipeDirection = cfg.swipeDirection
        val isUp = cfg.swipeDirection == LockScreenSwipeDirection.UP
        binding.unlockHintArrow.setImageResource(
            if (isUp) R.drawable.ic_chevron_up_24 else R.drawable.ic_chevron_right_24,
        )
        binding.unlockHintText.setText(
            when {
                isUp && cfg.directUnlock -> R.string.lock_screen_hint_swipe_up_unlock
                isUp -> R.string.lock_screen_hint_swipe_up_close
                cfg.directUnlock -> R.string.lock_screen_hint_swipe_right_unlock
                else -> R.string.lock_screen_hint_swipe_right_close
            },
        )

        applyViewModeUi()
        updateClockText()
        rebindLyrics()
        syncLyricsRenderingGate()
    }

    private fun setLyricsExpanded(expanded: Boolean) {
        if (lyricsExpanded == expanded) return
        if (::titleSwipeSwitchController.isInitialized) {
            titleSwipeSwitchController.resetImmediate()
        }
        lyricsExpanded = expanded
        applyViewModeUi()
        syncLyricsRenderingGate()
        rebindLyrics()
    }

    private fun applyViewModeUi() {
        binding.lyricsToggleButton.setImageResource(
            if (lyricsExpanded) R.drawable.ic_apple_lyrics_fill_24 else R.drawable.ic_apple_lyrics_outline_24,
        )
        binding.lyricsToggleButton.setBackgroundResource(
            if (lyricsExpanded) R.drawable.bg_apple_lyrics_btn_active else 0,
        )
        if (isLandscapeLayout) {
            binding.landscapeLyricsColumn?.isVisible = lyricsExpanded
            return
        }
        binding.coverModeStage?.isVisible = !lyricsExpanded
        binding.lyricsModeStage?.isVisible = lyricsExpanded
        // 竖屏沉浸歌词时把顶部时钟收拢为紧凑单行，腾出更多歌词视野
        if (lyricsExpanded) {
            binding.clockSection.orientation = LinearLayout.HORIZONTAL
            binding.clockSection.gravity = Gravity.CENTER_VERTICAL or Gravity.CENTER_HORIZONTAL
            binding.clockHmText.textSize = 26f
            binding.clockSecText.textSize = 13f
            binding.clockDateRow.setPadding(12, 0, 0, 0)
        } else {
            binding.clockSection.orientation = LinearLayout.VERTICAL
            binding.clockSection.gravity = Gravity.CENTER_HORIZONTAL
            binding.clockHmText.textSize = 60f
            binding.clockSecText.textSize = 26f
            binding.clockDateRow.setPadding(0, 0, 0, 0)
        }
    }

    private fun bindSong(song: SongInfo?, coverVersion: Long, songChanged: Boolean) {
        if (song == null) {
            currentSongKey = null
            if (isPreviewMode) {
                binding.coverSongTitle.text = getString(R.string.lock_screen_preview_song_title)
                binding.coverArtistText.text = getString(R.string.lock_screen_preview_song_artist)
                binding.lyricsSongTitle?.text = getString(R.string.lock_screen_preview_song_title)
                binding.lyricsArtistText?.text = getString(R.string.lock_screen_preview_song_artist)
                coverRequestBinder.bind(null, false)
                backgroundController.bindFallback("lock-screen-preview")
                currentLyricContent = samplePreviewLyrics()
                rebindLyrics()
                updatePlaybackVisuals(true)
            } else {
                binding.coverSongTitle.setText(R.string.song_name)
                binding.coverArtistText.setText(R.string.singer)
                binding.lyricsSongTitle?.setText(R.string.song_name)
                binding.lyricsArtistText?.setText(R.string.singer)
                coverRequestBinder.bind(null, false)
                backgroundController.bindFallback("lock-screen-idle")
                currentLyricContent = LyricContent.noLyrics()
                rebindLyrics()
                updatePlaybackVisuals(false)
            }
            updateLoveButton(null)
            return
        }

        val hadPrevious = currentSongKey != null
        val key = songIdentityKey(song)
        currentSongKey = key

        val currentIdx = musicController.currentIndex.value
        val totalCount = musicController.playList.value.size
        val fallbackDirection = AppleTitleSwipeSwitchController.resolveRollDirection(
            previousIndex = lastSongQueueIndex,
            currentIndex = currentIdx,
            totalCount = totalCount,
        )
        if (currentIdx >= 0) {
            lastSongQueueIndex = currentIdx
        }

        val applyText: () -> Unit = {
            binding.coverSongTitle.text = song.name
            binding.coverArtistText.text = song.artist
            binding.lyricsSongTitle?.text = song.name
            binding.lyricsArtistText?.text = song.artist
        }

        if (songChanged && hadPrevious && ::titleSwipeSwitchController.isInitialized) {
            titleSwipeSwitchController.transitionSongText(
                secondaryContainer = binding.lyricsSongTextContainer,
                fallbackDirection = fallbackDirection,
                applyNewContent = applyText,
            )
        } else {
            applyText()
        }

        coverRequestBinder.bind(song, crossfade = songChanged && hadPrevious)
        val bgKey = if (song.type == SongType.LOCAL) "$key:cover:$coverVersion" else key
        val bgModel = if (song.type == SongType.LOCAL) {
            SongCoverUrl.buildLocalCoverUrl(song.id, coverVersion)
        } else {
            SongCoverUrl.getSongCoverData(song, SongCoverUrl.SIZE_XLARGE)
        }
        backgroundController.bind(bgKey, bgModel)
        updateLoveButton(song)
        updatePlaybackVisuals(musicController.isPlaying.value)
        if (songChanged || !hadPrevious) {
            loadLyricsFor(song, key)
        }
    }

    private fun loadLyricsFor(song: SongInfo, songKey: String) {
        lyricLoadJob?.cancel()
        binding.karaokeLyricsView.resetContent()
        currentLyricContent = LyricContent.noLyrics()
        rebindLyrics()
        lyricLoadJob = lifecycleScope.launch {
            val loaded = runCatching { lyricRepository.loadLyrics(song) }.getOrDefault(LyricContent.noLyrics())
            if (currentSongKey != songKey) return@launch
            currentLyricContent = loaded
            rebindLyrics()
        }
    }

    private fun rebindLyrics() {
        val style = LyricDisplayPrefs.readStyle(this, LyricSettingsScope.APPLE_MUSIC)
        val effectConfig = LyricEffectConfigRepository.read(this, LyricSettingsScope.APPLE_MUSIC)
        val useWord = LyricDisplayPrefs.isUseWordLyricEnabled(this, LyricSettingsScope.APPLE_MUSIC)
        val particle = LyricDisplayPrefs.isCoverLyricParticleEnabled(this, LyricSettingsScope.APPLE_MUSIC)
        val secondaryMode = if (currentConfig.showTranslation) {
            LyricDisplayPrefs.getSecondaryLyricMode(this, LyricSettingsScope.APPLE_MUSIC)
                .takeIf { it != SecondaryLyricMode.OFF }
                ?: SecondaryLyricMode.TRANSLATION
        } else {
            SecondaryLyricMode.OFF
        }

        val posMs = currentDisplayPositionMs()
        val playing = musicController.isPlaying.value || (isPreviewMode && musicController.currentSong.value == null)
        val lines = currentLyricContent.displayLines
        binding.emptyLyricsText.isVisible = lines.isEmpty()

        val compactIndex = CompactLyricRules.currentIndex(lines, posMs)
        binding.compactLyricsView?.bind(
            lines = lines,
            currentIndex = compactIndex,
            positionMs = posMs,
            isPlaying = playing,
            style = style,
            animateTransitions = true,
            useWordTiming = useWord,
            secondaryMode = secondaryMode,
            particleDisperseEnabled = particle,
        )

        val currentLineIdx = LyricParser.findCurrentLine(lines, posMs)?.index ?: -1
        binding.karaokeLyricsView.bind(
            lines = lines,
            currentIndex = currentLineIdx,
            positionMs = posMs,
            isPlaying = playing,
            style = style,
            animateTransitions = true,
            effectConfig = effectConfig,
            useWordTiming = useWord,
            secondaryMode = secondaryMode,
            interludeFormat = currentLyricContent.format,
        )
    }

    private fun updatePlaybackVisuals(playing: Boolean) {
        binding.playPauseButton.setImageResource(
            if (playing) R.drawable.ic_play_pause_pause else R.drawable.ic_play_pause_play,
        )
        val targetScale = if (playing) 1.0f else 0.85f
        binding.coverCard.animate()
            .scaleX(targetScale)
            .scaleY(targetScale)
            .setDuration(420L)
            .setInterpolator(coverSpringInterpolator)
            .start()
    }

    private fun updateLoveButton(song: SongInfo?) {
        val loved = song != null && loveManager.isSongInLoveList(song)
        binding.loveButton.setImageResource(if (loved) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24)
        binding.loveButton.imageTintList = ColorStateList.valueOf(
            if (loved) Color.parseColor("#FF5C77") else 0xCCFFFFFF.toInt(),
        )
    }

    private fun updateClockText() {
        val cal = Calendar.getInstance()
        val hour24 = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        val second = cal.get(Calendar.SECOND)

        if (currentConfig.use24Hour) {
            binding.clockAmPmText.isVisible = false
            binding.clockHmText.text = String.format(Locale.ROOT, "%02d:%02d", hour24, minute)
        } else {
            binding.clockAmPmText.isVisible = currentConfig.showTime
            binding.clockAmPmText.text = if (hour24 < 12) {
                getString(R.string.lock_screen_am)
            } else {
                getString(R.string.lock_screen_pm)
            }
            val hour12 = if (hour24 % 12 == 0) 12 else hour24 % 12
            binding.clockHmText.text = String.format(Locale.ROOT, "%d:%02d", hour12, minute)
        }
        if (currentConfig.showSeconds) {
            binding.clockSecText.text = String.format(Locale.ROOT, ":%02d", second)
        }
        binding.solarDateText.text = LockScreenLunarFormatter.formatSolarDate(cal)
        if (currentConfig.showLunar) {
            binding.lunarDateText.text = LockScreenLunarFormatter.formatLunarDate(Date(cal.timeInMillis))
        }
    }

    private fun currentDisplayPositionMs(): Long {
        if (scrubbing) return scrubPreviewMs
        if (musicController.currentSong.value == null && isPreviewMode) return 14_500L
        return musicController.currentSmoothPositionMs().coerceAtLeast(0L)
    }

    private fun currentDurationMs(): Long {
        if (musicController.currentSong.value == null && isPreviewMode) return 226_000L
        val d = musicController.duration.value
        if (d > 0L) return d
        val s = musicController.currentSong.value ?: return 0L
        return s.durationMs ?: ((s.duration ?: 0).toLong() * 1000L)
    }

    private fun refreshProgressUi() {
        val dur = currentDurationMs()
        val pos = currentDisplayPositionMs().coerceIn(0L, dur.coerceAtLeast(0L))
        binding.lockProgressSlider.scrubbingEnabled = dur > 0L && musicController.currentSong.value != null
        val fraction = if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
        binding.lockProgressSlider.setFraction(fraction)
        updateTimeLabels(pos, dur)
    }

    private fun updateTimeLabels(posMs: Long, durMs: Long) {
        binding.elapsedTimeText.text = formatPlayerTime(posMs)
        val remain = (durMs - posMs).coerceAtLeast(0L)
        binding.remainingTimeText.text = if (durMs > 0L) "-${formatPlayerTime(remain)}" else formatPlayerTime(0L)
    }

    private fun handleSwipeDismissed() {
        if (isPreviewMode) {
            finishSilently()
            return
        }
        lockScreenController.onUserDismissed()
        if (!currentConfig.directUnlock) {
            finishSilently()
            return
        }
        val km = getSystemService(KeyguardManager::class.java)
        if (km != null && km.isKeyguardLocked) {
            km.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        finishSilently()
                    }

                    override fun onDismissCancelled() {
                        binding.lockScreenSwipeRoot.resetPositionAnimated()
                    }

                    override fun onDismissError() {
                        finishSilently()
                    }
                },
            )
        } else {
            finishSilently()
        }
    }

    private fun finishSilently() {
        setRenderActive(false)
        if (isPreviewMode) {
            finish()
        } else {
            finishAndRemoveTask()
        }
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun isPointInView(view: View, rawX: Float, rawY: Float): Boolean {
        if (!view.isShown) return false
        view.getGlobalVisibleRect(hitRect)
        return hitRect.contains(rawX.toInt(), rawY.toInt())
    }

    private fun samplePreviewLyrics(): LyricContent {
        val raw = listOf(
            0L to "一群嗜血的蚂蚁 被腐肉所吸引",
            5_000L to "我面无表情 看孤独的风景",
            10_000L to "为你弹奏肖邦的夜曲 纪念我死去的爱情",
            16_000L to "跟夜风一样的声音 心碎的很好听",
            22_000L to "手在键盘敲很轻 我给的思念很小心",
            28_000L to "你埋葬的地方叫幽冥",
        )
        val lines = raw.mapIndexed { idx, (start, text) ->
            val end = raw.getOrNull(idx + 1)?.first ?: (start + 6_000L)
            LyricLine(
                words = listOf(LyricWord(start, end, text)),
                startTime = start,
                endTime = end,
            )
        }
        return LyricContent(
            rawText = "",
            format = LyricFormat.LRC,
            source = "lock_screen_preview",
            lines = lines,
        )
    }

    companion object {
        private const val EXTRA_PREVIEW = "extra_lock_screen_preview"

        fun createIntent(context: Context, preview: Boolean): Intent =
            Intent(context, LockScreenActivity::class.java).apply {
                putExtra(EXTRA_PREVIEW, preview)
                if (!preview) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                }
            }

        fun startPreview(context: Context) {
            context.startActivity(createIntent(context, preview = true))
        }
    }
}
