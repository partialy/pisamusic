package cn.partialy.pm.ui.local.viewModels

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.lyric.LocalLyricMatchRepository
import cn.partialy.pm.ui.local.LocalAudioGrade
import cn.partialy.pm.ui.local.LocalMusicLibrarySource
import cn.partialy.pm.ui.local.LocalTrackBadges
import cn.partialy.pm.ui.local.LocalTrackMetadata
import cn.partialy.pm.ui.local.adapters.LocalSongRow
import cn.partialy.pm.ui.widget.SongListPaging
import cn.partialy.pm.librarysort.LibrarySort
import cn.partialy.pm.librarysort.LibrarySortMode
import cn.partialy.pm.librarysort.SortScope
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import cn.partialy.pm.utils.LocalSongStore
import cn.partialy.pm.utils.localdata.LocalMusicFolder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

internal enum class LocalMusicTab { ALL, ARTISTS, ALBUMS, FOLDERS }

internal data class LocalMusicGroup(
    val key: String,
    val title: String,
    val subtitle: String? = null,
    val folders: List<LocalMusicFolder> = emptyList(),
    val tracks: List<LocalLibraryTrack>,
)

internal data class LocalMusicLibrary(
    val tracks: List<LocalLibraryTrack>,
    val artists: List<LocalMusicGroup>,
    val albums: List<LocalMusicGroup>,
    val folders: List<LocalMusicGroup>,
) {
    fun groups(tab: LocalMusicTab): List<LocalMusicGroup> = when (tab) {
        LocalMusicTab.ALL -> emptyList()
        LocalMusicTab.ARTISTS -> artists
        LocalMusicTab.ALBUMS -> albums
        LocalMusicTab.FOLDERS -> folders
    }

    companion object {
        val Empty = LocalMusicLibrary(emptyList(), emptyList(), emptyList(), emptyList())

        fun from(tracks: List<LocalLibraryTrack>): LocalMusicLibrary {
            val artists = tracks.groupBy { it.song.artist.trim().takeUnless { name -> name.equals("<unknown>", true) }.orEmpty() }
                .map { (name, songs) -> LocalMusicGroup("artist:$name", name, tracks = songs) }
            val albums = tracks.groupBy { track ->
                val title = track.song.album.orEmpty().trim().takeUnless { it.equals("<unknown>", true) }.orEmpty()
                title to if (title.isEmpty()) "" else track.song.artist
            }.map { (key, songs) ->
                LocalMusicGroup("album:${key.first.length}:${key.first}:${key.second}", key.first, tracks = songs)
            }
            val folders = tracks.flatMap { track ->
                val known = track.folders.map { it.key }.distinct()
                val keys = known.ifEmpty {
                    listOf(track.parentPath?.let { "file:$it" } ?: track.downloadFolder?.key ?: "unknown")
                }
                keys.map { it to track }
            }.groupBy({ it.first }, { it.second }).map { (key, songs) ->
                val sources = songs.flatMap { it.folders }.filter { it.key == key }.distinctBy { it.treeUri }
                val first = sources.firstOrNull()
                val path = if (key.startsWith("file:")) songs.first().parentPath else first?.path
                    ?: songs.firstNotNullOfOrNull { it.downloadFolder?.takeIf { folder -> folder.key == key }?.path }
                LocalMusicGroup(key, first?.name ?: path?.let { File(it).name }.orEmpty(), path, sources, songs)
            }
            return LocalMusicLibrary(tracks, artists, albums, folders)
        }
    }
}

internal data class LocalMusicPage(
    val rows: List<LocalSongRow> = emptyList(),
    val loading: Boolean = false,
    val hasMore: Boolean = false,
)

@HiltViewModel
class LocalMusicViewModel @Inject constructor(
    private val saved: SavedStateHandle,
    private val songStore: LocalSongStore,
    private val metadata: LocalTrackMetadata,
    private val manualMatches: LocalLyricMatchRepository,
    private val source: LocalMusicLibrarySource,
) : ViewModel() {
    private val mutableLibrary = MutableStateFlow(LocalMusicLibrary.Empty)
    internal val library = mutableLibrary.asStateFlow()
    private val mutableBadges = MutableStateFlow<Map<String, LocalTrackBadges>>(emptyMap())
    internal val badges = mutableBadges.asStateFlow()
    private val mutableLoading = MutableStateFlow(false)
    val loading = mutableLoading.asStateFlow()
    private val mutableLoadFailed = MutableStateFlow(false)
    val loadFailed = mutableLoadFailed.asStateFlow()
    private data class Query(val text: String, val sort: LibrarySort)

    private val mutableAllPage = MutableStateFlow(LocalMusicPage())
    internal val allPage = mutableAllPage.asStateFlow()
    private val mutableTotal = MutableStateFlow<Int?>(null)
    val total = mutableTotal.asStateFlow()
    private var pageJob: Job? = null
    private var countJob: Job? = null
    private var groupJob: Job? = null
    private var downloadJob: Job? = null
    private var downloads = emptyList<LocalMusicLibrarySource.Download>()
    private var pageQuery: Query? = null
    private var nextOffset = 0
    private var seen = emptySet<String>()
    private var filteredTracks: List<LocalLibraryTrack>? = null
    private var groupReady = false
    private var groupsRequested = false
    val groupsReady: Boolean get() = groupReady
    internal val allLibraryAvailable: Boolean
        get() = (total.value ?: 0) > 0 || (pageQuery?.text.isNullOrEmpty() && allPage.value.rows.isNotEmpty())

    var cloud: Boolean
        get() = saved["cloud"] ?: false
        set(value) { saved["cloud"] = value }
    var cloudPlatform: Int
        get() = saved["cloudPlatform"] ?: 0
        set(value) { saved["cloudPlatform"] = value }
    var cloudEditing: Boolean
        get() = saved["cloudEditing"] ?: false
        set(value) { saved["cloudEditing"] = value }
    internal var localTab: LocalMusicTab
        get() = LocalMusicTab.entries[saved["localTab"] ?: 0]
        set(value) { saved["localTab"] = value.ordinal }
    internal val activeGroup = MutableStateFlow(saved.get<String?>("groupKey"))
    var groupKey: String?
        get() = saved["groupKey"]
        set(value) { saved["groupKey"] = value; activeGroup.value = value }
    var search: String
        get() = saved[searchKey("text")] ?: ""
        set(value) { saved[searchKey("text")] = value }
    var searchOpen: Boolean
        get() = saved[searchKey("open")] ?: false
        set(value) { saved[searchKey("open")] = value }
    internal var sort = LibrarySort(SortScope.library(groupKey))

    private fun searchKey(suffix: String): String = "search:${if (groupKey == null) "all" else "group"}:$suffix"

    init {
        viewModelScope.launch {
            source.completedChanges.collect { refreshDownloads() }
        }
        viewModelScope.launch {
            var seenVersions = manualMatches.versions.value
            manualMatches.versions.collectLatest { versions ->
                if (versions != seenVersions) {
                    seenVersions = versions
                    refreshBadges()
                }
            }
        }
    }

    internal fun visibleTracks(group: LocalMusicGroup): List<LocalLibraryTrack> =
        applyQuery(group.tracks, Query(search.trim(), sort))

    internal suspend fun fullOrder(group: LocalMusicGroup?): List<String> {
        val query = Query("", sort)
        val completed = downloads
        return withContext(Dispatchers.IO) {
            val tracks = group?.tracks ?: source.merge(songStore.queryTrackList(), completed).tracks
            applyQuery(tracks, query).map { it.recordId }
        }
    }

    internal suspend fun playbackTracks(group: LocalMusicGroup?): List<LocalLibraryTrack> {
        val query = Query(search.trim(), sort)
        val filtered = filteredTracks.takeIf { pageQuery == query }
        val completed = downloads
        return withContext(Dispatchers.IO) {
            when {
                group != null -> applyQuery(group.tracks, query)
                filtered != null -> filtered
                else -> applyQuery(source.merge(songStore.queryTrackList(), completed).tracks, query)
            }
        }
    }

    private fun applyQuery(tracks: List<LocalLibraryTrack>, query: Query): List<LocalLibraryTrack> {
        val filtered = if (query.text.isEmpty()) tracks else tracks.filter {
            it.song.name.contains(query.text, true) || it.song.artist.contains(query.text, true) ||
                it.displayName.contains(query.text, true)
        }
        return query.sort.order(filtered, { it.recordId }, { it.song.name }, { it.song.artist })
    }

    internal fun ensureAllPage() {
        if (cloud || localTab != LocalMusicTab.ALL || groupKey != null) return
        val query = Query(search.trim(), sort)
        if (pageQuery == query) return
        val debounce = pageQuery != null && query.text.isNotEmpty()
        pageJob?.cancel()
        pageQuery = query
        nextOffset = 0
        seen = emptySet()
        filteredTracks = null
        mutableAllPage.value = LocalMusicPage(loading = true)
        loadPage(query, debounce)
    }

    internal fun loadMore() {
        val query = pageQuery ?: return
        if (pageJob?.isActive == true || !allPage.value.hasMore) return
        loadPage(query)
    }

    private fun loadPage(query: Query, debounce: Boolean = false) {
        val offset = nextOffset
        val previous = allPage.value.rows
        val identities = seen
        val cached = filteredTracks
        val completed = downloads
        pageJob = viewModelScope.launch {
            try {
                if (debounce) delay(150)
                val size = SongListPaging.PAGE_SIZE
                val loaded = withContext(Dispatchers.IO) {
                    if (completed.isEmpty() && query.text.isEmpty() && query.sort.mode == LibrarySortMode.DEFAULT) {
                        val page = songStore.queryTrackPage(size, offset, identities)
                        PageResult(makeRows(page.items), page.nextOffset, page.identities)
                    } else {
                        val full = if (cached == null) source.merge(songStore.queryTrackList(), completed).tracks else null
                        val tracks = cached ?: applyQuery(checkNotNull(full), query)
                        val end = (offset + size).coerceAtMost(tracks.size)
                        PageResult(
                            makeRows(tracks.subList(offset, end)), end.takeIf { it < tracks.size },
                            filtered = tracks, total = full?.size,
                        )
                    }
                }
                nextOffset = loaded.nextOffset ?: 0
                seen = loaded.identities
                filteredTracks = loaded.filtered
                mutableAllPage.value = LocalMusicPage(allPage.value.rows + loaded.rows, hasMore = loaded.nextOffset != null)
                loaded.total?.let { mutableTotal.value = it }
                ensureTotal()
                backfillPage(loaded.rows)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableAllPage.value = LocalMusicPage(previous, hasMore = previous.isNotEmpty())
                mutableLoadFailed.value = true
            }
        }
    }

    private data class PageResult(
        val rows: List<LocalSongRow>,
        val nextOffset: Int?,
        val identities: Set<String> = emptySet(),
        val filtered: List<LocalLibraryTrack>? = null,
        val total: Int? = null,
    )

    private suspend fun makeRows(tracks: List<LocalLibraryTrack>): List<LocalSongRow> {
        val matched = manualMatches.matchedKeys(tracks.map { LocalMediaIndexDbStore.mediaKey(it.song.type, it.song.id) })
        val patches = legacyBadges.value
        return tracks.map {
            val patched = withLegacyBadge(it, patches)
            LocalSongRow(patched, badge(patched, matched))
        }
    }

    private fun ensureTotal() {
        if (total.value != null || countJob?.isActive == true) return
        countJob = viewModelScope.launch {
            try {
                mutableTotal.value = withContext(Dispatchers.IO) { songStore.queryTrackCount() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A count failure leaves the tab label usable.
            }
        }
    }

    internal fun ensureGroups() {
        if (cloud || localTab == LocalMusicTab.ALL || groupsRequested) return
        groupsRequested = true
        mutableLoading.value = true
        val completed = downloads
        groupJob = viewModelScope.launch {
            try {
                val (next, badges) = withContext(Dispatchers.IO) {
                    val tracks = source.merge(songStore.queryLibrary(), completed).tracks
                    LocalMusicLibrary.from(tracks) to buildBadgesFromSnapshot(tracks, manualMatches.matchedKeys())
                }
                groupReady = true
                mutableBadges.value = badges
                mutableLibrary.value = next
                mutableTotal.value = next.tracks.size
                backfillGroupBadges(next.tracks)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableLoadFailed.value = true
            } finally {
                if (coroutineContext[Job]?.isCancelled != true) mutableLoading.value = false
            }
        }
    }

    private val badgeJobs = mutableSetOf<Job>()
    private val legacyBadges = MutableStateFlow<Map<String, LocalTrackMetadata.BackfillResult>>(emptyMap())

    internal fun refreshDownloads() {
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            try {
                val next = withContext(Dispatchers.IO) { source.readDownloads() }
                if (downloads != next) {
                    downloads = next
                    reload()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableLoadFailed.value = true
            }
        }
    }

    fun reload() {
        pageJob?.cancel()
        countJob?.cancel()
        groupJob?.cancel()
        badgeJobs.toList().forEach { it.cancel() }
        countJob = null
        groupJob = null
        pageQuery = null
        groupReady = false
        groupsRequested = false
        mutableTotal.value = null
        mutableLibrary.value = LocalMusicLibrary.Empty
        mutableBadges.value = emptyMap()
        legacyBadges.value = emptyMap()
        mutableLoading.value = false
        mutableAllPage.value = LocalMusicPage()
        ensureGroups()
        ensureAllPage()
    }

    fun acknowledgeLoadFailure() {
        mutableLoadFailed.value = false
    }

    private suspend fun refreshBadges() {
        val rows = allPage.value.rows
        val tracks = library.value.tracks
        try {
            val (updated, groupBadges) = withContext(Dispatchers.IO) {
                val patches = legacyBadges.value
                makeRows(rows.map { it.track }) to buildBadgesFromSnapshot(
                    tracks.map { withLegacyBadge(it, patches) }, manualMatches.matchedKeys(),
                )
            }
            if (allPage.value.rows === rows) mutableAllPage.value = allPage.value.copy(rows = updated)
            if (library.value.tracks === tracks) mutableBadges.value = groupBadges
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep badges from the last successful read.
        }
    }

    private fun backfillPage(rows: List<LocalSongRow>) {
        val legacy = rows.map { it.track }.filter { it.hasLyrics < 0 && it.recordId.isNotBlank() }
        backfill(legacy, attachFolders = true)
    }

    private fun backfillGroupBadges(tracks: List<LocalLibraryTrack>) {
        backfill(tracks.filter { it.hasLyrics < 0 && it.recordId.isNotBlank() }, attachFolders = false)
    }

    private fun backfill(tracks: List<LocalLibraryTrack>, attachFolders: Boolean) {
        if (tracks.isEmpty()) return
        val job = viewModelScope.launch {
            try {
                val updates = withContext(Dispatchers.IO) {
                    val inputs = if (attachFolders) songStore.withFolders(tracks) else tracks
                    val computed = metadata.backfillLegacyBatch(inputs) { ensureActive() }
                    ensureActive()
                    songStore.updateBadgeSnapshots(computed)
                    computed
                }
                if (updates.isEmpty()) return@launch
                legacyBadges.value = legacyBadges.value + updates
                refreshBadges()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Failure to enrich legacy rows must not block the list.
            } finally {
                coroutineContext[Job]?.let(badgeJobs::remove)
            }
        }
        if (job.isActive) badgeJobs.add(job)
    }

    private fun withLegacyBadge(
        track: LocalLibraryTrack,
        patches: Map<String, LocalTrackMetadata.BackfillResult>,
    ): LocalLibraryTrack {
        val patch = patches[track.recordId] ?: return track
        return track.copy(audioGrade = patch.gradeName, hasLyrics = patch.hasLyrics)
    }

    companion object {
        private fun badge(track: LocalLibraryTrack, matchedKeys: Set<String>): LocalTrackBadges =
            LocalTrackBadges(
                grade = LocalAudioGrade.fromStorage(track.audioGrade),
                hasLyrics = track.hasLyrics == 1 ||
                    LocalMediaIndexDbStore.mediaKey(track.song.type, track.song.id) in matchedKeys,
                readable = true,
            )

        internal fun buildBadgesFromSnapshot(
            tracks: List<LocalLibraryTrack>,
            matchedKeys: Set<String>,
        ): Map<String, LocalTrackBadges> = tracks.associate { it.song.id to badge(it, matchedKeys) }
    }
}
