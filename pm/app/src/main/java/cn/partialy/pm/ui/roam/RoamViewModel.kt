package cn.partialy.pm.ui.roam

import android.content.Context
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.roam.RoamBatchEmission
import cn.partialy.pm.network.roam.RoamFeedRepository
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.PlaybackClockSnapshot
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.roam.skin.BuiltinTurntableSkins
import cn.partialy.pm.ui.roam.skin.RoamLyricPosition
import cn.partialy.pm.ui.roam.skin.RoamTurntablePrefsRepository
import cn.partialy.pm.ui.roam.skin.TurntableFxPreset
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.utils.localdata.AppConfigStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

data class RoamUiState(
    val batchId: Long = 0L,
    val deckSongs: List<SongInfo> = emptyList(),
    val isInitialLoading: Boolean = false,
    val isRefreshingBatch: Boolean = false,
    val isFillingToTarget: Boolean = false,
    val isOfflineLocalMode: Boolean = false,
    val errorKind: PmStateKind? = null,
    val activeSkinId: String = BuiltinTurntableSkins.ID_OBSIDIAN,
    val fxMode: TurntableFxPreset = TurntableFxPreset.AUTO,
    val ambientLightEnabled: Boolean = false,
    val vinylTranslucentEnabled: Boolean = true,
    val lyricPosition: RoamLyricPosition = RoamLyricPosition.BOTTOM,
)

enum class RoamMessageType {
    INFO,
    SUCCESS,
    WARNING,
    ERROR,
}

sealed interface RoamUiEvent {
    data class ConfirmExitListenTogether(val index: Int, val song: SongInfo) : RoamUiEvent
    data class ShowMessage(val type: RoamMessageType, val message: String) : RoamUiEvent
    data object ActiveSongCannotDismiss : RoamUiEvent
}

internal interface RoamPlaybackGateway {
    val currentSong: StateFlow<SongInfo?>
    val isPlaying: StateFlow<Boolean>
    val playbackState: StateFlow<Int>
    val playbackClockSnapshot: StateFlow<PlaybackClockSnapshot>
    val playlistSourceId: StateFlow<String?>
    fun isInListenTogetherRoom(): Boolean
    suspend fun leaveListenTogetherRoom()
    fun isPlaylistSource(sourceId: String): Boolean
    fun replacePlaylist(songs: List<SongInfo>, startIndex: Int, sourceId: String, origin: QueueOriginMetadata)
    fun playSong(song: SongInfo)
    fun swapAndPlayPreservingSource(currentSong: SongInfo, targetSong: SongInfo, onResult: (Boolean) -> Unit): Boolean
    fun appendSongsIfSourceMatches(sourceId: String, songs: List<SongInfo>)
    fun removeSongPreservingSource(song: SongInfo)
    fun togglePlayPause()
}

@OptIn(UnstableApi::class)
private class DefaultRoamPlaybackGateway(
    private val musicController: MusicController,
    private val listenTogetherManager: ListenTogetherManager,
) : RoamPlaybackGateway {
    override val currentSong: StateFlow<SongInfo?> get() = musicController.currentSong
    override val isPlaying: StateFlow<Boolean> get() = musicController.isPlaying
    override val playbackState: StateFlow<Int> get() = musicController.playbackState
    override val playbackClockSnapshot: StateFlow<PlaybackClockSnapshot> get() = musicController.playbackClockSnapshot
    override val playlistSourceId: StateFlow<String?> get() = musicController.playlistSourceId

    override fun isInListenTogetherRoom(): Boolean = listenTogetherManager.isInRoom

    override suspend fun leaveListenTogetherRoom() {
        listenTogetherManager.leaveRoomAndAwait()
    }

    override fun isPlaylistSource(sourceId: String): Boolean =
        musicController.isPlayListSource(sourceId)

    override fun replacePlaylist(
        songs: List<SongInfo>,
        startIndex: Int,
        sourceId: String,
        origin: QueueOriginMetadata,
    ) {
        musicController.setPlayListLazy(
            songs = songs,
            startIndex = startIndex,
            sourceId = sourceId,
            origin = origin,
        )
    }

    override fun playSong(song: SongInfo) {
        musicController.play(song)
    }

    override fun swapAndPlayPreservingSource(
        currentSong: SongInfo,
        targetSong: SongInfo,
        onResult: (Boolean) -> Unit,
    ): Boolean = musicController.requestSwapAndPlayCd(
        currentSong = currentSong,
        targetSong = targetSong,
        onResult = onResult,
        preserveSourceId = true,
    )

    override fun appendSongsIfSourceMatches(sourceId: String, songs: List<SongInfo>) {
        musicController.appendSongsIfSourceMatches(sourceId, songs)
    }

    override fun removeSongPreservingSource(song: SongInfo) {
        musicController.removeFromPlayList(song, preserveSourceId = true)
    }

    override fun togglePlayPause() {
        musicController.togglePlayPause()
    }
}

/**
 * 随听空间会话状态机：管理 100 首批次、进入不抢播、上滑队列接管、一起听互斥与唱机皮肤偏好。
 */
@OptIn(UnstableApi::class)
@HiltViewModel
class RoamViewModel internal constructor(
    private val feedRepository: RoamFeedRepository,
    private val playbackGateway: RoamPlaybackGateway,
    private val prefsRepository: RoamTurntablePrefsRepository,
    private val failureClassifier: (Throwable?) -> PmStateKind,
    private val mainDispatcher: CoroutineDispatcher,
) : ViewModel() {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        feedRepository: RoamFeedRepository,
        musicController: MusicController,
        listenTogetherManager: ListenTogetherManager,
    ) : this(
        feedRepository = feedRepository,
        playbackGateway = DefaultRoamPlaybackGateway(musicController, listenTogetherManager),
        prefsRepository = RoamTurntablePrefsRepository(AppConfigStore.shared(context)),
        failureClassifier = { error -> pmPageFailureKind(context, error) },
        mainDispatcher = Dispatchers.Main.immediate,
    )

    private val _uiState = MutableStateFlow(
        RoamUiState(
            activeSkinId = prefsRepository.readSkinId(),
            fxMode = prefsRepository.readFxPreset(),
            ambientLightEnabled = prefsRepository.readAmbientLightEnabled(),
            vinylTranslucentEnabled = prefsRepository.readVinylTranslucentEnabled(),
            lyricPosition = prefsRepository.readLyricPosition(),
        ),
    )
    val uiState: StateFlow<RoamUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<RoamUiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<RoamUiEvent> = _events.asSharedFlow()

    private data class PendingRoamCommit(
        val sourceId: String,
        val song: SongInfo,
    )

    private val _pendingRoamCommit = MutableStateFlow<PendingRoamCommit?>(null)

    val currentSong: StateFlow<SongInfo?> get() = playbackGateway.currentSong
    val isPlaying: StateFlow<Boolean> get() = playbackGateway.isPlaying
    val playbackState: StateFlow<Int> get() = playbackGateway.playbackState
    val playbackClockSnapshot: StateFlow<PlaybackClockSnapshot> get() = playbackGateway.playbackClockSnapshot

    private val roamStateScope = viewModelScope + mainDispatcher

    /**
     * 随听独立会话在播曲目：
     * - 仅当全局队列来源为 `roam:batch:*` 或存在刚丢盘的待提交曲目时才非空；
     * - 外部播放任何歌单时恒为 null，唱机保持空盘暂停态，不受外部污染。
     */
    val roamActiveSong: StateFlow<SongInfo?> = combine(
        playbackGateway.currentSong,
        playbackGateway.playlistSourceId,
        _pendingRoamCommit,
    ) { current, sourceId, pending ->
        val isRoamSource = sourceId?.startsWith(ROAM_SOURCE_PREFIX) == true
        when {
            pending != null && sourceId == pending.sourceId -> pending.song
            isRoamSource -> current
            pending != null -> pending.song
            else -> null
        }
    }.stateIn(
        scope = roamStateScope,
        started = SharingStarted.Eagerly,
        initialValue = if (playbackGateway.playlistSourceId.value?.startsWith(ROAM_SOURCE_PREFIX) == true) {
            playbackGateway.currentSong.value
        } else {
            null
        },
    )

    /** 随听独立播放态：空盘或外部播放时恒为 false。 */
    val roamIsPlaying: StateFlow<Boolean> = combine(
        playbackGateway.isPlaying,
        playbackGateway.playlistSourceId,
        _pendingRoamCommit,
    ) { playing, sourceId, pending ->
        val isRoamSource = sourceId?.startsWith(ROAM_SOURCE_PREFIX) == true
        when {
            pending != null -> true
            isRoamSource -> playing
            else -> false
        }
    }.stateIn(
        scope = roamStateScope,
        started = SharingStarted.Eagerly,
        initialValue = if (playbackGateway.playlistSourceId.value?.startsWith(ROAM_SOURCE_PREFIX) == true) {
            playbackGateway.isPlaying.value
        } else {
            false
        },
    )

    private var fetchJob: Job? = null
    private var appliedDeckBatchId: Long = 0L
    private var initialLoadTriggered = false
    private var offlineHintShown = false
    private val dismissedKeysInCurrentBatch = HashSet<String>()

    init {
        viewModelScope.launch(mainDispatcher) {
            combine(
                playbackGateway.currentSong,
                playbackGateway.playlistSourceId,
                _pendingRoamCommit,
            ) { current, sourceId, pending ->
                Triple(current, sourceId, pending)
            }.collect { (current, sourceId, pending) ->
                if (pending == null) return@collect
                val matched = sourceId == pending.sourceId &&
                    current != null &&
                    songIdentityKey(current) == songIdentityKey(pending.song)
                val switchedToOtherRoamBatch = sourceId != null &&
                    sourceId.startsWith(ROAM_SOURCE_PREFIX) &&
                    sourceId != pending.sourceId
                if (matched || switchedToOtherRoamBatch) {
                    _pendingRoamCommit.value = null
                }
            }
        }
    }

    fun isSongInCurrentBatch(song: SongInfo?): Boolean {
        if (song == null) return false
        val key = songIdentityKey(song)
        return _uiState.value.deckSongs.any { songIdentityKey(it) == key }
    }

    /** 进入随听时按需懒加载首批推荐，绝不抢播或暂停当前全局队列。 */
    fun ensureInitialBatchLoaded() {
        if (initialLoadTriggered) return
        initialLoadTriggered = true
        loadBatch(isRefresh = false)
    }

    /** 换一批：仅替换底部选碟台，不打断唱机当前播放。 */
    fun refreshBatch() {
        initialLoadTriggered = true
        loadBatch(isRefresh = true)
    }

    fun retryLoad() {
        initialLoadTriggered = true
        loadBatch(isRefresh = _uiState.value.deckSongs.isNotEmpty())
    }

    /**
     * 上滑唱片入盘时调用：
     * - 一起听房间活跃时拦截并发出确认弹窗事件，返回 false；
     * - 否则接管整批队列（同批仅切歌），返回 true。
     */
    fun commitDiscPlayback(index: Int, song: SongInfo): Boolean {
        if (playbackGateway.isInListenTogetherRoom()) {
            _events.tryEmit(RoamUiEvent.ConfirmExitListenTogether(index, song))
            return false
        }
        applyDiscPlayback(index, song)
        return true
    }

    fun confirmExitListenTogetherAndPlay(index: Int, song: SongInfo) {
        viewModelScope.launch(mainDispatcher) {
            playbackGateway.leaveListenTogetherRoom()
            applyDiscPlayback(index, song)
        }
    }

    fun dismissDisc(song: SongInfo): Boolean {
        val targetKey = songIdentityKey(song)
        val currentPlayingKey = roamActiveSong.value?.let(::songIdentityKey)
        if (currentPlayingKey != null && currentPlayingKey == targetKey) {
            _events.tryEmit(RoamUiEvent.ActiveSongCannotDismiss)
            _events.tryEmit(RoamUiEvent.ShowMessage(RoamMessageType.WARNING, "正在唱机上播放"))
            return false
        }
        val state = _uiState.value
        val updated = state.deckSongs.filterNot { songIdentityKey(it) == targetKey }
        if (updated.size == state.deckSongs.size) return false
        dismissedKeysInCurrentBatch.add(targetKey)
        _uiState.update { it.copy(deckSongs = updated) }
        val roamSourceId = roamSourceIdOf(state.batchId)
        if (state.batchId > 0L && playbackGateway.isPlaylistSource(roamSourceId)) {
            playbackGateway.removeSongPreservingSource(song)
        }
        return true
    }

    fun selectSkin(skinId: String) {
        val saved = prefsRepository.writeSkinId(skinId)
        _uiState.update { it.copy(activeSkinId = saved) }
    }

    fun selectFxMode(mode: TurntableFxPreset) {
        val saved = prefsRepository.writeFxPreset(mode)
        _uiState.update { it.copy(fxMode = saved) }
    }

    fun setAmbientLightEnabled(enabled: Boolean) {
        val saved = prefsRepository.writeAmbientLightEnabled(enabled)
        _uiState.update { it.copy(ambientLightEnabled = saved) }
    }

    fun setVinylTranslucentEnabled(enabled: Boolean) {
        val saved = prefsRepository.writeVinylTranslucentEnabled(enabled)
        _uiState.update { it.copy(vinylTranslucentEnabled = saved) }
    }

    fun setLyricPosition(position: RoamLyricPosition) {
        val saved = prefsRepository.writeLyricPosition(position)
        _uiState.update { it.copy(lyricPosition = saved) }
    }

    fun togglePlayPause() {
        if (roamActiveSong.value == null) return
        playbackGateway.togglePlayPause()
    }

    private fun applyDiscPlayback(index: Int, song: SongInfo) {
        val state = _uiState.value
        val deck = state.deckSongs
        if (deck.isEmpty() || state.batchId <= 0L) return
        val targetKey = songIdentityKey(song)
        val targetIndex = deck.indexOfFirst { songIdentityKey(it) == targetKey }
            .takeIf { it >= 0 }
            ?: index.coerceIn(0, deck.lastIndex)
        val targetSong = deck[targetIndex]
        val roamSourceId = roamSourceIdOf(state.batchId)
        val currentActive = roamActiveSong.value
        val currentActiveIdx = currentActive?.let { active ->
            val activeKey = songIdentityKey(active)
            deck.indexOfFirst { songIdentityKey(it) == activeKey }
        } ?: -1

        if (playbackGateway.isPlaylistSource(roamSourceId) &&
            currentActive != null &&
            currentActiveIdx in deck.indices &&
            currentActiveIdx != targetIndex
        ) {
            // 同批物理互换：在 deckSongs 中精确交换当前在播 B 与目标 A 的槽位顺序
            val swappedDeck = deck.toMutableList().apply {
                val tmp = this[currentActiveIdx]
                this[currentActiveIdx] = this[targetIndex]
                this[targetIndex] = tmp
            }
            _uiState.update { it.copy(deckSongs = swappedDeck) }
            _pendingRoamCommit.value = PendingRoamCommit(roamSourceId, targetSong)
            val accepted = playbackGateway.swapAndPlayPreservingSource(currentActive, targetSong) { success ->
                if (!success) {
                    playbackGateway.playSong(targetSong)
                }
            }
            if (!accepted) {
                playbackGateway.playSong(targetSong)
            }
        } else {
            // 空盘首次插入 / 外部歌单切入 / 换一批后跨批切入：清空并归档原队列，插入当前随听整批并立即播放
            _pendingRoamCommit.value = PendingRoamCommit(roamSourceId, targetSong)
            playbackGateway.replacePlaylist(
                songs = deck,
                startIndex = targetIndex,
                sourceId = roamSourceId,
                origin = QueueOriginMetadata(
                    sourceId = roamSourceId,
                    title = "随听 · 第 ${state.batchId} 批",
                    coverUrl = targetSong.coverUrl,
                ),
            )
        }
    }

    private fun loadBatch(isRefresh: Boolean) {
        fetchJob?.cancel()
        val nextBatchId = _uiState.value.batchId + 1L
        dismissedKeysInCurrentBatch.clear()
        _uiState.update {
            it.copy(
                batchId = nextBatchId,
                isInitialLoading = !isRefresh && it.deckSongs.isEmpty(),
                isRefreshingBatch = isRefresh,
                isFillingToTarget = false,
                errorKind = null,
            )
        }
        fetchJob = viewModelScope.launch(mainDispatcher) {
            try {
                feedRepository.loadBatchFlow(nextBatchId).collect { emission ->
                    handleBatchEmission(emission)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (_uiState.value.batchId != nextBatchId) return@launch
                _uiState.update {
                    it.copy(
                        isInitialLoading = false,
                        isRefreshingBatch = false,
                        isFillingToTarget = false,
                        errorKind = if (it.deckSongs.isEmpty()) failureClassifier(error) else null,
                    )
                }
            }
        }
    }

    private fun handleBatchEmission(emission: RoamBatchEmission) {
        val currentState = _uiState.value
        if (emission.batchId != currentState.batchId) return

        val filteredDeck = if (dismissedKeysInCurrentBatch.isEmpty()) {
            emission.songs
        } else {
            emission.songs.filterNot { songIdentityKey(it) in dismissedKeysInCurrentBatch }
        }
        val filteredAppended = if (dismissedKeysInCurrentBatch.isEmpty()) {
            emission.appendedSongs
        } else {
            emission.appendedSongs.filterNot { songIdentityKey(it) in dismissedKeysInCurrentBatch }
        }

        if (emission.failure != null && filteredDeck.isEmpty()) {
            _uiState.update {
                it.copy(
                    isInitialLoading = false,
                    isRefreshingBatch = false,
                    isFillingToTarget = false,
                    isOfflineLocalMode = emission.isOfflineLocalMode,
                    errorKind = failureClassifier(emission.failure),
                )
            }
            return
        }

        val wasOffline = currentState.isOfflineLocalMode
        val isSameBatchFill = appliedDeckBatchId == emission.batchId && currentState.deckSongs.isNotEmpty()
        val nextDeck = if (isSameBatchFill) {
            val existingKeys = currentState.deckSongs.mapTo(HashSet()) { songIdentityKey(it) }
            val extras = filteredDeck.filterNot { songIdentityKey(it) in existingKeys }
            val merged = if (extras.isEmpty()) currentState.deckSongs else currentState.deckSongs + extras
            merged.take(RoamFeedRepository.TARGET_BATCH_SIZE)
        } else {
            // 新批次整批替换，始终保持最多 100 首在选碟台可挑选
            filteredDeck.take(RoamFeedRepository.TARGET_BATCH_SIZE)
        }
        appliedDeckBatchId = emission.batchId
        _uiState.update {
            it.copy(
                deckSongs = nextDeck,
                isInitialLoading = false,
                isRefreshingBatch = false,
                isFillingToTarget = emission.isFilling,
                isOfflineLocalMode = emission.isOfflineLocalMode,
                errorKind = null,
            )
        }

        if (emission.isOfflineLocalMode && filteredDeck.isNotEmpty() && (!wasOffline || !offlineHintShown)) {
            offlineHintShown = true
            _events.tryEmit(RoamUiEvent.ShowMessage(RoamMessageType.INFO, "当前为离线本地随听"))
        }

        // 若本批已作为当前播放队列生效，后台补满阶段静默追加尾部新曲。
        val roamSourceId = roamSourceIdOf(emission.batchId)
        val isBackgroundFillUpdate = isSameBatchFill && filteredAppended.isNotEmpty()
        if (isBackgroundFillUpdate &&
            !playbackGateway.isInListenTogetherRoom() &&
            playbackGateway.isPlaylistSource(roamSourceId)
        ) {
            playbackGateway.appendSongsIfSourceMatches(roamSourceId, filteredAppended)
        }
    }

    companion object {
        const val ROAM_SOURCE_PREFIX = "roam:batch:"
        fun roamSourceIdOf(batchId: Long): String = "$ROAM_SOURCE_PREFIX$batchId"
    }
}
