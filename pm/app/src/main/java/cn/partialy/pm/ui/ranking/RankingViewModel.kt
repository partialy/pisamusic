package cn.partialy.pm.ui.ranking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.model.ranking.RankingArtistItem
import cn.partialy.pm.model.ranking.RankingHubData
import cn.partialy.pm.model.ranking.RankingNewAlbumItem
import cn.partialy.pm.model.ranking.RankingSource
import cn.partialy.pm.model.ranking.RankingTrackItem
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
 * 排行 Hub 页面状态管理：负责三源（KG / WY / QQ）榜单分组加载、KG 5 语种新歌速递与 WY 歌手榜拉取。
 */
@HiltViewModel
class RankingViewModel @Inject constructor(
    private val rankingRepository: RankingRepository,
) : ViewModel() {

    private val _source = MutableStateFlow(RankingSource.KG)
    val source: StateFlow<RankingSource> = _source.asStateFlow()

    private val _hubData = MutableStateFlow<RankingHubData?>(null)
    val hubData: StateFlow<RankingHubData?> = _hubData.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _loadError = MutableStateFlow<Throwable?>(null)
    val loadError: StateFlow<Throwable?> = _loadError.asStateFlow()

    /** KG 新歌速递当前选中语种 tab id（all / chinese / eu / korea / japan）。 */
    private val _kgNewSongTab = MutableStateFlow(DEFAULT_KG_NEW_SONG_TAB)
    val kgNewSongTab: StateFlow<String> = _kgNewSongTab.asStateFlow()

    private val _kgNewSongs = MutableStateFlow<List<RankingTrackItem>>(emptyList())
    val kgNewSongs: StateFlow<List<RankingTrackItem>> = _kgNewSongs.asStateFlow()

    private val _kgNewSongsLoading = MutableStateFlow(false)
    val kgNewSongsLoading: StateFlow<Boolean> = _kgNewSongsLoading.asStateFlow()

    private val _wyArtists = MutableStateFlow<List<RankingArtistItem>>(emptyList())
    val wyArtists: StateFlow<List<RankingArtistItem>> = _wyArtists.asStateFlow()

    private val _wyArtistsLoading = MutableStateFlow(false)
    val wyArtistsLoading: StateFlow<Boolean> = _wyArtistsLoading.asStateFlow()

    private val _wyNewAlbums = MutableStateFlow<List<RankingNewAlbumItem>>(emptyList())
    val wyNewAlbums: StateFlow<List<RankingNewAlbumItem>> = _wyNewAlbums.asStateFlow()

    private val _wyNewAlbumsTotalCount = MutableStateFlow(0)
    val wyNewAlbumsTotalCount: StateFlow<Int> = _wyNewAlbumsTotalCount.asStateFlow()

    private val hubCache = mutableMapOf<RankingSource, RankingHubData>()
    private val kgNewSongsCache = mutableMapOf<String, List<RankingTrackItem>>()
    private var loadHubJob: Job? = null
    private var loadKgNewSongsJob: Job? = null
    private var loadWyArtistsJob: Job? = null
    private var loadWyAlbumsJob: Job? = null
    private var initialized = false

    fun ensureInitialLoaded() {
        if (initialized && _hubData.value != null) return
        initialized = true
        loadSource(_source.value, forceRefresh = false)
    }

    fun selectSource(target: RankingSource) {
        if (_source.value == target && _hubData.value != null) return
        _source.value = target
        _loadError.value = null
        val cached = hubCache[target]
        if (cached != null) {
            _hubData.value = cached
            _isLoading.value = false
            if (target == RankingSource.KG && _kgNewSongs.value.isEmpty()) {
                loadKgNewSongs(_kgNewSongTab.value, forceRefresh = false)
            }
            if (target == RankingSource.WY) {
                if (cached.wyArtists.isNotEmpty() && _wyArtists.value.isEmpty()) {
                    _wyArtists.value = cached.wyArtists
                }
                if (_wyNewAlbums.value.isEmpty()) {
                    loadWyNewAlbumsAsync(forceRefresh = false)
                }
            }
            return
        }
        _hubData.value = null
        loadSource(target, forceRefresh = false)
    }

    fun refresh() {
        val current = _source.value
        rankingRepository.clearCache(current)
        hubCache.remove(current)
        if (current == RankingSource.KG) {
            kgNewSongsCache.clear()
        }
        if (current == RankingSource.WY && _wyArtists.value.isNotEmpty()) {
            loadWyArtistsForSheet(forceRefresh = true)
        }
        loadSource(current, forceRefresh = true, isRefreshGesture = true)
    }

    fun selectKgNewSongTab(tab: String) {
        if (_kgNewSongTab.value == tab && _kgNewSongs.value.isNotEmpty()) return
        _kgNewSongTab.value = tab
        loadKgNewSongs(tab, forceRefresh = false)
    }

    fun loadWyArtistsForSheet(forceRefresh: Boolean = false) {
        val hubArtists = _hubData.value?.takeIf { it.source == RankingSource.WY }?.wyArtists.orEmpty()
        if (!forceRefresh && _wyArtists.value.isNotEmpty()) return
        if (!forceRefresh && hubArtists.isNotEmpty()) {
            _wyArtists.value = hubArtists
            return
        }
        loadWyArtistsJob?.cancel()
        loadWyArtistsJob = viewModelScope.launch {
            _wyArtistsLoading.value = true
            try {
                _wyArtists.value = rankingRepository.loadWyArtists(forceRefresh = forceRefresh)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // 保持已有数据，由调用方按需提示
            } finally {
                _wyArtistsLoading.value = false
            }
        }
    }

    private fun loadSource(
        target: RankingSource,
        forceRefresh: Boolean,
        isRefreshGesture: Boolean = false,
    ) {
        loadHubJob?.cancel()
        loadHubJob = viewModelScope.launch {
            if (isRefreshGesture) {
                _isRefreshing.value = true
            } else {
                _isLoading.value = true
            }
            _loadError.value = null
            try {
                val data = rankingRepository.loadHub(target, forceRefresh = forceRefresh)
                hubCache[target] = data
                if (_source.value == target) {
                    _hubData.value = data
                    if (target == RankingSource.WY) {
                        if (data.wyArtists.isNotEmpty()) {
                            _wyArtists.value = data.wyArtists
                        }
                        loadWyNewAlbumsAsync(forceRefresh = forceRefresh)
                    }
                    if (target == RankingSource.KG) {
                        loadKgNewSongs(_kgNewSongTab.value, forceRefresh = forceRefresh)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (_source.value == target) {
                    _loadError.value = t
                }
            } finally {
                if (isRefreshGesture) {
                    _isRefreshing.value = false
                } else {
                    _isLoading.value = false
                }
            }
        }
    }

    private fun loadWyNewAlbumsAsync(forceRefresh: Boolean) {
        if (!forceRefresh && _wyNewAlbums.value.isNotEmpty()) return
        loadWyAlbumsJob?.cancel()
        loadWyAlbumsJob = viewModelScope.launch {
            try {
                val catalog = rankingRepository.loadWyNewAlbumsCatalog(forceRefresh = forceRefresh)
                _wyNewAlbums.value = catalog.preview(12)
                _wyNewAlbumsTotalCount.value = catalog.totalCount
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // 异步次要区块失败不阻塞主榜展示
            }
        }
    }

    private fun loadKgNewSongs(tab: String, forceRefresh: Boolean) {
        if (!forceRefresh) {
            val cached = kgNewSongsCache[tab]
            if (cached != null) {
                _kgNewSongs.value = cached
                _kgNewSongsLoading.value = false
                return
            }
        }
        loadKgNewSongsJob?.cancel()
        loadKgNewSongsJob = viewModelScope.launch {
            _kgNewSongsLoading.value = true
            try {
                val tracks = rankingRepository.loadKgNewSongs(
                    tab = tab,
                    page = 1,
                    pageSize = 30,
                    forceRefresh = forceRefresh,
                )
                kgNewSongsCache[tab] = tracks
                if (_kgNewSongTab.value == tab) {
                    _kgNewSongs.value = tracks
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                if (_kgNewSongTab.value == tab && kgNewSongsCache[tab] == null) {
                    _kgNewSongs.value = emptyList()
                }
            } finally {
                if (_kgNewSongTab.value == tab) {
                    _kgNewSongsLoading.value = false
                }
            }
        }
    }

    companion object {
        const val DEFAULT_KG_NEW_SONG_TAB = "all"
    }
}
