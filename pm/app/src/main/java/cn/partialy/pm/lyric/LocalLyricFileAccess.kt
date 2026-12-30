package cn.partialy.pm.lyric

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.utils.localdata.LocalFolderStore
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** IO only. Resolve lyrics by the recorded artifact reference, never URI-to-path conversion. */
internal object LocalLyricFileAccess {
    private const val MAX_LYRIC_BYTES = 4 * 1024 * 1024
    private val extensions = setOf("krc", "yrc", "lrc", "txt")

    fun isLyricExtension(extension: String): Boolean = extension.lowercase() in extensions

    fun hasValidLyricContent(context: Context, reference: String, extension: String): Boolean =
        isLyricExtension(extension) && hasValidLyrics(readText(context, reference), extension.lowercase())

    fun hasDownloadLyrics(context: Context, task: DownloadTask, reference: String): Boolean =
        extensions.any { extension ->
            hasValidLyrics(siblingText(context, reference, extension, task), extension)
        }

    private fun hasValidLyrics(text: String, extension: String): Boolean {
        if (text.isBlank()) return false
        return when (extension) {
            "krc" -> LyricParser.parseContent(RawLyric(text, LyricFormat.KRC, "probe_krc")).hasLyrics
            "yrc" -> LyricParser.parseContent(RawLyric(text, LyricFormat.YRC, "probe_yrc")).hasLyrics
            "lrc" -> LyricParser.parseContent(RawLyric(text, LyricFormat.LRC, "probe_lrc")).hasLyrics
            "txt" -> text.lineSequence().any { it.trim().isNotEmpty() }
            else -> false
        }
    }

    fun hasMediaSiblingLyrics(context: Context, audio: Uri, displayName: String): Boolean = runCatching {
        if (audio.authority != MediaStore.AUTHORITY) return@runCatching false
        val base = displayName.substringBeforeLast('.', "").trim()
        if (base.isEmpty()) return@runCatching false
        val resolver = context.contentResolver
        val path = resolver.query(audio, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return@runCatching false
        val volume = MediaStore.getVolumeName(audio)
        val collection = MediaStore.Downloads.getContentUri(volume)
        val expectedNames = arrayOf("$base.krc", "$base.yrc", "$base.lrc", "$base.txt")
        val matches = resolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.IS_PENDING}=0 AND " +
                "${MediaStore.MediaColumns.DISPLAY_NAME} IN (?, ?, ?, ?)",
            arrayOf(path, expectedNames[0], expectedNames[1], expectedNames[2], expectedNames[3]),
            null,
        )?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val name = cursor.getString(1).orEmpty()
                    val ext = name.substringAfterLast('.', "").lowercase()
                    add(ext to ContentUris.withAppendedId(collection, id).toString())
                }
            }
        }.orEmpty()
        matches.any { (ext, uriStr) -> hasValidLyricContent(context, uriStr, ext) }
    }.getOrDefault(false)

    fun siblingText(context: Context, reference: String, extension: String, task: DownloadTask?): String {
        if (extension !in extensions) return ""
        // 优先读取发布时登记的歌词，兼容落盘时因重名调整的文件名。
        val recorded = task?.finalSidecars?.firstOrNull {
            it.displayName.substringAfterLast('.').equals(extension, true)
        }?.reference ?: task?.sidecarPaths?.firstOrNull {
            !DownloadReadAccess.isContent(it) && File(it).extension.equals(extension, true)
        }
        if (recorded != null) {
            val lyric = readText(context, recorded)
            if (lyric.isNotBlank()) return lyric
        }
        if (!DownloadReadAccess.isContent(reference)) {
            val audio = File(reference)
            if (!audio.isAbsolute) return ""
            val parent = audio.parentFile ?: return ""
            return readText(context, File(parent, "${audio.nameWithoutExtension}.$extension").absolutePath)
        }

        val uri = Uri.parse(reference)
        val name = DownloadReadAccess.displayName(context, reference) ?: return ""
        val expected = "${name.substringBeforeLast('.')}.$extension"
        val knownParents = LocalFolderStore(context).knownParents(reference)
        for ((safAudio, parent) in knownParents) {
            val sibling = safSibling(context, safAudio, expected, parent) ?: continue
            val lyric = readText(context, sibling.toString())
            if (lyric.isNotEmpty()) return lyric
        }
        val sibling = when {
            knownParents.isEmpty() && DocumentsContract.isTreeUri(uri) &&
                DocumentsContract.isDocumentUri(context, uri) ->
                safSibling(context, uri, expected, DocumentsContract.getTreeDocumentId(uri))
            uri.authority == MediaStore.AUTHORITY -> mediaSibling(context, uri, expected)
            else -> null
        }
        return sibling?.let { readText(context, it.toString()) }.orEmpty()
    }

    private fun safSibling(context: Context, audio: Uri, expected: String, parent: String): Uri? = runCatching {
        val audioId = DocumentsContract.getDocumentId(audio)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(audio, parent)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_FLAGS)
        var audioInRoot = false
        val matches = mutableListOf<String>()
        context.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                if (id == audioId) audioInRoot = true
                if (cursor.getString(1).equals(expected, ignoreCase = true) &&
                    cursor.getString(2) != DocumentsContract.Document.MIME_TYPE_DIR &&
                    cursor.getInt(3) and DocumentsContract.Document.FLAG_VIRTUAL_DOCUMENT == 0) matches += id
            }
        }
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
            decodeText(output.toByteArray())
        }
    }.getOrDefault("")

    private fun decodeText(bytes: ByteArray): String {
        fun strict(charset: java.nio.charset.Charset) = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
        if (bytes.size >= 4 && bytes.copyOfRange(0, 4).contentEquals("krc1".toByteArray())) return ""
        val text = if (bytes.size >= 2 &&
            ((bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte()) ||
                (bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte()))
        ) strict(Charsets.UTF_16) else runCatching { strict(Charsets.UTF_8) }
            .getOrElse { strict(charset("GB18030")) }
        return text.removePrefix("\uFEFF").trim().takeUnless { '\u0000' in it }.orEmpty()
    }

    fun hasKnownParent(context: Context, reference: String): Boolean =
        DownloadReadAccess.isContent(reference) && LocalFolderStore(context).knownParents(reference).isNotEmpty()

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
