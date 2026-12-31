package cn.partialy.pm.utils

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.lyric.LocalLyricFileAccess
import cn.partialy.pm.ui.local.LocalTrackMetadata
import cn.partialy.pm.utils.localdata.LocalMusicFolder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale

internal object LocalMusicTreeAccess {
    fun picker(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
    )

    fun persistRead(context: Context, result: Intent): Uri {
        val uri = result.data ?: throw SecurityException()
        if (!DocumentsContract.isTreeUri(uri)) throw SecurityException()
        if (!hasRead(context, uri)) {
            val read = result.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
            if (read == 0) throw SecurityException()
            context.contentResolver.takePersistableUriPermission(uri, read)
        }
        if (!hasRead(context, uri)) throw SecurityException()
        return uri
    }

    fun hasRead(context: Context, tree: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }
}

internal class LocalMusicTreeLimitException : IllegalStateException()

data class LocalMusicScanProgress(
    val folder: String?,
    val found: Int,
    val matchedLyrics: Int = 0,
    val filteredShort: Int = 0,
)

internal class LocalMusicTreeScanner(private val context: Context) {
    private val resolver get() = context.contentResolver

    suspend fun scan(
        tree: Uri,
        folder: LocalMusicFolder?,
        filterShort: Boolean,
        onProgress: (LocalMusicScanProgress) -> Unit,
    ): List<LocalSongScanCandidate> {
        if (!LocalMusicTreeAccess.hasRead(context, tree)) throw SecurityException()
        val root = folder ?: readRoot(tree)
        val pending = ArrayDeque<LocalMusicFolder>().apply { add(root) }
        val visited = hashSetOf(root.documentId)
        val refs = hashSetOf<String>()
        val physical = hashSetOf<String>()
        val candidates = mutableListOf<LocalSongScanCandidate>()
        var files = 0
        var found = 0
        var matchedLyrics = 0
        var filteredShort = 0
        while (pending.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val parent = pending.removeFirst()
            val children = query(
                DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent.documentId), COLUMNS,
            ) { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        if (size >= MAX_FILES + MAX_DIRECTORIES) throw LocalMusicTreeLimitException()
                        if (!cursor.isNull(0) && !cursor.isNull(1)) add(cursor.toDocument())
                    }
                }
            }
            val lyricSiblings = mutableMapOf<String, MutableList<Pair<String, String>>>()
            for (child in children) {
                if (child.name.isBlank() || child.name.startsWith('.') ||
                    child.mime == Document.MIME_TYPE_DIR ||
                    child.flags and Document.FLAG_VIRTUAL_DOCUMENT != 0
                ) continue
                val ext = child.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (!LocalLyricFileAccess.isLyricExtension(ext)) continue
                val base = child.name.substringBeforeLast('.', "").lowercase(Locale.ROOT)
                if (base.isNotEmpty()) {
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, child.id).toString()
                    lyricSiblings.getOrPut(base) { mutableListOf() }.add(ext to docUri)
                }
            }
            for (child in children) {
                currentCoroutineContext().ensureActive()
                if (child.name.isBlank() || child.name.startsWith('.') ||
                    child.flags and Document.FLAG_VIRTUAL_DOCUMENT != 0
                ) continue
                if (child.mime == Document.MIME_TYPE_DIR) {
                    if (folder == null && visited.add(child.id)) {
                        if (visited.size > MAX_DIRECTORIES) throw LocalMusicTreeLimitException()
                        pending.add(LocalMusicFolder(tree, child.id, child.name, "${parent.path}/${child.name}"))
                    }
                    continue
                }
                if (++files > MAX_FILES) throw LocalMusicTreeLimitException()
                if (!isAudio(child)) continue
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, child.id)
                val reference = uri.toString()
                val key = DownloadReadAccess.referenceKey(context, reference)
                if (!refs.add(key)) continue
                val audio = LocalAudioMetadataReader.read(context, uri, child.name)
                val filtered = filterShort && audio.durationMs?.let { it < 60_000L } == true
                val inode = DownloadReadAccess.physicalKey(context, reference)
                if (inode != null && !physical.add(inode)) continue
                val gradeProfile = if (filtered) null else {
                    LocalTrackMetadata.probeGrade(
                        context = context,
                        reference = reference,
                        mimeTypeHint = child.mime,
                        pmQualityHint = audio.pmQuality,
                        bitrateKbpsHint = audio.bitrateKbps,
                        sampleRateHint = audio.sampleRateHz,
                        bitDepthHint = audio.bitDepth,
                        channelCountHint = audio.channelCount,
                    )
                }
                val gradeName = gradeProfile?.grade?.name.orEmpty()
                val hasLyrics = if (filtered) -1 else {
                    val base = child.name.substringBeforeLast('.', "").lowercase(Locale.ROOT)
                    val foundLyric = audio.hasEmbeddedLyrics || lyricSiblings[base].orEmpty().any { (ext, lyricUri) ->
                        LocalLyricFileAccess.hasValidLyricContent(context, lyricUri, ext)
                    }
                    if (foundLyric) 1 else 0
                }
                candidates.add(LocalSongScanCandidate(
                    scanKey = key, origin = LocalSongStore.ORIGIN_FOLDER, mediaStoreId = null,
                    contentUri = reference, filePath = "",
                    title = audio.title ?: child.name.substringBeforeLast('.'),
                    artist = audio.artist.orEmpty(), duration = audio.durationMs,
                    size = child.size, mimeType = child.mime, displayName = child.name,
                    isExisting = false, album = audio.album, folder = parent, physicalKey = inode,
                    filteredOut = filtered, audioGrade = gradeName, hasLyrics = hasLyrics,
                    sourceTag = audio.sourceTag, specs = gradeProfile?.specs ?: cn.partialy.pm.ui.local.LocalAudioSpecs(),
                ))
                if (filtered) {
                    filteredShort++
                } else {
                    found++
                    if (hasLyrics == 1) matchedLyrics++
                }
                onProgress(LocalMusicScanProgress(parent.path, found, matchedLyrics, filteredShort))
            }
        }
        currentCoroutineContext().ensureActive()
        return candidates
    }

    private suspend fun readRoot(tree: Uri): LocalMusicFolder {
        val id = DocumentsContract.getTreeDocumentId(tree)
        val name = query(DocumentsContract.buildDocumentUriUsingTree(tree, id), arrayOf(Document.COLUMN_DISPLAY_NAME)) {
            check(it.moveToFirst())
            it.getString(0)?.takeIf(String::isNotBlank) ?: throw IllegalStateException()
        }
        return LocalMusicFolder(tree, id, name, name)
    }

    private suspend fun <T> query(uri: Uri, columns: Array<String>, read: (Cursor) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            continuation.resumeWith(runCatching {
                checkNotNull(resolver.query(uri, columns, null, null, null, signal)).use { cursor ->
                    // 有些 Provider 会先给出部分目录结果，禁止用它覆盖已入库快照。
                    check(!cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
                    read(cursor)
                }
            })
        }

    private fun isAudio(document: TreeDocument): Boolean {
        val extension = document.name.substringAfterLast('.', "").lowercase()
        if (extension in TEMP_EXTENSIONS) return false
        return document.mime.startsWith("audio/") || extension in AUDIO_EXTENSIONS
    }

    private fun Cursor.toDocument() = TreeDocument(
        getString(0), getString(1), getString(2).orEmpty(), getInt(3),
        if (isNull(4)) null else getLong(4), if (isNull(5)) null else getLong(5),
    )

    private data class TreeDocument(
        val id: String, val name: String, val mime: String, val flags: Int, val size: Long?, val modifiedAt: Long?,
    )

    private companion object {
        const val MAX_DIRECTORIES = 4096
        const val MAX_FILES = 50_000
        val TEMP_EXTENSIONS = setOf("part", "tmp", "temp", "download", "crdownload")
        val AUDIO_EXTENSIONS = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "wma", "aiff", "aif", "ape", "alac", "m4b")
        val COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )
    }
}
