package cn.partialy.pm.lyric

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskStatus
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/** IO only. Resolve lyrics by the recorded artifact reference, never URI-to-path conversion. */
internal object LocalLyricFileAccess {
    private const val MAX_LYRIC_BYTES = 4 * 1024 * 1024
    private val extensions = setOf("krc", "yrc", "lrc", "txt")

    fun siblingText(context: Context, reference: String, extension: String, tasks: List<DownloadTask>): String {
        if (extension !in extensions) return ""
        if (!DownloadReadAccess.isContent(reference)) {
            val audio = File(reference)
            if (!audio.isAbsolute) return ""
            val parent = audio.parentFile ?: return ""
            return readText(context, File(parent, "${audio.nameWithoutExtension}.$extension").absolutePath)
        }

        // For PM-created URI files, the durable artifact record is authoritative.
        val key = DownloadReadAccess.referenceKey(context, reference)
        val task = tasks.firstOrNull { it.status == DownloadTaskStatus.COMPLETED &&
            it.finalReference?.let { ref -> DownloadReadAccess.referenceKey(context, ref) == key } == true }
        if (task != null) {
            val sidecar = task.finalSidecars.singleOrNull { it.displayName.substringAfterLast('.').equals(extension, true) }
            if (sidecar != null) return readText(context, sidecar.reference)
        }
        val uri = Uri.parse(reference)
        val name = DownloadReadAccess.displayName(context, reference) ?: return ""
        val expected = "${name.substringBeforeLast('.')}.$extension"
        val sibling = when {
            DocumentsContract.isTreeUri(uri) && DocumentsContract.isDocumentUri(context, uri) ->
                safSibling(context, uri, expected)
            uri.authority == MediaStore.AUTHORITY -> mediaSibling(context, uri, expected)
            else -> null
        }
        return sibling?.let { readText(context, it.toString()) }.orEmpty()
    }

    private fun safSibling(context: Context, audio: Uri, expected: String): Uri? = runCatching {
        val root = DocumentsContract.getTreeDocumentId(audio)
        val audioId = DocumentsContract.getDocumentId(audio)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(audio, root)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_FLAGS)
        var audioInRoot = false
        val matches = mutableListOf<String>()
        context.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                if (id == audioId) audioInRoot = true
                if (cursor.getString(1) == expected && cursor.getString(2) != DocumentsContract.Document.MIME_TYPE_DIR &&
                    cursor.getInt(3) and DocumentsContract.Document.FLAG_VIRTUAL_DOCUMENT == 0) matches += id
            }
        }
        // Only look in the authorized direct directory; never guess a nested parent ID.
        if (audioInRoot) matches.singleOrNull()?.let { DocumentsContract.buildDocumentUriUsingTree(audio, it) } else null
    }.getOrNull()

    private fun mediaSibling(context: Context, audio: Uri, expected: String): Uri? = runCatching {
        val resolver = context.contentResolver
        val path = resolver.query(audio, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return@runCatching null
        val volume = MediaStore.getVolumeName(audio)
        val collection = MediaStore.Downloads.getContentUri(volume)
        val ids = resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.IS_PENDING}=0",
            arrayOf(path, expected), null)?.use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) }
        }.orEmpty()
        ids.singleOrNull()?.let { ContentUris.withAppendedId(collection, it) }
    }.getOrNull()

    private fun readText(context: Context, reference: String): String = runCatching {
        DownloadReadAccess.openInput(context, reference).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                check(output.size() + count <= MAX_LYRIC_BYTES) { "歌词文件过大" }
                output.write(buffer, 0, count)
            }
            output.toString(Charsets.UTF_8.name()).removePrefix("\uFEFF").trim()
        }
    }.getOrDefault("")

    fun embeddedText(context: Context, reference: String): String = runCatching {
        if (!DownloadReadAccess.isContent(reference)) {
            val file = File(reference)
            require(file.isAbsolute)
            AudioFileIO.read(file).tag?.getFirst(FieldKey.LYRICS).orEmpty()
        } else {
            val uri = Uri.parse(reference)
            val extension = DownloadReadAccess.displayName(context, reference)?.substringAfterLast('.', "")?.lowercase()
                ?.takeIf { it.isNotBlank() } ?: return@runCatching ""
            context.contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
                AudioFileIO.readAs(File("/proc/self/fd/${descriptor.fd}"), extension).tag?.getFirst(FieldKey.LYRICS).orEmpty()
            }.orEmpty()
        }
    }.getOrDefault("").trim()

    fun cacheFile(context: Context, reference: String): File {
        val name = if (DownloadReadAccess.isContent(reference)) {
            val key = MessageDigest.getInstance("SHA-256").digest(reference.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            "local_uri_$key"
        } else "local_${File(reference).name}"
        return File(context.cacheDir, name)
    }
}
