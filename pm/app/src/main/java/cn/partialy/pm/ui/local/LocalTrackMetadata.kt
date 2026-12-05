package cn.partialy.pm.ui.local

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.DocumentsContract
import cn.partialy.pm.R
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.lyric.LocalLyricFileAccess
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.utils.LocalLibraryTrack
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import javax.inject.Inject

enum class LocalAudioGrade(val label: String, val color: Int) {
    MP3("MP3", R.color.pm_local_badge_mp3),
    FLAC("FLAC", R.color.pm_local_badge_flac),
    HI_RES("Hi-Res", R.color.pm_local_badge_hires),
    BIT_32("32bit", R.color.pm_local_badge_32bit),
    ;

    companion object {
        fun fromStorage(raw: String?): LocalAudioGrade? =
            raw?.takeIf { it.isNotBlank() }?.let { value -> entries.firstOrNull { it.name == value } }
    }
}

data class LocalTrackBadges(
    val grade: LocalAudioGrade?,
    val hasLyrics: Boolean,
    val readable: Boolean,
)

/**
 * 本地音频等级（MP3 / FLAC / Hi-Res / 32bit）与本地文件歌词存在性探针。
 * 仅在导入扫描、文件夹刷新与升级后一次性历史补算时调用，平时进入本地页面直接读 SQLite。
 */
class LocalTrackMetadata @Inject constructor(@ApplicationContext private val context: Context) {
    data class Profile(val grade: LocalAudioGrade?, val readable: Boolean)
    data class BackfillResult(val gradeName: String, val hasLyrics: Int)

    fun read(track: LocalLibraryTrack): Profile = probeGrade(context, track.reference, track.mimeType)

    /**
     * 针对升级前的历史遗留记录（has_lyrics == -1）执行一次性批量补算：
     * - 同目录（SAF 文件夹 / 绝对路径目录）至多枚举一次，避免 N*6 次重复扫描；
     * - 已有迁移过来的 audioGrade 时直接沿用，不再重复探测音频头；
     * - 单个损坏/失效条目兜底记为 hasLyrics = 0，避免后续反复重试。
     */
    fun backfillLegacyBatch(
        tracks: List<LocalLibraryTrack>,
        checkpoint: () -> Unit = {},
    ): Map<String, BackfillResult> {
        if (tracks.isEmpty()) return emptyMap()
        val safDirCache = mutableMapOf<String, Map<String, List<Pair<String, String>>>>()
        val fileDirCache = mutableMapOf<String, Map<String, List<Pair<String, String>>>>()
        val results = LinkedHashMap<String, BackfillResult>(tracks.size)
        for (track in tracks) {
            checkpoint()
            if (track.recordId.isBlank()) continue
            val resolved = runCatching {
                val gradeName = if (track.audioGrade.isNotBlank()) {
                    track.audioGrade
                } else {
                    probeGrade(context, track.reference, track.mimeType).grade?.name.orEmpty()
                }
                val hasFileLyrics = probeTrackFileLyrics(track, safDirCache, fileDirCache)
                BackfillResult(gradeName, if (hasFileLyrics) 1 else 0)
            }.getOrElse {
                // 失败或失效文件不再反复重算，由用户后续按需重新导入。
                BackfillResult(track.audioGrade, 0)
            }
            results[track.recordId] = resolved
        }
        return results
    }

    private fun probeTrackFileLyrics(
        track: LocalLibraryTrack,
        safDirCache: MutableMap<String, Map<String, List<Pair<String, String>>>>,
        fileDirCache: MutableMap<String, Map<String, List<Pair<String, String>>>>,
    ): Boolean {
        val baseName = resolveBaseName(track)
        if (baseName != null) {
            // 1. SAF 文件夹同目录批量缓存查词
            for (folder in track.folders) {
                val siblings = safDirCache.getOrPut(folder.key) {
                    listSafLyricSiblings(context, folder.treeUri, folder.documentId)
                }
                val matches = siblings[baseName].orEmpty()
                if (matches.any { (ext, uriStr) -> LocalLyricFileAccess.hasValidLyricContent(context, uriStr, ext) }) {
                    return true
                }
            }
            // 2. 绝对文件路径同目录批量缓存查词
            val parentPath = track.parentPath
            if (!parentPath.isNullOrBlank()) {
                val siblings = fileDirCache.getOrPut(parentPath) { listFileLyricSiblings(parentPath) }
                val matches = siblings[baseName].orEmpty()
                if (matches.any { (ext, filePath) -> LocalLyricFileAccess.hasValidLyricContent(context, filePath, ext) }) {
                    return true
                }
            }
            // 3. 纯 MediaStore URI 同目录查词（单次 IN 查询）
            if (track.folders.isEmpty() && parentPath.isNullOrBlank() && DownloadReadAccess.isContent(track.reference)) {
                val displayName = track.displayName.ifBlank { DownloadReadAccess.displayName(context, track.reference).orEmpty() }
                if (displayName.isNotBlank() && LocalLyricFileAccess.hasMediaSiblingLyrics(context, Uri.parse(track.reference), displayName)) {
                    return true
                }
            }
        }
        // 4. 内嵌歌词探针
        val embedded = LocalLyricFileAccess.embeddedText(context, track.reference)
        return embedded.isNotBlank() && LyricParser.parseBest(embedded, source = "embedded").hasLyrics
    }

    private fun resolveBaseName(track: LocalLibraryTrack): String? {
        val name = track.displayName.ifBlank {
            if (DownloadReadAccess.isContent(track.reference)) {
                DownloadReadAccess.displayName(context, track.reference).orEmpty()
            } else {
                File(track.reference).name
            }
        }
        return name.substringBeforeLast('.', "").trim().takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
    }

    companion object {
        fun probeGrade(context: Context, reference: String, mimeTypeHint: String = ""): Profile {
            val headResult = runCatching {
                DownloadReadAccess.openInput(context, reference).use { input ->
                    val bytes = ByteArray(4)
                    val buffer = DataInputStream(BufferedInputStream(input))
                    if (buffer.fill(bytes)) {
                        when (bytes.decodeToString()) {
                            "fLaC" -> readFlac(buffer)
                            "RIFF" -> readPcmWave(buffer)
                            else -> null
                        }
                    } else null
                }
            }
            if (headResult.isFailure) return Profile(null, false)
            val grade = headResult.getOrNull()
                ?: gradeFromMime(mimeTypeHint)
                ?: gradeFromMime(readAudioMime(context, reference))
            return Profile(grade, true)
        }

        fun listFileLyricSiblings(parentPath: String): Map<String, List<Pair<String, String>>> = runCatching {
            val dir = File(parentPath)
            val files = dir.listFiles() ?: return@runCatching emptyMap()
            val map = mutableMapOf<String, MutableList<Pair<String, String>>>()
            for (file in files) {
                if (!file.isFile) continue
                val name = file.name
                val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (!LocalLyricFileAccess.isLyricExtension(ext)) continue
                val base = name.substringBeforeLast('.', "").lowercase(Locale.ROOT)
                if (base.isNotEmpty()) {
                    map.getOrPut(base) { mutableListOf() }.add(ext to file.absolutePath)
                }
            }
            map
        }.getOrDefault(emptyMap())

        private fun listSafLyricSiblings(
            context: Context,
            treeUri: Uri,
            parentDocId: String,
        ): Map<String, List<Pair<String, String>>> = runCatching {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_FLAGS,
            )
            val map = mutableMapOf<String, MutableList<Pair<String, String>>>()
            context.contentResolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    val mime = cursor.getString(2).orEmpty()
                    val flags = cursor.getInt(3)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR ||
                        flags and DocumentsContract.Document.FLAG_VIRTUAL_DOCUMENT != 0
                    ) continue
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    if (!LocalLyricFileAccess.isLyricExtension(ext)) continue
                    val base = name.substringBeforeLast('.', "").lowercase(Locale.ROOT)
                    if (base.isNotEmpty()) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString()
                        map.getOrPut(base) { mutableListOf() }.add(ext to docUri)
                    }
                }
            }
            map
        }.getOrDefault(emptyMap())

        private fun gradeFromMime(mime: String?): LocalAudioGrade? = when (mime?.lowercase(Locale.ROOT)) {
            "audio/mpeg" -> LocalAudioGrade.MP3
            "audio/flac", "audio/x-flac" -> LocalAudioGrade.FLAC
            else -> null
        }

        private fun readAudioMime(context: Context, reference: String): String? {
            val extractor = MediaExtractor()
            return try {
                if (DownloadReadAccess.isContent(reference)) extractor.setDataSource(context, Uri.parse(reference), null)
                else extractor.setDataSource(reference)
                (0 until extractor.trackCount).firstNotNullOfOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.takeIf { mime -> mime.startsWith("audio/") }
                }
            } catch (_: Exception) {
                null
            } finally {
                extractor.release()
            }
        }

        private fun readFlac(input: DataInputStream): LocalAudioGrade? {
            val header = ByteArray(22)
            if (!input.fill(header) || (header[0].toInt() and 0x7f) != 0 ||
                header[1].toInt() != 0 || header[2].toInt() != 0 || header[3].toInt() != 34
            ) return null
            // STREAMINFO 的采样率与位深属于源文件，和解码器输出格式无关。
            val byte = { index: Int -> header[index].toInt() and 0xff }
            val rate = (byte(14) shl 12) or (byte(15) shl 4) or (byte(16) shr 4)
            val bits = (((byte(16) and 1) shl 4) or (byte(17) shr 4)) + 1
            if (rate == 0 || bits < 4) return null
            return losslessGrade(bits, rate) ?: LocalAudioGrade.FLAC
        }

        private fun readPcmWave(input: DataInputStream): LocalAudioGrade? {
            val start = ByteArray(8)
            if (!input.fill(start) || start.decodeToString(4, 8) != "WAVE") return null
            var remaining = 65_520
            val chunk = ByteArray(8)
            while (remaining >= chunk.size && input.fill(chunk)) {
                remaining -= chunk.size
                val size = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN).getInt(4)
                if (size < 0 || size > remaining) return null
                if (chunk.decodeToString(0, 4) == "fmt " && size >= 16) {
                    val fmt = ByteArray(16)
                    if (!input.fill(fmt)) return null
                    val fields = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                    if (fields.getShort(0).toInt() != 1) return null
                    return losslessGrade(fields.getShort(14).toInt(), fields.getInt(4))
                }
                val paddedSize = size + (size and 1)
                if (paddedSize > remaining || input.skip(paddedSize.toLong()) != paddedSize.toLong()) return null
                remaining -= paddedSize
            }
            return null
        }

        private fun DataInputStream.fill(bytes: ByteArray): Boolean = try {
            readFully(bytes)
            true
        } catch (_: EOFException) {
            false
        }

        internal fun losslessGrade(bits: Int, rate: Int): LocalAudioGrade? = when {
            bits == 32 && rate > 0 -> LocalAudioGrade.BIT_32
            bits in 24..31 && rate >= 48_000 -> LocalAudioGrade.HI_RES
            else -> null
        }
    }
}
