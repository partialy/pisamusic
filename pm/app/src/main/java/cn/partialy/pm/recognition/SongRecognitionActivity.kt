package cn.partialy.pm.recognition

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.SearchActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivitySongRecognitionBinding
import cn.partialy.pm.databinding.ItemSongRecognitionTrackBinding
import cn.partialy.pm.permission.PermissionGuidePrefs
import cn.partialy.pm.permission.PermissionRegistry
import cn.partialy.pm.permission.PermissionStatus
import cn.partialy.pm.permission.PmPermission
import cn.partialy.pm.permission.PmPermissionManager
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.dialog.AddToPlaylistBottomSheet
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.utils.SongCoverUrl
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import coil.dispose
import coil.load
import dagger.hilt.android.AndroidEntryPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.launch

@AndroidEntryPoint
class SongRecognitionActivity : BaseActivity() {

    @Inject lateinit var repository: SongRecognitionRepository
    @Inject lateinit var sessionManager: SongRecognitionSessionManager
    @Inject lateinit var floatingOverlayController: SongRecognitionFloatingOverlayController
    @Inject lateinit var songLoveManager: LoveManager
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager

    private lateinit var binding: ActivitySongRecognitionBinding
    private lateinit var candidateAdapter: TrackListAdapter
    private lateinit var historyAdapter: TrackListAdapter

    private var showingHistory: Boolean = false
    private var showingPermissionCard: Boolean = false
    private var currentPrimary: AudioMatchTrackDto? = null
    private var cachedHistoryItems: List<SongRecognitionHistoryItem> = emptyList()
    private var lastHistoryVersion: Long = -1L
    private var lastBoundPrimaryKey: String? = null
    private var lastRenderedPhase: RecognitionPhase? = null
    private var lastShownErrorMessage: String? = null
    private var pendingFloatingMode: RecognitionFloatingMode? = null
    private var syncingFloatingSegment: Boolean = false
    private lateinit var historyTransition: SongRecognitionHistoryTransition
    private var historyTopAnchor: Int = 0
    private var historyIdleAnchor: Int = 0
    private var historyBottomInset: Int = 0
    private var pendingHistoryExit = false

    private val requestMicPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        PermissionGuidePrefs(this).markRequested(PmPermission.MICROPHONE)
        if (granted || PmPermissionManager.hasRuntime(this, Manifest.permission.RECORD_AUDIO)) {
            showingPermissionCard = false
            startListeningSession()
        } else {
            showPermissionGuideCard()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!cn.partialy.pm.network.config.MusicSourceRuntime.guardModule(this, "song_recognition")) {
            finish()
            return
        }
        binding = ActivitySongRecognitionBinding.inflate(layoutInflater)
        setDrawerContentView(
            binding.root,
            savedInstanceState,
            drawerWidth = PmAdaptiveMetrics.ActivityDrawerWidth.FixedDp(780f),
        )

        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)

        binding.root.applySystemBarsInsets { insets ->
            binding.recognitionStatusSpacer.updateLayoutParams { height = insets.top }
            binding.bottomRestartBar.updatePadding(bottom = insets.bottom)
            binding.recognitionScroll.updatePadding(bottom = insets.bottom)
            historyBottomInset = insets.bottom
        }

        setupViews()
        binding.root.doOnLayout { measureHistoryAnchors() }
        refreshHistoryList()
        observeSession()

        val initialPhase = sessionManager.state.value.phase
        if (savedInstanceState == null && initialPhase == RecognitionPhase.IDLE) {
            if (PmPermissionManager.hasRuntime(this, Manifest.permission.RECORD_AUDIO)) {
                startListeningSession()
            } else {
                showPermissionGuideCard()
            }
        } else {
            renderSessionSnapshot(sessionManager.state.value)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        SongRecognitionForegroundService.cancelResultNotification(this)
        if (!returnFromHistory()) {
            renderSessionSnapshot(sessionManager.state.value)
        }
    }

    override fun onResume() {
        super.onResume()
        sessionManager.isActivityInForeground = true
        SongRecognitionForegroundService.cancelResultNotification(this)
        binding.recognitionBackdrop.isVisible = true
        binding.root.setBackgroundColor(ContextCompat.getColor(this, R.color.pm_glass_fallback_surface))
        currentPrimary?.toSongInfo()?.let { updateHeroLoveIcon(songLoveManager.isSongInLoveList(it)) }
        pendingFloatingMode?.let { target ->
            pendingFloatingMode = null
            if (Settings.canDrawOverlays(this)) {
                applyFloatingMode(target)
            }
        }
        floatingOverlayController.refreshVisibility()
    }

    override fun onPause() {
        sessionManager.isActivityInForeground = false
        super.onPause()
    }

    override fun onDestroy() {
        val floatingEnabled = floatingOverlayController.modeFlow.value != RecognitionFloatingMode.OFF
        if (isFinishing && sessionManager.isListening && !floatingEnabled) {
            sessionManager.cancelSession()
        }
        super.onDestroy()
    }

    private fun observeSession() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    sessionManager.state.collect { snap ->
                        if (snap.historyVersion != lastHistoryVersion) {
                            lastHistoryVersion = snap.historyVersion
                            refreshHistoryList()
                        }
                        if (!showingPermissionCard) {
                            renderSessionSnapshot(snap)
                        }
                    }
                }
                launch {
                    sessionManager.amplitude.collect { amp ->
                        binding.radarView.updateAmplitude(amp)
                    }
                }
                launch {
                    floatingOverlayController.modeFlow.collect { mode ->
                        syncFloatingModeUi(mode)
                    }
                }
            }
        }
    }

    private fun setupViews() {
        binding.recognitionBackButton.setOnClickListener { handleBackNavigation() }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    handleBackNavigation()
                }
            },
        )

        historyTransition = SongRecognitionHistoryTransition(
            upperViews = listOf(binding.floatingControlStrip, binding.recognitionScroll),
            listContainer = binding.historyContainer,
            idleTop = { historyIdleAnchor },
            historyTop = { historyTopAnchor },
        )
        binding.recognitionHistoryToggle.setOnClickListener { handleHistoryToggle() }

        setupFloatingControl()

        binding.radarOrbButton.setOnClickListener {
            if (sessionManager.isListening) {
                val finalized = sessionManager.stopOrFinalizeFromUser()
                if (!finalized) {
                    PmMessage.info(this, "已停止识曲")
                }
            } else {
                ensurePermissionAndStart()
            }
        }

        binding.bottomRestartButton.setOnClickListener {
            ensurePermissionAndStart()
        }

        candidateAdapter = TrackListAdapter(
            isHistory = false,
            onPlay = { item -> playTrack(item.track) },
            onSecondary = { item -> addTrackToPlaylist(item.track) },
        )
        binding.candidatesRecyclerView.layoutManager = LinearLayoutManager(this)
        binding.candidatesRecyclerView.adapter = candidateAdapter

        historyAdapter = TrackListAdapter(
            isHistory = true,
            onPlay = { item -> playTrack(item.track) },
            onSecondary = { item ->
                val updated = repository.removeHistoryItem(item.recordId)
                renderHistoryItems(updated)
                PmMessage.info(this, "已删除记录")
            },
        )
        binding.historyRecyclerView.layoutManager = LinearLayoutManager(this)
        binding.historyRecyclerView.adapter = historyAdapter
        binding.historyRecyclerView.itemAnimator = null

        binding.historyClearButton.setOnClickListener {
            PmMinimalDialog.show(
                context = this,
                title = "清空识别历史",
                message = "确定清空全部听歌识曲历史记录？",
                cancelText = getString(R.string.cancel),
                confirmText = getString(R.string.dialog_ok),
                confirmColor = ContextCompat.getColor(this, R.color.pm_dialog_danger),
                onConfirm = {
                    renderHistoryItems(repository.clearHistory())
                    PmMessage.success(this, "已清空识别历史")
                },
            )
        }

        binding.heroPlayButton.setOnClickListener {
            currentPrimary?.let(::playTrack)
        }
        binding.heroLoveButton.setOnClickListener {
            val song = currentPrimary?.toSongInfo() ?: return@setOnClickListener
            val liked = songLoveManager.toggleLikeStatus(song)
            updateHeroLoveIcon(liked)
            PmMessage.success(this, if (liked) "已添加到我喜欢" else "已取消喜欢")
        }
        binding.heroAddPlaylistButton.setOnClickListener {
            currentPrimary?.let(::addTrackToPlaylist)
        }
        binding.heroSearchMoreButton.setOnClickListener {
            val track = currentPrimary ?: return@setOnClickListener
            val query = listOf(track.name, track.artist).filter { it.isNotBlank() }.joinToString(" ")
            if (query.isNotBlank()) {
                SearchActivity.start(this, keyword = query)
            }
        }
    }

    private fun isTabletSplitLayout(): Boolean = PmAdaptiveMetrics.isTablet(this)

    private fun handleBackNavigation() {
        if (!returnFromHistory()) finish()
    }

    private fun setupFloatingControl() {
        binding.floatingModeSegment.setStyle(
            PmSegmentStyle(
                heightDp = 30f,
                textSizeSp = 12f,
                labelPaddingDp = 12f,
                equalWidth = false,
            ),
        )
        val initialMode = floatingOverlayController.modeFlow.value
        syncingFloatingSegment = true
        binding.floatingModeSegment.submitItems(
            listOf(
                PmSegmentItem(RecognitionFloatingMode.OFF.id, "关闭"),
                PmSegmentItem(RecognitionFloatingMode.EXTERNAL_ONLY.id, "仅外部"),
                PmSegmentItem(RecognitionFloatingMode.ALL.id, "全部"),
            ),
            selectedId = initialMode.id,
            animate = false,
        )
        syncingFloatingSegment = false
        updateFloatingStatusDot(initialMode != RecognitionFloatingMode.OFF)

        binding.floatingModeSegment.autoSelect = false
        binding.floatingModeSegment.onItemSelected = { item ->
            if (!syncingFloatingSegment) {
                val target = RecognitionFloatingMode.fromId(item.id)
                if (target != RecognitionFloatingMode.OFF && !Settings.canDrawOverlays(this)) {
                    pendingFloatingMode = target
                    syncFloatingModeUi(floatingOverlayController.modeFlow.value)
                    PmMessage.warning(this, "需要开启悬浮窗权限才能显示识曲浮窗")
                    openOverlayPermissionSettings()
                } else {
                    pendingFloatingMode = null
                    applyFloatingMode(target)
                }
            }
        }
    }

    private fun applyFloatingMode(mode: RecognitionFloatingMode) {
        floatingOverlayController.setMode(mode)
        when (mode) {
            RecognitionFloatingMode.OFF -> PmMessage.info(this, "已关闭识曲浮窗")
            RecognitionFloatingMode.EXTERNAL_ONLY -> PmMessage.success(this, "切到外部应用后将自动显示识曲浮窗")
            RecognitionFloatingMode.ALL -> PmMessage.success(this, "已开启全局识曲浮窗")
        }
    }

    private fun syncFloatingModeUi(mode: RecognitionFloatingMode) {
        syncingFloatingSegment = true
        binding.floatingModeSegment.setSelectedId(mode.id, animate = true)
        syncingFloatingSegment = false
        updateFloatingStatusDot(mode != RecognitionFloatingMode.OFF)
    }

    private fun updateFloatingStatusDot(enabled: Boolean) {
        val color = ContextCompat.getColor(
            this,
            if (enabled) R.color.search_brand else R.color.search_text_tertiary,
        )
        binding.floatingStatusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
    }

    private fun openOverlayPermissionSettings() {
        val intent = PermissionRegistry.settingsIntents(this, PmPermission.OVERLAY)
            .firstOrNull { it.resolveActivity(packageManager) != null }
        if (intent != null) {
            startActivity(intent)
        }
    }

    private fun toggleHistoryView(showHistory: Boolean) {
        val tablet = isTabletSplitLayout()
        updateHistoryButtonActive(showHistory)
        binding.floatingControlStrip.isVisible = !showHistory
        binding.recognitionScroll.isVisible = tablet || !showHistory
        applyHistoryContentMode(showHistory)
        if (showHistory) {
            binding.radarStageContainer.isVisible = tablet
            binding.matchResultContainer.isVisible = false
            binding.stateCardContainer.isVisible = false
            binding.historyContainer.isVisible = true
            binding.bottomRestartBar.isVisible = false
        } else {
            restoreRecognitionContent()
        }
    }

    private fun restoreRecognitionContent() {
        if (showingPermissionCard) {
            showPermissionGuideCard(
                openSettings = PmPermissionManager.status(this, PmPermission.MICROPHONE) ==
                    PermissionStatus.SETTINGS_REQUIRED,
            )
        } else {
            renderSessionSnapshot(sessionManager.state.value)
        }
    }

    private fun returnFromHistory(): Boolean {
        if (historyTransition.running) {
            if (!historyTransition.inHistory) pendingHistoryExit = true
            return true
        }
        if (historyTransition.inHistory) {
            exitHistoryAnimated()
            return true
        }
        if (showingHistory) {
            toggleHistoryView(false)
            return true
        }
        return false
    }

    private fun handleHistoryToggle() {
        if (historyTransition.running || returnFromHistory()) return
        if (canUseSlideHistoryAnimation()) enterHistoryAnimated() else toggleHistoryView(true)
    }

    private fun canUseSlideHistoryAnimation(): Boolean {
        return !isTabletSplitLayout() && binding.historyContainer.isVisible &&
            sessionManager.state.value.phase == RecognitionPhase.IDLE
    }

    private fun enterHistoryAnimated() {
        binding.historyContainer.isVisible = true
        setHistoryContainerHeight(collapsedHistoryHeight())
        lifecycleScope.launch {
            historyTransition.enter(
                collapsedHeight = ::collapsedHistoryHeight,
                expandedHeight = ::expandedHistoryHeight,
                onHeight = ::setHistoryContainerHeight,
                onButtonActive = ::updateHistoryButtonActive,
                onContentMode = ::applyHistoryContentMode,
                onFinished = {
                    if (pendingHistoryExit) {
                        pendingHistoryExit = false
                        exitHistoryAnimated()
                    }
                },
            )
        }
    }

    private fun exitHistoryAnimated() {
        lifecycleScope.launch {
            historyTransition.exit(
                collapsedHeight = ::collapsedHistoryHeight,
                expandedHeight = ::expandedHistoryHeight,
                onHeight = ::setHistoryContainerHeight,
                onButtonActive = ::updateHistoryButtonActive,
                onContentMode = ::applyHistoryContentMode,
                onFinished = { restoreRecognitionContent() },
            )
        }
    }

    private fun updateHistoryButtonActive(active: Boolean) {
        binding.recognitionTitle.text = if (active) "识别历史" else "听歌识曲"
        binding.recognitionHistoryToggle.contentDescription = if (active) "返回听歌识曲" else "识别历史"
        val color = ContextCompat.getColor(
            this,
            if (active) R.color.search_brand else R.color.search_text_secondary,
        )
        binding.recognitionHistoryToggle.imageTintList = ColorStateList.valueOf(color)
    }

    private fun applyHistoryContentMode(history: Boolean) {
        showingHistory = history
        if (!history) {
            binding.historyRecyclerView.scrollToPosition(0)
        }
        refreshHistoryList()
    }

    private fun measureHistoryAnchors() {
        if (isTabletSplitLayout() || historyTransition.inHistory || historyTransition.running) return
        val topBarBottom = locationTopInRoot(binding.recognitionTopBar) + binding.recognitionTopBar.height
        historyTopAnchor = topBarBottom + 8.dp
        if (showingHistory) {
            binding.historyContainer.translationY = historyTopAnchor.toFloat()
            setHistoryContainerHeight(expandedHistoryHeight())
        } else if (binding.radarStageContainer.isVisible) {
            val radarBottom = locationTopInRoot(binding.radarStageContainer) + binding.radarStageContainer.height
            historyIdleAnchor = radarBottom + 16.dp
            binding.historyContainer.translationY = historyIdleAnchor.toFloat()
            setHistoryContainerHeight(collapsedHistoryHeight())
        }
    }

    private fun locationTopInRoot(view: View): Int {
        val loc = IntArray(2)
        val rootLoc = IntArray(2)
        view.getLocationOnScreen(loc)
        binding.root.getLocationOnScreen(rootLoc)
        return loc[1] - rootLoc[1]
    }

    private fun collapsedHistoryHeight(): Int {
        val count = minOf(cachedHistoryItems.size, RECENT_PREVIEW_LIMIT).coerceAtLeast(1)
        val firstChild = binding.historyRecyclerView.getChildAt(0)
        val rowHeight = if (firstChild != null && firstChild.height > 0) {
            val lp = firstChild.layoutParams as? ViewGroup.MarginLayoutParams
            firstChild.height + (lp?.topMargin ?: 0) + (lp?.bottomMargin ?: 0)
        } else {
            68.dp
        }
        val headerH = binding.historyHeaderRow?.height?.takeIf { it > 0 }
            ?: binding.historyHeaderRow?.measuredHeight?.takeIf { it > 0 }
            ?: 34.dp
        val natural = headerH + 8.dp + rowHeight * count
        val available = binding.root.height - historyIdleAnchor - historyBottomInset - 12.dp
        return minOf(natural, available).coerceAtLeast(120.dp)
    }

    private fun expandedHistoryHeight(): Int =
        (binding.root.height - historyTopAnchor - historyBottomInset - 12.dp).coerceAtLeast(200.dp)

    private fun setHistoryContainerHeight(height: Int) {
        val headerH = binding.historyHeaderRow?.measuredHeight?.takeIf { it > 0 } ?: 34.dp
        binding.historyContainer.updateLayoutParams { this.height = height }
        val listHeight = if (showingHistory && cachedHistoryItems.isEmpty()) {
            0
        } else {
            (height - headerH - 8.dp).coerceAtLeast(0)
        }
        binding.historyRecyclerView.updateLayoutParams { this.height = listHeight }
    }

    private val Int.dp: Int get() = (this * resources.displayMetrics.density + 0.5f).toInt()

    private fun ensurePermissionAndStart() {
        if (showingHistory) returnFromHistory()
        if (PmPermissionManager.hasRuntime(this, Manifest.permission.RECORD_AUDIO)) {
            showingPermissionCard = false
            startListeningSession()
            return
        }
        val status = PmPermissionManager.status(this, PmPermission.MICROPHONE)
        if (status == PermissionStatus.SETTINGS_REQUIRED) {
            showPermissionGuideCard(openSettings = true)
            return
        }
        requestMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun startListeningSession() {
        showingPermissionCard = false
        lastShownErrorMessage = null
        if (musicController.isPlaying.value) {
            musicController.pauseCurrent()
        }
        sessionManager.startSession()
    }

    private fun renderSessionSnapshot(snap: SongRecognitionSessionSnapshot) {
        if (snap.phase == RecognitionPhase.LISTENING && lastRenderedPhase != RecognitionPhase.LISTENING) {
            lastBoundPrimaryKey = null
            candidateAdapter.submitCandidates(emptyList())
            binding.recognitionScroll.scrollTo(0, 0)
        }
        lastRenderedPhase = snap.phase
        currentPrimary = snap.primary
        binding.radarStatusTitle.text = snap.statusTitle
        binding.probeChipRow.isVisible = snap.phase == RecognitionPhase.LISTENING
        updateProbeChips(wyState = snap.wyState, kgState = snap.kgState)

        val listening = snap.phase == RecognitionPhase.LISTENING
        binding.radarView.setListening(listening)
        if (listening) {
            binding.radarOrbIcon.setImageResource(R.drawable.ic_close_24dp)
            binding.radarOrbLabel.text = "停止"
        } else {
            binding.radarOrbIcon.setImageResource(R.drawable.ic_microphone_24)
            binding.radarOrbLabel.text = if (snap.primary != null) "重新识别" else "开始识曲"
        }

        if (showingHistory || historyTransition.running) {
            binding.bottomRestartBar.isVisible = false
            return
        }

        val tablet = isTabletSplitLayout()
        when (snap.phase) {
            RecognitionPhase.IDLE -> {
                binding.radarStageContainer.isVisible = true
                binding.matchResultContainer.isVisible = false
                binding.stateCardContainer.isVisible = false
                updateRecentPreviewVisibility()
                binding.bottomRestartBar.isVisible = false
            }

            RecognitionPhase.LISTENING -> {
                binding.radarStageContainer.isVisible = true
                binding.stateCardContainer.isVisible = false
                binding.historyContainer.isVisible = false
                binding.bottomRestartBar.isVisible = false
                if (snap.pendingCandidates.isNotEmpty()) {
                    binding.matchResultContainer.isVisible = true
                    binding.matchHeroCard.isVisible = false
                    binding.candidatesHeader.isVisible = true
                    binding.candidatesHeader.text = "已命中候选（${snap.pendingCandidates.size}）· 继续匹配中"
                    candidateAdapter.submitCandidates(snap.pendingCandidates)
                } else {
                    binding.matchResultContainer.isVisible = false
                }
            }

            RecognitionPhase.SUCCESS -> {
                val primary = snap.primary
                if (primary != null) {
                    bindHeroResult(primary, snap.otherCandidates)
                    binding.bottomRestartBar.isVisible = true
                } else {
                    binding.radarStageContainer.isVisible = true
                    binding.matchResultContainer.isVisible = false
                    binding.stateCardContainer.isVisible = false
                    binding.bottomRestartBar.isVisible = false
                }
            }

            RecognitionPhase.UNMATCHED -> {
                showUnmatchedCard()
            }

            RecognitionPhase.ERROR -> {
                val msg = snap.errorMessage ?: "录音采集失败"
                if (msg != lastShownErrorMessage) {
                    lastShownErrorMessage = msg
                    PmMessage.error(this, msg)
                }
                binding.radarStageContainer.isVisible = tablet || true
                binding.matchResultContainer.isVisible = false
                binding.stateCardContainer.isVisible = false
                binding.historyContainer.isVisible = false
                binding.bottomRestartBar.isVisible = false
            }
        }
    }

    private fun showPermissionGuideCard(openSettings: Boolean = false) {
        showingPermissionCard = true
        if (sessionManager.isListening) {
            sessionManager.cancelSession()
        }
        binding.radarStageContainer.isVisible = isTabletSplitLayout()
        binding.matchResultContainer.isVisible = false
        binding.historyContainer.isVisible = false
        binding.bottomRestartBar.isVisible = false
        binding.stateCardContainer.isVisible = true
        binding.stateCardIcon.setImageResource(R.drawable.ic_microphone_24)
        binding.stateCardTitle.text = "需要麦克风权限"
        binding.stateCardDesc.text = "听歌识曲仅在识别期间采集音频指纹，不会保存录音文件；开始收音时会自动暂停当前播放。"
        binding.stateCardAction.text = if (openSettings) "前往系统设置" else "授权并开始识曲"
        binding.stateCardAction.setOnClickListener {
            if (openSettings) {
                val intent = PermissionRegistry.settingsIntents(this, PmPermission.MICROPHONE)
                    .firstOrNull { it.resolveActivity(packageManager) != null }
                if (intent != null) startActivity(intent)
            } else {
                requestMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    private fun showUnmatchedCard() {
        binding.radarStageContainer.isVisible = isTabletSplitLayout()
        binding.matchResultContainer.isVisible = false
        binding.historyContainer.isVisible = false
        binding.bottomRestartBar.isVisible = false
        binding.stateCardContainer.isVisible = true
        binding.stateCardIcon.setImageResource(R.drawable.ic_search_24)
        binding.stateCardTitle.text = "暂未识别出这首歌"
        binding.stateCardDesc.text = "15 秒内未识别出歌曲，建议靠近音源后重试。"
        binding.stateCardAction.text = "重新识别"
        binding.stateCardAction.setOnClickListener { ensurePermissionAndStart() }
    }

    private fun bindHeroResult(primary: AudioMatchTrackDto, others: List<AudioMatchTrackDto>) {
        binding.radarStageContainer.isVisible = isTabletSplitLayout()
        binding.stateCardContainer.isVisible = false
        binding.historyContainer.isVisible = false
        binding.matchResultContainer.isVisible = true
        binding.matchHeroCard.isVisible = true

        val key = "${primary.source}:${primary.id}:${primary.startTimeMs}"
        if (key != lastBoundPrimaryKey) {
            lastBoundPrimaryKey = key
            binding.heroTitle.text = primary.name
            binding.heroArtist.text = listOf(primary.artist, primary.album)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { "未知歌手" }

            val songInfo = primary.toSongInfo()
            if (songInfo != null) {
                SongSourceTagBinder.bind(binding.heroSourceTag, songInfo.type)
                val coverData = SongCoverUrl.getSongCoverData(songInfo, SongCoverUrl.SIZE_LARGE)
                binding.heroCover.load(coverData) {
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                }
                updateHeroLoveIcon(songLoveManager.isSongInLoveList(songInfo))
            } else {
                binding.heroCover.setImageResource(R.drawable.default_music_cover)
                updateHeroLoveIcon(false)
            }

            val offsetText = primary.formattedOffset()
            if (offsetText != null) {
                binding.heroOffsetBadge.isVisible = true
                binding.heroOffsetBadge.text = "匹配于 $offsetText · 默认从头播放"
            } else {
                binding.heroOffsetBadge.isVisible = false
            }
        }

        binding.candidatesHeader.isVisible = others.isNotEmpty()
        binding.candidatesHeader.text = "其他候选（${others.size}）"
        candidateAdapter.submitCandidates(others)
    }

    private fun updateHeroLoveIcon(liked: Boolean) {
        binding.heroLoveButton.setImageResource(if (liked) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24)
        val tintColor = ContextCompat.getColor(
            this,
            if (liked) R.color.pm_dialog_danger else R.color.search_text_primary,
        )
        ImageViewCompat.setImageTintList(binding.heroLoveButton, ColorStateList.valueOf(tintColor))
    }

    private fun playTrack(track: AudioMatchTrackDto) {
        val song = track.toSongInfo()
        if (song == null) {
            PmMessage.warning(this, "暂不支持直接播放该条目")
            return
        }
        musicController.play(song, autoPlay = true)
        PmMessage.success(this, getString(R.string.search_start_playing, song.name))
    }

    private fun addTrackToPlaylist(track: AudioMatchTrackDto) {
        val song = track.toSongInfo()
        if (song == null) {
            PmMessage.warning(this, "暂不支持添加该条目")
            return
        }
        AddToPlaylistBottomSheet.show(
            activity = this,
            songs = listOf(song),
            musicController = musicController,
            playlistCollectionManager = playlistCollectionManager,
        )
    }

    private fun refreshHistoryList() {
        renderHistoryItems(repository.listHistory())
    }

    private fun renderHistoryItems(items: List<SongRecognitionHistoryItem>) {
        cachedHistoryItems = items
        val displayItems = if (showingHistory) items else items.take(RECENT_PREVIEW_LIMIT)
        binding.historyTitleText.text = if (showingHistory) {
            "最近识别（${items.size} / ${SongRecognitionHistoryStore.MAX_ITEMS}）"
        } else {
            "最近识别"
        }
        binding.historyClearButton.isVisible = showingHistory && items.isNotEmpty()
        val empty = showingHistory && items.isEmpty()
        binding.historyEmptyView.isVisible = empty
        binding.historyRecyclerView.isVisible = !empty
        historyAdapter.submitHistory(displayItems)
        updateRecentPreviewVisibility()
    }

    private fun updateRecentPreviewVisibility() {
        if (!isTabletSplitLayout() && ::historyTransition.isInitialized &&
            (historyTransition.running || historyTransition.inHistory)
        ) return
        binding.historyContainer.isVisible = if (showingHistory) {
            true
        } else {
            !showingPermissionCard && sessionManager.state.value.phase == RecognitionPhase.IDLE &&
                cachedHistoryItems.isNotEmpty()
        }
        if (!isTabletSplitLayout() && binding.historyContainer.isVisible) {
            binding.root.doOnLayout { measureHistoryAnchors() }
        }
    }

    private fun updateProbeChips(wyState: ProbeChipState, kgState: ProbeChipState) {
        applyChipStyle(
            binding.probeWyChip,
            when (wyState) {
                ProbeChipState.IDLE -> "Y 待识别"
                ProbeChipState.ACTIVE -> "Y 匹配中"
                ProbeChipState.HIT -> "Y 已命中"
                ProbeChipState.MISS -> "Y 未命中"
            },
            wyState,
        )
        applyChipStyle(
            binding.probeKgChip,
            when (kgState) {
                ProbeChipState.IDLE -> "K 待识别"
                ProbeChipState.ACTIVE -> "K 匹配中"
                ProbeChipState.HIT -> "K 已命中"
                ProbeChipState.MISS -> "K 未命中"
            },
            kgState,
        )
    }

    private fun applyChipStyle(view: android.widget.TextView, text: String, state: ProbeChipState) {
        view.text = text
        val (bgRes, colorRes) = when (state) {
            ProbeChipState.IDLE, ProbeChipState.MISS ->
                R.drawable.bg_settings_pill_btn_muted to R.color.search_text_secondary
            ProbeChipState.ACTIVE ->
                R.drawable.bg_settings_pill_btn_brand_soft to R.color.search_brand
            ProbeChipState.HIT ->
                R.drawable.bg_settings_pill_emerald_soft to R.color.settings_tone_emerald_fg
        }
        view.setBackgroundResource(bgRes)
        view.setTextColor(ContextCompat.getColor(this, colorRes))
    }

    private class TrackListAdapter(
        private val isHistory: Boolean,
        private val onPlay: (SongRecognitionHistoryItem) -> Unit,
        private val onSecondary: (SongRecognitionHistoryItem) -> Unit,
    ) : ListAdapter<SongRecognitionHistoryItem, TrackListAdapter.Holder>(Diff) {

        fun submitCandidates(list: List<AudioMatchTrackDto>) {
            val mapped = list.mapIndexed { idx, track ->
                SongRecognitionHistoryItem("cand_${track.source}_${track.id}_$idx", 0L, track)
            }
            submitList(mapped)
        }

        fun submitHistory(list: List<SongRecognitionHistoryItem>) {
            submitList(list.toList())
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(ItemSongRecognitionTrackBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = getItem(position)
            val track = item.track
            val b = holder.binding
            b.trackTitle.text = track.name
            val subParts = buildList {
                if (track.artist.isNotBlank()) add(track.artist)
                if (track.album.isNotBlank()) add(track.album)
                if (isHistory && item.recognizedAt > 0L) {
                    add(TIME_FMT.get()?.format(Date(item.recognizedAt)).orEmpty())
                } else {
                    track.formattedOffset()?.let { add("匹配于 $it") }
                }
            }
            b.trackSubtitle.text = subParts.joinToString(" · ")
            b.trackCover.dispose()
            val song = track.toSongInfo()
            val coverData = song?.let { SongCoverUrl.getSongCoverData(it, SongCoverUrl.SIZE_MEDIUM) }
            if (song != null) {
                SongSourceTagBinder.bind(b.trackSource, song.type)
            }
            if (coverData != null) {
                b.trackCover.load(coverData) {
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                    fallback(R.drawable.default_music_cover)
                }
            } else {
                b.trackCover.setImageResource(R.drawable.default_music_cover)
            }
            b.trackSecondaryButton.setImageResource(
                if (isHistory) R.drawable.ic_delete_24 else R.drawable.ic_add_24,
            )
            b.root.setOnClickListener { onPlay(item) }
            b.trackPlayButton.setOnClickListener { onPlay(item) }
            b.trackSecondaryButton.setOnClickListener { onSecondary(item) }
        }

        override fun onViewRecycled(holder: Holder) {
            holder.binding.trackCover.dispose()
            holder.binding.trackCover.setImageResource(R.drawable.default_music_cover)
            super.onViewRecycled(holder)
        }

        class Holder(val binding: ItemSongRecognitionTrackBinding) : RecyclerView.ViewHolder(binding.root)

        private object Diff : DiffUtil.ItemCallback<SongRecognitionHistoryItem>() {
            override fun areItemsTheSame(a: SongRecognitionHistoryItem, b: SongRecognitionHistoryItem): Boolean =
                a.recordId == b.recordId

            override fun areContentsTheSame(a: SongRecognitionHistoryItem, b: SongRecognitionHistoryItem): Boolean =
                a == b
        }
    }

    companion object {
        private const val RECENT_PREVIEW_LIMIT = 5
        private val TIME_FMT = ThreadLocal.withInitial {
            SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
        }

        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, SongRecognitionActivity::class.java),
            )
        }
    }
}
