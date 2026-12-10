package cn.partialy.pm.ui.listening

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.listening.ListeningDailyPointDto
import cn.partialy.pm.listening.ListeningInsightsDto
import cn.partialy.pm.listening.ListeningTrackStatDto
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.AccountSessionStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import javax.inject.Inject

data class ListeningFootprintUiState(
    val loggedIn: Boolean = false,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val errorMessage: String? = null,
    val daysRange: Int = 7,
    val selectedBarIndex: Int = -1,
    val insights: ListeningInsightsDto? = null,
    val sortBy: String = SORT_LISTENED_MS,
    val sourceFilter: String = SOURCE_ALL,
    val tracks: List<ListeningTrackStatDto> = emptyList(),
    val tracksTotal: Int = 0,
    val tracksLoading: Boolean = false,
    val tracksLoadingMore: Boolean = false,
    val tracksHasMore: Boolean = false,
) {
    companion object {
        const val SORT_LISTENED_MS = "listenedMs"
        const val SORT_PLAY_COUNT = "playCount"
        const val SORT_LAST_LISTENED = "lastListenedAt"
        const val SOURCE_ALL = "all"
    }
}

@HiltViewModel
class ListeningFootprintViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val systemApi: SystemApiService,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        ListeningFootprintUiState(
            loggedIn = AccountSessionStore.read(context).loggedIn,
        ),
    )
    val uiState: StateFlow<ListeningFootprintUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null
    private var insightsJob: Job? = null
    private var tracksJob: Job? = null

    init {
        refresh(initial = true)
    }

    fun refresh(initial: Boolean = false) {
        val session = AccountSessionStore.read(context)
        if (!session.loggedIn || session.token.isBlank()) {
            refreshJob?.cancel()
            insightsJob?.cancel()
            tracksJob?.cancel()
            _uiState.update {
                it.copy(
                    loggedIn = false,
                    loading = false,
                    refreshing = false,
                    errorMessage = null,
                    insights = null,
                    tracks = emptyList(),
                    tracksTotal = 0,
                    tracksHasMore = false,
                )
            }
            return
        }

        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val cur = _uiState.value
            _uiState.update {
                it.copy(
                    loggedIn = true,
                    loading = initial && it.insights == null,
                    refreshing = !initial,
                    errorMessage = null,
                )
            }
            val auth = "Bearer ${session.token}"
            val days = cur.daysRange
            val sourceParam = cur.sourceFilter.takeUnless { it == ListeningFootprintUiState.SOURCE_ALL }
            val sort = cur.sortBy

            supervisorScope {
                val insightsDeferred = async {
                    runCatching {
                        val resp = systemApi.getListeningInsights(auth, days = days)
                        if (!resp.success || resp.code != 0 || resp.data == null) {
                            error(resp.msg.ifBlank { "读取听歌足迹失败" })
                        }
                        resp.data
                    }
                }
                val tracksDeferred = async {
                    runCatching {
                        val resp = systemApi.getListeningTracks(
                            authorization = auth,
                            source = sourceParam,
                            sort = sort,
                            offset = 0,
                            limit = PAGE_SIZE,
                        )
                        if (!resp.success || resp.code != 0 || resp.data == null) {
                            error(resp.msg.ifBlank { "读取常听曲目失败" })
                        }
                        resp.data
                    }
                }

                val insightsResult = insightsDeferred.await()
                val tracksResult = tracksDeferred.await()

                val nextInsights = insightsResult.getOrNull()
                val nextTracksPage = tracksResult.getOrNull()
                val err = insightsResult.exceptionOrNull()?.takeUnless { it is CancellationException }
                    ?: tracksResult.exceptionOrNull()?.takeUnless { it is CancellationException }

                _uiState.update { state ->
                    val resolvedInsights = nextInsights ?: state.insights
                    val trend = resolvedInsights?.dailyTrend.orEmpty()
                    val defaultIdx = pickDefaultBarIndex(trend)
                    val keptIdx = if (state.selectedBarIndex in trend.indices && state.daysRange == days) {
                        state.selectedBarIndex
                    } else {
                        defaultIdx
                    }
                    state.copy(
                        loading = false,
                        refreshing = false,
                        errorMessage = if (resolvedInsights == null) {
                            err?.message?.takeIf { it.isNotBlank() } ?: "加载听歌足迹失败，请稍后重试"
                        } else {
                            null
                        },
                        insights = resolvedInsights,
                        selectedBarIndex = keptIdx,
                        tracks = nextTracksPage?.list ?: state.tracks,
                        tracksTotal = nextTracksPage?.total ?: state.tracksTotal,
                        tracksHasMore = nextTracksPage?.hasMore ?: state.tracksHasMore,
                        tracksLoading = false,
                        tracksLoadingMore = false,
                    )
                }
            }
        }
    }

    fun selectDaysRange(days: Int) {
        val target = if (days == 30) 30 else 7
        if (_uiState.value.daysRange == target) return
        val session = AccountSessionStore.read(context)
        if (!session.loggedIn) return

        _uiState.update { it.copy(daysRange = target) }
        insightsJob?.cancel()
        insightsJob = viewModelScope.launch {
            runCatching {
                val resp = systemApi.getListeningInsights("Bearer ${session.token}", days = target)
                if (!resp.success || resp.code != 0 || resp.data == null) {
                    error(resp.msg.ifBlank { "切换趋势周期失败" })
                }
                resp.data
            }.onSuccess { data ->
                _uiState.update { state ->
                    state.copy(
                        insights = data,
                        selectedBarIndex = pickDefaultBarIndex(data.dailyTrend),
                    )
                }
            }
        }
    }

    fun selectBar(index: Int) {
        val size = _uiState.value.insights?.dailyTrend?.size ?: 0
        if (size <= 0) return
        _uiState.update { it.copy(selectedBarIndex = index.coerceIn(0, size - 1)) }
    }

    fun selectSort(sort: String) {
        if (_uiState.value.sortBy == sort) return
        _uiState.update { it.copy(sortBy = sort) }
        reloadTracks(reset = true)
    }

    fun selectSourceFilter(source: String) {
        if (_uiState.value.sourceFilter == source) return
        _uiState.update { it.copy(sourceFilter = source) }
        reloadTracks(reset = true)
    }

    fun loadMoreTracks() {
        val cur = _uiState.value
        if (cur.tracksLoading || cur.tracksLoadingMore || !cur.tracksHasMore) return
        reloadTracks(reset = false)
    }

    private fun reloadTracks(reset: Boolean) {
        val session = AccountSessionStore.read(context)
        if (!session.loggedIn) return
        val cur = _uiState.value
        val offset = if (reset) 0 else cur.tracks.size
        val sourceParam = cur.sourceFilter.takeUnless { it == ListeningFootprintUiState.SOURCE_ALL }
        val sort = cur.sortBy

        tracksJob?.cancel()
        _uiState.update {
            it.copy(
                tracksLoading = reset,
                tracksLoadingMore = !reset,
            )
        }
        tracksJob = viewModelScope.launch {
            runCatching {
                val resp = systemApi.getListeningTracks(
                    authorization = "Bearer ${session.token}",
                    source = sourceParam,
                    sort = sort,
                    offset = offset,
                    limit = PAGE_SIZE,
                )
                if (!resp.success || resp.code != 0 || resp.data == null) {
                    error(resp.msg.ifBlank { "读取常听曲目失败" })
                }
                resp.data
            }.fold(
                onSuccess = { page ->
                    _uiState.update { state ->
                        val merged = if (reset) {
                            page.list
                        } else {
                            val seen = state.tracks.mapTo(HashSet()) { "${it.source}:${it.songId}" }
                            val copy = ArrayList(state.tracks)
                            for (item in page.list) {
                                if (seen.add("${item.source}:${item.songId}")) copy.add(item)
                            }
                            copy
                        }
                        state.copy(
                            tracks = merged,
                            tracksTotal = page.total,
                            tracksHasMore = page.hasMore && page.list.isNotEmpty(),
                            tracksLoading = false,
                            tracksLoadingMore = false,
                        )
                    }
                },
                onFailure = { err ->
                    if (err is CancellationException) throw err
                    _uiState.update {
                        it.copy(
                            tracksLoading = false,
                            tracksLoadingMore = false,
                        )
                    }
                },
            )
        }
    }

    private fun pickDefaultBarIndex(trend: List<ListeningDailyPointDto>): Int {
        if (trend.isEmpty()) return -1
        var bestIdx = trend.lastIndex
        var maxVal = -1
        for (i in trend.indices) {
            if (trend[i].minutes > maxVal) {
                maxVal = trend[i].minutes
                bestIdx = i
            }
        }
        return if (maxVal > 0) bestIdx else trend.lastIndex
    }

    private companion object {
        const val PAGE_SIZE = 20
    }
}
