package cn.partialy.pm.ui.local.cloud

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.personalcloud.PersonalCloudAuthExpiredException
import cn.partialy.pm.network.personalcloud.PersonalCloudCapacity
import cn.partialy.pm.network.personalcloud.PersonalCloudDeleteResult
import cn.partialy.pm.network.personalcloud.PersonalCloudPlatform
import cn.partialy.pm.network.personalcloud.PersonalCloudRepository
import cn.partialy.pm.network.personalcloud.PersonalCloudTrack
import cn.partialy.pm.ui.playlistdetail.PlaylistSortOrder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.IOException
import java.text.Collator
import java.util.Locale
import javax.inject.Inject

data class PersonalCloudPlatformUiState(
    val platform: PersonalCloudPlatform,
    val loggedIn: Boolean = false,
    val authExpired: Boolean = false,
    val initialLoading: Boolean = false,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val capacity: PersonalCloudCapacity? = null,
    val listVer: Long? = null,
    val tracks: List<PersonalCloudTrack> = emptyList(),
    val visibleTracks: List<PersonalCloudTrack> = emptyList(),
    val searchOpen: Boolean = false,
    val searchQuery: String = "",
    val sortOrder: PlaylistSortOrder = PlaylistSortOrder.DEFAULT,
    val errorMessage: String? = null,
    val isNetworkError: Boolean = false,
)

@HiltViewModel
class PersonalCloudViewModel @Inject constructor(
    private val repository: PersonalCloudRepository,
    private val cookieManager: MusicCookieManager,
    private val uploadManager: PersonalCloudUploadManager,
) : ViewModel() {

    private val platformStates = mapOf(
        PersonalCloudPlatform.KG to MutableStateFlow(
            PersonalCloudPlatformUiState(
                platform = PersonalCloudPlatform.KG,
                loggedIn = repository.isLoggedIn(PersonalCloudPlatform.KG),
            ),
        ),
        PersonalCloudPlatform.WY to MutableStateFlow(
            PersonalCloudPlatformUiState(
                platform = PersonalCloudPlatform.WY,
                loggedIn = repository.isLoggedIn(PersonalCloudPlatform.WY),
            ),
        ),
    )

    private val loadedFingerprints = mutableMapOf<PersonalCloudPlatform, String>()
    private val currentPages = mutableMapOf<PersonalCloudPlatform, Int>()
    private val loadJobs = mutableMapOf<PersonalCloudPlatform, Job>()
    private var visiblePlatform: PersonalCloudPlatform? = null

    val uploadTasks: StateFlow<List<PersonalCloudUploadTask>> = uploadManager.tasks
    val uploadActiveCount: StateFlow<Int> = uploadManager.activeCount

    init {
        viewModelScope.launch {
            cookieManager.changes.collectLatest {
                PersonalCloudPlatform.entries.forEach { platform ->
                    val loggedIn = repository.isLoggedIn(platform)
                    val snap = repository.sessionSnapshot(platform)
                    val prevFp = loadedFingerprints[platform]
                    if (!loggedIn) {
                        loadJobs.remove(platform)?.cancel()
                        loadedFingerprints.remove(platform)
                        currentPages.remove(platform)
                        updateState(platform) {
                            PersonalCloudPlatformUiState(platform = platform, loggedIn = false)
                        }
                    } else if (prevFp != null && prevFp != snap.fingerprint) {
                        loadJobs.remove(platform)?.cancel()
                        loadedFingerprints.remove(platform)
                        currentPages.remove(platform)
                        updateState(platform) {
                            PersonalCloudPlatformUiState(platform = platform, loggedIn = true)
                        }
                        if (visiblePlatform == platform) {
                            ensureLoaded(platform)
                        }
                    } else if (!stateFlow(platform).value.loggedIn && loggedIn) {
                        updateState(platform) { it.copy(loggedIn = true, authExpired = false) }
                        if (visiblePlatform == platform) {
                            ensureLoaded(platform)
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            uploadManager.completedPlatformEvents.collect { platform ->
                if (repository.isLoggedIn(platform)) {
                    refresh(platform, silent = true)
                }
            }
        }
    }

    fun stateFlow(platform: PersonalCloudPlatform): StateFlow<PersonalCloudPlatformUiState> =
        platformStates.getValue(platform).asStateFlow()

    fun onPlatformVisible(platform: PersonalCloudPlatform?) {
        visiblePlatform = platform
        if (platform != null) {
            ensureLoaded(platform)
        }
    }

    fun ensureLoaded(platform: PersonalCloudPlatform) {
        val loggedIn = repository.isLoggedIn(platform)
        val snap = repository.sessionSnapshot(platform)
        if (!loggedIn) {
            updateState(platform) { it.copy(loggedIn = false, tracks = emptyList(), visibleTracks = emptyList()) }
            return
        }
        val current = stateFlow(platform).value
        if (current.initialLoading || current.refreshing) return
        if (loadedFingerprints[platform] == snap.fingerprint && (current.tracks.isNotEmpty() || current.capacity != null)) {
            return
        }
        fetchFirstPage(platform, isRefresh = false)
    }

    fun refresh(platform: PersonalCloudPlatform, silent: Boolean = false) {
        if (!repository.isLoggedIn(platform)) {
            updateState(platform) { PersonalCloudPlatformUiState(platform = platform, loggedIn = false) }
            return
        }
        fetchFirstPage(platform, isRefresh = !silent)
    }

    fun loadMore(platform: PersonalCloudPlatform) {
        val current = stateFlow(platform).value
        if (!current.loggedIn || !current.hasMore || current.initialLoading || current.refreshing || current.loadingMore) {
            return
        }
        if (loadJobs[platform]?.isActive == true) return
        val session = repository.sessionSnapshot(platform)
        val nextPage = (currentPages[platform] ?: 1) + 1
        updateState(platform) { it.copy(loadingMore = true, errorMessage = null) }
        loadJobs[platform] = viewModelScope.launch {
            try {
                val result = repository.fetchPage(platform, nextPage, PersonalCloudRepository.DEFAULT_PAGE_SIZE, session)
                if (session.fingerprint != repository.sessionSnapshot(platform).fingerprint) return@launch
                result.onSuccess { page ->
                    currentPages[platform] = nextPage
                    uploadManager.updateListVer(platform, page.listVer)
                    updateState(platform) { prev ->
                        val merged = (prev.tracks + page.tracks).distinctBy { it.stableKey }
                        prev.copy(
                            loadingMore = false,
                            hasMore = page.hasMore,
                            capacity = page.capacity,
                            listVer = page.listVer ?: prev.listVer,
                            tracks = merged,
                            visibleTracks = applyFilterAndSort(merged, prev.searchQuery, prev.sortOrder),
                        )
                    }
                }.onFailure { err ->
                    handleFailure(platform, err, isInitial = false)
                }
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    fun toggleSearch(platform: PersonalCloudPlatform, open: Boolean) {
        updateState(platform) { prev ->
            val nextQuery = if (open) prev.searchQuery else ""
            prev.copy(
                searchOpen = open,
                searchQuery = nextQuery,
                visibleTracks = applyFilterAndSort(prev.tracks, nextQuery, prev.sortOrder),
            )
        }
    }

    fun setSearchQuery(platform: PersonalCloudPlatform, query: String) {
        updateState(platform) { prev ->
            if (prev.searchQuery == query) return@updateState prev
            prev.copy(
                searchQuery = query,
                visibleTracks = applyFilterAndSort(prev.tracks, query, prev.sortOrder),
            )
        }
    }

    fun setSortOrder(platform: PersonalCloudPlatform, sortOrder: PlaylistSortOrder) {
        updateState(platform) { prev ->
            if (prev.sortOrder == sortOrder) return@updateState prev
            prev.copy(
                sortOrder = sortOrder,
                visibleTracks = applyFilterAndSort(prev.tracks, prev.searchQuery, sortOrder),
            )
        }
    }

    suspend fun deleteTracks(
        platform: PersonalCloudPlatform,
        tracks: List<PersonalCloudTrack>,
    ): Result<PersonalCloudDeleteResult> {
        val session = repository.sessionSnapshot(platform)
        val result = repository.deleteTracks(platform, tracks, session)
        result.onSuccess { delResult ->
            if (delResult.succeededKeys.isNotEmpty()) {
                val removedBytes = tracks.filter { it.stableKey in delResult.succeededKeys }.sumOf { it.fileSizeBytes }
                updateState(platform) { prev ->
                    val remaining = prev.tracks.filterNot { it.stableKey in delResult.succeededKeys }
                    val updatedCap = prev.capacity?.let { cap ->
                        cap.copy(
                            totalSongs = (cap.totalSongs - delResult.succeededKeys.size).coerceAtLeast(0),
                            usedBytes = (cap.usedBytes - removedBytes).coerceAtLeast(0L),
                        )
                    }
                    prev.copy(
                        capacity = updatedCap,
                        tracks = remaining,
                        visibleTracks = applyFilterAndSort(remaining, prev.searchQuery, prev.sortOrder),
                    )
                }
                refresh(platform, silent = true)
            }
        }
        return result
    }

    private fun fetchFirstPage(platform: PersonalCloudPlatform, isRefresh: Boolean) {
        loadJobs.remove(platform)?.cancel()
        val session = repository.sessionSnapshot(platform)
        val hasExisting = stateFlow(platform).value.tracks.isNotEmpty() || stateFlow(platform).value.capacity != null
        updateState(platform) { prev ->
            prev.copy(
                loggedIn = true,
                authExpired = false,
                initialLoading = !isRefresh && !hasExisting,
                refreshing = isRefresh,
                loadingMore = false,
                errorMessage = null,
                isNetworkError = false,
            )
        }
        loadJobs[platform] = viewModelScope.launch {
            try {
                val result = repository.fetchPage(platform, 1, PersonalCloudRepository.DEFAULT_PAGE_SIZE, session)
                if (session.fingerprint != repository.sessionSnapshot(platform).fingerprint) return@launch
                result.onSuccess { page ->
                    loadedFingerprints[platform] = session.fingerprint
                    currentPages[platform] = 1
                    uploadManager.updateListVer(platform, page.listVer)
                    updateState(platform) { prev ->
                        prev.copy(
                            loggedIn = true,
                            authExpired = false,
                            initialLoading = false,
                            refreshing = false,
                            loadingMore = false,
                            hasMore = page.hasMore,
                            capacity = page.capacity,
                            listVer = page.listVer,
                            tracks = page.tracks,
                            visibleTracks = applyFilterAndSort(page.tracks, prev.searchQuery, prev.sortOrder),
                            errorMessage = null,
                            isNetworkError = false,
                        )
                    }
                }.onFailure { err ->
                    handleFailure(platform, err, isInitial = !hasExisting)
                }
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    private fun handleFailure(
        platform: PersonalCloudPlatform,
        err: Throwable,
        isInitial: Boolean,
    ) {
        if (err is PersonalCloudAuthExpiredException) {
            loadedFingerprints.remove(platform)
            updateState(platform) {
                PersonalCloudPlatformUiState(
                    platform = platform,
                    loggedIn = false,
                    authExpired = true,
                    errorMessage = err.message,
                )
            }
            return
        }
        val isNetwork = err is IOException
        updateState(platform) { prev ->
            prev.copy(
                initialLoading = false,
                refreshing = false,
                loadingMore = false,
                errorMessage = if (isInitial || prev.tracks.isEmpty()) {
                    err.message?.takeIf { it.isNotBlank() } ?: "加载失败，请重试"
                } else {
                    prev.errorMessage
                },
                isNetworkError = isNetwork,
            )
        }
    }

    private inline fun updateState(
        platform: PersonalCloudPlatform,
        transform: (PersonalCloudPlatformUiState) -> PersonalCloudPlatformUiState,
    ) {
        val flow = platformStates.getValue(platform)
        flow.value = transform(flow.value)
    }

    private fun applyFilterAndSort(
        tracks: List<PersonalCloudTrack>,
        query: String,
        sort: PlaylistSortOrder,
    ): List<PersonalCloudTrack> {
        val kw = query.trim()
        val filtered = if (kw.isEmpty()) tracks else tracks.filter {
            it.song.name.contains(kw, ignoreCase = true) ||
                it.song.artist.contains(kw, ignoreCase = true)
        }
        if (sort == PlaylistSortOrder.DEFAULT) return filtered
        val collator = Collator.getInstance(Locale.CHINESE)
        return when (sort) {
            PlaylistSortOrder.TITLE_ASC -> filtered.sortedWith { a, b -> collator.compare(a.song.name, b.song.name) }
            PlaylistSortOrder.ARTIST_ASC -> filtered.sortedWith { a, b ->
                val c = collator.compare(a.song.artist, b.song.artist)
                if (c != 0) c else collator.compare(a.song.name, b.song.name)
            }
            PlaylistSortOrder.DEFAULT -> filtered
        }
    }
}
