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
import cn.partialy.pm.utils.AudioQualityTag
import cn.partialy.pm.utils.LocalAudioMetadataReader
import cn.partialy.pm.utils.LocalLibraryTrack
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import javax.inject.Inject

/** 本地音频文件可用性状态，持久化到 SQLite 供列表与详情页直接使用。 */
enum class LocalFileStatus(val code: Int) {
    UNKNOWN(0),
    AVAILABLE(1),
    MISSING(2),
    PERMISSION_DENIED(3),
    UNREADABLE(4),
    ;

    companion object {
        fun fromCode(code: Int): LocalFileStatus = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

/** 本地音频音质等级（英文标签，兼容历史 FLAC 存储键）。 */
enum class LocalAudioGrade(val label: String, val color: Int, val pmQualityKey: String) {
    DSD("DSD", R.color.pm_local_badge_dsd, "dsd"),
    BIT_32("32bit", R.color.pm_local_badge_32bit, "32bit"),
    MASTER_192K("192k", R.color.pm_local_badge_192k, "192k"),
    MASTER_96K("96k", R.color.pm_local_badge_96k, "96k"),
    DOLBY("Dolby", R.color.pm_local_badge_dolby, "dolby"),
    HI_RES("Hi-Res", R.color.pm_local_badge_hires, "hires"),
    BIT_24("24bit", R.color.pm_local_badge_24bit, "24bit"),
    SQ("SQ", R.color.pm_local_badge_sq, "sq"),
    HQ("HQ", R.color.pm_local_badge_hq, "hq"),
    MP3("MP3", R.color.pm_local_badge_mp3, "mp3"),
    AAC("AAC", R.color.pm_local_badge_mp3, "aac"),
    OGG("OGG", R.color.pm_local_badge_mp3, "ogg"),
    OPUS("OPUS", R.color.pm_local_badge_mp3, "opus"),
    ;

    companion object {
        fun fromStorage(raw: String?): LocalAudioGrade? {
            val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (value.equals("FLAC", ignoreCase = true)) return SQ
            return entries.firstOrNull { it.name == value }
        }

        fun fromPmQuality(raw: String?): LocalAudioGrade? {
            val normalized = AudioQualityTag.normalize(raw) ?: return null
            return entries.firstOrNull { it.pmQualityKey == normalized }
        }
    }
}

/** 持久化在 SQLite 中的音频规格与文件状态快照，供详情页零 I/O 展示与版本化增量补算。 */
data class LocalAudioSpecs(
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val bitrateKbps: Int = 0,
    val channelCount: Int = 0,
    val audioCodec: String = "",
    val pmQuality: String = "",
    val fileStatus: LocalFileStatus = LocalFileStatus.UNKNOWN,
    val fileStatusCheckedAt: Long = 0L,
    val gradeVersion: Int = 0,
) {
    companion object {
        const val CURRENT_GRADE_VERSION = 2
    }
}

data class LocalTrackBadges(
    val grade: LocalAudioGrade?,
    val hasLyrics: Boolean,
    val readable: Boolean,
)

/**
 * 本地音频等级、基础规格（采样率/位深/码率/声道/编码/状态）与本地文件歌词存在性探针。
 * 仅在导入扫描、文件夹刷新与升级后增量补算时调用，平时进入本地页面直接读 SQLite。
 */
class LocalTrackMetadata @Inject constructor(@ApplicationContext private val context: Context) {
    data class Profile(
        val grade: LocalAudioGrade?,
        val readable: Boolean,
        val specs: LocalAudioSpecs = LocalAudioSpecs(),
    )

    data class BackfillResult(
        val gradeName: String,
        val hasLyrics: Int,
        val specs: LocalAudioSpecs = LocalAudioSpecs(),
    )

    fun read(track: LocalLibraryTrack): Profile = probeGrade(
        context = context,
        reference = track.reference,
        mimeTypeHint = track.mimeType,
        pmQualityHint = track.specs.pmQuality,
        bitrateKbpsHint = track.specs.bitrateKbps,
        sampleRateHint = track.specs.sampleRateHz,
        bitDepthHint = track.specs.bitDepth,
        channelCountHint = track.specs.channelCount,
    )

    /**
     * 针对历史遗留记录（has_lyrics == -1 或 grade_version < CURRENT_GRADE_VERSION）执行增量批量补算：
     * - 同目录（SAF 文件夹 / 绝对路径目录）至多枚举一次，避免重复扫描；
     * - 已有 hasLyrics >= 0 时仅补算音频规格与等级，不重复查词；
     * - 不自动改写任何外部音频文件，结果仅持久化到 SQLite。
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
                val needsSpecs = track.audioGrade.isBlank() ||
                    track.specs.gradeVersion < LocalAudioSpecs.CURRENT_GRADE_VERSION
                val profile = if (needsSpecs) {
                    val tagMeta = runCatching {
                        if (DownloadReadAccess.isContent(track.reference) || track.reference.startsWith("file:")) {
                            LocalAudioMetadataReader.read(context, Uri.parse(track.reference), track.displayName)
                        } else {
                            LocalAudioMetadataReader.read(context, File(track.reference))
                        }
                    }.getOrNull()
                    probeGrade(
                        context = context,
                        reference = track.reference,
                        mimeTypeHint = track.mimeType,
                        pmQualityHint = tagMeta?.pmQuality?.ifBlank { track.specs.pmQuality } ?: track.specs.pmQuality,
                        bitrateKbpsHint = tagMeta?.bitrateKbps?.takeIf { it > 0 } ?: track.specs.bitrateKbps,
                        sampleRateHint = tagMeta?.sampleRateHz?.takeIf { it > 0 } ?: track.specs.sampleRateHz,
                        bitDepthHint = tagMeta?.bitDepth?.takeIf { it > 0 } ?: track.specs.bitDepth,
                        channelCountHint = tagMeta?.channelCount?.takeIf { it > 0 } ?: track.specs.channelCount,
                    )
                } else null
                val gradeName = profile?.grade?.name ?: track.audioGrade
                val specs = profile?.specs ?: track.specs.copy(gradeVersion = LocalAudioSpecs.CURRENT_GRADE_VERSION)
                val hasLyrics = if (track.hasLyrics >= 0) {
                    track.hasLyrics
                } else {
                    if (probeTrackFileLyrics(track, safDirCache, fileDirCache)) 1 else 0
                }
                BackfillResult(gradeName, hasLyrics, specs)
            }.getOrElse { error ->
                BackfillResult(
                    gradeName = track.audioGrade,
                    hasLyrics = if (track.hasLyrics >= 0) track.hasLyrics else 0,
                    specs = track.specs.copy(
                        fileStatus = classifyStatus(error),
                        fileStatusCheckedAt = System.currentTimeMillis(),
                        gradeVersion = LocalAudioSpecs.CURRENT_GRADE_VERSION,
                    ),
                )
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
            for (folder in track.folders) {
                val siblings = safDirCache.getOrPut(folder.key) {
                    listSafLyricSiblings(context, folder.treeUri, folder.documentId)
                }
                val matches = siblings[baseName].orEmpty()
                if (matches.any { (ext, uriStr) -> LocalLyricFileAccess.hasValidLyricContent(context, uriStr, ext) }) {
                    return true
                }
            }
            val parentPath = track.parentPath
            if (!parentPath.isNullOrBlank()) {
                val siblings = fileDirCache.getOrPut(parentPath) { listFileLyricSiblings(parentPath) }
                val matches = siblings[baseName].orEmpty()
                if (matches.any { (ext, filePath) -> LocalLyricFileAccess.hasValidLyricContent(context, filePath, ext) }) {
                    return true
                }
            }
            if (track.folders.isEmpty() && parentPath.isNullOrBlank() && DownloadReadAccess.isContent(track.reference)) {
                val displayName = track.displayName.ifBlank { DownloadReadAccess.displayName(context, track.reference).orEmpty() }
                if (displayName.isNotBlank() && LocalLyricFileAccess.hasMediaSiblingLyrics(context, Uri.parse(track.reference), displayName)) {
                    return true
                }
            }
        }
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

    private data class HeaderProbe(
        val codec: String,
        val lossless: Boolean,
        val sampleRateHz: Int = 0,
        val bitDepth: Int = 0,
        val channelCount: Int = 0,
    )

    private data class ExtractorInfo(
        val mime: String? = null,
        val sampleRateHz: Int = 0,
        val bitrateKbps: Int = 0,
        val channelCount: Int = 0,
    )

    companion object {
        fun probeGrade(
            context: Context,
            reference: String,
            mimeTypeHint: String = "",
            pmQualityHint: String = "",
            bitrateKbpsHint: Int = 0,
            sampleRateHint: Int = 0,
            bitDepthHint: Int = 0,
            channelCountHint: Int = 0,
        ): Profile {
            val now = System.currentTimeMillis()
            val normalizedPmQuality = AudioQualityTag.normalize(pmQualityHint).orEmpty()
            val headResult = runCatching {
                DownloadReadAccess.openInput(context, reference).use { input ->
                    val buffer = DataInputStream(BufferedInputStream(input, 8192))
                    buffer.mark(128)
                    val head = ByteArray(12)
                    val readLen = readUpTo(buffer, head)
                    if (readLen < 4) return@use null
                    val magic4 = head.decodeToString(0, 4)
                    when {
                        magic4 == "fLaC" -> {
                            buffer.reset()
                            buffer.skipBytes(4)
                            readFlac(buffer)
                        }
                        magic4 == "RIFF" && readLen >= 12 && head.decodeToString(8, 12) == "WAVE" -> {
                            buffer.reset()
                            buffer.skipBytes(12)
                            readPcmWave(buffer)
                        }
                        magic4 == "DSD " || magic4 == "FRM8" -> HeaderProbe("DSD", lossless = true)
                        magic4 == "MAC " -> HeaderProbe("APE", lossless = true)
                        magic4 == "OggS" -> {
                            val probeBuf = ByteArray(64)
                            val extra = readUpTo(buffer, probeBuf)
                            val probeStr = if (extra > 0) String(probeBuf, 0, extra, Charsets.ISO_8859_1) else ""
                            HeaderProbe(if (probeStr.contains("OpusHead")) "OPUS" else "OGG", lossless = false)
                        }
                        readLen >= 8 && head.decodeToString(4, 8) == "ftyp" -> HeaderProbe("M4A", lossless = false)
                        else -> null
                    }
                }
            }
            if (headResult.isFailure) {
                val status = classifyStatus(headResult.exceptionOrNull())
                return Profile(
                    grade = null,
                    readable = false,
                    specs = LocalAudioSpecs(
                        pmQuality = normalizedPmQuality,
                        fileStatus = status,
                        fileStatusCheckedAt = now,
                        gradeVersion = LocalAudioSpecs.CURRENT_GRADE_VERSION,
                    ),
                )
            }

            val header = headResult.getOrNull()
            val needExtractor = header == null ||
                !header.lossless ||
                header.codec == "M4A" ||
                header.sampleRateHz <= 0 ||
                header.channelCount <= 0
            val extracted = if (needExtractor) readExtractorInfo(context, reference) else ExtractorInfo()

            val mime = (extracted.mime ?: mimeTypeHint).lowercase(Locale.ROOT)
            val codec = resolveCodec(header, mime)
            val lossless = isLosslessCodec(codec, header)
            val sampleRate = header?.sampleRateHz?.takeIf { it > 0 }
                ?: extracted.sampleRateHz.takeIf { it > 0 }
                ?: sampleRateHint
            val bitDepth = header?.bitDepth?.takeIf { it > 0 }
                ?: bitDepthHint
            val channelCount = header?.channelCount?.takeIf { it > 0 }
                ?: extracted.channelCount.takeIf { it > 0 }
                ?: channelCountHint
            val bitrateKbps = bitrateKbpsHint.takeIf { it > 0 }
                ?: extracted.bitrateKbps.takeIf { it > 0 }
                ?: 0

            val grade = resolveAudioGrade(
                codec = codec,
                lossless = lossless,
                mime = mime,
                bits = bitDepth,
                sampleRateHz = sampleRate,
                bitrateKbps = bitrateKbps,
                channelCount = channelCount,
                pmQuality = normalizedPmQuality,
            )
            return Profile(
                grade = grade,
                readable = true,
                specs = LocalAudioSpecs(
                    sampleRateHz = sampleRate,
                    bitDepth = bitDepth,
                    bitrateKbps = bitrateKbps,
                    channelCount = channelCount,
                    audioCodec = codec,
                    pmQuality = normalizedPmQuality,
                    fileStatus = LocalFileStatus.AVAILABLE,
                    fileStatusCheckedAt = now,
                    gradeVersion = LocalAudioSpecs.CURRENT_GRADE_VERSION,
                ),
            )
        }

        internal fun classifyStatus(error: Throwable?): LocalFileStatus = when (error) {
            is SecurityException -> LocalFileStatus.PERMISSION_DENIED
            is FileNotFoundException -> LocalFileStatus.MISSING
            else -> LocalFileStatus.UNREADABLE
        }

        internal fun resolveAudioGrade(
            codec: String,
            lossless: Boolean,
            mime: String = "",
            bits: Int = 0,
            sampleRateHz: Int = 0,
            bitrateKbps: Int = 0,
            channelCount: Int = 0,
            pmQuality: String = "",
        ): LocalAudioGrade? {
            val normalizedPm = AudioQualityTag.normalize(pmQuality)
            if (codec == "DSD") return LocalAudioGrade.DSD

            val objective: LocalAudioGrade? = when {
                mime == "audio/eac3-joc" || channelCount > 2 -> LocalAudioGrade.DOLBY
                lossless -> losslessGrade(bits, sampleRateHz) ?: LocalAudioGrade.SQ
                bitrateKbps >= 256 -> LocalAudioGrade.HQ
                codec == "MP3" || mime == "audio/mpeg" -> LocalAudioGrade.MP3
                codec == "AAC" || mime == "audio/mp4a-latm" || mime == "audio/aac" -> LocalAudioGrade.AAC
                codec == "OPUS" || mime == "audio/opus" -> LocalAudioGrade.OPUS
                codec == "OGG" || mime == "audio/vorbis" || mime == "audio/ogg" -> LocalAudioGrade.OGG
                else -> null
            }

            if (normalizedPm != null) {
                if (normalizedPm == "dolby") return LocalAudioGrade.DOLBY
                if (normalizedPm == "192k" && lossless) return LocalAudioGrade.MASTER_192K
                if (normalizedPm == "96k" && lossless && objective != LocalAudioGrade.BIT_32 && objective != LocalAudioGrade.MASTER_192K) {
                    return LocalAudioGrade.MASTER_96K
                }
                if (objective == null) return LocalAudioGrade.fromPmQuality(normalizedPm)
            }
            return objective
        }

        internal fun losslessGrade(bits: Int, rate: Int): LocalAudioGrade? = when {
            bits == 32 && rate > 0 -> LocalAudioGrade.BIT_32
            bits >= 24 && rate >= 192_000 -> LocalAudioGrade.MASTER_192K
            bits >= 24 && rate >= 96_000 -> LocalAudioGrade.MASTER_96K
            (bits >= 24 && rate >= 48_000) || (bits >= 16 && rate >= 96_000) -> LocalAudioGrade.HI_RES
            bits == 24 -> LocalAudioGrade.BIT_24
            else -> null
        }

        private fun resolveCodec(header: HeaderProbe?, mime: String): String {
            if (header != null && header.codec != "M4A") return header.codec
            return when (mime) {
                "audio/alac" -> "ALAC"
                "audio/flac", "audio/x-flac" -> "FLAC"
                "audio/mpeg" -> "MP3"
                "audio/mp4a-latm", "audio/aac" -> "AAC"
                "audio/opus" -> "OPUS"
                "audio/vorbis", "audio/ogg" -> "OGG"
                "audio/eac3-joc", "audio/eac3", "audio/ac3" -> "DOLBY"
                "audio/raw", "audio/x-wav", "audio/wav" -> "WAV"
                else -> if (header?.codec == "M4A") "AAC" else ""
            }
        }

        private fun isLosslessCodec(codec: String, header: HeaderProbe?): Boolean =
            header?.lossless == true || codec in setOf("FLAC", "WAV", "ALAC", "APE", "DSD")

        private fun readExtractorInfo(context: Context, reference: String): ExtractorInfo {
            val extractor = MediaExtractor()
            return try {
                if (DownloadReadAccess.isContent(reference)) extractor.setDataSource(context, Uri.parse(reference), null)
                else extractor.setDataSource(reference)
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME)
                    if (mime != null && mime.startsWith("audio/")) {
                        val rate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 0
                        val ch = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 0
                        val br = if (format.containsKey(MediaFormat.KEY_BIT_RATE)) format.getInteger(MediaFormat.KEY_BIT_RATE) / 1000 else 0
                        return ExtractorInfo(mime = mime, sampleRateHz = rate, bitrateKbps = br, channelCount = ch)
                    }
                }
                ExtractorInfo()
            } catch (_: Exception) {
                ExtractorInfo()
            } finally {
                runCatching { extractor.release() }
            }
        }

        private fun readFlac(input: DataInputStream): HeaderProbe? {
            val header = ByteArray(22)
            if (!input.fill(header) || (header[0].toInt() and 0x7f) != 0 ||
                header[1].toInt() != 0 || header[2].toInt() != 0 || header[3].toInt() != 34
            ) return null
            // STREAMINFO 的采样率、声道与位深属于源文件，和解码器输出格式无关。
            val b = { index: Int -> header[index].toInt() and 0xff }
            val rate = (b(14) shl 12) or (b(15) shl 4) or (b(16) shr 4)
            val channels = ((b(16) shr 1) and 0x7) + 1
            val bits = (((b(16) and 1) shl 4) or (b(17) shr 4)) + 1
            if (rate == 0 || bits < 4) return null
            return HeaderProbe(
                codec = "FLAC",
                lossless = true,
                sampleRateHz = rate,
                bitDepth = bits,
                channelCount = channels,
            )
        }

        private fun readPcmWave(input: DataInputStream): HeaderProbe? {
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
                    val formatTag = fields.getShort(0).toInt() and 0xffff
                    // 1 = PCM, 3 = IEEE Float, 0xFFFE = WAVE_FORMAT_EXTENSIBLE
                    if (formatTag != 1 && formatTag != 3 && formatTag != 0xFFFE) return null
                    val channels = fields.getShort(2).toInt() and 0xffff
                    val sampleRate = fields.getInt(4)
                    val bits = fields.getShort(14).toInt() and 0xffff
                    return HeaderProbe(
                        codec = "WAV",
                        lossless = true,
                        sampleRateHz = sampleRate,
                        bitDepth = bits,
                        channelCount = channels,
                    )
                }
                val paddedSize = size + (size and 1)
                if (paddedSize > remaining || input.skip(paddedSize.toLong()) != paddedSize.toLong()) return null
                remaining -= paddedSize
            }
            return null
        }

        private fun readUpTo(input: DataInputStream, buffer: ByteArray): Int {
            var total = 0
            while (total < buffer.size) {
                val n = input.read(buffer, total, buffer.size - total)
                if (n < 0) break
                total += n
            }
            return total
        }

        private fun DataInputStream.fill(bytes: ByteArray): Boolean = try {
            readFully(bytes)
            true
        } catch (_: EOFException) {
            false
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
    }
}
