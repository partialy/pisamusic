package cn.partialy.pm.utils

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import cn.partialy.pm.download.AudioFileTransaction
import cn.partialy.pm.download.AudioMetadataVerifier
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.audio.flac.metadatablock.MetadataBlockDataPicture
import org.jaudiotagger.audio.mp3.MP3File
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.id3.ID3v22Tag
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.id3.ID3v24Tag
import org.jaudiotagger.tag.images.AndroidArtwork
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentFieldKey
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag
import org.jaudiotagger.tag.vorbiscomment.util.Base64Coder
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 使用 jaudiotagger 写入内嵌元数据：MP3（ID3v2.3 APIC / JPEG）与 FLAC（PICTURE / JPEG）分支处理；
 * m4a 等尝试通用封面字段；其余格式仅写文本标签。
 */
object AudioMetadataEmbedder {
    private const val MAX_COVER_DIMENSION = 1024
    private const val MAX_FLAC_PICTURE_BYTES = 15 * 1024 * 1024

    init {
        TagOptionSingleton.getInstance().isAndroid = true
    }

    private data class EncodedCover(
        val bytes: ByteArray,
        val mimeType: String,
        val width: Int,
        val height: Int,
    )

    private data class EmbedOutcome(
        val warning: String?,
        val coverWritten: Boolean,
        val sourceWritten: Boolean,
        val qualityWritten: Boolean = false,
    )

    /** 清理 UTF-8/UTF-16 BOM 与 CRLF，避免 ID3 UTF-16 回读剥离 BOM 导致写后校验失败。 */
    @JvmStatic
    fun sanitizeText(raw: String?): String =
        raw.orEmpty()
            .replace("\uFEFF", "")
            .replace("\uFFFE", "")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()

    @JvmStatic
    @JvmOverloads
    @Throws(Exception::class)
    fun embed(
        file: File,
        title: String,
        artist: String,
        album: String?,
        lyric: String?,
        coverBytes: ByteArray?,
        sourceInfo: String? = null,
        qualityInfo: String? = null,
        maxCoverDimension: Int = MAX_COVER_DIMENSION,
    ): String? = embedInternal(
        file, title, artist, album, lyric, coverBytes, sourceInfo, qualityInfo, maxCoverDimension,
    ).warning

    /** 下载也只改同目录副本，标签失败时保留刚下载的原音频。 */
    @JvmStatic
    @JvmOverloads
    fun embedSafely(
        file: File,
        title: String,
        artist: String,
        album: String?,
        lyric: String?,
        coverBytes: ByteArray?,
        sourceInfo: String?,
        qualityInfo: String? = null,
    ): String? {
        var outcome = EmbedOutcome(warning = null, coverWritten = false, sourceWritten = false, qualityWritten = false)
        AudioFileTransaction.replace(file, { staging ->
            outcome = embedInternal(staging, title, artist, album, lyric, coverBytes, sourceInfo, qualityInfo)
        }, { candidate ->
            AudioMetadataVerifier.verify(
                candidate,
                title,
                artist,
                album,
                lyric,
                expectedCover = outcome.coverWritten,
                expectedSourceInfo = sourceInfo.takeIf { outcome.sourceWritten },
                expectedQualityInfo = qualityInfo.takeIf { outcome.qualityWritten },
            )
        })
        return outcome.warning
    }

    private fun embedInternal(
        file: File,
        title: String,
        artist: String,
        album: String?,
        lyric: String?,
        coverBytes: ByteArray?,
        sourceInfo: String?,
        qualityInfo: String? = null,
        maxCoverDimension: Int = MAX_COVER_DIMENSION,
    ): EmbedOutcome {
        TagOptionSingleton.getInstance().isAndroid = true
        val titleStr = sanitizeText(title)
        val artistStr = sanitizeText(artist)
        val albumStr = sanitizeText(album)
        val lyricStr = sanitizeText(lyric)
        val sourceStr = sanitizeText(sourceInfo)
        val qualityStr = AudioQualityTag.normalize(sanitizeText(qualityInfo)).orEmpty()
        val hasCover = coverBytes != null && coverBytes.isNotEmpty()
        if (titleStr.isEmpty() && artistStr.isEmpty() && albumStr.isEmpty() &&
            lyricStr.isEmpty() && !hasCover && sourceStr.isEmpty() && qualityStr.isEmpty()) {
            return EmbedOutcome(warning = null, coverWritten = false, sourceWritten = false, qualityWritten = false)
        }

        val ext = file.extension.lowercase()
        val audioFile = AudioFileIO.read(file)
        // 创建后必须挂回 AudioFile；仅 getTagOrCreateDefault 不会保存新标签。
        val originalTag = audioFile.tagOrCreateDefault
        val tag = when {
            audioFile is MP3File && !audioFile.hasID3v2Tag() ->
                audioFile.getID3v1Tag()?.let { ID3v23Tag(it) } ?: ID3v23Tag()
            originalTag is ID3v22Tag -> ID3v23Tag(originalTag)
            audioFile is MP3File && originalTag is ID3v24Tag -> ID3v23Tag(originalTag)
            else -> originalTag
        }
        audioFile.tag = tag

        if (titleStr.isNotEmpty()) tag.setField(FieldKey.TITLE, titleStr)
        if (artistStr.isNotEmpty()) tag.setField(FieldKey.ARTIST, artistStr)
        if (albumStr.isNotEmpty()) tag.setField(FieldKey.ALBUM, albumStr)
        if (lyricStr.isNotEmpty()) {
            // 清除旧 USLT 帧，避免原文件含非空 description 的歌词帧排在前面导致回读校验命中旧帧。
            runCatching { tag.deleteField(FieldKey.LYRICS) }
            tag.setField(FieldKey.LYRICS, lyricStr)
        }

        val warnings = mutableListOf<String>()
        var coverWritten = false
        val targetMaxCoverDim = maxCoverDimension.coerceIn(128, 2048)
        if (hasCover) {
            val cover = coverBytes!!
            when (ext) {
                "flac" -> {
                    coverWritten = attachFlacPicture(tag, cover, targetMaxCoverDim)
                    if (!coverWritten) warnings += "封面处理失败"
                }
                "ogg" -> {
                    coverWritten = attachVorbisPicture(tag, cover, targetMaxCoverDim)
                    if (!coverWritten) warnings += "封面处理失败"
                }
                "mp3", "m4a", "mp4" -> {
                    coverWritten = attachId3Picture(tag, cover, targetMaxCoverDim)
                    if (!coverWritten) warnings += "封面处理失败"
                }
                else -> { /* wav/wma 等仅写字段，不强行写图 */ }
            }
        }

        var sourceWritten = false
        if (sourceStr.isNotEmpty()) {
            try {
                AudioSourceTag.write(tag, sourceStr)
                sourceWritten = true
            } catch (error: Exception) {
                warnings += "来源字段写入失败：${error.message ?: "当前格式不支持"}"
            }
        }

        var qualityWritten = false
        if (qualityStr.isNotEmpty()) {
            try {
                AudioQualityTag.write(tag, qualityStr)
                qualityWritten = true
            } catch (_: Exception) {
                // 音质字段为辅助元数据，格式不支持时不阻断主流程。
            }
        }

        audioFile.commit()
        return EmbedOutcome(
            warning = warnings.takeIf { it.isNotEmpty() }?.joinToString("；"),
            coverWritten = coverWritten,
            sourceWritten = sourceWritten,
            qualityWritten = qualityWritten,
        )
    }

    private fun attachId3Picture(tag: Tag, coverBytes: ByteArray, maxDimension: Int): Boolean {
        val encoded = encodeCoverForEmbedding(coverBytes, maxDimension) ?: return false
        tag.deleteArtworkField()
        val artwork = AndroidArtwork()
        artwork.binaryData = encoded.bytes
        artwork.mimeType = encoded.mimeType
        artwork.pictureType = 3
        artwork.description = ""
        tag.setField(artwork)
        return true
    }

    private fun attachFlacPicture(tag: Tag, coverBytes: ByteArray, maxDimension: Int): Boolean {
        val flacTag = tag as? FlacTag ?: return false
        val encoded = encodeCoverForEmbedding(coverBytes, maxDimension) ?: return false
        if (encoded.bytes.size > MAX_FLAC_PICTURE_BYTES) return false
        val picture = MetadataBlockDataPicture(
            encoded.bytes,
            3,
            encoded.mimeType,
            "",
            encoded.width,
            encoded.height,
            24,
            0,
        )
        flacTag.deleteArtworkField()
        flacTag.setField(picture)
        return true
    }

    private fun attachVorbisPicture(tag: Tag, coverBytes: ByteArray, maxDimension: Int): Boolean {
        val vorbisTag = tag as? VorbisCommentTag ?: return false
        val encoded = encodeCoverForEmbedding(coverBytes, maxDimension) ?: return false
        if (encoded.bytes.size > MAX_FLAC_PICTURE_BYTES) return false
        val picture = MetadataBlockDataPicture(
            encoded.bytes,
            3,
            encoded.mimeType,
            "",
            encoded.width,
            encoded.height,
            24,
            0,
        )
        val base64 = String(Base64Coder.encode(picture.rawContent))
        vorbisTag.deleteArtworkField()
        vorbisTag.setField(vorbisTag.createField(VorbisCommentFieldKey.METADATA_BLOCK_PICTURE, base64))
        return true
    }

    private fun encodeCoverForEmbedding(raw: ByteArray, maxDimension: Int): EncodedCover? {
        decodeWithAndroidBitmap(raw, maxDimension)?.let { return it }
        return inspectRawStandardImage(raw)
    }

    private fun decodeWithAndroidBitmap(raw: ByteArray, maxDimension: Int): EncodedCover? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sampleSize = 1
        while (maxOf(rawW / sampleSize, rawH / sampleSize) >= maxDimension * 2) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, decodeOpts) ?: return null
        var bitmap = decoded
        try {
            val maxSide = maxOf(bitmap.width, bitmap.height)
            if (maxSide > maxDimension) {
                val scale = maxDimension.toFloat() / maxSide.toFloat()
                val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
                val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
                if (scaled !== bitmap) {
                    if (!bitmap.isRecycled) bitmap.recycle()
                    bitmap = scaled
                }
            }
            val w = bitmap.width
            val h = bitmap.height
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)) return null
            val bytes = out.toByteArray()
            if (bytes.isEmpty()) return null
            return EncodedCover(bytes, "image/jpeg", w, h)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    /** 兜底识别标准 JPEG/PNG（兼顾无 Android 图形栈的 JVM 单元测试）。 */
    private fun inspectRawStandardImage(raw: ByteArray): EncodedCover? {
        if (raw.size < 16 || raw.size > MAX_FLAC_PICTURE_BYTES) return null
        if (raw[0] == 0x89.toByte() && raw[1] == 0x50.toByte() &&
            raw[2] == 0x4E.toByte() && raw[3] == 0x47.toByte() && raw.size >= 24) {
            val w = readIntBE(raw, 16)
            val h = readIntBE(raw, 20)
            if (w > 0 && h > 0) return EncodedCover(raw, "image/png", w, h)
        }
        if (raw[0] == 0xFF.toByte() && raw[1] == 0xD8.toByte()) {
            val dims = parseJpegDimensions(raw)
            return EncodedCover(raw, "image/jpeg", dims?.first ?: 0, dims?.second ?: 0)
        }
        return null
    }

    private fun parseJpegDimensions(data: ByteArray): Pair<Int, Int>? {
        var offset = 2
        while (offset + 4 < data.size) {
            if (data[offset] != 0xFF.toByte()) break
            while (offset < data.size && data[offset] == 0xFF.toByte()) offset++
            if (offset >= data.size) break
            val marker = data[offset].toInt() and 0xFF
            offset++
            if (marker == 0xD9 || marker == 0xDA) break
            if (offset + 2 > data.size) break
            val segLen = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
            if (segLen < 2 || offset + segLen > data.size) break
            if (marker in setOf(0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF) &&
                segLen >= 7) {
                val h = ((data[offset + 3].toInt() and 0xFF) shl 8) or (data[offset + 4].toInt() and 0xFF)
                val w = ((data[offset + 5].toInt() and 0xFF) shl 8) or (data[offset + 6].toInt() and 0xFF)
                if (w > 0 && h > 0) return w to h
            }
            offset += segLen
        }
        return null
    }

    private fun readIntBE(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)
}
