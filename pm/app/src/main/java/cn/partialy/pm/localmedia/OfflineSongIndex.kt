package cn.partialy.pm.localmedia

import android.content.Context
import cn.partialy.pm.download.storage.DownloadArtifactAvailability
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.download.storage.DownloadReferenceLeases
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskAvailability
import cn.partialy.pm.download.task.DownloadTaskRepository
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.download.task.UriRepairJournal
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.personalcloud.isPersonalCloud
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.LocalSongStore
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

private data class OnlineSongKey(val source: SongType, val id: String) {
    companion object {
        fun from(song: SongInfo) = if (song.type == SongType.LOCAL || song.isPersonalCloud) null
        else OnlineSongKey(song.type, song.id.trim())
    }
}

internal data class OfflineSongFile(val reference: String, val signature: String?) {
    val mediaKey: String get() = MEDIA_KEY_PREFIX + signature.orEmpty()

    companion object {
        const val MEDIA_KEY_PREFIX = "pm-offline-song:"
    }
}

/** 原曲身份索引。只接受下载任务或文件内的有效来源字段。 */
@Singleton
class OfflineSongIndex @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloads: DownloadTaskRepository,
    private val localSongs: LocalSongStore,
    private val tags: LocalSourceTagResolver,
) {
    private data class DownloadCopy(val task: DownloadTask, val reference: String) {
        val key get() = OnlineSongKey(task.source, task.songId.trim())
    }

    private data class ImportedSnapshot(
        val revision: Long,
        val tracks: Map<OnlineSongKey, List<LocalLibraryTrack>>,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val checks = MutableStateFlow(0L)
    private val downloadedKeys = MutableStateFlow(emptySet<OnlineSongKey>())
    private val downloadedLinkedSources = MutableStateFlow<Map<String, SongType>>(emptyMap())
    private val imported = MutableStateFlow<ImportedSnapshot?>(null)
    private val importedLinkedSources = MutableStateFlow<Map<String, SongType>>(emptyMap())
    private val failedFiles = ConcurrentHashMap<String, String>()

    init {
        scope.launch {
            val completed = downloads.observeTaskSnapshot().map(::completedDownloads).distinctUntilChanged()
            combine(completed, checks) { copies, _ -> copies }.collectLatest { copies ->
                val keys = mutableSetOf<OnlineSongKey>()
                val linked = mutableMapOf<String, SongType>()
                for (copy in copies) {
                    currentCoroutineContext().ensureActive()
                    if (openDownloaded(copy) != null) {
                        keys.add(copy.key)
                        linked[DownloadReadAccess.referenceKey(context, copy.reference)] = copy.key.source
                    }
                }
                downloadedKeys.value = keys
                downloadedLinkedSources.value = linked
            }
        }
        scope.launch {
            combine(localSongs.libraryRevision, checks) { revision, _ -> revision }.collectLatest { revision ->
                try {
                    val tracks = mutableMapOf<OnlineSongKey, MutableList<LocalLibraryTrack>>()
                    val linked = mutableMapOf<String, SongType>()
                    for (track in localSongs.queryTrackList()) {
                        currentCoroutineContext().ensureActive()
                        val key = openImported(track)?.first ?: continue
                        tracks.getOrPut(key) { mutableListOf() }.add(track)
                        linked[DownloadReadAccess.referenceKey(context, track.reference)] = key.source
                    }
                    imported.value = ImportedSnapshot(revision, tracks)
                    importedLinkedSources.value = linked
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    imported.value = ImportedSnapshot(revision, emptyMap())
                    importedLinkedSources.value = emptyMap()
                }
            }
        }
    }

    internal fun refreshAvailability() = checks.update { it + 1 }

    internal fun linkedSource(song: SongInfo): SongType? {
        if (song.type != SongType.LOCAL) return null
        val refKey = DownloadReadAccess.referenceKey(context, song.id)
        return importedLinkedSources.value[refKey] ?: downloadedLinkedSources.value[refKey]
    }

    internal fun observeLinkedSource(song: SongInfo) = combine(importedLinkedSources, downloadedLinkedSources) { imp, dl ->
        if (song.type != SongType.LOCAL) null
        else {
            val refKey = DownloadReadAccess.referenceKey(context, song.id)
            imp[refKey] ?: dl[refKey]
        }
    }.distinctUntilChanged()

    internal fun hasCopy(song: SongInfo): Boolean {
        val key = OnlineSongKey.from(song) ?: return false
        return key in downloadedKeys.value || key in imported.value?.tracks.orEmpty()
    }

    internal fun observe(song: SongInfo) = combine(downloadedKeys, imported) { downloaded, imports ->
        val key = OnlineSongKey.from(song)
        key != null && (key in downloaded || key in imports?.tracks.orEmpty())
    }.distinctUntilChanged()

    /** 播放时重新验证文件；索引快照仅用于界面和队列快速判定。 */
    internal suspend fun findPlayableCopy(song: SongInfo): OfflineSongFile? {
        val key = OnlineSongKey.from(song) ?: return null
        downloads.awaitTaskSnapshot()
        val copies = completedDownloads(downloads.tasks.value).filter { it.key == key }
        for (copy in copies) {
            val file = openDownloaded(copy)
            if (file != null && downloads.tasks.value.any { task -> task == copy.task }) return file
        }
        val revision = localSongs.libraryRevision.value
        val snapshot = imported.value?.takeIf { it.revision == revision }
        val tracks = if (snapshot == null) localSongs.queryTracksBySourceTag(key.source, key.id)
        else snapshot.tracks[key].orEmpty()
        for (track in tracks) {
            val copy = openImported(track)
            if (copy?.first == key && localSongs.libraryRevision.value == revision) return copy.second
        }
        if (copies.isNotEmpty() || tracks.isNotEmpty()) refreshAvailability()
        return null
    }

    internal fun markFailed(reference: String, mediaKey: String) {
        failedFiles[reference] = mediaKey.removePrefix(OfflineSongFile.MEDIA_KEY_PREFIX)
        refreshAvailability()
    }

    private fun completedDownloads(tasks: List<DownloadTask>) = tasks.mapNotNull { task ->
        val reference = task.finalReference ?: return@mapNotNull null
        if (task.status != DownloadTaskStatus.COMPLETED || task.source == SongType.LOCAL || task.songId.isBlank()) {
            return@mapNotNull null
        }
        DownloadCopy(task, reference)
    }

    private fun openDownloaded(copy: DownloadCopy): OfflineSongFile? = canRead(copy.reference) {
        DownloadTaskAvailability.stat(context, copy.task).let {
            it.availability == DownloadArtifactAvailability.AVAILABLE && it.size != 0L
        }
    }

    private suspend fun openImported(track: LocalLibraryTrack): Pair<OnlineSongKey, OfflineSongFile>? {
        val reference = track.reference
        val tag = tags.resolve(track)
        val source = tag.source ?: return null
        val id = tag.songId ?: return null
        if (tag.state != LocalSourceTagState.PRESENT) return null
        val copy = canRead(reference) {
            (tag.signature == null || tag.signature == LocalFileSignature.reference(context, reference)) &&
                DownloadReadAccess.openInput(context, reference).use { it.read() >= 0 }
        } ?: return null
        return OnlineSongKey(source, id) to copy
    }

    private inline fun canRead(reference: String, check: () -> Boolean): OfflineSongFile? {
        return try {
            val lease = DownloadReferenceLeases.read(context, reference) ?: return null
            lease.use {
                if (UriRepairJournal.hasUnresolved(context, reference)) return null
                val signature = LocalFileSignature.reference(context, reference)
                val failed = failedFiles[reference]
                if (failed == signature.orEmpty()) return null
                if (failed != null) failedFiles.remove(reference, failed)
                if (!check() || signature != LocalFileSignature.reference(context, reference)) return null
                OfflineSongFile(reference, signature)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Access {
        fun offlineSongIndex(): OfflineSongIndex
    }

    companion object {
        internal fun from(context: Context): OfflineSongIndex =
            EntryPointAccessors.fromApplication(context.applicationContext, Access::class.java).offlineSongIndex()
    }
}
