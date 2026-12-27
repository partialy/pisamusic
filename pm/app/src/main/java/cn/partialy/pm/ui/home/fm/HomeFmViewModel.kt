package cn.partialy.pm.ui.home.fm

import android.content.Context
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.fm.FM_REQUEST_FAILED_MESSAGE
import cn.partialy.pm.network.fm.FM_SOURCE_PREFIX
import cn.partialy.pm.network.fm.FmFeedRepository
import cn.partialy.pm.network.fm.FmFetchSpec
import cn.partialy.pm.network.fm.FmSessionDescriptor
import cn.partialy.pm.network.fm.FmSource
import cn.partialy.pm.network.fm.KgConceptScene
import cn.partialy.pm.network.fm.KgFmCatalog
import cn.partialy.pm.network.fm.KgFmStation
import cn.partialy.pm.network.fm.QqSimilarBundle
import cn.partialy.pm.network.fm.WyDailyStyleDimension
import cn.partialy.pm.network.fm.WyDailyStyleTag
import cn.partialy.pm.network.fm.WyFmMood
import cn.partialy.pm.network.fm.WyFmScene
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.PlaybackClockSnapshot
import cn.partialy.pm.player.fm.FmStartResult
import cn.partialy.pm.player.fm.FmStreamController
import cn.partialy.pm.utils.localdata.AppConfigStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeFmUiState(
    val activeSource: FmSource = FmSource.K,
    val sourceAvailable: Boolean = true,
    val isCatalogLoading: Boolean = false,
    val availableSources: Map<FmSource, Boolean> = emptyMap(),
    val loadingSources: Set<FmSource> = emptySet(),
    // Y 状态
    val yMood: WyFmMood = WyFmMood.DEFAULT,
    val yScene: WyFmScene? = null,
    val yBpm: Int = 125,
    val yBpmActive: Boolean = false,
    val yStyleDimensions: List<WyDailyStyleDimension> = WyDailyStyleDimension.FALLBACK_DIMENSIONS,
    val ySelectedDimIndex: Int = 0,
    val ySelectedTagId: Int? = null,
    // K 状态
    val kCatalog: KgFmCatalog = KgFmCatalog(KgConceptScene.FALLBACK_SCENES, emptyList(), emptyList()),
    val kSelectedSceneIndex: Int = 3.coerceAtMost(KgConceptScene.FALLBACK_SCENES.lastIndex),
    val kSelectedCategoryIndex: Int = 0,
    val kActiveStation: KgFmStation? = null,
    // Q 状态
    val qSeeds: List<SongInfo> = emptyList(),
    val qSelectedSeedIndex: Int = 0,
    val qSimilarBundle: QqSimilarBundle? = null,
) {
    fun isSourceAvailable(source: FmSource): Boolean =
        availableSources[source] ?: if (source == activeSource) sourceAvailable else true

    fun isSourceLoading(source: FmSource): Boolean =
        source in loadingSources || (source == activeSource && isCatalogLoading)
}

sealed interface HomeFmUiEvent {
    data class ConfirmExitListenTogether(
        val spec: FmFetchSpec,
        val initialSongs: List<SongInfo>? = null,
        val startIndex: Int = 0,
    ) : HomeFmUiEvent

    data class ShowInfo(val message: String) : HomeFmUiEvent
    data class ShowError(val message: String) : HomeFmUiEvent
}

@OptIn(UnstableApi::class)
@HiltViewModel
class HomeFmViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val feedRepository: FmFeedRepository,
    private val streamController: FmStreamController,
    private val musicController: MusicController,
) : ViewModel() {

    private val configStore = AppConfigStore.shared(context)

    private val _uiState = MutableStateFlow(
        HomeFmUiState(
            activeSource = readSavedSource(),
            availableSources = FmSource.entries.associateWith { feedRepository.canUseSource(it) },
        ).let { s -> s.copy(sourceAvailable = s.availableSources[s.activeSource] != false) },
    )
    val uiState: StateFlow<HomeFmUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<HomeFmUiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<HomeFmUiEvent> = _events.asSharedFlow()

    val currentSong: StateFlow<SongInfo?> get() = musicController.currentSong
    val isPlaying: StateFlow<Boolean> get() = musicController.isPlaying
    val playWhenReadyFlow: StateFlow<Boolean> get() = musicController.playWhenReadyFlow
    val playbackState: StateFlow<Int> get() = musicController.playbackState
    val playbackClockSnapshot: StateFlow<PlaybackClockSnapshot> get() = musicController.playbackClockSnapshot
    val playlistSourceId: StateFlow<String?> get() = musicController.playlistSourceId
    val activeSession: StateFlow<FmSessionDescriptor?> get() = streamController.activeSession
    val isFetchingNext: StateFlow<Boolean> get() = streamController.isFetchingNext

    private var yLoaded = false
    private var kLoaded = false
    private var qLoaded = false

    init {
        viewModelScope.launch {
            streamController.lastError.collect { msg ->
                if (!msg.isNullOrBlank()) {
                    _events.tryEmit(HomeFmUiEvent.ShowError(msg))
                }
            }
        }
    }

    /** 首次进入 FM Tab 时按需懒加载当前音源目录，绝不抢播外部队列。 */
    fun ensureCurrentSourceLoaded() = ensureSourceLoaded(_uiState.value.activeSource)

    /** 按指定音源懒加载目录，绝不抢播外部队列。 */
    fun ensureSourceLoaded(source: FmSource) {
        val available = feedRepository.canUseSource(source)
        _uiState.update { state ->
            state.copy(
                sourceAvailable = if (state.activeSource == source) available else state.sourceAvailable,
                availableSources = state.availableSources + (source to available),
            )
        }
        if (!available) return
        when (source) {
            FmSource.Y -> if (!yLoaded) loadYCatalog()
            FmSource.K -> if (!kLoaded) loadKCatalog()
            FmSource.Q -> if (!qLoaded) loadQSeeds(autoStartFirst = false)
        }
    }

    fun selectSource(source: FmSource, autoLoad: Boolean = true) {
        val available = feedRepository.canUseSource(source)
        if (_uiState.value.activeSource != source) {
            configStore.write(KEY_ACTIVE_SOURCE, source.badge, namespace = CONFIG_NAMESPACE)
            _uiState.update { state ->
                state.copy(
                    activeSource = source,
                    sourceAvailable = available,
                    availableSources = state.availableSources + (source to available),
                )
            }
        }
        if (autoLoad) {
            ensureSourceLoaded(source)
        }
    }

    fun isFmQueueActive(): Boolean =
        musicController.playlistSourceId.value?.startsWith(FM_SOURCE_PREFIX) == true

    fun onPlayPauseClicked(source: FmSource = _uiState.value.activeSource) {
        val active = streamController.activeSession.value
        if (isFmQueueActive() && active?.source == source) {
            musicController.togglePlayPause()
            return
        }
        // 尚未进入当前音源 FM 会话时，点击播放键直接按当前预设启动
        when (source) {
            FmSource.Y -> {
                val st = _uiState.value
                val selectedStyle = st.yStyleDimensions.flatMap { it.tags }
                    .firstOrNull { it.tagId == st.ySelectedTagId }
                when {
                    st.yBpmActive -> startSpec(FmFetchSpec.WySportBpm(st.yBpm))
                    st.yScene != null -> startSpec(FmFetchSpec.WyScene(st.yScene))
                    selectedStyle != null -> startSpec(FmFetchSpec.WyDailyStyle(selectedStyle))
                    else -> startSpec(FmFetchSpec.WyPersonalMood(st.yMood))
                }
            }
            FmSource.K -> {
                val st = _uiState.value
                val station = st.kActiveStation
                if (station != null) {
                    startSpec(FmFetchSpec.KgStation(station))
                } else {
                    val scene = st.kCatalog.scenes.getOrNull(st.kSelectedSceneIndex)
                        ?: KgConceptScene.FALLBACK_SCENES.first()
                    startSpec(FmFetchSpec.KgScene(scene))
                }
            }
            FmSource.Q -> {
                val st = _uiState.value
                val bundle = st.qSimilarBundle
                if (bundle != null && bundle.songs.isNotEmpty()) {
                    startSpec(FmFetchSpec.QqSimilar(bundle.seedSong), initialSongs = bundle.songs, startIndex = 0)
                } else {
                    st.qSeeds.getOrNull(st.qSelectedSeedIndex)?.let { startQSeed(st.qSelectedSeedIndex, autoPlay = true) }
                }
            }
        }
    }

    fun onNextClicked(source: FmSource = _uiState.value.activeSource) {
        val active = streamController.activeSession.value
        if (active == null || !isFmQueueActive() || active.source != source) {
            onPlayPauseClicked(source)
            return
        }
        if (!streamController.skipToNextSingle(dislike = false)) {
            musicController.next(auto = false)
        }
    }

    fun onSecondaryActionClicked(source: FmSource = _uiState.value.activeSource) {
        when (source) {
            FmSource.Y -> {
                if (isFmQueueActive() && streamController.activeSession.value?.source == FmSource.Y) {
                    if (streamController.skipToNextSingle(dislike = true)) {
                        _events.tryEmit(HomeFmUiEvent.ShowInfo("已为你跳过，自动拉取下一首"))
                    } else {
                        musicController.next(auto = false)
                    }
                } else {
                    onPlayPauseClicked(FmSource.Y)
                }
            }
            FmSource.K -> {
                if (isFmQueueActive() && streamController.activeSession.value?.source == FmSource.K) {
                    if (!streamController.previousInStream()) {
                        musicController.previous(auto = false)
                    }
                } else {
                    onPlayPauseClicked(FmSource.K)
                }
            }
            FmSource.Q -> {
                val seeds = _uiState.value.qSeeds
                if (seeds.isNotEmpty()) {
                    val nextIdx = (_uiState.value.qSelectedSeedIndex + 1) % seeds.size
                    startQSeed(nextIdx, autoPlay = true)
                } else {
                    refreshQSeeds()
                }
            }
        }
    }

    // ==================== Y 交互 ====================

    fun selectYMood(mood: WyFmMood) {
        _uiState.update { it.copy(yMood = mood, yScene = null, yBpmActive = false, ySelectedTagId = null) }
        startSpec(FmFetchSpec.WyPersonalMood(mood))
    }

    fun selectYScene(scene: WyFmScene) {
        _uiState.update { it.copy(yScene = scene, yBpmActive = false, ySelectedTagId = null) }
        startSpec(FmFetchSpec.WyScene(scene))
    }

    fun updateYBpm(bpm: Int) {
        val clamped = bpm.coerceIn(100, 180)
        _uiState.update { it.copy(yBpm = clamped) }
    }

    fun startYBpmRadio() {
        val bpm = _uiState.value.yBpm
        _uiState.update { it.copy(yScene = null, yBpmActive = true, ySelectedTagId = null) }
        startSpec(FmFetchSpec.WySportBpm(bpm))
    }

    fun selectYStyleDimension(index: Int) {
        _uiState.update { it.copy(ySelectedDimIndex = index.coerceAtLeast(0)) }
    }

    fun selectYStyleTag(tag: WyDailyStyleTag) {
        startSpec(FmFetchSpec.WyDailyStyle(tag))
    }

    // ==================== K 交互 ====================

    fun selectKScene(index: Int) {
        val scenes = _uiState.value.kCatalog.scenes
        val scene = scenes.getOrNull(index) ?: return
        _uiState.update { it.copy(kSelectedSceneIndex = index, kActiveStation = null) }
        startSpec(FmFetchSpec.KgScene(scene))
    }

    fun selectKCategory(index: Int) {
        _uiState.update { state ->
            state.copy(kSelectedCategoryIndex = index.coerceIn(0, state.kCatalog.categories.lastIndex.coerceAtLeast(0)))
        }
    }

    fun selectKStation(station: KgFmStation) {
        _uiState.update { it.copy(kActiveStation = station) }
        startSpec(FmFetchSpec.KgStation(station))
    }

    // ==================== Q 交互 ====================

    fun refreshQSeeds() {
        loadQSeeds(autoStartFirst = false)
    }

    private fun setSourceLoading(source: FmSource, loading: Boolean) {
        _uiState.update { state ->
            val next = if (loading) state.loadingSources + source else state.loadingSources - source
            state.copy(
                loadingSources = next,
                isCatalogLoading = next.contains(state.activeSource),
            )
        }
    }

    fun startQSeed(index: Int, autoPlay: Boolean = true) {
        val seed = _uiState.value.qSeeds.getOrNull(index) ?: return
        _uiState.update { it.copy(qSelectedSeedIndex = index) }
        viewModelScope.launch {
            setSourceLoading(FmSource.Q, true)
            val result = feedRepository.getQqSimilarBundle(seed)
            setSourceLoading(FmSource.Q, false)
            result.onSuccess { bundle ->
                _uiState.update { it.copy(qSimilarBundle = bundle) }
                if (autoPlay && bundle.songs.isNotEmpty()) {
                    startSpec(FmFetchSpec.QqSimilar(seed), initialSongs = bundle.songs, startIndex = 0)
                }
            }.onFailure { err ->
                _events.tryEmit(HomeFmUiEvent.ShowError(err.message?.takeIf(String::isNotBlank) ?: FM_REQUEST_FAILED_MESSAGE))
            }
        }
    }

    fun playQSimilarSong(index: Int) {
        val bundle = _uiState.value.qSimilarBundle ?: return
        if (bundle.songs.isEmpty()) return
        startSpec(FmFetchSpec.QqSimilar(bundle.seedSong), initialSongs = bundle.songs, startIndex = index)
    }

    fun roamFromQSong(song: SongInfo) {
        viewModelScope.launch {
            setSourceLoading(FmSource.Q, true)
            val result = feedRepository.getQqSimilarBundle(song)
            setSourceLoading(FmSource.Q, false)
            result.onSuccess { bundle ->
                _uiState.update { it.copy(qSimilarBundle = bundle) }
                if (bundle.songs.isNotEmpty()) {
                    startSpec(FmFetchSpec.QqSimilar(song), initialSongs = bundle.songs, startIndex = 0)
                }
            }.onFailure { err ->
                _events.tryEmit(HomeFmUiEvent.ShowError(err.message?.takeIf(String::isNotBlank) ?: FM_REQUEST_FAILED_MESSAGE))
            }
        }
    }

    fun confirmExitListenTogether(event: HomeFmUiEvent.ConfirmExitListenTogether) {
        viewModelScope.launch {
            when (val res = streamController.confirmExitListenTogetherAndStart(event.spec, event.initialSongs, event.startIndex)) {
                is FmStartResult.Failed -> _events.tryEmit(HomeFmUiEvent.ShowError(res.message))
                FmStartResult.Started -> markDailyStyleStarted(event.spec)
                else -> Unit
            }
        }
    }

    private fun startSpec(
        spec: FmFetchSpec,
        initialSongs: List<SongInfo>? = null,
        startIndex: Int = 0,
    ) {
        viewModelScope.launch {
            when (val res = streamController.startSession(spec, initialSongs, startIndex)) {
                FmStartResult.NeedsExitListenTogether ->
                    _events.tryEmit(HomeFmUiEvent.ConfirmExitListenTogether(spec, initialSongs, startIndex))
                is FmStartResult.Failed ->
                    _events.tryEmit(HomeFmUiEvent.ShowError(res.message))
                FmStartResult.Started -> markDailyStyleStarted(spec)
            }
        }
    }

    private fun markDailyStyleStarted(spec: FmFetchSpec) {
        if (spec is FmFetchSpec.WyDailyStyle) {
            _uiState.update { it.copy(yScene = null, yBpmActive = false, ySelectedTagId = spec.tag.tagId) }
        }
    }

    private fun loadYCatalog() {
        viewModelScope.launch {
            setSourceLoading(FmSource.Y, true)
            feedRepository.getWyDailyStyleDimensions().onSuccess { dims ->
                if (dims.isNotEmpty()) {
                    yLoaded = true
                    _uiState.update { state ->
                        val safeDim = state.ySelectedDimIndex.coerceIn(0, (dims.size - 1).coerceAtLeast(0))
                        state.copy(
                            yStyleDimensions = dims,
                            ySelectedDimIndex = safeDim,
                        )
                    }
                } else {
                    _uiState.update { state ->
                        state.copy(
                            yStyleDimensions = state.yStyleDimensions.ifEmpty { WyDailyStyleDimension.FALLBACK_DIMENSIONS },
                        )
                    }
                }
            }.onFailure {
                // 上游 301/失败时不标记 yLoaded=true，保留静态兜底并允许下次切回重试
                _uiState.update { state ->
                    state.copy(
                        yStyleDimensions = state.yStyleDimensions.ifEmpty { WyDailyStyleDimension.FALLBACK_DIMENSIONS },
                    )
                }
            }
            setSourceLoading(FmSource.Y, false)
        }
    }

    private fun loadKCatalog() {
        kLoaded = true
        viewModelScope.launch {
            setSourceLoading(FmSource.K, true)
            feedRepository.getKgCatalog().onSuccess { catalog ->
                _uiState.update { state ->
                    val safeIdx = state.kSelectedSceneIndex.coerceIn(0, (catalog.scenes.size - 1).coerceAtLeast(0))
                    state.copy(
                        kCatalog = catalog,
                        kSelectedSceneIndex = safeIdx,
                        kSelectedCategoryIndex = state.kSelectedCategoryIndex.coerceIn(0, catalog.categories.lastIndex.coerceAtLeast(0)),
                    )
                }
            }
            setSourceLoading(FmSource.K, false)
        }
    }

    private fun loadQSeeds(autoStartFirst: Boolean) {
        qLoaded = true
        viewModelScope.launch {
            setSourceLoading(FmSource.Q, true)
            val result = feedRepository.getQqGuessSeeds()
            setSourceLoading(FmSource.Q, false)
            result.onSuccess { seeds ->
                _uiState.update { it.copy(qSeeds = seeds, qSelectedSeedIndex = 0) }
                if (seeds.isNotEmpty()) {
                    startQSeed(0, autoPlay = autoStartFirst)
                }
            }.onFailure { err ->
                _events.tryEmit(HomeFmUiEvent.ShowError(err.message?.takeIf(String::isNotBlank) ?: FM_REQUEST_FAILED_MESSAGE))
            }
        }
    }

    private fun readSavedSource(): FmSource =
        FmSource.fromBadgeOrNull(configStore.read(KEY_ACTIVE_SOURCE)?.valueJson) ?: FmSource.K

    private companion object {
        const val CONFIG_NAMESPACE = "home_fm"
        const val KEY_ACTIVE_SOURCE = "home_fm.active_source"
    }
}
