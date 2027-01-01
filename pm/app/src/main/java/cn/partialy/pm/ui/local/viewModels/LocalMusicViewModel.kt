package cn.partialy.pm.ui.local.viewModels

import android.content.IntentSender
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.download.task.DeleteDownloadTasksUseCase
import cn.partialy.pm.localmedia.LocalMediaMaintenance
import cn.partialy.pm.lyric.LocalLyricMatchRepository
import cn.partialy.pm.ui.local.LocalAudioGrade
import cn.partialy.pm.ui.local.LocalAudioSpecs
import cn.partialy.pm.ui.local.LocalMusicLibrarySource
import cn.partialy.pm.ui.local.LocalSongFileDeletion
import cn.partialy.pm.ui.local.LocalSongRemovalResult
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    val groupsReady: Boolean = true,
) {
    fun groups(tab: LocalMusicTab): List<LocalMusicGroup> = when (tab) {
        LocalMusicTab.ALL -> emptyList()
        LocalMusicTab.ARTISTS -> artists
        LocalMusicTab.ALBUMS -> albums
        LocalMusicTab.FOLDERS -> folders
    }

    companion object {
        val Empty = LocalMusicLibrary(emptyList(), emptyList(), emptyList(), emptyList(), groupsReady = false)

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
    private val deleteDownloads: DeleteDownloadTasksUseCase,
    private val fileDeletion: LocalSongFileDeletion,
    private val mediaMaintenance: LocalMediaMaintenance,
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
    private val songRemoval = Mutex()
    private var fileDeleteConfirmation: CompletableDeferred<Boolean>? = null
    private val downloadRefreshRequests = Channel<Unit>(Channel.CONFLATED)
    private var downloadRefreshRunning = false
    private var hasVerifiedDownloads = false
    private var loadedLibraryRevision = songStore.libraryRevision.value
    private var preparedPageNeedsBackfill = false
    private val preparedFirstPage = source.preparedFirstPage()
    private var downloads = preparedFirstPage?.completed ?: source.currentDownloadsSnapshot().orEmpty()
    private var pageQuery: Query? = null
    private var nextOffset = 0
    private var seen = emptySet<String>()
    private var filteredTracks: List<LocalLibraryTrack>? = null
    private var groupsRequested = false
    val groupsReady: Boolean get() = library.value.groupsReady
    internal val hasFirstPageReady: Boolean
        get() = !allPage.value.loading && pageQuery != null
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
            songStore.libraryRevision.collect { revision ->
                if (revision != loadedLibraryRevision) reload(keepVisible = true)
            }
        }
        if (preparedFirstPage == null && source.currentDownloadsSnapshot() == null) {
            viewModelScope.launch {
                val preview = try {
                    withContext(Dispatchers.IO) { source.readDownloadPreview() }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
                if (!hasVerifiedDownloads && preview.isNotEmpty()) updateDownloads(preview)
            }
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

    internal fun usePreparedFirstPage() {
        val prepared = preparedFirstPage ?: return
        if (cloud || localTab != LocalMusicTab.ALL || groupKey != null || search.isNotBlank() || pageQuery != null) return
        sort = prepared.sort
        pageQuery = Query("", sort)
        nextOffset = prepared.tracks.nextOffset ?: 0
        seen = prepared.tracks.identities
        val rows = prepared.tracks.items.map { LocalSongRow(it, badge(it, prepared.matchedKeys)) }
        mutableAllPage.value = LocalMusicPage(rows, hasMore = prepared.tracks.nextOffset != null)
        mutableTotal.value = prepared.total
        preparedPageNeedsBackfill = true
    }

    internal fun ensureAllPage(keepVisibleRows: Boolean = false) {
        if (cloud || localTab != LocalMusicTab.ALL || groupKey != null) return
        val query = Query(search.trim(), sort)
        if (pageQuery == query) return
        val debounce = pageQuery != null && query.text.isNotEmpty()
        pageJob?.cancel()
        pageQuery = query
        nextOffset = 0
        seen = emptySet()
        filteredTracks = null
        val visibleRows = if (keepVisibleRows) allPage.value.rows else emptyList()
        mutableAllPage.value = LocalMusicPage(rows = visibleRows, loading = true)
        loadPage(
            query,
            debounce = debounce,
            replace = true,
            pageSize = maxOf(SongListPaging.PAGE_SIZE, visibleRows.size),
            refreshTotal = keepVisibleRows,
        )
    }

    internal fun loadMore() {
        val query = pageQuery ?: return
        if (pageJob?.isActive == true || !allPage.value.hasMore) return
        loadPage(query)
    }

    private fun loadPage(
        query: Query,
        debounce: Boolean = false,
        replace: Boolean = false,
        pageSize: Int = SongListPaging.PAGE_SIZE,
        refreshTotal: Boolean = false,
    ) {
        val offset = nextOffset
        val previous = allPage.value.rows
        val identities = seen
        val cached = filteredTracks
        val completed = downloads
        pageJob = viewModelScope.launch {
            try {
                if (debounce) delay(150)
                val loaded = withContext(Dispatchers.IO) {
                    if (completed.isEmpty() && query.text.isEmpty() && query.sort.mode == LibrarySortMode.DEFAULT) {
                        val page = songStore.queryTrackPage(pageSize, offset, identities)
                        val matchedKeys = matchedKeysFor(page.items)
                        val resolvedTotal = if (offset == 0) songStore.queryTrackCount() else null
                        if (offset == 0 && resolvedTotal != null) {
                            source.recordPreparedFirstPage(
                                tracks = page,
                                completed = completed,
                                matchedKeys = matchedKeys,
                                sort = query.sort,
                                total = resolvedTotal,
                            )
                        }
                        PageResult(makeRows(page.items, matchedKeys), page.nextOffset, page.identities, total = resolvedTotal)
                    } else {
                        val full = if (cached == null) source.merge(songStore.queryTrackList(), completed).tracks else null
                        val tracks = cached ?: applyQuery(checkNotNull(full), query)
                        val end = (offset + pageSize).coerceAtMost(tracks.size)
                        val slice = tracks.subList(offset, end)
                        val matchedKeys = matchedKeysFor(slice)
                        if (offset == 0 && query.text.isEmpty()) {
                            source.recordPreparedFirstPage(
                                tracks = cn.partialy.pm.utils.localdata.LocalSongPage(slice.toList(), end.takeIf { it < tracks.size }, emptySet()),
                                completed = completed,
                                matchedKeys = matchedKeys,
                                sort = query.sort,
                                total = tracks.size,
                            )
                        }
                        PageResult(
                            makeRows(slice, matchedKeys), end.takeIf { it < tracks.size },
                            filtered = tracks, total = full?.size,
                        )
                    }
                }
                nextOffset = loaded.nextOffset ?: 0
                seen = loaded.identities
                filteredTracks = loaded.filtered
                val rows = if (replace) loaded.rows else allPage.value.rows + loaded.rows
                mutableAllPage.value = LocalMusicPage(rows, hasMore = loaded.nextOffset != null)
                loaded.total?.let { mutableTotal.value = it }
                ensureTotal(force = refreshTotal && loaded.total == null)
                backfillPage(loaded.rows)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableAllPage.value = LocalMusicPage(previous, hasMore = !replace && previous.isNotEmpty())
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

    private suspend fun matchedKeysFor(tracks: List<LocalLibraryTrack>): Set<String> =
        manualMatches.matchedKeys(tracks.map { LocalMediaIndexDbStore.mediaKey(it.song.type, it.song.id) })

    private suspend fun makeRows(
        tracks: List<LocalLibraryTrack>,
        matched: Set<String>? = null,
    ): List<LocalSongRow> {
        val resolvedMatched = matched ?: matchedKeysFor(tracks)
        val patches = legacyBadges.value
        return tracks.map {
            val patched = withLegacyBadge(it, patches)
            LocalSongRow(patched, badge(patched, resolvedMatched))
        }
    }

    private fun ensureTotal(force: Boolean = false) {
        if ((!force && total.value != null) || countJob?.isActive == true) return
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
        if (cloud || groupsRequested || (localTab == LocalMusicTab.ALL && !hasFirstPageReady)) return
        groupsRequested = true
        mutableLoading.value = true
        val completed = downloads
        groupJob = viewModelScope.launch {
            try {
                val (next, badges) = withContext(Dispatchers.IO) {
                    val tracks = source.merge(songStore.queryLibrary(), completed).tracks
                    LocalMusicLibrary.from(tracks) to buildBadgesFromSnapshot(tracks, manualMatches.matchedKeys())
                }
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
        if (preparedPageNeedsBackfill) {
            preparedPageNeedsBackfill = false
            backfillPage(allPage.value.rows)
        }
        if (downloadJob == null) {
            // 首帧结束后才开始接收任务快照，首个发射即为初次刷新。
            downloadJob = viewModelScope.launch {
                launch { source.completedChanges.collect { downloadRefreshRequests.trySend(Unit) } }
                for (request in downloadRefreshRequests) {
                    downloadRefreshRunning = true
                    try {
                        val next = withContext(Dispatchers.IO) { source.readDownloads() }
                        hasVerifiedDownloads = true
                        updateDownloads(next)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        mutableLoadFailed.value = true
                    } finally {
                        downloadRefreshRunning = false
                    }
                }
            }
        } else if (!downloadRefreshRunning) {
            downloadRefreshRequests.trySend(Unit)
        }
    }

    private fun updateDownloads(next: List<LocalMusicLibrarySource.Download>) {
        if (downloads == next) return
        downloads = next
        reload(keepVisible = true)
    }

    internal fun removeSong(
        track: LocalLibraryTrack,
        deleteFiles: Boolean,
        launchConfirmation: (IntentSender) -> Unit,
        onResult: (LocalSongRemovalResult) -> Unit,
    ) {
        viewModelScope.launch {
            val (result, removedTaskIds) = try {
                songRemoval.withLock {
                    removeSongRecords(track, deleteFiles) { sender ->
                        withContext(Dispatchers.Main) {
                            val confirmation = CompletableDeferred<Boolean>()
                            fileDeleteConfirmation = confirmation
                            try {
                                launchConfirmation(sender)
                                confirmation.await()
                            } finally {
                                fileDeleteConfirmation = null
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                val failure = if (deleteFiles) LocalSongRemovalResult.FILES_FAILED else LocalSongRemovalResult.FAILED
                failure to emptySet()
            }
            downloads = downloads.filterNot { it.taskId in removedTaskIds }
            reload(keepVisible = true)
            refreshDownloads()
            onResult(result)
        }
    }

    internal fun onFileDeleteConfirmed(approved: Boolean) {
        fileDeleteConfirmation?.complete(approved)
    }

    private suspend fun removeSongRecords(
        track: LocalLibraryTrack,
        deleteFiles: Boolean,
        confirm: suspend (IntentSender) -> Boolean,
    ): Pair<LocalSongRemovalResult, Set<String>> = withContext(Dispatchers.IO) {
        val completed = source.readDownloads()
        val snapshot = source.merge(songStore.queryTrackList(), completed)
        val current = snapshot.tracks.firstOrNull { it.recordId == track.recordId }
        if (current?.reference != track.reference) return@withContext LocalSongRemovalResult.FAILED to emptySet()

        val taskIds = snapshot.taskIds[track.recordId].orEmpty()
        if (deleteFiles && taskIds.isEmpty()) {
            val result = fileDeletion.removeImported(track.reference, confirm)
            if (result != LocalSongRemovalResult.FILES_REMOVED) return@withContext result to emptySet()
        }

        withContext(NonCancellable) finish@{
            var filesRetained = false
            if (taskIds.isNotEmpty()) {
                val result = deleteDownloads.execute(taskIds, deleteFiles)
                if (result.removedCount != taskIds.size || result.failedCount > 0) {
                    val failure = if (deleteFiles) LocalSongRemovalResult.FILES_FAILED else LocalSongRemovalResult.FAILED
                    return@finish failure to emptySet()
                }
                filesRetained = deleteFiles && result.sharedFileCount > 0 && fileDeletion.isAvailable(track.reference)
            }
            songStore.markDeleted(setOf(track.recordId))
            val result = when {
                !deleteFiles -> LocalSongRemovalResult.REMOVED
                filesRetained -> LocalSongRemovalResult.FILES_PARTIAL
                else -> {
                    val references = completed.filter { it.taskId in taskIds }.mapTo(mutableSetOf(track.reference)) { it.track.reference }
                    val cleaned = runCatching { mediaMaintenance.removeSongResources(references) }.getOrDefault(false)
                    if (cleaned) LocalSongRemovalResult.FILES_REMOVED else LocalSongRemovalResult.FILES_PARTIAL
                }
            }
            result to taskIds
        }
    }

    fun reload() = reload(keepVisible = false)

    private fun reload(keepVisible: Boolean) {
        loadedLibraryRevision = songStore.libraryRevision.value
        pageJob?.cancel()
        countJob?.cancel()
        groupJob?.cancel()
        badgeJobs.toList().forEach { it.cancel() }
        countJob = null
        groupJob = null
        pageQuery = null
        groupsRequested = false
        if (!keepVisible) {
            mutableTotal.value = null
            mutableLibrary.value = LocalMusicLibrary.Empty
            mutableBadges.value = emptyMap()
            legacyBadges.value = emptyMap()
            mutableLoading.value = false
            mutableAllPage.value = LocalMusicPage()
        }
        ensureGroups()
        ensureAllPage(keepVisibleRows = keepVisible)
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

    private fun needsBackfill(track: LocalLibraryTrack): Boolean =
        track.recordId.isNotBlank() &&
            !track.recordId.startsWith("download:") &&
            (track.hasLyrics < 0 || track.specs.gradeVersion < LocalAudioSpecs.CURRENT_GRADE_VERSION)

    private fun backfillPage(rows: List<LocalSongRow>) {
        val legacy = rows.map { it.track }.filter(::needsBackfill)
        backfill(legacy, attachFolders = true)
    }

    private fun backfillGroupBadges(tracks: List<LocalLibraryTrack>) {
        backfill(tracks.filter(::needsBackfill), attachFolders = false)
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
                    if (computed.isNotEmpty()) source.invalidatePreparedFirstPage()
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
        return track.copy(audioGrade = patch.gradeName, hasLyrics = patch.hasLyrics, specs = patch.specs)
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
