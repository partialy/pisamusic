package cn.partialy.pm.utils

import android.content.ContentValues
import cn.partialy.pm.localmedia.LocalSourceTag
import cn.partialy.pm.localmedia.LocalSourceTagState
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.lyric.LocalLyricFileAccess
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.local.LocalAudioSpecs
import cn.partialy.pm.ui.local.LocalFileStatus
import cn.partialy.pm.ui.local.LocalTrackMetadata
import cn.partialy.pm.utils.localdata.readLocalSongPage
import cn.partialy.pm.utils.localdata.LocalMusicDbOpenHelper
import cn.partialy.pm.utils.localdata.LocalFolderStore
import cn.partialy.pm.utils.localdata.LocalMusicFolder
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class LocalSongImportResult(
    val importedCount: Int,
    val skippedCount: Int,
    val unavailableCount: Int = 0,
)

data class LocalSongScanCandidate(
    val scanKey: String,
    val origin: String,
    val mediaStoreId: Long?,
    val contentUri: String,
    val filePath: String,
    val title: String,
    val artist: String,
    val duration: Long?,
    val size: Long?,
    val mimeType: String,
    val displayName: String,
    val isExisting: Boolean,
    val album: String? = null,
    val folder: LocalMusicFolder? = null,
    val physicalKey: String? = null,
    val filteredOut: Boolean = false,
    val audioGrade: String = "",
    val hasLyrics: Int = -1,
    val sourceTag: LocalSourceTag = LocalSourceTag(),
    val specs: LocalAudioSpecs = LocalAudioSpecs(),
)

data class DownloadLibraryFolder(val key: String, val path: String)

data class LocalLibraryTrack(
    val song: SongInfo,
    val reference: String,
    val folders: List<LocalMusicFolder>,
    val parentPath: String?,
    val mimeType: String,
    val displayName: String,
    val recordId: String = "",
    val audioGrade: String = "",
    val hasLyrics: Int = -1,
    val sourceTag: LocalSourceTag = LocalSourceTag(),
    val downloadFolder: DownloadLibraryFolder? = null,
    val specs: LocalAudioSpecs = LocalAudioSpecs(),
)

@Singleton
class LocalSongStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val localMediaCovers: cn.partialy.pm.localmedia.LocalMediaCoverRepository,
) {
    private val helper = LocalMusicDbOpenHelper.shared(context)
    private val folders = LocalFolderStore(context)
    private val treeScanner = LocalMusicTreeScanner(context)
    private val scannedWrites = Mutex()
    private val changes = MutableStateFlow(0L)
    internal val libraryRevision = changes.asStateFlow()

    private fun notifyLibraryChanged() = changes.update { it + 1 }

    fun syncMediaStore() {
        val rows = queryMediaStoreRows()
        val now = System.currentTimeMillis()
        val seenIds = mutableSetOf<String>()
        val db = helper.writableDatabase
        val warmRefs = mutableListOf<String>()
        db.beginTransaction()
        try {
            rows.forEach { row ->
                val id = mediaRecordId(row.mediaId)
                val existing = findDuplicateLocked(
                    contentUri = row.contentUri,
                    mediaStoreId = row.mediaId,
                    displayName = row.displayName,
                    size = row.size,
                    duration = row.duration,
                )
                val targetId = existing?.id ?: id
                seenIds.add(targetId)
                val createdAt = if (existing == null) now else null
                upsertRowLocked(
                    id = targetId,
                    origin = ORIGIN_MEDIA_STORE,
                    mediaStoreId = row.mediaId,
                    contentUri = row.contentUri,
                    filePath = row.filePath,
                    title = row.title,
                    artist = row.artist,
                    album = row.album,
                    duration = row.duration,
                    size = row.size,
                    mimeType = row.mimeType,
                    displayName = row.displayName,
                    audioGrade = row.audioGrade,
                    hasLyrics = row.hasLyrics,
                    sourceTag = row.sourceTag,
                    specs = row.specs,
                    createdAt = createdAt,
                    updatedAt = now,
                )
                val ref = row.contentUri.ifBlank { row.filePath }
                if (existing == null && ref.isNotBlank()) warmRefs.add(ref)
            }
            markMissingMediaStoreRowsDeletedLocked(seenIds, now)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        warmRefs.forEach { ref -> runCatching { localMediaCovers.warmEmbeddedCoverBlocking(ref) } }
        notifyLibraryChanged()
    }

    fun importSongs(uris: List<Uri>): LocalSongImportResult {
        var imported = 0
        var skipped = 0
        val warmRefs = mutableListOf<String>()
        val now = System.currentTimeMillis()
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            uris.forEach { uri ->
                val meta = readImportMetadata(uri)
                val duplicate = findDuplicateLocked(
                    contentUri = meta.contentUri,
                    mediaStoreId = null,
                    displayName = meta.displayName,
                    size = meta.size,
                    duration = meta.duration,
                )
                if (duplicate != null && !duplicate.isDeleted) {
                    skipped++
                    return@forEach
                }
                val id = duplicate?.id ?: importedRecordId(meta.contentUri)
                upsertRowLocked(
                    id = id,
                    origin = ORIGIN_IMPORTED_URI,
                    mediaStoreId = null,
                    contentUri = meta.contentUri,
                    filePath = "",
                    title = meta.title,
                    artist = meta.artist,
                    album = meta.album,
                    duration = meta.duration,
                    size = meta.size,
                    mimeType = meta.mimeType,
                    displayName = meta.displayName,
                    audioGrade = meta.audioGrade,
                    hasLyrics = meta.hasLyrics,
                    sourceTag = meta.sourceTag,
                    specs = meta.specs,
                    createdAt = if (duplicate == null) now else null,
                    updatedAt = now,
                )
                warmRefs.add(meta.contentUri)
                imported++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        warmRefs.forEach { ref -> runCatching { localMediaCovers.warmEmbeddedCoverBlocking(ref) } }
        if (imported > 0) notifyLibraryChanged()
        return LocalSongImportResult(imported, skipped)
    }

    suspend fun scanMediaStoreSongs(
        filterShortSongs: Boolean,
        onProgress: (LocalMusicScanProgress) -> Unit,
    ): List<LocalSongScanCandidate> {
        val coroutine = currentCoroutineContext()
        val existing = buildIdentityIndex()
        return queryMediaStoreRows(
            checkpoint = { coroutine.ensureActive() },
            filterShortSongs = filterShortSongs,
            onProgress = onProgress,
        )
            .asSequence()
            .map { row ->
                coroutine.ensureActive()
                val candidate = row.toScanCandidate()
                candidate.copy(isExisting = existing.find(candidate)?.deleted == false)
            }
            .distinctBy { it.physicalKey ?: it.playIdentity() }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title.ifBlank { it.displayName } })
            .toList()
    }

    suspend fun scanDocumentTreeSongs(
        treeUri: Uri,
        filterShortSongs: Boolean,
        onProgress: (LocalMusicScanProgress) -> Unit,
    ): List<LocalSongScanCandidate> {
        val candidates = treeScanner.scan(treeUri, null, filterShortSongs, onProgress)
        val existing = buildIdentityIndex()
        return candidates.map { it.copy(isExisting = existing.find(it)?.deleted == false) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title.ifBlank { it.displayName } })
    }

    suspend fun importScannedSongs(
        candidates: List<LocalSongScanCandidate>,
        selected: Set<String>,
    ): LocalSongImportResult = scannedWrites.withLock {
        val coroutine = currentCoroutineContext()
        val wanted = candidates.filter { it.scanKey in selected }
        val granted = context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }.toSet()
        val readable = wanted.mapNotNull {
            coroutine.ensureActive()
            if ((it.folder == null || it.folder.treeUri in granted) && canOpen(it.contentUri)) {
                it.copy(physicalKey = DownloadReadAccess.physicalKey(context, it.contentUri)
                    ?: it.filePath.takeIf(String::isNotBlank)?.let { path -> DownloadReadAccess.physicalKey(context, path) })
            } else null
        }
        if (readable.isEmpty()) return@withLock LocalSongImportResult(0, 0, wanted.size)
        val existing = buildIdentityIndex()
        val warmRefs = mutableListOf<String>()
        val result = transaction { db ->
            val now = System.currentTimeMillis()
            val readableByKey = readable.associateBy { it.scanKey }
            var imported = 0
            var skipped = 0
            candidates.forEach { scanned ->
                coroutine.ensureActive()
                val folder = scanned.folder
                val candidate = readableByKey[scanned.scanKey]
                if (candidate == null) {
                    if (folder != null && !scanned.isExisting && scanned.scanKey !in selected) {
                        folders.exclude(db, folder, scanned.scanKey)
                    }
                    return@forEach
                }
                val duplicate = existing.find(candidate)
                val active = duplicate != null && !isDeleted(db, duplicate.row.recordId)
                val id = duplicate?.row?.recordId ?: candidate.newRecordId()
                if (active) skipped++ else {
                    writeCandidate(candidate, duplicate?.row, id, now)
                    existing.add(candidate, id)
                    imported++
                    val ref = candidate.contentUri.ifBlank { candidate.filePath }
                    if (ref.isNotBlank()) warmRefs.add(ref)
                }
                if (folder != null) folders.associate(db, folder, id, candidate.contentUri, candidate.scanKey)
            }
            coroutine.ensureActive()
            LocalSongImportResult(imported, skipped, wanted.size - readable.size)
        }
        if (warmRefs.isNotEmpty()) {
            warmRefs.forEach { ref ->
                coroutine.ensureActive()
                runCatching { localMediaCovers.warmEmbeddedCoverBlocking(ref) }
            }
        }
        if (result.importedCount > 0) notifyLibraryChanged()
        result
    }

    suspend fun refreshFolder(folder: LocalMusicFolder): LocalSongImportResult = scannedWrites.withLock {
        val candidates = treeScanner.scan(folder.treeUri, folder, false) {}
        val coroutine = currentCoroutineContext()
        for (candidate in candidates) {
            coroutine.ensureActive()
            check(canOpen(candidate.contentUri))
        }
        val existing = buildIdentityIndex()
        val warmRefs = mutableListOf<String>()
        val result = transaction { db ->
            val now = System.currentTimeMillis()
            val seen = candidates.mapTo(hashSetOf()) { it.scanKey }
            val old = folders.tracks(db, folder)
            var added = 0
            candidates.forEach { candidate ->
                coroutine.ensureActive()
                if (folders.isExcluded(db, folder, candidate.scanKey)) return@forEach
                val duplicate = existing.find(candidate)
                if (duplicate != null && isDeleted(db, duplicate.row.recordId)) {
                    val removedByUser = duplicate.row.origin != ORIGIN_FOLDER ||
                        folders.hasOtherFolder(db, duplicate.row.recordId)
                    if (removedByUser) return@forEach
                }
                val id = duplicate?.row?.recordId ?: candidate.newRecordId()
                if (duplicate == null || isDeleted(db, id)) {
                    added++
                    val ref = candidate.contentUri.ifBlank { candidate.filePath }
                    if (ref.isNotBlank()) warmRefs.add(ref)
                }
                writeCandidate(candidate, duplicate?.row, id, now)
                folders.associate(db, folder, id, candidate.contentUri, candidate.scanKey)
            }
            old.filterNot { (_, key) -> key in seen }.forEach { (id, key) ->
                coroutine.ensureActive()
                folders.detach(db, folder, id, key)
                hideOrphanFolderTrack(db, id, now)
            }
            coroutine.ensureActive()
            LocalSongImportResult(added, 0)
        }
        if (warmRefs.isNotEmpty()) {
            warmRefs.forEach { ref ->
                coroutine.ensureActive()
                runCatching { localMediaCovers.warmEmbeddedCoverBlocking(ref) }
            }
        }
        notifyLibraryChanged()
        result
    }

    fun removeFolder(folder: LocalMusicFolder) = transaction { db ->
        val now = System.currentTimeMillis()
        folders.tracks(db, folder).forEach { (id, key) ->
            folders.exclude(db, folder, key)
            folders.detach(db, folder, id, key)
            hideOrphanFolderTrack(db, id, now)
        }
    }.also { notifyLibraryChanged() }

    fun queryLibrary(): List<LocalLibraryTrack> {
        val parents = folders.foldersByTrack()
        return queryRows(refreshTags = false).map { it.toLibraryTrack(parents[it.recordId].orEmpty()) }
    }

    internal fun queryTrackById(recordId: String): LocalLibraryTrack? =
        helper.readableDatabase.query(TABLE, LOCAL_SONG_COLUMNS, "id = ? AND is_deleted = 0",
            arrayOf(recordId), null, null, null, "1").use { cursor ->
            if (cursor.moveToFirst()) cursor.toLocalRow().toLibraryTrack() else null
        }

    internal fun queryTracksByIds(recordIds: Set<String>): Map<String, LocalLibraryTrack> =
        recordIds.chunked(400).flatMap { ids ->
            helper.readableDatabase.query(TABLE, LOCAL_SONG_COLUMNS,
                "is_deleted = 0 AND id IN (" + ids.joinToString(",") { "?" } + ")",
                ids.toTypedArray(), null, null, null).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.toLocalRow().toLibraryTrack()) }
            }
        }.associateBy { it.recordId }

    internal fun queryTrackList(): List<LocalLibraryTrack> =
        queryRows(refreshTags = false).map { it.toLibraryTrack() }

    internal fun queryTracksBySourceTag(source: SongType, songId: String): List<LocalLibraryTrack> =
        helper.readableDatabase.query(TABLE, LOCAL_SONG_COLUMNS,
            "is_deleted = 0 AND pm_source = ? AND pm_source_id = ? AND source_tag_state = ?",
            arrayOf(source.name, songId, LocalSourceTagState.PRESENT.code.toString()), null, null, LIBRARY_ORDER,
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.toLocalRow().toLibraryTrack()) }
        }

    internal fun queryTrackPage(
        limit: Int,
        offset: Int,
        identities: Set<String>,
    ) = readLocalSongPage(limit, offset, identities) { start, count ->
        helper.readableDatabase.query(
            TABLE, LOCAL_SONG_COLUMNS, "is_deleted = 0", null, null, null,
            LIBRARY_ORDER, "$count OFFSET $start",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val row = cursor.toLocalRow()
                    add(row.playIdentity() to row.toLibraryTrack())
                }
            }
        }
    }

    internal fun queryTrackCount(): Int = helper.readableDatabase.query(
        TABLE,
        arrayOf("content_uri", "file_path", "display_name", "size", "duration"),
        "is_deleted = 0", null, null, null, null,
    ).use { cursor ->
        val identities = HashSet<String>()
        while (cursor.moveToNext()) {
            identities.add(cursor.getString(0).orEmpty().ifBlank {
                cursor.getString(1).orEmpty().ifBlank {
                    "${cursor.getString(2).orEmpty()}:${cursor.getNullableLong(3)}:${cursor.getNullableLong(4)}"
                }
            })
        }
        identities.size
    }

    private fun LocalMusicMediaRow.toLibraryTrack(parents: List<LocalMusicFolder> = emptyList()) =
        LocalLibraryTrack(
            song = toSongInfo(loadCover = false),
            reference = resolvePlaybackId(contentUri, filePath, recordId),
            folders = parents,
            parentPath = filePath.takeIf { File(it).isAbsolute }?.let { File(it).parent },
            mimeType = mimeType,
            displayName = displayName,
            recordId = recordId,
            audioGrade = audioGrade,
            hasLyrics = hasLyrics,
            sourceTag = sourceTag,
            specs = specs,
        )

    internal fun withFolders(tracks: List<LocalLibraryTrack>): List<LocalLibraryTrack> =
        tracks.chunked(400).flatMap { chunk ->
            val parents = folders.foldersByTrack(chunk.map { it.recordId })
            chunk.map { it.copy(folders = parents[it.recordId].orEmpty()) }
        }

    fun updateBadgeSnapshots(updates: Map<String, LocalTrackMetadata.BackfillResult>) {
        if (updates.isEmpty()) return
        transaction { db ->
            updates.forEach { (recordId, result) ->
                val values = ContentValues().apply {
                    put("audio_grade", result.gradeName)
                    put("has_lyrics", result.hasLyrics)
                    putAudioSpecs(result.specs)
                }
                db.update(TABLE, values, "id = ?", arrayOf(recordId))
            }
        }
    }

    /** 更新本地曲库中的歌曲元信息并触发库变更通知，驱动列表与歌手/专辑分组自动刷新。 */
    internal fun updateSongMetadata(
        recordId: String,
        reference: String,
        title: String,
        artist: String,
        album: String?,
    ): Boolean {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return false
        val cleanArtist = artist.trim()
        val cleanAlbum = album?.trim().orEmpty()
        val now = System.currentTimeMillis()
        val updated = transaction { db ->
            val values = ContentValues().apply {
                put("title", cleanTitle)
                put("artist", cleanArtist)
                put("album", cleanAlbum)
                put("metadata_edited", 1)
                put("updated_at", now)
            }
            db.update(
                TABLE, values, "id = ? AND is_deleted = 0 AND (content_uri = ? OR file_path = ?)",
                arrayOf(recordId, reference, reference),
            )
        }
        if (updated > 0) notifyLibraryChanged()
        return updated > 0
    }

    private inline fun <T> transaction(block: (SQLiteDatabase) -> T): T {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            return block(db).also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    private fun canOpen(reference: String): Boolean = runCatching {
        DownloadReadAccess.openInput(context, reference).use { }
    }.isSuccess

    private fun isDeleted(db: SQLiteDatabase, id: String): Boolean =
        db.rawQuery("SELECT is_deleted FROM local_songs WHERE id = ?", arrayOf(id))
            .use { !it.moveToFirst() || it.getInt(0) != 0 }

    private fun hideOrphanFolderTrack(db: SQLiteDatabase, id: String, now: Long) {
        if (folders.hasOtherFolder(db, id)) return
        db.update(TABLE, ContentValues().apply {
            put("is_deleted", 1)
            put("updated_at", now)
        }, "id = ? AND origin = ?", arrayOf(id, ORIGIN_FOLDER))
    }

    private fun writeCandidate(candidate: LocalSongScanCandidate, previous: LocalMusicMediaRow?, id: String, now: Long) {
        upsertRowLocked(
            id = id,
            origin = previous?.origin ?: candidate.origin,
            mediaStoreId = previous?.mediaId ?: candidate.mediaStoreId,
            contentUri = previous?.contentUri?.takeIf(String::isNotBlank) ?: candidate.contentUri,
            filePath = previous?.filePath ?: candidate.filePath,
            title = candidate.title,
            artist = candidate.artist,
            album = candidate.album ?: previous?.album,
            duration = candidate.duration ?: previous?.duration,
            size = candidate.size ?: previous?.size,
            mimeType = candidate.mimeType,
            displayName = candidate.displayName,
            audioGrade = candidate.audioGrade.ifBlank { previous?.audioGrade.orEmpty() },
            hasLyrics = if (candidate.hasLyrics >= 0) candidate.hasLyrics else (previous?.hasLyrics ?: -1),
            sourceTag = candidate.sourceTag,
            specs = if (candidate.specs.gradeVersion > 0) candidate.specs else (previous?.specs ?: LocalAudioSpecs()),
            createdAt = if (previous == null) now else null,
            updatedAt = now,
        )
    }

    private fun LocalSongScanCandidate.newRecordId(): String =
        mediaStoreId?.let(::mediaRecordId) ?: importedRecordId(contentUri)

    private suspend fun buildIdentityIndex(): IdentityIndex {
        val coroutine = currentCoroutineContext()
        val index = IdentityIndex()
        helper.readableDatabase.query(TABLE, LOCAL_SONG_COLUMNS, null, null, null, null, "is_deleted ASC")
            .use { cursor ->
                val deleted = cursor.getColumnIndexOrThrow("is_deleted")
                val existing = buildList {
                    while (cursor.moveToNext()) {
                        coroutine.ensureActive()
                        add(IndexedTrack(cursor.toLocalRow(), cursor.getInt(deleted) != 0))
                    }
                }
                existing
            }.forEach { entry ->
                coroutine.ensureActive()
                index.add(entry)
            }
        return index
    }

    private data class IndexedTrack(val row: LocalMusicMediaRow, val deleted: Boolean)

    private inner class IdentityIndex {
        private val references = mutableMapOf<String, IndexedTrack>()
        private val physical = mutableMapOf<String, IndexedTrack>()

        fun add(entry: IndexedTrack) {
            val row = entry.row
            val ref = row.contentUri.ifBlank { row.filePath }
            if (ref.isBlank()) return
            references.putIfAbsent(DownloadReadAccess.referenceKey(context, ref), entry)
            val physicalKey = DownloadReadAccess.physicalKey(context, ref)
                ?: row.filePath.takeIf(String::isNotBlank)?.let { DownloadReadAccess.physicalKey(context, it) }
            physicalKey?.let { physical.putIfAbsent(it, entry) }
        }

        fun add(candidate: LocalSongScanCandidate, id: String) {
            val row = LocalMusicMediaRow(id, candidate.origin, candidate.mediaStoreId, candidate.contentUri,
                candidate.filePath, candidate.title, candidate.artist, candidate.displayName,
                candidate.duration, candidate.size, candidate.album, candidate.mimeType,
                candidate.audioGrade, candidate.hasLyrics)
            val entry = IndexedTrack(row, false)
            references[DownloadReadAccess.referenceKey(context, candidate.contentUri)] = entry
            candidate.physicalKey?.let { physical[it] = entry }
        }

        fun find(candidate: LocalSongScanCandidate): IndexedTrack? {
            val key = DownloadReadAccess.referenceKey(context, candidate.contentUri)
            return references[key] ?: candidate.physicalKey?.let(physical::get)
        }
    }

    fun querySongs(): List<SongInfo> =
        queryRows(includeDeleted = false)
            .distinctBy { it.playIdentity() }
            .map { it.toSongInfo() }

    /** 轻量统计本地已入库且未删除的唯一曲目数，不触发磁盘标签读取。 */
    fun countActiveSongs(): Int =
        queryRows(includeDeleted = false, refreshTags = false).size

    fun queryRows(includeDeleted: Boolean = false, refreshTags: Boolean = true): List<LocalMusicMediaRow> {
        val where = if (includeDeleted) null else "is_deleted = 0"
        val db = helper.readableDatabase
        val rows = mutableListOf<LocalMusicMediaRow>()
        db.query(
            TABLE,
            LOCAL_SONG_COLUMNS,
            where,
            null,
            null,
            null,
            LIBRARY_ORDER,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                rows.add(cursor.toLocalRow())
            }
        }
        if (includeDeleted) return rows
        val uniqueRows = rows.distinctBy { it.playIdentity() }
        return if (refreshTags) refreshMetadata(uniqueRows) else uniqueRows
    }

    /** 只刷新已导入且未删除的记录，不扫描入库或恢复用户移除的歌曲。 */
    private fun refreshMetadata(rows: List<LocalMusicMediaRow>): List<LocalMusicMediaRow> {
        val refreshed = rows.map { row ->
            val metadata = readMetadata(row.contentUri, row.filePath, row.displayName)
            row.copy(
                title = if (row.metadataEdited) row.title else metadata.title ?: row.title,
                artist = if (row.metadataEdited) row.artist else metadata.artist ?: row.artist,
                album = if (row.metadataEdited) row.album else metadata.album ?: row.album,
                duration = row.duration ?: metadata.durationMs,
                sourceTag = metadata.sourceTag.let { fresh ->
                    if (fresh.signature != null && fresh.copy(checkedAt = row.sourceTag.checkedAt) == row.sourceTag) row.sourceTag else fresh
                },
            )
        }
        val changed = rows.zip(refreshed).filter { (before, after) -> before != after }
        if (changed.isNotEmpty()) {
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                changed.forEach { (_, row) ->
                    val tags = ContentValues().apply {
                        put("title", row.title)
                        put("artist", row.artist)
                        put("album", row.album.orEmpty())
                    }
                    db.update(TABLE, tags, "id = ? AND is_deleted = 0 AND metadata_edited = 0", arrayOf(row.recordId))
                    val values = ContentValues().apply {
                        putSourceTag(row.sourceTag)
                        row.duration?.let { put("duration", it) }
                        put("updated_at", System.currentTimeMillis())
                    }
                    db.update(TABLE, values, "id = ? AND is_deleted = 0", arrayOf(row.recordId))
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        val activeIds = helper.readableDatabase.query(
            TABLE, arrayOf("id"), "is_deleted = 0", null, null, null, null,
        ).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
        return refreshed.filter { it.recordId in activeIds }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title.ifBlank { it.displayName } })
    }

    private fun readMetadata(contentUri: String, filePath: String, displayName: String): LocalAudioMetadata {
        val file = filePath.takeIf(String::isNotBlank)?.let(::File)
        val direct = if (file?.canRead() == true) LocalAudioMetadataReader.read(context, file)
            else LocalAudioMetadata()
        if ((direct.isComplete && direct.sourceTag.state != LocalSourceTagState.UNREADABLE) || contentUri.isBlank()) return direct
        return direct.supplementedBy(LocalAudioMetadataReader.read(context, Uri.parse(contentUri), displayName))
    }

    private fun ContentValues.putSourceTag(tag: LocalSourceTag) {
        put("pm_source", tag.source?.name)
        put("pm_source_id", tag.songId)
        put("source_tag_state", tag.state.code)
        put("source_tag_checked_at", tag.checkedAt)
        put("source_tag_signature", tag.signature)
    }

    internal fun saveSourceTag(recordId: String, reference: String, tag: LocalSourceTag): Boolean =
        helper.writableDatabase.update(TABLE, ContentValues().apply { putSourceTag(tag) },
            "id = ? AND is_deleted = 0 AND (content_uri = ? OR (content_uri = '' AND file_path = ?))",
            arrayOf(recordId, reference, reference)) == 1

    fun queryRowsByIds(ids: Set<String>): List<LocalMusicMediaRow> {
        if (ids.isEmpty()) return emptyList()
        return queryRows(includeDeleted = true).filter { it.recordId in ids }
    }

    fun markDeleted(ids: Set<String>) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            ids.forEach { id ->
                val values = ContentValues().apply {
                    put("is_deleted", 1)
                    put("updated_at", now)
                }
                db.update(TABLE, values, "id = ?", arrayOf(id))
                folders.excludeTrack(db, id)
                db.delete("library_sort_items", "account_id='' AND (scope='library' OR scope LIKE 'group:%') AND song_key=?", arrayOf(id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyLibraryChanged()
    }

    private fun queryMediaStoreRows(
        checkpoint: () -> Unit = {},
        filterShortSongs: Boolean = false,
        onProgress: (LocalMusicScanProgress) -> Unit = {},
    ): List<MediaStoreRow> {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DISPLAY_NAME,
        )
        val rows = mutableListOf<MediaStoreRow>()
        var found = 0
        var matchedLyrics = 0
        var filteredShort = 0
        checkNotNull(context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            "${MediaStore.Audio.Media.IS_MUSIC} != 0",
            null,
            "${MediaStore.Audio.Media.TITLE} ASC",
        )).use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            val displayCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val fileDirCache = mutableMapOf<String, Map<String, List<Pair<String, String>>>>()
            while (cursor.moveToNext()) {
                checkpoint()
                val mediaId = cursor.getLong(idCol)
                val contentUri = LocalMusicMediaStore.contentUri(mediaId).toString()
                val displayName = cursor.getString(displayCol).orEmpty()
                val path = cursor.getString(dataCol).orEmpty()
                val mimeType = cursor.getString(mimeCol).orEmpty()
                val metadata = readMetadata(contentUri, path, displayName)
                val duration = cursor.getNullableLong(durationCol) ?: metadata.durationMs
                val filtered = filterShortSongs && !shouldKeepByDuration(duration, true)
                val probeRef = contentUri.ifBlank { path }
                val gradeProfile = if (!filtered && probeRef.isNotBlank()) {
                    LocalTrackMetadata.probeGrade(
                        context = context,
                        reference = probeRef,
                        mimeTypeHint = mimeType,
                        pmQualityHint = metadata.pmQuality,
                        bitrateKbpsHint = metadata.bitrateKbps,
                        sampleRateHint = metadata.sampleRateHz,
                        bitDepthHint = metadata.bitDepth,
                        channelCountHint = metadata.channelCount,
                    )
                } else null
                val audioGrade = gradeProfile?.grade?.name.orEmpty()
                val foundLyric = !filtered && (
                    metadata.hasEmbeddedLyrics ||
                        hasMediaStoreSiblingLyrics(contentUri, path, displayName, fileDirCache)
                    )
                rows.add(
                    MediaStoreRow(
                        mediaId = mediaId,
                        contentUri = contentUri,
                        filePath = path,
                        title = metadata.title ?: cursor.getString(titleCol).orEmpty().ifBlank {
                            displayName.ifBlank { File(path).nameWithoutExtension }
                        },
                        artist = metadata.artist ?: cursor.getString(artistCol).orEmpty(),
                        album = metadata.album ?: cursor.getString(albumCol),
                        duration = duration,
                        size = cursor.getNullableLong(sizeCol),
                        mimeType = mimeType,
                        displayName = displayName,
                        audioGrade = audioGrade,
                        hasLyrics = if (filtered) -1 else if (foundLyric) 1 else 0,
                        sourceTag = metadata.sourceTag,
                        specs = gradeProfile?.specs ?: LocalAudioSpecs(),
                        filteredOut = filtered,
                    ),
                )
                if (filtered) {
                    filteredShort++
                } else {
                    found++
                    if (foundLyric) matchedLyrics++
                }
                val parentPath = path.takeIf(String::isNotBlank)?.let { File(it).parent }
                onProgress(LocalMusicScanProgress(parentPath, found, matchedLyrics, filteredShort))
            }
        }
        return rows
    }

    private fun hasMediaStoreSiblingLyrics(
        contentUri: String,
        filePath: String,
        displayName: String,
        fileDirCache: MutableMap<String, Map<String, List<Pair<String, String>>>>,
    ): Boolean {
        val file = filePath.takeIf(String::isNotBlank)?.let(::File)
        val parent = file?.takeIf { it.isAbsolute }?.parent
        if (!parent.isNullOrBlank()) {
            val base = file.nameWithoutExtension.lowercase(Locale.ROOT)
            if (base.isNotEmpty()) {
                val siblings = fileDirCache.getOrPut(parent) { LocalTrackMetadata.listFileLyricSiblings(parent) }
                if (siblings[base].orEmpty().any { (ext, lyricPath) ->
                        LocalLyricFileAccess.hasValidLyricContent(context, lyricPath, ext)
                    }
                ) return true
            }
        }
        return contentUri.isNotBlank() && displayName.isNotBlank() &&
            LocalLyricFileAccess.hasMediaSiblingLyrics(context, Uri.parse(contentUri), displayName)
    }

    private fun readImportMetadata(uri: Uri): ImportedSongMetadata {
        val contentUri = uri.toString()
        var displayName = ""
        var size: Long? = null
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameCol = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameCol >= 0) displayName = cursor.getString(nameCol).orEmpty()
                if (sizeCol >= 0 && !cursor.isNull(sizeCol)) size = cursor.getLong(sizeCol)
            }
        }

        val mimeType = context.contentResolver.getType(uri).orEmpty()
        val mediaMeta = LocalAudioMetadataReader.read(context, uri, displayName)
        val gradeProfile = LocalTrackMetadata.probeGrade(
            context = context,
            reference = contentUri,
            mimeTypeHint = mimeType,
            pmQualityHint = mediaMeta.pmQuality,
            bitrateKbpsHint = mediaMeta.bitrateKbps,
            sampleRateHint = mediaMeta.sampleRateHz,
            bitDepthHint = mediaMeta.bitDepth,
            channelCountHint = mediaMeta.channelCount,
        )
        val audioGrade = gradeProfile.grade?.name.orEmpty()
        val foundLyric = mediaMeta.hasEmbeddedLyrics ||
            (displayName.isNotBlank() && LocalLyricFileAccess.hasMediaSiblingLyrics(context, uri, displayName))
        return ImportedSongMetadata(
            contentUri = contentUri,
            title = mediaMeta.title ?: displayName.substringBeforeLast('.', displayName),
            artist = mediaMeta.artist.orEmpty(),
            album = mediaMeta.album,
            duration = mediaMeta.durationMs,
            size = size,
            mimeType = mimeType,
            displayName = displayName,
            audioGrade = audioGrade,
            hasLyrics = if (foundLyric) 1 else 0,
            sourceTag = mediaMeta.sourceTag,
            specs = gradeProfile.specs,
        )
    }

    private fun upsertRowLocked(
        id: String,
        origin: String,
        mediaStoreId: Long?,
        contentUri: String,
        filePath: String,
        title: String,
        artist: String,
        album: String?,
        duration: Long?,
        size: Long?,
        mimeType: String,
        displayName: String,
        audioGrade: String? = null,
        hasLyrics: Int? = null,
        sourceTag: LocalSourceTag = LocalSourceTag(),
        specs: LocalAudioSpecs? = null,
        createdAt: Long?,
        updatedAt: Long,
    ) {
        val db = helper.writableDatabase
        val existingMeta = readExistingMetaLocked(id)
        val edited = existingMeta?.editedTags?.takeIf {
            it.reference == contentUri.ifBlank { filePath }
        }
        val resolvedGrade = audioGrade?.takeIf { it.isNotBlank() } ?: existingMeta?.audioGrade.orEmpty()
        val resolvedHasLyrics = when {
            hasLyrics != null && hasLyrics >= 0 -> hasLyrics
            existingMeta != null -> existingMeta.hasLyrics
            else -> -1
        }
        val resolvedSpecs = specs?.takeIf { it.gradeVersion > 0 } ?: existingMeta?.specs ?: LocalAudioSpecs()
        val values = ContentValues().apply {
            put("id", id)
            put("origin", origin)
            if (mediaStoreId != null) put("media_store_id", mediaStoreId) else putNull("media_store_id")
            put("content_uri", contentUri)
            put("file_path", filePath)
            put("title", edited?.title ?: title)
            put("artist", edited?.artist ?: artist)
            put("album", edited?.album ?: album.orEmpty())
            put("metadata_edited", if (edited != null) 1 else 0)
            if (duration != null) put("duration", duration) else putNull("duration")
            if (size != null) put("size", size) else putNull("size")
            put("mime_type", mimeType)
            put("display_name", displayName)
            put("audio_grade", resolvedGrade)
            put("has_lyrics", resolvedHasLyrics)
            putSourceTag(sourceTag)
            putAudioSpecs(resolvedSpecs)
            put("is_deleted", 0)
            put("created_at", createdAt ?: existingMeta?.createdAt ?: updatedAt)
            put("updated_at", updatedAt)
        }
        check(db.insertWithOnConflict(TABLE, null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
    }

    private fun ContentValues.putAudioSpecs(specs: LocalAudioSpecs) {
        put("sample_rate_hz", specs.sampleRateHz)
        put("bit_depth", specs.bitDepth)
        put("bitrate_kbps", specs.bitrateKbps)
        put("channel_count", specs.channelCount)
        put("audio_codec", specs.audioCodec)
        put("pm_quality", specs.pmQuality)
        put("file_status", specs.fileStatus.code)
        put("file_status_checked_at", specs.fileStatusCheckedAt)
        put("grade_version", specs.gradeVersion)
    }

    private data class ExistingRowMeta(
        val createdAt: Long,
        val audioGrade: String,
        val hasLyrics: Int,
        val specs: LocalAudioSpecs,
        val editedTags: EditedTags?,
    )

    private data class EditedTags(val reference: String, val title: String, val artist: String, val album: String)

    private fun readExistingMetaLocked(id: String): ExistingRowMeta? {
        helper.readableDatabase.query(
            TABLE,
            arrayOf(
                "created_at", "audio_grade", "has_lyrics",
                "sample_rate_hz", "bit_depth", "bitrate_kbps", "channel_count",
                "audio_codec", "pm_quality", "file_status", "file_status_checked_at", "grade_version",
                "metadata_edited", "is_deleted", "content_uri", "file_path", "title", "artist", "album",
            ),
            "id = ?",
            arrayOf(id),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return ExistingRowMeta(
                createdAt = cursor.getLong(0),
                audioGrade = cursor.getString(1).orEmpty(),
                hasLyrics = cursor.getInt(2),
                editedTags = if (cursor.getInt(cursor.getColumnIndexOrThrow("metadata_edited")) != 0 &&
                    cursor.getInt(cursor.getColumnIndexOrThrow("is_deleted")) == 0
                ) {
                    EditedTags(
                        cursor.getString(cursor.getColumnIndexOrThrow("content_uri"))
                            .ifBlank { cursor.getString(cursor.getColumnIndexOrThrow("file_path")) },
                        cursor.getString(cursor.getColumnIndexOrThrow("title")),
                        cursor.getString(cursor.getColumnIndexOrThrow("artist")),
                        cursor.getString(cursor.getColumnIndexOrThrow("album")),
                    )
                } else null,
                specs = LocalAudioSpecs(
                    sampleRateHz = cursor.getInt(3),
                    bitDepth = cursor.getInt(4),
                    bitrateKbps = cursor.getInt(5),
                    channelCount = cursor.getInt(6),
                    audioCodec = cursor.getString(7).orEmpty(),
                    pmQuality = cursor.getString(8).orEmpty(),
                    fileStatus = LocalFileStatus.fromCode(cursor.getInt(9)),
                    fileStatusCheckedAt = cursor.getLong(10),
                    gradeVersion = cursor.getInt(11),
                ),
            )
        }
    }

    private fun markMissingMediaStoreRowsDeletedLocked(seenIds: Set<String>, now: Long) {
        val rows = queryRows(includeDeleted = false, refreshTags = false)
            .filter { it.origin == ORIGIN_MEDIA_STORE && it.recordId !in seenIds }
        rows.forEach { row ->
            val values = ContentValues().apply {
                put("is_deleted", 1)
                put("updated_at", now)
            }
            helper.writableDatabase.update(TABLE, values, "id = ?", arrayOf(row.recordId))
        }
    }

    private fun findDuplicateLocked(
        contentUri: String,
        mediaStoreId: Long?,
        displayName: String,
        size: Long?,
        duration: Long?,
    ): DuplicateRow? {
        findByWhere("content_uri = ?", arrayOf(contentUri))?.let { return it }
        if (mediaStoreId != null) {
            findByWhere("media_store_id = ?", arrayOf(mediaStoreId.toString()))?.let { return it }
        }
        if (displayName.isNotBlank() && size != null && duration != null) {
            findByWhere(
                "display_name = ? AND size = ? AND duration = ?",
                arrayOf(displayName, size.toString(), duration.toString()),
            )?.let { return it }
        }
        return null
    }

    private fun findByWhere(where: String, args: Array<String>): DuplicateRow? {
        helper.readableDatabase.query(
            TABLE,
            arrayOf("id", "is_deleted"),
            where,
            args,
            null,
            null,
            "is_deleted ASC, updated_at DESC",
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return DuplicateRow(
                id = cursor.getString(0),
                isDeleted = cursor.getInt(1) == 1,
            )
        }
    }

    private fun LocalMusicMediaRow.toSongInfo(loadCover: Boolean = true): SongInfo {
        val playId = resolvePlaybackId(contentUri, filePath, recordId)
        val coverBytes = if (loadCover) localMediaCovers.readCachedBlocking(SongInfo(playId,SongType.LOCAL,title,artist,"")) else null
        return SongInfo(
            id = playId,
            type = SongType.LOCAL,
            name = title.ifBlank { displayName.ifBlank { File(playId).nameWithoutExtension } },
            artist = artist,
            album = album,
            coverUrl = "",
            embeddedCoverArt = coverBytes,
            duration = duration?.div(1000)?.toInt(),
            durationMs = duration,
        )
    }

    private fun Cursor.toLocalRow(): LocalMusicMediaRow {
        val mediaId = getNullableLong(getColumnIndexOrThrow("media_store_id"))
        return LocalMusicMediaRow(
            recordId = getString(getColumnIndexOrThrow("id")),
            origin = getString(getColumnIndexOrThrow("origin")),
            mediaId = mediaId,
            contentUri = getString(getColumnIndexOrThrow("content_uri")).orEmpty(),
            filePath = getString(getColumnIndexOrThrow("file_path")).orEmpty(),
            title = getString(getColumnIndexOrThrow("title")).orEmpty(),
            artist = getString(getColumnIndexOrThrow("artist")).orEmpty(),
            album = getString(getColumnIndexOrThrow("album"))?.takeIf(String::isNotBlank),
            displayName = getString(getColumnIndexOrThrow("display_name")).orEmpty(),
            duration = getNullableLong(getColumnIndexOrThrow("duration")),
            size = getNullableLong(getColumnIndexOrThrow("size")),
            mimeType = getString(getColumnIndexOrThrow("mime_type")).orEmpty(),
            audioGrade = getString(getColumnIndexOrThrow("audio_grade")).orEmpty(),
            hasLyrics = getInt(getColumnIndexOrThrow("has_lyrics")),
            metadataEdited = getInt(getColumnIndexOrThrow("metadata_edited")) != 0,
            sourceTag = LocalSourceTag(
                LocalSourceTagState.fromCode(getInt(getColumnIndexOrThrow("source_tag_state"))),
                getString(getColumnIndexOrThrow("pm_source"))?.let { name -> SongType.entries.firstOrNull { it.name == name } },
                getString(getColumnIndexOrThrow("pm_source_id")),
                getLong(getColumnIndexOrThrow("source_tag_checked_at")),
                getString(getColumnIndexOrThrow("source_tag_signature")),
            ),
            specs = LocalAudioSpecs(
                sampleRateHz = getInt(getColumnIndexOrThrow("sample_rate_hz")),
                bitDepth = getInt(getColumnIndexOrThrow("bit_depth")),
                bitrateKbps = getInt(getColumnIndexOrThrow("bitrate_kbps")),
                channelCount = getInt(getColumnIndexOrThrow("channel_count")),
                audioCodec = getString(getColumnIndexOrThrow("audio_codec")).orEmpty(),
                pmQuality = getString(getColumnIndexOrThrow("pm_quality")).orEmpty(),
                fileStatus = LocalFileStatus.fromCode(getInt(getColumnIndexOrThrow("file_status"))),
                fileStatusCheckedAt = getLong(getColumnIndexOrThrow("file_status_checked_at")),
                gradeVersion = getInt(getColumnIndexOrThrow("grade_version")),
            ),
        )
    }

    private fun LocalMusicMediaRow.playIdentity(): String =
        contentUri.ifBlank { filePath.ifBlank { "${displayName}:${size}:${duration}" } }

    private fun LocalSongScanCandidate.playIdentity(): String =
        contentUri.ifBlank { filePath.ifBlank { "${displayName}:${size}:${duration}" } }

    private fun MediaStoreRow.toScanCandidate(): LocalSongScanCandidate {
        return LocalSongScanCandidate(
            scanKey = "media_store:$mediaId",
            origin = ORIGIN_MEDIA_STORE,
            mediaStoreId = mediaId,
            contentUri = contentUri,
            filePath = filePath,
            title = title,
            artist = artist,
            duration = duration,
            size = size,
            mimeType = mimeType,
            displayName = displayName,
            isExisting = false,
            album = album,
            physicalKey = DownloadReadAccess.physicalKey(context, contentUri)
                ?: filePath.takeIf(String::isNotBlank)?.let { DownloadReadAccess.physicalKey(context, it) },
            filteredOut = filteredOut,
            audioGrade = audioGrade,
            hasLyrics = hasLyrics,
            sourceTag = sourceTag,
            specs = specs,
        )
    }

    private fun shouldKeepByDuration(duration: Long?, filterShortSongs: Boolean): Boolean {
        if (!filterShortSongs || duration == null) return true
        return duration >= MIN_SCAN_DURATION_MS
    }

    private fun Cursor.getNullableLong(column: Int): Long? =
        if (isNull(column)) null else getLong(column)

    private fun mediaRecordId(mediaId: Long): String = "media_store:$mediaId"

    private fun importedRecordId(contentUri: String): String =
        "imported_uri:${sha256(contentUri)}"

    private fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private data class MediaStoreRow(
        val mediaId: Long,
        val contentUri: String,
        val filePath: String,
        val title: String,
        val artist: String,
        val album: String?,
        val duration: Long?,
        val size: Long?,
        val mimeType: String,
        val displayName: String,
        val audioGrade: String = "",
        val hasLyrics: Int = -1,
        val sourceTag: LocalSourceTag = LocalSourceTag(),
        val specs: LocalAudioSpecs = LocalAudioSpecs(),
        val filteredOut: Boolean = false,
    )

    private data class ImportedSongMetadata(
        val contentUri: String,
        val title: String,
        val artist: String,
        val album: String?,
        val duration: Long?,
        val size: Long?,
        val mimeType: String,
        val displayName: String,
        val audioGrade: String = "",
        val hasLyrics: Int = -1,
        val sourceTag: LocalSourceTag = LocalSourceTag(),
        val specs: LocalAudioSpecs = LocalAudioSpecs(),
    )

    private data class DuplicateRow(
        val id: String,
        val isDeleted: Boolean,
    )

    companion object {
        const val ORIGIN_MEDIA_STORE = "media_store"
        const val ORIGIN_IMPORTED_URI = "imported_uri"
        const val ORIGIN_FOLDER = "folder"
        private const val MIN_SCAN_DURATION_MS = 60_000L
        private const val TABLE = "local_songs"
        private const val LIBRARY_ORDER = "title COLLATE NOCASE ASC, display_name COLLATE NOCASE ASC, rowid ASC"

        internal fun resolvePlaybackId(
            contentUri: String,
            filePath: String,
            recordId: String,
        ): String = when {
            contentUri.isNotBlank() -> contentUri
            filePath.isNotBlank() -> filePath
            else -> recordId
        }

        private val LOCAL_SONG_COLUMNS = arrayOf(
            "id",
            "origin",
            "media_store_id",
            "content_uri",
            "file_path",
            "title",
            "artist",
            "album",
            "metadata_edited",
            "duration",
            "size",
            "mime_type",
            "display_name",
            "audio_grade",
            "has_lyrics",
            "pm_source", "pm_source_id", "source_tag_state", "source_tag_checked_at", "source_tag_signature",
            "sample_rate_hz", "bit_depth", "bitrate_kbps", "channel_count",
            "audio_codec", "pm_quality", "file_status", "file_status_checked_at", "grade_version",
            "is_deleted",
            "created_at",
            "updated_at",
        )
    }
}
