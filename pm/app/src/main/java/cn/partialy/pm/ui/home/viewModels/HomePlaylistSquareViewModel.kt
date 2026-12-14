package cn.partialy.pm.ui.home.viewModels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.model.HomeRecommendPlaylist
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.network.wy.WyRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.config.MusicCapability
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PlaylistSquareCategory(val id: String, val name: String)

@HiltViewModel
class HomePlaylistSquareViewModel @Inject constructor(
    private val kgRepository: KgRepository,
    private val wyRepository: WyRepository,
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

    val source = MutableStateFlow(SongType.KG)
    val categories = MutableStateFlow<List<PlaylistSquareCategory>>(emptyList())
    val selectedCategory = MutableStateFlow<String?>(null)
    val loadError = MutableStateFlow<Throwable?>(null)
    private var requestJob: Job? = null
    private var generation = 0
    private var page = 1
    private var hasMore = false
    private var hasLoadedInitial = false

    fun recommendedAllowed(type: SongType): Boolean = when (type) {
        SongType.KG, SongType.WY -> MusicSourceRuntime.can(type, MusicCapability.PLAYLIST)
        else -> MusicSourceRuntime.can(type, MusicCapability.PLAYLIST_TRACKS) &&
            MusicSourceRuntime.can(type, MusicCapability.PLAYLIST_RECOMMENDED)
    }

    fun categoriesAllowed(type: SongType): Boolean =
        type in setOf(SongType.KG, SongType.WY, SongType.QQ) &&
            MusicSourceRuntime.can(type, MusicCapability.PLAYLIST_CATEGORIES) &&
            MusicSourceRuntime.can(type, MusicCapability.PLAYLIST_CATEGORY) &&
            MusicSourceRuntime.can(type, if (type == SongType.QQ) MusicCapability.PLAYLIST_TRACKS else MusicCapability.PLAYLIST)

    fun supportedSources(): List<SongType> =
        (listOf(SongType.KG, SongType.WY) + MusicServiceSource.entries.map { it.songType })
            .distinct().filter { recommendedAllowed(it) || categoriesAllowed(it) }

    fun selectSource(value: SongType) {
        if (value !in supportedSources()) return
        source.value = value
        categories.value = emptyList()
        selectedCategory.value = null
        load(reset = true, refreshCategories = true)
    }

    fun selectCategory(id: String?) {
        if (id == null && !recommendedAllowed(source.value)) return
        if (id != null && (!categoriesAllowed(source.value) || categories.value.none { it.id == id })) return
        if (selectedCategory.value == id) return
        selectedCategory.value = id
        load(reset = true)
    }

    fun ensureInitialLoaded() {
        if (hasLoadedInitial) return
        hasLoadedInitial = true
        loadInitial()
    }

    fun loadInitial() {
        hasLoadedInitial = true
        val available = supportedSources()
        if (source.value !in available) available.firstOrNull()?.let { source.value = it }
        load(reset = true, refreshCategories = true)
    }

    fun refresh() {
        val available = supportedSources()
        if (source.value !in available) {
            available.firstOrNull()?.let { source.value = it }
            selectedCategory.value = null
        }
        load(reset = true, refreshCategories = true, refreshing = true)
    }

    fun loadMoreIfNeeded() {
        if (hasMore && requestJob?.isActive != true) load(reset = false)
    }

    private suspend fun readCategories(type: SongType): List<PlaylistSquareCategory> = when (type) {
        SongType.KG -> kgRepository.getPlaylistTags().getOrThrow().flatMap { parent ->
            parent.children.map { PlaylistSquareCategory(it.tagId, it.tagName) }
        }
        SongType.WY -> wyRepository.getPlaylistCategories().map { PlaylistSquareCategory(it.name, it.name) }
        SongType.QQ -> serviceRepository.playlistCategories(MusicServiceSource.QQ).mapNotNull { row ->
            row.id?.takeIf { it.isNotBlank() }?.let { PlaylistSquareCategory(it, row.name.orEmpty().ifBlank { it }) }
        }
        else -> emptyList()
    }.filter { it.id.isNotBlank() }.distinctBy { it.id }

    private suspend fun readPage(type: SongType, category: String?, currentPage: Int): Pair<List<HomeRecommendPlaylist>, Boolean> {
        if (category == null) check(recommendedAllowed(type)) else check(categoriesAllowed(type))
        return when (type) {
            SongType.KG -> {
                val result = kgRepository.getRecommendPlaylistsPage(
                    categoryId = category?.toIntOrNull() ?: 0, page = currentPage, pagesize = PAGE_SIZE
                ).getOrThrow()
                result.list to result.hasNext
            }
            SongType.WY -> if (category == null) {
                wyRepository.getRecommendPlaylists(PAGE_SIZE).getOrThrow() to false
            } else wyRepository.getCategoryPlaylists(category, currentPage, PAGE_SIZE)
            else -> {
                val service = requireNotNull(MusicServiceSource.forSongType(type))
                val rows = if (category == null) serviceRepository.recommendedPlaylists(service)
                    else serviceRepository.categoryPlaylists(service, category, PAGE_SIZE, currentPage)
                rows.mapNotNull { row ->
                    val id = row.id ?: return@mapNotNull null
                    HomeRecommendPlaylist(id, row.name.orEmpty().ifBlank { id }, row.cover.orEmpty(), "",
                        row.trackCount?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt() ?: 0, CollectedPlaylistType.valueOf(type.name))
                } to (category != null && rows.size >= PAGE_SIZE)
            }
        }
    }

    private fun load(reset: Boolean, refreshCategories: Boolean = false, refreshing: Boolean = false) {
        requestJob?.cancel()
        val ticket = ++generation
        val type = source.value
        if (reset) {
            page = 1; hasMore = false
            if (!refreshing) _playlists.value = emptyList()
        }
        loadError.value = null
        _isLoading.value = reset && !refreshing
        _isRefreshing.value = refreshing
        _isLoadingMore.value = !reset
        requestJob = viewModelScope.launch {
            try {
                if (type !in supportedSources()) {
                    categories.value = emptyList(); selectedCategory.value = null
                    return@launch
                }
                if (refreshCategories) {
                    val rows = if (categoriesAllowed(type)) {
                        try { readCategories(type) }
                        catch (cancel: CancellationException) { throw cancel }
                        catch (error: Exception) { if (!recommendedAllowed(type)) throw error else emptyList() }
                    } else emptyList()
                    if (ticket != generation) return@launch
                    categories.value = rows
                    if (selectedCategory.value !in rows.map { it.id }) {
                        selectedCategory.value = if (recommendedAllowed(type)) null else rows.firstOrNull()?.id
                    }
                }
                val category = selectedCategory.value
                if (category == null && !recommendedAllowed(type)) return@launch
                val (rows, next) = readPage(type, category, page)
                if (ticket != generation) return@launch
                val old = if (reset) emptyList() else _playlists.value
                val merged = (old + rows).distinctBy { it.id }
                _playlists.value = merged
                hasMore = next && merged.size > old.size && page < 10000
                page++
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) {
                if (ticket == generation) { hasMore = false; loadError.value = error }
            } finally {
                if (ticket == generation) {
                    _isLoading.value = false; _isRefreshing.value = false; _isLoadingMore.value = false
                }
            }
        }
    }
    companion object { private const val PAGE_SIZE = 30 }
}
