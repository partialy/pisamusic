package cn.partialy.pm.ui.home.viewModels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.model.HomeRecommendPlaylist
import cn.partialy.pm.network.repository.KgRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServicePlaylistCategory
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.model.CollectedPlaylistType
import javax.inject.Inject

@HiltViewModel
class HomePlaylistSquareViewModel @Inject constructor(
    private val kgRepository: KgRepository,
    private val serviceRepository: MusicServiceRepository,
) : ViewModel() {

    private val _playlists = MutableStateFlow<List<HomeRecommendPlaylist>>(emptyList())
    val playlists: StateFlow<List<HomeRecommendPlaylist>> = _playlists

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    private val _isLoadingMore = MutableStateFlow(false)
    val isLoadingMore: StateFlow<Boolean> = _isLoadingMore

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing

    val source = MutableStateFlow<MusicServiceSource?>(null)
    val categories = MutableStateFlow<List<MusicServicePlaylistCategory>>(emptyList())
    val selectedCategory = MutableStateFlow<String?>(null)
    val loadError = MutableStateFlow(false)
    private var requestJob: Job? = null
    private var generation = 0
    fun supportedSources() = MusicServiceSource.entries.filter {
        MusicSourceRuntime.can(it.songType, MusicCapability.PLAYLIST_TRACKS) &&
            MusicSourceRuntime.can(it.songType, MusicCapability.PLAYLIST_CATEGORIES) &&
            MusicSourceRuntime.can(it.songType, MusicCapability.PLAYLIST_CATEGORY)
    }
    fun selectSource(value: MusicServiceSource?) {
        requestJob?.cancel(); generation++; source.value = value; categories.value = emptyList(); selectedCategory.value = null
        loadingMore = false; _isLoadingMore.value = false; _isRefreshing.value = false; loadError.value = false
        if (value == null) loadInitial() else loadService(true, false)
    }
    fun selectCategory(id: String?) {
        selectedCategory.value = id
        loadService(false, false)
    }
    private fun loadService(refreshCategories: Boolean, refreshing: Boolean) {
        val current = source.value ?: return
        requestJob?.cancel()
        val ticket = ++generation
        hasMore = false; _playlists.value = emptyList(); loadError.value = false
        _isLoading.value = !refreshing; _isRefreshing.value = refreshing
        requestJob = viewModelScope.launch {
            try {
                val recommended = MusicSourceRuntime.can(current.songType, MusicCapability.PLAYLIST_RECOMMENDED)
                if (refreshCategories) {
                    val rows = serviceRepository.playlistCategories(current).distinctBy { it.id }
                    if (ticket != generation) return@launch
                    categories.value = rows
                    if (selectedCategory.value !in rows.map { it.id }) selectedCategory.value = if (recommended) null else rows.firstOrNull()?.id
                }
                val id = selectedCategory.value
                val rows = if (id == null) {
                    if (recommended) serviceRepository.recommendedPlaylists(current) else emptyList()
                } else serviceRepository.categoryPlaylists(current, id, 30)
                if (ticket != generation) return@launch
                _playlists.value = rows.mapNotNull { row ->
                    val playlistId = row.id ?: return@mapNotNull null
                    HomeRecommendPlaylist(playlistId, row.name.orEmpty().ifBlank { playlistId }, row.cover.orEmpty(), "",
                        row.trackCount?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt() ?: 0, CollectedPlaylistType.valueOf(current.songType.name))
                }.distinctBy { it.id }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (ticket == generation) loadError.value = true }
            finally { if (ticket == generation) { _isLoading.value = false; _isRefreshing.value = false } }
        }
    }
    private var page = 1;
    private var loadingMore = false
    private var hasMore = true

    fun loadInitial() {
        if (source.value != null) { loadService(true, false); return }
        page = 1
        hasMore = true
        _playlists.value = emptyList()
        loadNextPage(reset = true, refreshing = false)
    }

    fun refresh() {
        if (source.value != null) { loadService(true, true); return }
        requestJob?.cancel(); generation++; loadingMore = false
        page = 1
        hasMore = true
        _playlists.value = emptyList()
        loadNextPage(reset = true, refreshing = true)
    }

    fun loadMoreIfNeeded() {
        if (source.value != null || loadingMore || !hasMore) return
        loadNextPage(reset = false, refreshing = false)
    }

    private fun loadNextPage(reset: Boolean, refreshing: Boolean) {
        loadingMore = true
        if (refreshing) {
            _isRefreshing.value = true
        } else if (reset) {
            _isLoading.value = true
        } else {
            _isLoadingMore.value = true
        }
        val currentPage = page
        val ticket = ++generation
        requestJob = viewModelScope.launch {
            try {
                val res = kgRepository.getRecommendPlaylists(page = currentPage, pagesize = PAGE_SIZE)
                if (ticket != generation) return@launch
                res.onSuccess { chunk ->
                    val old = if (reset) emptyList() else _playlists.value
                    val merged = (old + chunk).distinctBy { it.id }
                    _playlists.value = merged
                    val addedCount = merged.size - old.size
                    hasMore = chunk.isNotEmpty() && addedCount > 0 && chunk.size >= PAGE_SIZE
                    page = currentPage + 1
                }
                res.onFailure {
                    hasMore = false
                }
            } finally {
                if (ticket == generation) {
                    loadingMore = false
                    _isLoading.value = false
                    _isLoadingMore.value = false
                    _isRefreshing.value = false
                }
            }
        }
    }

    companion object {
        private const val PAGE_SIZE = 30
    }
}
