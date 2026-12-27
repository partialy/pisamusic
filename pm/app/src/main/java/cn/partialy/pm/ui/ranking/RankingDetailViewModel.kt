package cn.partialy.pm.ui.ranking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.model.ranking.RankingSource
import cn.partialy.pm.model.ranking.RankingTrackItem
import cn.partialy.pm.model.ranking.RankingVolOption
import cn.partialy.pm.network.ranking.RankingRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 榜单详情状态管理：
 * - KG 支持往期期数切换与分页加载更多；
 * - WY 一次性全量展示无分页（并承接新歌速递模式）；
 * - QQ 支持榜单规则说明与分页加载更多。
 */
@HiltViewModel
class RankingDetailViewModel @Inject constructor(
    private val rankingRepository: RankingRepository,
) : ViewModel() {

    private var source: RankingSource = RankingSource.KG
    private var chartId: String = ""
    private var secondaryId: Long? = null
    private var initialSecondaryId: Long? = null
    private var updateCycleSec: Int = 0
    private var wyNewSongsMode: Boolean = false
    private var currentPage: Int = 1

    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title.asStateFlow()

    private val _coverUrl = MutableStateFlow("")
    val coverUrl: StateFlow<String> = _coverUrl.asStateFlow()

    private val _updateText = MutableStateFlow("")
    val updateText: StateFlow<String> = _updateText.asStateFlow()

    private val _playCountText = MutableStateFlow("")
    val playCountText: StateFlow<String> = _playCountText.asStateFlow()

    private val _issueText = MutableStateFlow("")
    val issueText: StateFlow<String> = _issueText.asStateFlow()

    private val _intro = MutableStateFlow("")
    val intro: StateFlow<String> = _intro.asStateFlow()

    private val _total = MutableStateFlow(0)
    val total: StateFlow<Int> = _total.asStateFlow()

    private val _hasMore = MutableStateFlow(false)
    val hasMore: StateFlow<Boolean> = _hasMore.asStateFlow()

    private val _tracks = MutableStateFlow<List<RankingTrackItem>>(emptyList())
    val tracks: StateFlow<List<RankingTrackItem>> = _tracks.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isLoadingMore = MutableStateFlow(false)
    val isLoadingMore: StateFlow<Boolean> = _isLoadingMore.asStateFlow()

    private val _loadError = MutableStateFlow<Throwable?>(null)
    val loadError: StateFlow<Throwable?> = _loadError.asStateFlow()

    private val _loadMoreError = MutableStateFlow<Throwable?>(null)
    val loadMoreError: StateFlow<Throwable?> = _loadMoreError.asStateFlow()

    private val _kgVols = MutableStateFlow<List<RankingVolOption>>(emptyList())
    val kgVols: StateFlow<List<RankingVolOption>> = _kgVols.asStateFlow()

    private val _kgVolsLoading = MutableStateFlow(false)
    val kgVolsLoading: StateFlow<Boolean> = _kgVolsLoading.asStateFlow()

    private val _selectedVolId = MutableStateFlow<Long?>(null)
    val selectedVolId: StateFlow<Long?> = _selectedVolId.asStateFlow()

    /** 仅在切换期数或手动重试重新拉取首屏时递增，用于通知 CoverFlow 重置回第 0 项。 */
    private val _bannerResetToken = MutableStateFlow(0)
    val bannerResetToken: StateFlow<Int> = _bannerResetToken.asStateFlow()

    private var initialJob: Job? = null
    private var loadMoreJob: Job? = null
    private var loadVolsJob: Job? = null
    private var initialized = false

    fun initChart(
        source: RankingSource,
        chartId: String,
        secondaryId: Long?,
        title: String,
        coverUrl: String,
        updateText: String,
        playCountText: String,
        intro: String,
        wyNewSongsMode: Boolean,
        updateCycleSec: Int = 0,
    ) {
        if (initialized) return
        initialized = true
        this.source = source
        this.chartId = chartId
        this.secondaryId = secondaryId
        this.initialSecondaryId = secondaryId
        this.updateCycleSec = updateCycleSec
        this.wyNewSongsMode = wyNewSongsMode
        _title.value = title
        _coverUrl.value = coverUrl
        _updateText.value = updateText
        _playCountText.value = playCountText
        _intro.value = intro
        loadFirstPage()
    }

    fun retryInitial() {
        _bannerResetToken.value += 1
        loadFirstPage(overrideVolId = _selectedVolId.value, forceRefresh = true)
    }

    fun selectKgVol(option: RankingVolOption) {
        if (source != RankingSource.KG) return
        if (_selectedVolId.value == option.volId) return
        _selectedVolId.value = option.volId
        _issueText.value = option.label
        _bannerResetToken.value += 1
        loadFirstPage(overrideVolId = option.volId)
    }

    fun ensureKgVolsLoaded() {
        if (source != RankingSource.KG || _kgVols.value.isNotEmpty() || _kgVolsLoading.value) return
        val rankCid = secondaryId ?: return
        loadVolsJob?.cancel()
        loadVolsJob = viewModelScope.launch {
            _kgVolsLoading.value = true
            try {
                _kgVols.value = rankingRepository.loadKgVols(rankId = chartId, rankCid = rankCid)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // 保持空列表，由弹窗提示
            } finally {
                _kgVolsLoading.value = false
            }
        }
    }

    fun loadMore() {
        if (wyNewSongsMode || source == RankingSource.WY) return
        if (_isLoading.value || _isLoadingMore.value || !_hasMore.value) return
        loadMoreJob?.cancel()
        val nextPage = currentPage + 1
        loadMoreJob = viewModelScope.launch {
            _isLoadingMore.value = true
            _loadMoreError.value = null
            try {
                val effectiveSecondaryId = _selectedVolId.value ?: secondaryId
                val page = rankingRepository.loadDetailPage(
                    source = source,
                    id = chartId,
                    secondaryId = effectiveSecondaryId,
                    page = nextPage,
                    pageSize = PAGE_SIZE,
                    updateText = _updateText.value,
                    updateCycleSec = updateCycleSec,
                    isHistoricalVol = _selectedVolId.value != null && _selectedVolId.value != initialSecondaryId,
                )
                currentPage = nextPage
                val merged = (_tracks.value + page.tracks)
                    .distinctBy { "${it.rank}_${it.song.type.name}_${it.song.id}" }
                _tracks.value = merged
                if (page.total > 0) _total.value = page.total
                _hasMore.value = page.hasMore && page.tracks.isNotEmpty()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _loadMoreError.value = t
            } finally {
                _isLoadingMore.value = false
            }
        }
    }

    private fun loadFirstPage(overrideVolId: Long? = null, forceRefresh: Boolean = false) {
        initialJob?.cancel()
        loadMoreJob?.cancel()
        initialJob = viewModelScope.launch {
            _isLoading.value = true
            _loadError.value = null
            _loadMoreError.value = null
            currentPage = 1
            try {
                if (wyNewSongsMode) {
                    val songs = rankingRepository.loadWyNewSongs(type = 0, forceRefresh = forceRefresh)
                    _tracks.value = songs
                    _total.value = songs.size
                    _hasMore.value = false
                    if (_coverUrl.value.isBlank()) {
                        _coverUrl.value = songs.firstOrNull()?.song?.coverUrl.orEmpty()
                    }
                } else {
                    val page = rankingRepository.loadDetailPage(
                        source = source,
                        id = chartId,
                        secondaryId = overrideVolId ?: secondaryId,
                        page = 1,
                        pageSize = if (source == RankingSource.WY) 200 else PAGE_SIZE,
                        updateText = _updateText.value,
                        updateCycleSec = updateCycleSec,
                        isHistoricalVol = _selectedVolId.value != null && _selectedVolId.value != initialSecondaryId,
                        forceRefresh = forceRefresh,
                    )
                    _tracks.value = page.tracks
                    _total.value = if (page.total > 0) page.total else page.tracks.size
                    _hasMore.value = source != RankingSource.WY && page.hasMore
                    page.titleDetail?.takeIf { it.isNotBlank() }?.let { _title.value = it }
                    page.updateText?.takeIf { it.isNotBlank() }?.let { _updateText.value = it }
                    page.playCountText?.takeIf { it.isNotBlank() }?.let { _playCountText.value = it }
                    page.coverUrl?.takeIf { it.isNotBlank() }?.let { _coverUrl.value = it }
                    page.issueText?.takeIf { it.isNotBlank() }?.let { _issueText.value = it }
                    page.intro?.takeIf { it.isNotBlank() }?.let { _intro.value = it }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _loadError.value = t
            } finally {
                _isLoading.value = false
            }
        }
    }

    companion object {
        const val PAGE_SIZE = 30
    }
}
