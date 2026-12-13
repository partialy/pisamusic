package cn.partialy.pm.ui.home.viewModels

import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.model.HomeRecommendPlaylist
import cn.partialy.pm.model.RecommendSongInfo
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.network.wy.WyRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import cn.partialy.pm.network.config.ConfigManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TopCardSectionState(
    val cardId: Int,
    val title: String = "",
    val songs: List<RecommendSongInfo> = emptyList(),
    val isLoading: Boolean = false,
    val isLoaded: Boolean = false,
)

@HiltViewModel
class RecommendedSongsViewModel @Inject constructor(
    private val kgRepository: KgRepository,
    private val wyRepository: WyRepository,
    private val configManager: ConfigManager,
) : ViewModel() {
    private val topCardIds = listOf(3, 4, 5, 6)

    private val _recommendedSongs = MutableStateFlow<List<RecommendSongInfo>>(emptyList())
    val recommendedSongs: StateFlow<List<RecommendSongInfo>> = _recommendedSongs

    private val _dailyRecommendSongs = MutableStateFlow<List<RecommendSongInfo>>(emptyList())
    val dailyRecommendSongs: StateFlow<List<RecommendSongInfo>> = _dailyRecommendSongs

    private val _recommendPlaylists = MutableStateFlow<List<HomeRecommendPlaylist>>(emptyList())
    val recommendPlaylists: StateFlow<List<HomeRecommendPlaylist>> = _recommendPlaylists

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    private val _recommendLoadFailed = MutableStateFlow(false)
    val recommendLoadFailed: StateFlow<Boolean> = _recommendLoadFailed
    var recommendationsLoaded = false
        private set
    var recommendError: Throwable? = null
        private set

    private val _topCardSections = MutableStateFlow(topCardIds.map { TopCardSectionState(cardId = it) })
    val topCardSections = _topCardSections.asStateFlow()

    private var topCardsJob: Job? = null
    private var recommendationsJob: Job? = null
    private var dayWatcher: Job? = null
    private var loadedDay: Long? = null
    private fun shanghaiDay(now: Long = System.currentTimeMillis()) = (now + 28800000L) / 86400000L

    fun startDayWatcher() {
        if (dayWatcher?.isActive == true) return
        dayWatcher = viewModelScope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                val day = shanghaiDay(now)
                if (loadedDay != null && loadedDay != day) {
                    // Clear yesterday's display before fetching today's recommendations.
                    _dailyRecommendSongs.value = emptyList()
                    _recommendedSongs.value = emptyList()
                    loadAll()
                }
                delay(minOf(60_000L, ((day + 1) * 86400000L - 28800000L - now).coerceAtLeast(100L)))
            }
        }
    }

    fun stopDayWatcher() {
        dayWatcher?.cancel()
        dayWatcher = null
    }

    private data class RecommendRuntimeKey(
        val kgBaseUrl: String,
        val wyBaseUrl: String,
        val kgPlay: Boolean,
        val kgPlaylist: Boolean,
        val wyPlaylist: Boolean,
        val wyNewSong: Boolean,
    )

    init {
        viewModelScope.launch {
            configManager.runtimeChanges
                .filter { configManager.isRuntimeAvailable() }
                .map { state ->
                    RecommendRuntimeKey(
                        kgBaseUrl = state.endpoints.kgBaseUrl,
                        wyBaseUrl = state.endpoints.wyBaseUrl,
                        kgPlay = MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAY, state),
                        kgPlaylist = MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST, state),
                        wyPlaylist = MusicSourceRuntime.can(SongType.WY, MusicCapability.PLAYLIST, state),
                        wyNewSong = MusicSourceRuntime.can(SongType.WY, MusicCapability.PLAY, state),
                    )
                }
                .distinctUntilChanged()
                .collect {
                    resetTopCards()
                    loadAll()
                }
        }
    }

    private fun loadAll(forceRefresh: Boolean = false) {
        loadedDay = shanghaiDay()
        recommendationsJob?.cancel()
        recommendationsJob = viewModelScope.launch {
            _isLoading.value = true
            recommendError = null
            _recommendLoadFailed.value = false
            try {
                coroutineScope {
                    val kgSongsDef = async {
                        if (MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAY)) kgRepository.getRecommendSongs()
                        else null
                    }
                    val kgPlaylistsDef = async {
                        if (MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST)) kgRepository.getRecommendPlaylists(forceRefresh = forceRefresh)
                        else null
                    }
                    val wyPlaylistsDef = async {
                        if (MusicSourceRuntime.can(SongType.WY, MusicCapability.PLAYLIST)) wyRepository.getRecommendPlaylists(limit = 18)
                        else null
                    }
                    val wyNewSongsDef = async {
                        if (MusicSourceRuntime.can(SongType.WY, MusicCapability.PLAY)) wyRepository.getRecommendNewSongs(limit = 18, daily = true)
                        else null
                    }

                    val kgPlaylists = kgPlaylistsDef.await()?.getOrEmptyWithLog().orEmpty()
                    val wyPlaylists = wyPlaylistsDef.await()?.getOrEmptyWithLog().orEmpty()
                    _recommendPlaylists.value = interleave(kgPlaylists, wyPlaylists)

                    val kgSongsResult = kgSongsDef.await()
                    val kgSongs = kgSongsResult?.fold(
                        onSuccess = { it.song_list },
                        onFailure = { e ->
                            e.printStackTrace()
                            emptyList()
                        },
                    ).orEmpty()
                    val wyNewSongsResult = wyNewSongsDef.await()
                    val wyNewSongs = wyNewSongsResult?.getOrEmptyWithLog().orEmpty()
                    ensureActive()
                    if (loadedDay != shanghaiDay()) return@coroutineScope
                    val mergedSongs = interleave(kgSongs, wyNewSongs)
                    _recommendedSongs.value = mergedSongs
                    _dailyRecommendSongs.value = mergedSongs.take(30)
                    recommendError = kgSongsResult?.exceptionOrNull() ?: wyNewSongsResult?.exceptionOrNull()
                    val anySucceeded = kgSongsResult?.isSuccess == true || wyNewSongsResult?.isSuccess == true
                    recommendationsLoaded = anySucceeded
                    _recommendLoadFailed.value = mergedSongs.isEmpty() && !anySucceeded && recommendError != null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                e.printStackTrace()
                recommendError = e
                _recommendLoadFailed.value = true
            } finally {
                if (isActive) _isLoading.value = false
            }
        }
    }

    fun refresh() {
        viewModelScope.launch { configManager.refreshMusicConfigFromHome() }
        resetTopCards()
        loadAll(forceRefresh = true)
    }

    fun loadTopCardsSequentially() {
        if (topCardsJob?.isActive == true || !MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAY)) return
        if (_topCardSections.value.none { !it.isLoaded && !it.isLoading }) return

        topCardsJob = viewModelScope.launch {
                for (cardId in topCardIds) {
                    if (!isActive) return@launch
                    val current = _topCardSections.value.firstOrNull { it.cardId == cardId } ?: continue
                    if (current.isLoaded || current.isLoading) continue

                    updateTopCard(cardId) { it.copy(isLoading = true) }
                    val result = kgRepository.getTopCardSongs(cardId)
                    ensureActive()
                    result.fold(
                        onSuccess = { data ->
                            updateTopCard(cardId) {
                                it.copy(
                                    title = data.recDesc,
                                    songs = data.songList.take(30),
                                    isLoading = false,
                                    isLoaded = true,
                                )
                            }
                        },
                        onFailure = { throwable ->
                            throwable.printStackTrace()
                            updateTopCard(cardId) { state ->
                                state.copy(isLoading = false, isLoaded = true)
                            }
                        },
                    )
                }
        }
    }

    private fun resetTopCards() {
        topCardsJob?.cancel()
        _topCardSections.value = topCardIds.map { TopCardSectionState(cardId = it) }
    }

    private fun updateTopCard(cardId: Int, transform: (TopCardSectionState) -> TopCardSectionState) {
        _topCardSections.value = _topCardSections.value.map { section ->
            if (section.cardId == cardId) transform(section) else section
        }
    }

    private fun <T> Result<List<T>>.getOrEmptyWithLog(): List<T> =
        fold(
            onSuccess = { it },
            onFailure = { e ->
                e.printStackTrace()
                emptyList()
            },
        )

    private fun <T> interleave(primary: List<T>, secondary: List<T>): List<T> {
        if (primary.isEmpty()) return secondary
        if (secondary.isEmpty()) return primary
        val merged = ArrayList<T>(primary.size + secondary.size)
        val maxSize = maxOf(primary.size, secondary.size)
        for (index in 0 until maxSize) {
            primary.getOrNull(index)?.let(merged::add)
            secondary.getOrNull(index)?.let(merged::add)
        }
        return merged
    }
}
