package cn.partialy.pm.ui.local

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import cn.partialy.pm.download.storage.DownloadArtifactKind
import cn.partialy.pm.download.storage.DownloadDestination
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.download.storage.DownloadReferenceLeases
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadedMusicCatalog
import cn.partialy.pm.download.task.UriRepairJournal
import cn.partialy.pm.librarysort.LibrarySort
import cn.partialy.pm.librarysort.LibrarySortMode
import cn.partialy.pm.librarysort.LibrarySortStore
import cn.partialy.pm.librarysort.SortScope
import cn.partialy.pm.localmedia.LocalFileSignature
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import cn.partialy.pm.localmedia.LocalSourceTag
import cn.partialy.pm.localmedia.LocalSourceTagState
import cn.partialy.pm.lyric.LocalLyricFileAccess
import cn.partialy.pm.lyric.LocalLyricMatchRepository
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.download.DownloadTaskFileReader
import cn.partialy.pm.ui.widget.SongListPaging
import cn.partialy.pm.utils.DownloadLibraryFolder
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import cn.partialy.pm.utils.LocalMusicMediaRow
import cn.partialy.pm.utils.LocalSongStore
import cn.partialy.pm.utils.localdata.LocalMusicDbOpenHelper
import cn.partialy.pm.utils.localdata.LocalSongPage
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class LocalMusicLibrarySource @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloads: DownloadedMusicCatalog,
    private val localSongs: LocalSongStore,
    private val mediaIndex: LocalMediaIndexDbStore,
    private val lyricMatches: LocalLyricMatchRepository,
) {
    private val helper = LocalMusicDbOpenHelper.shared(context)

    @Volatile
    private var lastDownloadsSnapshot: List<Download>? = null
    private val firstPageLock = Mutex()
    @Volatile private var firstPage: FirstPage? = null
    private val physicalKeyCache = ConcurrentHashMap<String, String>()

    private data class CachedDownloadRow(
        val taskId: String,
        val reference: String,
        val fileSignature: String,
        val title: String,
        val artist: String,
        val album: String?,
        val durationMs: Long?,
        val mimeType: String,
        val displayName: String,
        val audioGrade: String,
        val hasLyrics: Int,
        val pmSource: String?,
        val pmSourceId: String?,
        val sourceTagState: Int,
        val specs: LocalAudioSpecs = LocalAudioSpecs(),
    )

    internal fun currentDownloadsSnapshot(): List<Download>? = lastDownloadsSnapshot

    internal data class Download(val taskId: String, val track: LocalLibraryTrack, val fileSignature: String? = null)

    internal data class Snapshot(
        val tracks: List<LocalLibraryTrack>,
        val taskIds: Map<String, Set<String>> = emptyMap(),
    )

    internal val completedChanges = downloads.completedChanges

    internal data class FirstPage(
        val tracks: LocalSongPage<LocalLibraryTrack>,
        val completed: List<Download>,
        val matchedKeys: Set<String>,
        val sort: LibrarySort,
        val total: Int,
        val libraryRevision: Long,
        val completedTaskSignature: List<Pair<String, String?>>,
        val lyricVersions: Map<String, Long>,
    )

    internal fun preparedFirstPage(): FirstPage? {
        val currentSig = downloads.currentCompletedSignature() ?: return null
        return firstPage?.takeIf {
            it.libraryRevision == localSongs.libraryRevision.value &&
                it.completedTaskSignature == currentSig &&
                it.lyricVersions == lyricMatches.versions.value
        }
    }

    internal fun recordPreparedFirstPage(
        tracks: LocalSongPage<LocalLibraryTrack>,
        completed: List<Download>,
        matchedKeys: Set<String>,
        sort: LibrarySort,
        total: Int,
        libraryRevision: Long = localSongs.libraryRevision.value,
        completedTaskSignature: List<Pair<String, String?>>? = downloads.currentCompletedSignature(),
        lyricVersions: Map<String, Long> = lyricMatches.versions.value,
    ) {
        val sig = completedTaskSignature ?: return
        if (libraryRevision != localSongs.libraryRevision.value ||
            sig != downloads.currentCompletedSignature() ||
            lyricVersions != lyricMatches.versions.value
        ) {
            return
        }
        firstPage = FirstPage(
            tracks = tracks,
            completed = completed,
            matchedKeys = matchedKeys,
            sort = sort,
            total = total,
            libraryRevision = libraryRevision,
            completedTaskSignature = sig,
            lyricVersions = lyricVersions,
        )
    }

    internal fun invalidatePreparedFirstPage() {
        firstPage = null
        physicalKeyCache.clear()
    }

    internal fun invalidateEditedMetadata() {
        lastDownloadsSnapshot = null
        invalidatePreparedFirstPage()
    }

    /** 在「我的」已显示时准备一页索引数据，入场期间不进行列表换页。 */
    internal suspend fun prepareFirstPage() = firstPageLock.withLock {
        val sort = LibrarySortStore(context).read(SortScope.library(null))
        if (preparedFirstPage()?.sort == sort) return@withLock
        val revision = localSongs.libraryRevision.value
        val lyricVersions = lyricMatches.versions.value
        val initialSig = downloads.currentCompletedSignature()
        val completed = readDownloadPreview()
        val sig = downloads.currentCompletedSignature() ?: return@withLock
        if (initialSig != null && initialSig != sig) return@withLock
        val size = SongListPaging.PAGE_SIZE
        val (page, total) = if (completed.isEmpty() && sort.mode == LibrarySortMode.DEFAULT) {
            localSongs.queryTrackPage(size, 0, emptySet()) to localSongs.queryTrackCount()
        } else {
            val tracks = merge(localSongs.queryTrackList(), completed).tracks
            val ordered = sort.order(tracks, { it.recordId }, { it.song.name }, { it.song.artist })
            LocalSongPage(ordered.take(size), size.takeIf { it < ordered.size }, emptySet()) to ordered.size
        }
        val matched = lyricMatches.matchedKeys(page.items.map {
            LocalMediaIndexDbStore.mediaKey(it.song.type, it.song.id)
        })
        if (revision == localSongs.libraryRevision.value && sig == downloads.currentCompletedSignature() &&
            lyricVersions == lyricMatches.versions.value
        ) {
            firstPage = FirstPage(page, completed, matched, sort, total, revision, sig, lyricVersions)
        }
    }

    /** 首屏可用上次核验的元数据，文件探测统一由入场后的刷新负责。 */
    internal suspend fun readDownloadPreview(): List<Download> {
        lastDownloadsSnapshot?.let { return it }
        val cached = readDownloadCacheMap(taskIds = null)
        if (cached.isEmpty()) return emptyList()
        val blockedKeys = UriRepairJournal.unresolvedReferenceKeys(context) ?: return emptyList()
        return downloads.completedTasks().sortedBy { it.createdAt }.mapNotNull { task ->
            val row = cached[task.id]?.takeIf { it.reference == task.finalReference } ?: return@mapNotNull null
            if (blockedKeys.isNotEmpty() && keys(row.reference, row.fileSignature).any { it in blockedKeys }) {
                return@mapNotNull null
            }
            cachedDownload(task, row).withLocalMetadata(task)
        }
    }

    internal suspend fun readDownloads(): List<Download> = readDownloads(taskIds = null)

    private suspend fun readDownloads(taskIds: Set<String>?): List<Download> {
        val tasks = downloads.completedTasks(taskIds).sortedBy { it.createdAt }
        val cachedMap = readDownloadCacheMap(taskIds)
        val result = ArrayList<Download>(tasks.size)
        val toUpsert = mutableListOf<CachedDownloadRow>()
        val changedCoverRefs = mutableSetOf<String>()
        for (task in tasks) {
            currentCoroutineContext().ensureActive()
            val reference = task.finalReference ?: continue
            val currentSignature = LocalFileSignature.reference(context, reference)
            val cached = cachedMap[task.id]
            if (cached != null &&
                cached.reference == reference &&
                !currentSignature.isNullOrBlank() &&
                cached.fileSignature == currentSignature &&
                cached.specs.gradeVersion >= LocalAudioSpecs.CURRENT_GRADE_VERSION
            ) {
                result.add(cachedDownload(task, cached))
                continue
            }

            val probed = readDownload(task) ?: continue
            val validatedSignature = LocalFileSignature.reference(context, reference)
            if (currentSignature != validatedSignature) continue
            if (cached != null && cached.fileSignature != validatedSignature) {
                changedCoverRefs.add(reference)
                physicalKeyCache.remove(reference)
            }
            result.add(Download(task.id, probed, validatedSignature))
            if (!validatedSignature.isNullOrBlank()) {
                toUpsert.add(
                    CachedDownloadRow(
                        taskId = task.id,
                        reference = reference,
                        fileSignature = validatedSignature,
                        title = probed.song.name,
                        artist = probed.song.artist,
                        album = probed.song.album,
                        durationMs = probed.song.durationMs,
                        mimeType = probed.mimeType,
                        displayName = probed.displayName,
                        audioGrade = probed.audioGrade,
                        hasLyrics = probed.hasLyrics,
                        pmSource = probed.sourceTag.source?.name,
                        pmSourceId = probed.sourceTag.songId,
                        sourceTagState = probed.sourceTag.state.code,
                        specs = probed.specs,
                    ),
                )
            }
        }
        val currentTasks = downloads.completedTasks(taskIds).associateBy { it.id }
        val blockedKeys = UriRepairJournal.unresolvedReferenceKeys(context) ?: return emptyList()
        val current = result.mapNotNull { item ->
            val task = currentTasks[item.taskId]?.takeIf { it.finalReference == item.track.reference }
                ?: return@mapNotNull null
            if (blockedKeys.isNotEmpty() && keys(item.track.reference, item.fileSignature).any { it in blockedKeys }) {
                return@mapNotNull null
            }
            item.withLocalMetadata(task)
        }
        if (changedCoverRefs.isNotEmpty()) {
            LocalMediaCoverRepository.from(context).invalidateReferences(changedCoverRefs)
        }
        if (toUpsert.isNotEmpty() || taskIds == null) {
            val validIds = current.mapTo(hashSetOf()) { it.taskId }
            persistDownloadCache(toUpsert.filter { it.taskId in validIds }, currentTasks.keys.takeIf { taskIds == null })
        }
        if (taskIds == null) {
            lastDownloadsSnapshot = current
            val existingPage = firstPage
            if (existingPage != null) {
                if (existingPage.completed == current) {
                    val sig = downloads.currentCompletedSignature()
                    if (sig != null) {
                        firstPage = existingPage.copy(completed = current, completedTaskSignature = sig)
                    }
                } else {
                    firstPage = null
                    physicalKeyCache.clear()
                }
            }
        }
        return current
    }

    private fun Download.withLocalMetadata(task: DownloadTask): Download =
        copy(track = track.copy(song = task.localDisplaySong(track.song)))

    private fun cachedDownload(task: DownloadTask, row: CachedDownloadRow): Download {
        val song = DownloadTaskFileReader.recordedSong(task).copy(
            name = row.title.ifBlank { task.title },
            artist = row.artist,
            album = row.album,
            durationMs = row.durationMs ?: task.durationMs,
        )
        val track = downloadTrack(task, song, row.displayName.ifBlank { null }).copy(
            mimeType = row.mimeType.ifBlank { task.finalArtifact?.mimeType.orEmpty() },
            audioGrade = row.audioGrade,
            hasLyrics = row.hasLyrics,
            sourceTag = LocalSourceTag(
                state = LocalSourceTagState.fromCode(row.sourceTagState),
                source = row.pmSource?.let { runCatching { SongType.valueOf(it) }.getOrNull() },
                songId = row.pmSourceId,
                signature = row.fileSignature,
            ),
            specs = row.specs,
        )
        return Download(task.id, track, row.fileSignature)
    }

    private fun readDownloadCacheMap(taskIds: Set<String>?): Map<String, CachedDownloadRow> {
        if (taskIds != null && taskIds.isEmpty()) return emptyMap()
        val selection = taskIds?.joinToString(",", "task_id IN (", ")") { "?" }
        val args = taskIds?.toTypedArray()
        return runCatching {
            helper.readableDatabase.query(
                "download_library_cache",
                arrayOf(
                    "task_id", "reference", "file_signature", "title", "artist", "album",
                    "duration_ms", "mime_type", "display_name", "audio_grade", "has_lyrics",
                    "pm_source", "pm_source_id", "source_tag_state",
                    "sample_rate_hz", "bit_depth", "bitrate_kbps", "channel_count",
                    "audio_codec", "pm_quality", "file_status", "file_status_checked_at", "grade_version",
                ),
                selection,
                args,
                null,
                null,
                null,
            ).use { cursor ->
                val map = HashMap<String, CachedDownloadRow>(cursor.count)
                while (cursor.moveToNext()) {
                    val row = CachedDownloadRow(
                        taskId = cursor.getString(0),
                        reference = cursor.getString(1),
                        fileSignature = cursor.getString(2),
                        title = cursor.getString(3).orEmpty(),
                        artist = cursor.getString(4).orEmpty(),
                        album = if (cursor.isNull(5)) null else cursor.getString(5),
                        durationMs = if (cursor.isNull(6)) null else cursor.getLong(6),
                        mimeType = cursor.getString(7).orEmpty(),
                        displayName = cursor.getString(8).orEmpty(),
                        audioGrade = cursor.getString(9).orEmpty(),
                        hasLyrics = cursor.getInt(10),
                        pmSource = if (cursor.isNull(11)) null else cursor.getString(11),
                        pmSourceId = if (cursor.isNull(12)) null else cursor.getString(12),
                        sourceTagState = cursor.getInt(13),
                        specs = LocalAudioSpecs(
                            sampleRateHz = cursor.getInt(14),
                            bitDepth = cursor.getInt(15),
                            bitrateKbps = cursor.getInt(16),
                            channelCount = cursor.getInt(17),
                            audioCodec = cursor.getString(18).orEmpty(),
                            pmQuality = cursor.getString(19).orEmpty(),
                            fileStatus = LocalFileStatus.fromCode(cursor.getInt(20)),
                            fileStatusCheckedAt = cursor.getLong(21),
                            gradeVersion = cursor.getInt(22),
                        ),
                    )
                    map[row.taskId] = row
                }
                map
            }
        }.getOrDefault(emptyMap())
    }

    private fun persistDownloadCache(rows: List<CachedDownloadRow>, keepOnlyIds: Set<String>?) {
        runCatching {
            val db = helper.writableDatabase
            val now = System.currentTimeMillis()
            db.beginTransaction()
            try {
                for (row in rows) {
                    val values = ContentValues().apply {
                        put("task_id", row.taskId)
                        put("reference", row.reference)
                        put("file_signature", row.fileSignature)
                        put("title", row.title)
                        put("artist", row.artist)
                        put("album", row.album)
                        put("duration_ms", row.durationMs)
                        put("mime_type", row.mimeType)
                        put("display_name", row.displayName)
                        put("audio_grade", row.audioGrade)
                        put("has_lyrics", row.hasLyrics)
                        put("pm_source", row.pmSource)
                        put("pm_source_id", row.pmSourceId)
                        put("source_tag_state", row.sourceTagState)
                        put("sample_rate_hz", row.specs.sampleRateHz)
                        put("bit_depth", row.specs.bitDepth)
                        put("bitrate_kbps", row.specs.bitrateKbps)
                        put("channel_count", row.specs.channelCount)
                        put("audio_codec", row.specs.audioCodec)
                        put("pm_quality", row.specs.pmQuality)
                        put("file_status", row.specs.fileStatus.code)
                        put("file_status_checked_at", row.specs.fileStatusCheckedAt)
                        put("grade_version", row.specs.gradeVersion)
                        put("updated_at", now)
                    }
                    db.insertWithOnConflict("download_library_cache", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }
                if (keepOnlyIds != null) {
                    if (keepOnlyIds.isEmpty()) {
                        db.delete("download_library_cache", null, null)
                    } else {
                        val existingIds = db.query(
                            "download_library_cache",
                            arrayOf("task_id"),
                            null,
                            null,
                            null,
                            null,
                            null,
                        ).use { c ->
                            buildList { while (c.moveToNext()) add(c.getString(0)) }
                        }
                        for (staleId in existingIds) {
                            if (staleId !in keepOnlyIds) {
                                db.delete("download_library_cache", "task_id = ?", arrayOf(staleId))
                            }
                        }
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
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
        else downloads.completedTasks(taskIds).map { task ->
            downloadTrack(task, task.localDisplaySong(DownloadTaskFileReader.recordedSong(task)))
        }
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
            val file = DownloadTaskFileReader.readOriginal(context, task, withCover = false)
            if (!file.readable) return null
            val track = downloadTrack(task, file.song, file.displayName)
            val meta = file.metadata
            val grade = LocalTrackMetadata.probeGrade(
                context = context,
                reference = reference,
                mimeTypeHint = track.mimeType,
                pmQualityHint = meta?.pmQuality?.ifBlank {
                    cn.partialy.pm.utils.AudioQualityTag.fromDownloadQualityKey(task.actualDownloadQualityKey ?: task.qualityKey).orEmpty()
                } ?: cn.partialy.pm.utils.AudioQualityTag.fromDownloadQualityKey(task.actualDownloadQualityKey ?: task.qualityKey).orEmpty(),
                bitrateKbpsHint = meta?.bitrateKbps ?: 0,
                sampleRateHint = meta?.sampleRateHz ?: 0,
                bitDepthHint = meta?.bitDepth ?: 0,
                channelCountHint = meta?.channelCount ?: 0,
            )
            if (!grade.readable) return null
            val hasLyrics = meta?.hasEmbeddedLyrics == true ||
                LocalLyricFileAccess.hasDownloadLyrics(context, task, reference) ||
                mediaIndex.getWordLyricIndex(file.song)?.let { lyric ->
                    (lyric.source.startsWith("download_") || lyric.source.startsWith("repair_")) &&
                        LyricParser.parseBest(lyric.lyric, source = lyric.source).hasWordTiming
                } == true
            if (!downloads.isCurrentFile(task.id, reference)) return null
            val resolvedSourceTag = meta?.sourceTag?.takeIf { it.state == LocalSourceTagState.PRESENT }
                ?.copy(checkedAt = 0)
                ?: if (task.source != SongType.LOCAL && task.songId.isNotBlank()) {
                    LocalSourceTag(LocalSourceTagState.PRESENT, task.source, task.songId)
                } else {
                    meta?.sourceTag?.copy(checkedAt = 0) ?: LocalSourceTag()
                }
            return track.copy(
                audioGrade = grade.grade?.name.orEmpty(),
                hasLyrics = if (hasLyrics) 1 else 0,
                sourceTag = resolvedSourceTag,
                specs = grade.specs,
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
            val keys = keys(download.track.reference, download.fileSignature)
            val group = keys.firstNotNullOfOrNull(groupByFile::get)
                ?: mutableListOf<Download>().also(groups::add)
            group += download
            for (key in keys) groupByFile[key] = group
        }

        val tracks = mutableListOf<LocalLibraryTrack>()
        val taskIds = mutableMapOf<String, Set<String>>()
        val represented = mutableSetOf<String>()
        val hasInodeKeys = groupByFile.keys.any { it.startsWith("inode:") }
        for (track in imported) {
            val refKey = DownloadReadAccess.referenceKey(context, track.reference)
            var group = groupByFile[refKey]
            if (group == null && hasInodeKeys && represented.size < groups.size) {
                val inodeKey = physicalKeyCache.getOrPut(track.reference) {
                    DownloadReadAccess.physicalKey(context, track.reference).orEmpty()
                }
                if (inodeKey.isNotEmpty()) {
                    group = groupByFile[inodeKey]
                }
            }
            if (group == null) {
                tracks += track
            } else if (represented.add(group.first().taskId)) {
                // 已导入的条目保留引用、文件夹和用户排序身份。
                val downloaded = group.first().track
                tracks += track.copy(
                    audioGrade = track.audioGrade.ifBlank { downloaded.audioGrade },
                    hasLyrics = if (downloaded.hasLyrics == 1) 1 else track.hasLyrics,
                    sourceTag = if (track.sourceTag.source != null) track.sourceTag else downloaded.sourceTag,
                    specs = if (track.specs.gradeVersion >= downloaded.specs.gradeVersion) track.specs else downloaded.specs,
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

    private fun keys(reference: String, signature: String? = null): List<String> = listOfNotNull(
        DownloadReadAccess.referenceKey(context, reference),
        signature?.let { "inode:${it.substringBefore(':')}:${it.substringAfter(':').substringBefore(':')}" }
            ?: DownloadReadAccess.physicalKey(context, reference),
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
        sourceTag = track.sourceTag,
        specs = track.specs,
    )

    internal companion object {
        internal const val DOWNLOAD_RECORD_PREFIX = "download:"
    }
}
