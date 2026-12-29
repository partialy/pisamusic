package cn.partialy.pm.ui.local

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import cn.partialy.pm.download.storage.DownloadArtifactKind
import cn.partialy.pm.download.storage.DownloadDestination
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.download.storage.DownloadReferenceLeases
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadedMusicCatalog
import cn.partialy.pm.localmedia.LocalSourceTag
import cn.partialy.pm.lyric.LocalLyricFileAccess
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.download.DownloadTaskFileReader
import cn.partialy.pm.utils.DownloadLibraryFolder
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import cn.partialy.pm.utils.LocalMusicMediaRow
import cn.partialy.pm.utils.LocalSongStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

class LocalMusicLibrarySource @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloads: DownloadedMusicCatalog,
    private val localSongs: LocalSongStore,
    private val mediaIndex: LocalMediaIndexDbStore,
) {
    internal data class Download(val taskId: String, val track: LocalLibraryTrack)

    internal data class Snapshot(
        val tracks: List<LocalLibraryTrack>,
        val taskIds: Map<String, Set<String>> = emptyMap(),
    )

    internal val completedChanges = downloads.completedChanges

    internal suspend fun readDownloads(): List<Download> = readDownloads(taskIds = null)

    private suspend fun readDownloads(taskIds: Set<String>?): List<Download> =
        downloads.completedTasks(taskIds).sortedBy { it.createdAt }.mapNotNull { task ->
            currentCoroutineContext().ensureActive()
            readDownload(task)?.let { Download(task.id, it) }
        }

    internal suspend fun queryTracks(): List<LocalLibraryTrack> {
        val completed = readDownloads()
        return merge(localSongs.queryTrackList(), completed).tracks
    }

    internal suspend fun queryTracksByIds(
        recordIds: Set<String>,
        readFiles: Boolean = true,
    ): Map<String, LocalLibraryTrack> {
        val (downloadIds, importedIds) = recordIds.partition { it.startsWith(DOWNLOAD_RECORD_PREFIX) }
        val imported = localSongs.queryTracksByIds(importedIds.toSet())
        if (downloadIds.isEmpty()) return imported
        val taskIds = downloadIds.mapTo(hashSetOf()) { it.removePrefix(DOWNLOAD_RECORD_PREFIX) }
        val completed = if (readFiles) readDownloads(taskIds).map { it.track }
        else downloads.completedTasks(taskIds).map { task -> downloadTrack(task, DownloadTaskFileReader.recordedSong(task)) }
        return imported + completed.associateBy { it.recordId }
    }

    internal fun isCurrent(track: LocalLibraryTrack): Boolean =
        if (track.recordId.startsWith(DOWNLOAD_RECORD_PREFIX)) {
            downloads.isCurrentFile(track.recordId.removePrefix(DOWNLOAD_RECORD_PREFIX), track.reference)
        } else localSongs.queryTrackById(track.recordId)?.reference == track.reference

    private fun readDownload(task: DownloadTask): LocalLibraryTrack? {
        val reference = task.finalReference ?: return null
        val lease = DownloadReferenceLeases.read(context, reference) ?: return null
        lease.use {
            val file = DownloadTaskFileReader.readBlocking(context, task, withCover = false)
            if (!file.readable) return null
            val track = downloadTrack(task, file.song, file.displayName)
            val grade = LocalTrackMetadata.probeGrade(context, reference, track.mimeType)
            if (!grade.readable) return null
            val hasLyrics = file.metadata?.hasEmbeddedLyrics == true ||
                LocalLyricFileAccess.hasDownloadLyrics(context, task, reference) ||
                mediaIndex.getWordLyricIndex(file.song)?.let { lyric ->
                    (lyric.source.startsWith("download_") || lyric.source.startsWith("repair_")) &&
                        LyricParser.parseBest(lyric.lyric, source = lyric.source).hasWordTiming
                } == true
            if (!downloads.isCurrentFile(task.id, reference)) return null
            return track.copy(
                audioGrade = grade.grade?.name.orEmpty(),
                hasLyrics = if (hasLyrics) 1 else 0,
                sourceTag = file.metadata?.sourceTag?.copy(checkedAt = 0) ?: LocalSourceTag(),
            )
        }
    }

    private fun downloadTrack(task: DownloadTask, song: SongInfo, displayName: String? = null): LocalLibraryTrack {
        val artifact = task.finalArtifact
        val path = song.id.takeUnless(DownloadReadAccess::isContent)?.let(::File)
        return LocalLibraryTrack(
            song = song,
            reference = song.id,
            folders = emptyList(),
            parentPath = path?.parent,
            mimeType = artifact?.mimeType.orEmpty(),
            displayName = displayName ?: artifact?.displayName ?: task.fileName ?: path?.name.orEmpty(),
            recordId = DOWNLOAD_RECORD_PREFIX + task.id,
            downloadFolder = when (artifact?.kind) {
                DownloadArtifactKind.MEDIA_STORE -> runCatching {
                    val uri = Uri.parse(artifact.reference)
                    val volume = MediaStore.getVolumeName(uri)
                    val directory = DownloadDestination.MediaStoreDefault.displayName
                    DownloadLibraryFolder("media-download:$volume:$directory", directory)
                }.getOrNull()
                DownloadArtifactKind.SAF_DOCUMENT -> runCatching {
                    val destination = DownloadDestination.decode(requireNotNull(task.destinationSnapshotJson))
                        as DownloadDestination.SafTree
                    val tree = Uri.parse(destination.treeUri)
                    DownloadLibraryFolder(
                        "document:${tree.authority}:${DocumentsContract.getTreeDocumentId(tree)}",
                        destination.label,
                    )
                }.getOrNull()
                else -> null
            },
        )
    }

    internal fun merge(imported: List<LocalLibraryTrack>, completed: List<Download>): Snapshot {
        if (completed.isEmpty()) return Snapshot(imported)

        val groups = mutableListOf<MutableList<Download>>()
        val groupByFile = mutableMapOf<String, MutableList<Download>>()
        for (download in completed) {
            val keys = keys(download.track.reference)
            val group = keys.firstNotNullOfOrNull(groupByFile::get)
                ?: mutableListOf<Download>().also(groups::add)
            group += download
            for (key in keys) groupByFile[key] = group
        }

        val tracks = mutableListOf<LocalLibraryTrack>()
        val taskIds = mutableMapOf<String, Set<String>>()
        val represented = mutableSetOf<String>()
        for (track in imported) {
            val group = keys(track.reference).firstNotNullOfOrNull(groupByFile::get)
            if (group == null) {
                tracks += track
            } else if (represented.add(group.first().taskId)) {
                // 已导入的条目保留引用、文件夹和用户排序身份。
                val downloaded = group.first().track
                tracks += track.copy(
                    audioGrade = track.audioGrade.ifBlank { downloaded.audioGrade },
                    hasLyrics = if (downloaded.hasLyrics == 1) 1 else track.hasLyrics,
                    downloadFolder = downloaded.downloadFolder,
                )
                taskIds[track.recordId] = group.mapTo(mutableSetOf()) { it.taskId }
            }
        }
        for (group in groups) {
            val first = group.first()
            if (!represented.add(first.taskId)) continue
            tracks += first.track
            taskIds[first.track.recordId] = group.mapTo(mutableSetOf()) { it.taskId }
        }
        val ordered = tracks.sortedWith(
            compareBy(String.CASE_INSENSITIVE_ORDER) { track: LocalLibraryTrack -> track.song.name }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.displayName }
        )
        return Snapshot(ordered, taskIds)
    }

    private fun keys(reference: String): List<String> = listOfNotNull(
        DownloadReadAccess.referenceKey(context, reference),
        DownloadReadAccess.physicalKey(context, reference),
    )

    internal fun toDownloadRow(track: LocalLibraryTrack) = LocalMusicMediaRow(
        recordId = track.recordId,
        origin = "download",
        mediaId = null,
        contentUri = track.reference.takeIf(DownloadReadAccess::isContent).orEmpty(),
        filePath = track.reference.takeUnless(DownloadReadAccess::isContent).orEmpty(),
        title = track.song.name,
        artist = track.song.artist,
        album = track.song.album,
        displayName = track.displayName,
        duration = track.song.durationMs,
        size = null,
        mimeType = track.mimeType,
        audioGrade = track.audioGrade,
        hasLyrics = track.hasLyrics,
    )

    private companion object {
        const val DOWNLOAD_RECORD_PREFIX = "download:"
    }
}
