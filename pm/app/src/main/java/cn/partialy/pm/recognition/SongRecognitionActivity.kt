package cn.partialy.pm.recognition

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.SearchActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivitySongRecognitionBinding
import cn.partialy.pm.databinding.ItemSongRecognitionTrackBinding
import cn.partialy.pm.model.SongInfo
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
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.utils.SongCoverUrl
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import coil.load
import dagger.hilt.android.AndroidEntryPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@AndroidEntryPoint
class SongRecognitionActivity : BaseActivity() {

    @Inject lateinit var repository: SongRecognitionRepository
    @Inject lateinit var songLoveManager: LoveManager
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager

    private lateinit var binding: ActivitySongRecognitionBinding
    private lateinit var candidateAdapter: TrackListAdapter
    private lateinit var historyAdapter: TrackListAdapter

    private var recorder: PcmAudioRecorder? = null
    private var sessionJob: Job? = null
    private var wyMatchJob: Job? = null
    private var dualMatchJob: Job? = null
    private var sessionGeneration: Long = 0L

    private var isListening: Boolean = false
    private var showingHistory: Boolean = false
    private var currentPrimary: AudioMatchTrackDto? = null
    private var currentCandidates: List<AudioMatchTrackDto> = emptyList()
    private var sessionWyTracks: List<AudioMatchTrackDto> = emptyList()
    private var sessionKgTracks: List<AudioMatchTrackDto> = emptyList()

    private val requestMicPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        PermissionGuidePrefs(this).markRequested(PmPermission.MICROPHONE)
        if (granted || PmPermissionManager.hasRuntime(this, Manifest.permission.RECORD_AUDIO)) {
            startListeningSession()
        } else {
            showPermissionGuideCard()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySongRecognitionBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)

        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)

        binding.root.applySystemBarsInsets { insets ->
            binding.recognitionStatusSpacer.updateLayoutParams { height = insets.top }
        }

        setupViews()
        refreshHistoryList()

        if (savedInstanceState == null) {
            if (PmPermissionManager.hasRuntime(this, Manifest.permission.RECORD_AUDIO)) {
                startListeningSession()
            } else {
                showPermissionGuideCard()
            }
        } else {
            renderIdleState()
        }
    }

    override fun onResume() {
        super.onResume()
        binding.recognitionBackdrop.isVisible = true
        binding.root.setBackgroundColor(ContextCompat.getColor(this, R.color.pm_glass_fallback_surface))
        currentPrimary?.toSongInfo()?.let { updateHeroLoveIcon(songLoveManager.isSongInLoveList(it)) }
    }

    override fun onStop() {
        if (isListening) {
            stopListeningSession(resetUi = true)
        }
        super.onStop()
    }

    override fun onDestroy() {
        stopListeningSession(resetUi = false)
        super.onDestroy()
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

        binding.recognitionHistoryToggle.setOnClickListener {
            if (!showingHistory) {
                toggleHistoryView(true)
            }
        }

        binding.radarOrbButton.setOnClickListener {
            if (isListening) {
                if (sessionWyTracks.isNotEmpty() || sessionKgTracks.isNotEmpty()) {
                    finalizeRecognitionSession(sessionGeneration)
                } else {
                    stopListeningSession(resetUi = true)
                    PmMessage.info(this, "已停止识曲")
                }
            } else {
                ensurePermissionAndStart()
            }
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
        if (showingHistory) {
            toggleHistoryView(false)
        } else {
            finish()
        }
    }

    private fun updateHistoryChrome(showHistory: Boolean) {
        showingHistory = showHistory
        binding.recognitionTitle.text = if (showHistory) "识别历史" else "听歌识曲"
        binding.recognitionHistoryToggle.visibility = if (showHistory) View.INVISIBLE else View.VISIBLE
    }

    private fun toggleHistoryView(showHistory: Boolean) {
        updateHistoryChrome(showHistory)
        val tablet = isTabletSplitLayout()
        if (showHistory) {
            refreshHistoryList()
            binding.radarStageContainer.isVisible = tablet
            binding.matchResultContainer.isVisible = false
            binding.stateCardContainer.isVisible = false
            binding.historyContainer.isVisible = true
        } else {
            binding.radarStageContainer.isVisible = true
            binding.historyContainer.isVisible = false
            if (currentPrimary != null) {
                binding.matchResultContainer.isVisible = true
                binding.stateCardContainer.isVisible = false
            }
        }
    }

    private fun ensurePermissionAndStart() {
        if (PmPermissionManager.hasRuntime(this, Manifest.permission.RECORD_AUDIO)) {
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

    private fun showPermissionGuideCard(openSettings: Boolean = false) {
        stopListeningSession(resetUi = false)
        updateHistoryChrome(false)
        binding.radarStageContainer.isVisible = isTabletSplitLayout()
        binding.matchResultContainer.isVisible = false
        binding.historyContainer.isVisible = false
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
        updateHistoryChrome(false)
        binding.radarStageContainer.isVisible = isTabletSplitLayout()
        binding.matchResultContainer.isVisible = false
        binding.historyContainer.isVisible = false
        binding.stateCardContainer.isVisible = true
        binding.stateCardIcon.setImageResource(R.drawable.ic_search_24)
        binding.stateCardTitle.text = "暂未识别出这首歌"
        binding.stateCardDesc.text = "周围环境噪音较大或音乐片段较短，建议靠近音源后重试。"
        binding.stateCardAction.text = "重新识别"
        binding.stateCardAction.setOnClickListener { ensurePermissionAndStart() }
    }

    private fun renderIdleState() {
        isListening = false
        binding.radarView.setListening(false)
        binding.radarOrbIcon.setImageResource(R.drawable.ic_microphone_24)
        binding.radarOrbLabel.text = if (currentPrimary != null) "重新识别" else "开始识曲"
        binding.radarStatusTitle.text = if (currentPrimary != null) "已为你找到这首歌" else "轻触开始听歌识曲"
        binding.radarStatusSubtitle.text = "支持 3s 极速指纹与 10s 双源深度匹配"
        updateProbeChips(wyState = ProbeChipState.IDLE, kgState = ProbeChipState.IDLE)
    }

    private fun startListeningSession() {
        stopListeningSession(resetUi = false)
        val gen = ++sessionGeneration
        showingHistory = false
        currentPrimary = null
        currentCandidates = emptyList()
        sessionWyTracks = emptyList()
        sessionKgTracks = emptyList()

        if (musicController.isPlaying.value) {
            musicController.pauseCurrent()
        }

        val rec = PcmAudioRecorder(
            onAmplitude = { amp ->
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && sessionGeneration == gen) {
                        binding.radarView.updateAmplitude(amp)
                    }
                }
            },
            onError = { err ->
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && sessionGeneration == gen && isListening) {
                        stopListeningSession(resetUi = true)
                        PmMessage.error(this, err.message ?: "录音采集失败")
                    }
                }
            },
        )
        if (!rec.start()) return

        recorder = rec
        isListening = true
        updateHistoryChrome(false)
        binding.radarStageContainer.isVisible = true
        binding.matchResultContainer.isVisible = false
        binding.stateCardContainer.isVisible = false
        binding.historyContainer.isVisible = false

        binding.radarView.setListening(true)
        binding.radarOrbIcon.setImageResource(R.drawable.ic_close_24dp)
        binding.radarOrbLabel.text = "停止"
        binding.radarStatusTitle.text = "正在聆听周围音乐 0.0s"
        binding.radarStatusSubtitle.text = "第 3s 发起 Y 极速指纹，第 7.5s 启动双源深度匹配"
        updateProbeChips(wyState = ProbeChipState.ACTIVE, kgState = ProbeChipState.IDLE)

        val startedAt = SystemClock.elapsedRealtime()
        var wyTriggered = false
        var dualTriggered = false

        sessionJob = lifecycleScope.launch {
            while (isActive && isListening && sessionGeneration == gen) {
                val elapsedSec = (SystemClock.elapsedRealtime() - startedAt) / 1000.0
                binding.radarStatusTitle.text = String.format(Locale.US, "正在聆听周围音乐 %.1fs", elapsedSec)

                if (!wyTriggered && elapsedSec >= 3.0) {
                    wyTriggered = true
                    val pcm = recorder?.snapshotBytes() ?: ByteArray(0)
                    if (pcm.size >= PcmAudioRecorder.BYTES_PER_SEC) {
                        binding.radarStatusSubtitle.text = "正在匹配 Y 极速指纹 · 同时继续采样 K..."
                        updateProbeChips(wyState = ProbeChipState.ACTIVE, kgState = ProbeChipState.ACTIVE)
                        wyMatchJob = launch {
                            val res = runCatching { repository.matchPcm(pcm, "wy") }.getOrNull()
                            if (sessionGeneration != gen || !isListening) return@launch
                            absorbMatchResult(res)
                            if (sessionWyTracks.isNotEmpty()) {
                                binding.radarStatusSubtitle.text = "Y 已命中并列于候选区 · 正在继续匹配 K..."
                                updateProbeChips(wyState = ProbeChipState.HIT, kgState = ProbeChipState.ACTIVE)
                                renderPendingCandidates()
                            } else {
                                updateProbeChips(wyState = ProbeChipState.MISS, kgState = ProbeChipState.ACTIVE)
                            }
                        }
                    }
                }

                if (!dualTriggered && elapsedSec >= 7.5) {
                    dualTriggered = true
                    val pcm = recorder?.snapshotBytes() ?: ByteArray(0)
                    if (pcm.size >= PcmAudioRecorder.BYTES_PER_SEC) {
                        val mode = if (sessionWyTracks.isNotEmpty()) "kg" else "dual"
                        binding.radarStatusSubtitle.text = if (mode == "kg") {
                            "Y 已命中 · 正在深度检索 K 源..."
                        } else {
                            "正在并发检索 Y + K 双源候选..."
                        }
                        updateProbeChips(
                            wyState = if (sessionWyTracks.isNotEmpty()) ProbeChipState.HIT else ProbeChipState.ACTIVE,
                            kgState = ProbeChipState.ACTIVE,
                        )
                        dualMatchJob = launch {
                            val res = runCatching { repository.matchPcm(pcm, mode) }.getOrNull()
                            if (sessionGeneration != gen || !isListening) return@launch
                            absorbMatchResult(res)
                            if (sessionKgTracks.isNotEmpty()) {
                                // K 也匹配到了，双源完成，立即停下并展示完整结果
                                finalizeRecognitionSession(gen)
                            } else if (sessionWyTracks.isNotEmpty()) {
                                binding.radarStatusSubtitle.text = "Y 已命中并列于候选区 · 继续补齐 K 采样..."
                                updateProbeChips(wyState = ProbeChipState.HIT, kgState = ProbeChipState.ACTIVE)
                                renderPendingCandidates()
                            }
                        }
                    }
                }

                if (elapsedSec >= 10.5) {
                    val finalPcm = recorder?.snapshotBytes() ?: ByteArray(0)
                    recorder?.stop()
                    recorder = null
                    binding.radarStatusTitle.text = "正在汇总双源识别结果..."
                    binding.radarStatusSubtitle.text = "等待 K 源最终匹配完成..."

                    wyMatchJob?.join()
                    dualMatchJob?.join()
                    if (sessionGeneration != gen || !isListening) return@launch

                    // 若 K 尚未命中，使用完整 10 秒采样做最后一次 K（或双源）匹配
                    if (sessionKgTracks.isEmpty() && finalPcm.size >= PcmAudioRecorder.BYTES_PER_SEC) {
                        val finalMode = if (sessionWyTracks.isNotEmpty()) "kg" else "dual"
                        val finalRes = runCatching { repository.matchPcm(finalPcm, finalMode) }.getOrNull()
                        if (sessionGeneration != gen || !isListening) return@launch
                        absorbMatchResult(finalRes)
                    }

                    if (sessionWyTracks.isNotEmpty() || sessionKgTracks.isNotEmpty()) {
                        finalizeRecognitionSession(gen)
                    } else {
                        stopListeningSession(resetUi = true)
                        updateProbeChips(wyState = ProbeChipState.MISS, kgState = ProbeChipState.MISS)
                        showUnmatchedCard()
                    }
                    return@launch
                }

                delay(100L)
            }
        }
    }

    private fun absorbMatchResult(result: AudioMatchResultDto?) {
        if (result == null) return
        val all = buildList {
            result.primary?.let(::add)
            addAll(result.candidates)
        }
        val wyList = all.filter { it.source.equals("wy", ignoreCase = true) }
        val kgList = all.filter { it.source.equals("kg", ignoreCase = true) }
        if (wyList.isNotEmpty()) {
            sessionWyTracks = mergeUniqueTracks(sessionWyTracks + wyList)
        }
        if (kgList.isNotEmpty()) {
            sessionKgTracks = mergeUniqueTracks(sessionKgTracks + kgList)
        }
    }

    private fun mergeUniqueTracks(list: List<AudioMatchTrackDto>): List<AudioMatchTrackDto> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<AudioMatchTrackDto>(list.size)
        for (item in list) {
            val key = "${item.source.lowercase(Locale.US)}:${item.id}"
            if (seen.add(key)) out.add(item)
        }
        return out
    }

    private fun buildMergedSessionCandidates(): List<AudioMatchTrackDto> {
        val ordered = ArrayList<AudioMatchTrackDto>()
        if (sessionWyTracks.isNotEmpty()) ordered.add(sessionWyTracks[0])
        if (sessionKgTracks.isNotEmpty()) ordered.add(sessionKgTracks[0])
        if (sessionWyTracks.size > 1) ordered.addAll(sessionWyTracks.drop(1))
        if (sessionKgTracks.size > 1) ordered.addAll(sessionKgTracks.drop(1))
        return mergeUniqueTracks(ordered)
    }

    private fun renderPendingCandidates() {
        val merged = buildMergedSessionCandidates()
        if (merged.isEmpty()) return
        updateHistoryChrome(false)
        binding.radarStageContainer.isVisible = true
        binding.stateCardContainer.isVisible = false
        binding.historyContainer.isVisible = false
        binding.matchResultContainer.isVisible = true
        binding.matchHeroCard.isVisible = false
        binding.candidatesHeader.isVisible = true
        binding.candidatesHeader.text = "已命中候选（${merged.size}）· 继续匹配 K 中"
        candidateAdapter.submitCandidates(merged)
    }

    private fun finalizeRecognitionSession(gen: Long) {
        if (sessionGeneration != gen) return
        val merged = buildMergedSessionCandidates()
        val primary = merged.firstOrNull() ?: return
        stopListeningSession(resetUi = false)

        currentPrimary = primary
        currentCandidates = merged.drop(1)
        val updatedHistory = repository.saveHitToHistory(primary)
        renderHistoryItems(updatedHistory)

        binding.radarView.setListening(false)
        binding.radarOrbIcon.setImageResource(R.drawable.ic_microphone_24)
        binding.radarOrbLabel.text = "重新识别"
        binding.radarStatusTitle.text = "已为你找到这首歌"
        binding.radarStatusSubtitle.text = "点击按钮可继续识别下一首"
        updateProbeChips(
            wyState = if (sessionWyTracks.isNotEmpty()) ProbeChipState.HIT else ProbeChipState.MISS,
            kgState = if (sessionKgTracks.isNotEmpty()) ProbeChipState.HIT else ProbeChipState.MISS,
        )

        bindHeroResult(primary, currentCandidates)
    }

    private fun stopListeningSession(resetUi: Boolean) {
        isListening = false
        sessionJob?.cancel()
        sessionJob = null
        wyMatchJob?.cancel()
        wyMatchJob = null
        dualMatchJob?.cancel()
        dualMatchJob = null
        recorder?.stop()
        recorder = null
        if (resetUi) {
            renderIdleState()
        }
    }

    private fun bindHeroResult(primary: AudioMatchTrackDto, others: List<AudioMatchTrackDto>) {
        updateHistoryChrome(false)
        binding.radarStageContainer.isVisible = isTabletSplitLayout()
        binding.stateCardContainer.isVisible = false
        binding.historyContainer.isVisible = false
        binding.matchResultContainer.isVisible = true
        binding.matchHeroCard.isVisible = true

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
        binding.historyTitleText.text = "最近识别（${items.size} / ${SongRecognitionHistoryStore.MAX_ITEMS}）"
        binding.historyClearButton.isVisible = items.isNotEmpty()
        binding.historyEmptyView.isVisible = items.isEmpty()
        historyAdapter.submitHistory(items)
    }

    private enum class ProbeChipState { IDLE, ACTIVE, HIT, MISS }

    private fun updateProbeChips(wyState: ProbeChipState, kgState: ProbeChipState) {
        applyChipStyle(
            binding.probeWyChip,
            when (wyState) {
                ProbeChipState.IDLE -> "Y · 3s 极速"
                ProbeChipState.ACTIVE -> "Y · 指纹匹配中"
                ProbeChipState.HIT -> "Y · 已命中"
                ProbeChipState.MISS -> "Y · 未命中"
            },
            wyState,
        )
        applyChipStyle(
            binding.probeKgChip,
            when (kgState) {
                ProbeChipState.IDLE -> "K · 10s 兜底"
                ProbeChipState.ACTIVE -> "K · 深度检索中"
                ProbeChipState.HIT -> "K · 已补齐"
                ProbeChipState.MISS -> "K · 未命中"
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
    ) : RecyclerView.Adapter<TrackListAdapter.Holder>() {

        private val rows = mutableListOf<SongRecognitionHistoryItem>()

        fun submitCandidates(list: List<AudioMatchTrackDto>) {
            rows.clear()
            list.forEachIndexed { idx, track ->
                rows.add(SongRecognitionHistoryItem("cand_$idx", 0L, track))
            }
            notifyDataSetChanged()
        }

        fun submitHistory(list: List<SongRecognitionHistoryItem>) {
            rows.clear()
            rows.addAll(list)
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(ItemSongRecognitionTrackBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = rows[position]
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
            val song = track.toSongInfo()
            if (song != null) {
                SongSourceTagBinder.bind(b.trackSource, song.type)
                val coverData = SongCoverUrl.getSongCoverData(song, SongCoverUrl.SIZE_MEDIUM)
                b.trackCover.load(coverData) {
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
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

        class Holder(val binding: ItemSongRecognitionTrackBinding) : RecyclerView.ViewHolder(binding.root)
    }

    companion object {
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
