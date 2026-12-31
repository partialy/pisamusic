package cn.partialy.pm.utils

import cn.partialy.pm.model.SongType
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagTextField
import org.jaudiotagger.tag.asf.AsfTag
import org.jaudiotagger.tag.asf.AsfTagTextField
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.id3.AbstractID3v2Frame
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.ID3v22Tag
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.id3.Id3SupportingTag
import org.jaudiotagger.tag.id3.framebody.FrameBodyTXXX
import org.jaudiotagger.tag.mp4.Mp4Tag
import org.jaudiotagger.tag.mp4.field.Mp4TagReverseDnsField
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag
import org.jaudiotagger.tag.wav.WavTag

/** 来源只写独立自定义字段，不占用用户的备注、标题等标准标签。 */
object AudioSourceTag {
    const val KEY = "pm-info"
    private const val MP4_ISSUER = "cn.partialy.pm"
    private const val MP4_KEY = "----:$MP4_ISSUER:$KEY"

    @JvmStatic
    fun value(source: SongType, songId: String): String? {
        val id = songId.trim()
        if (source == SongType.LOCAL || id.isEmpty()) return null
        return "${source.name.lowercase(java.util.Locale.ROOT)}:$id"
    }

    @JvmStatic
    fun read(tag: Tag?): String? = runCatching { readStrict(tag)?.takeIf(String::isNotEmpty) }.getOrNull()

    internal fun readStrict(tag: Tag?): String? =
        when (tag) {
            is AbstractID3v2Tag -> readId3(tag)
            is Id3SupportingTag -> tag.getID3Tag()?.let(::readId3)
            is Mp4Tag -> tag.fields.asSequence().filter { it.id == MP4_KEY }
                .mapNotNull { (it as? TagTextField)?.content }.uniqueValue()
            else -> tag?.fields?.asSequence()
                ?.filter { it.id.equals(KEY, ignoreCase = true) }
                ?.mapNotNull { (it as? TagTextField)?.content }
                ?.uniqueValue()
        }

    @JvmStatic
    fun write(tag: Tag, value: String) {
        require(value.isNotBlank()) { "来源标识为空" }
        when (tag) {
            is AbstractID3v2Tag -> writeId3(tag, value)
            is Id3SupportingTag -> {
                val original = tag.getID3Tag()
                val id3 = when (original) {
                    null -> ID3v23Tag()
                    is ID3v22Tag -> ID3v23Tag(original)
                    else -> original
                }
                tag.setID3Tag(id3)
                writeId3(id3, value)
                // WAV 的 INFO 块不支持任意长度键，确保独立 ID3 块实际写入。
                if (tag is WavTag) {
                    tag.syncToId3FromInfoIfEmpty()
                    tag.setExistingId3Tag(true)
                }
            }
            is FlacTag -> tag.setField(KEY, value)
            is VorbisCommentTag -> tag.setField(KEY, value)
            is Mp4Tag -> tag.setField(Mp4TagReverseDnsField(MP4_KEY, MP4_ISSUER, KEY, value))
            is AsfTag -> tag.setField(AsfTagTextField(KEY, value))
            else -> error("当前格式不支持来源字段")
        }
    }

    private fun readId3(tag: AbstractID3v2Tag): String? {
        val key = if (tag is ID3v22Tag) "TXX" else "TXXX"
        return tag.getFields(key).asSequence()
            .mapNotNull { (it as? AbstractID3v2Frame)?.body as? FrameBodyTXXX }
            .filter { it.description.equals(KEY, ignoreCase = true) }
            .map { it.firstTextValue }.uniqueValue()
    }

    private fun Sequence<String>.uniqueValue(): String? {
        val values = map(String::trim).filter(String::isNotEmpty).distinct().take(2).toList()
        require(values.size <= 1) { "来源字段存在冲突" }
        return values.firstOrNull()
    }

    private fun writeId3(tag: AbstractID3v2Tag, value: String) {
        val frame = tag.createFrame(if (tag is ID3v22Tag) "TXX" else "TXXX")
        // UTF-16 同时兼容 ID3v2.3 / 2.4，保留其他描述的 TXXX 帧。
        frame.body = FrameBodyTXXX(1.toByte(), KEY, value)
        tag.setField(frame)
    }
}

/**
 * 独立自定义音质字段 `pm-quality`，与 `pm-info` 同级存放，零破坏兼容旧端。
 * 仅在下载完成与手动修复信息时写入，扫描与播放均只读不写。
 */
object AudioQualityTag {
    const val KEY = "pm-quality"
    private const val MP4_ISSUER = "cn.partialy.pm"
    private const val MP4_KEY = "----:$MP4_ISSUER:$KEY"

    private val VALID_KEYS = setOf(
        "dsd", "32bit", "192k", "96k", "dolby", "hires", "24bit", "sq", "hq", "mp3", "aac", "ogg", "opus",
    )

    @JvmStatic
    fun normalize(raw: String?): String? {
        val v = raw?.trim()?.lowercase(java.util.Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
        return when (v) {
            "lossless", "flac" -> "sq"
            "spatial", "atmos" -> "dolby"
            "master" -> "96k"
            in VALID_KEYS -> v
            else -> null
        }
    }

    /** 将平台下载音质键（如 `wy-level:jymaster`、`kg:viper_atmos`、`qq:lossless`）归一化为标准 `pm-quality` 键。 */
    @JvmStatic
    fun fromDownloadQualityKey(qualityKey: String?): String? {
        val raw = qualityKey?.trim()?.lowercase(java.util.Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
        val value = raw.substringAfter(':', raw)
        return when (value) {
            "jymaster", "master", "viper_tape", "super" -> "96k"
            "dolby", "spatial", "jyeffect", "sky", "vivid", "viper_atmos", "atmos", "atmos_51", "atmos_71", "dts_x", "multichannel" -> "dolby"
            "hires", "high_res", "viper_hifi" -> "hires"
            "high" -> when {
                raw.startsWith("kg:") || raw.startsWith("kg-lite:") -> "hires"
                else -> "hq"
            }
            "lossless", "flac", "999000", "sq", "viper_clear" -> "sq"
            "320", "320000", "exhigh", "ogg_320", "ultra" -> "hq"
            "aac_48", "aac_96", "aac_192" -> "aac"
            "ogg_96", "ogg_192" -> "ogg"
            "128", "128000", "192000", "standard", "higher", "low" -> "mp3"
            else -> normalize(value)
        }
    }

    @JvmStatic
    fun read(tag: Tag?): String? = runCatching {
        val raw = when (tag) {
            is AbstractID3v2Tag -> readId3(tag)
            is Id3SupportingTag -> tag.getID3Tag()?.let(::readId3)
            is Mp4Tag -> tag.fields.asSequence().filter { it.id == MP4_KEY }
                .mapNotNull { (it as? TagTextField)?.content }.firstNonBlank()
            else -> tag?.fields?.asSequence()
                ?.filter { it.id.equals(KEY, ignoreCase = true) }
                ?.mapNotNull { (it as? TagTextField)?.content }
                ?.firstNonBlank()
        }
        normalize(raw)
    }.getOrNull()

    @JvmStatic
    fun write(tag: Tag, value: String) {
        val normalized = normalize(value) ?: error("无效音质标识: $value")
        when (tag) {
            is AbstractID3v2Tag -> writeId3(tag, normalized)
            is Id3SupportingTag -> {
                val original = tag.getID3Tag()
                val id3 = when (original) {
                    null -> ID3v23Tag()
                    is ID3v22Tag -> ID3v23Tag(original)
                    else -> original
                }
                tag.setID3Tag(id3)
                writeId3(id3, normalized)
                if (tag is WavTag) {
                    tag.syncToId3FromInfoIfEmpty()
                    tag.setExistingId3Tag(true)
                }
            }
            is FlacTag -> tag.setField(KEY, normalized)
            is VorbisCommentTag -> tag.setField(KEY, normalized)
            is Mp4Tag -> tag.setField(Mp4TagReverseDnsField(MP4_KEY, MP4_ISSUER, KEY, normalized))
            is AsfTag -> tag.setField(AsfTagTextField(KEY, normalized))
            else -> error("当前格式不支持音质字段")
        }
    }

    private fun readId3(tag: AbstractID3v2Tag): String? {
        val key = if (tag is ID3v22Tag) "TXX" else "TXXX"
        return tag.getFields(key).asSequence()
            .mapNotNull { (it as? AbstractID3v2Frame)?.body as? FrameBodyTXXX }
            .filter { it.description.equals(KEY, ignoreCase = true) }
            .map { it.firstTextValue }.firstNonBlank()
    }

    private fun Sequence<String>.firstNonBlank(): String? =
        map(String::trim).firstOrNull(String::isNotEmpty)

    private fun writeId3(tag: AbstractID3v2Tag, value: String) {
        val frame = tag.createFrame(if (tag is ID3v22Tag) "TXX" else "TXXX")
        frame.body = FrameBodyTXXX(1.toByte(), KEY, value)
        tag.setField(frame)
    }
}
