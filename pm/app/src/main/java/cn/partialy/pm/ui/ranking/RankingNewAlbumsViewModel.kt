package cn.partialy.pm.ui.ranking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.model.ranking.RankingNewAlbumItem
import cn.partialy.pm.model.ranking.RankingWyNewAlbumsData
import cn.partialy.pm.network.ranking.RankingRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * WY 新碟上架「查看全部」页状态管理：
 * 支持本周 / 本月双批切换、语种 areaId 筛选及本地专辑名/歌手搜索。
 */
@HiltViewModel
class RankingNewAlbumsViewModel @Inject constructor(
    private val rankingRepository: RankingRepository,
) : ViewModel() {

    enum class Period { WEEK, MONTH }

    private val _catalog = MutableStateFlow(RankingWyNewAlbumsData())
    val catalog: StateFlow<RankingWyNewAlbumsData> = _catalog.asStateFlow()

    private val _period = MutableStateFlow(Period.WEEK)
    val period: StateFlow<Period> = _period.asStateFlow()

    private val _areaId = MutableStateFlow(AREA_ALL)
    val areaId: StateFlow<Int> = _areaId.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _loadError = MutableStateFlow<Throwable?>(null)
    val loadError: StateFlow<Throwable?> = _loadError.asStateFlow()

    val weekCount: StateFlow<Int> = _catalog
        .map { it.weekAlbums.size }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val monthCount: StateFlow<Int> = _catalog
        .map { it.monthAlbums.size }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    private val periodAlbums: StateFlow<List<RankingNewAlbumItem>> = combine(_catalog, _period) { data, p ->
        when (p) {
            Period.WEEK -> data.weekAlbums
            Period.MONTH -> data.monthAlbums
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val areaCounts: StateFlow<Map<Int, Int>> = periodAlbums
        .map { list ->
            val counts = LinkedHashMap<Int, Int>(AREA_OPTIONS.size)
            counts[AREA_ALL] = list.size
            for (area in AREA_OPTIONS) {
                if (area != AREA_ALL) {
                    counts[area] = list.count { it.areaId == area }
                }
            }
            counts
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val filteredAlbums: StateFlow<List<RankingNewAlbumItem>> = combine(
        periodAlbums,
        _areaId,
        _query,
    ) { list, area, rawQuery ->
        val areaFiltered = if (area == AREA_ALL) list else list.filter { it.areaId == area }
        val q = rawQuery.trim().lowercase()
        if (q.isEmpty()) {
            areaFiltered
        } else {
            areaFiltered.filter { item ->
                item.name.lowercase().contains(q) || item.artist.lowercase().contains(q)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var loadJob: Job? = null
    private var initialized = false

    fun ensureLoaded() {
        if (initialized && _catalog.value.totalCount > 0) return
        initialized = true
        loadCatalog(forceRefresh = false, isRefreshGesture = false)
    }

    fun refresh() {
        loadCatalog(forceRefresh = true, isRefreshGesture = true)
    }

    fun retry() {
        loadCatalog(forceRefresh = true, isRefreshGesture = false)
    }

    fun selectPeriod(target: Period) {
        _period.value = target
    }

    fun selectArea(targetAreaId: Int) {
        _areaId.value = targetAreaId
    }

    fun updateQuery(next: String) {
        _query.value = next
    }

    private fun loadCatalog(forceRefresh: Boolean, isRefreshGesture: Boolean) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (isRefreshGesture) {
                _isRefreshing.value = true
            } else {
                _isLoading.value = true
            }
            _loadError.value = null
            try {
                val data = rankingRepository.loadWyNewAlbumsCatalog(forceRefresh = forceRefresh)
                _catalog.value = data
                if (_period.value == Period.WEEK && data.weekAlbums.isEmpty() && data.monthAlbums.isNotEmpty()) {
                    _period.value = Period.MONTH
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _loadError.value = t
            } finally {
                if (isRefreshGesture) {
                    _isRefreshing.value = false
                } else {
                    _isLoading.value = false
                }
            }
        }
    }

    companion object {
        const val AREA_ALL = 0
        const val AREA_ZH = 7
        const val AREA_EU = 96
        const val AREA_JA = 8
        const val AREA_KO = 16

        val AREA_OPTIONS = listOf(AREA_ALL, AREA_ZH, AREA_EU, AREA_JA, AREA_KO)
    }
}
