package cn.partialy.pm.network.personalcloud

import cn.partialy.pm.ui.local.LocalAudioGrade
import cn.partialy.pm.utils.SongCoverUrl
import java.util.Locale
import kotlin.math.roundToInt

object PersonalCloudFormatters {

    internal fun resolveKgCover(albumCover: String?, authorAvatars: Sequence<String?>): String =
        SongCoverUrl.getRawRemoteCover(albumCover).ifBlank {
            authorAvatars.map(SongCoverUrl::getRawRemoteCover).firstOrNull { it.isNotBlank() }.orEmpty()
        }

    fun formatPercentText(usedBytes: Long, maxBytes: Long): String {
        if (maxBytes <= 0L) return "—%"
        val pct = (usedBytes.coerceAtLeast(0L).toDouble() / maxBytes.toDouble()) * 100.0
        if (usedBytes > 0L && pct < 0.1) return "<0.1%"
        val clamped = pct.coerceIn(0.0, 100.0)
        val rounded = (clamped * 10.0).roundToInt() / 10.0
        val text = if (rounded % 1.0 == 0.0) rounded.toInt().toString() else String.format(Locale.US, "%.1f", rounded)
        return "$text%"
    }

    fun resolveProgressRatio(usedBytes: Long, maxBytes: Long): Float {
        if (maxBytes <= 0L) return 0f
        return (usedBytes.coerceAtLeast(0L).toDouble() / maxBytes.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    fun formatQuotaText(usedBytes: Long, maxBytes: Long): String {
        if (maxBytes <= 0L) return "— GB / — GB"
        return "${formatBinarySize(usedBytes.coerceAtLeast(0L))} / ${formatBinarySize(maxBytes)}"
    }

    fun formatBinarySize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L).toDouble()
        val gib = 1024.0 * 1024.0 * 1024.0
        val mib = 1024.0 * 1024.0
        val kib = 1024.0
        return when {
            safe >= gib -> "${formatNumber(safe / gib)} GB"
            safe >= mib -> "${formatNumber(safe / mib)} MB"
            safe >= kib -> "${formatNumber(safe / kib)} KB"
            else -> "${bytes.coerceAtLeast(0L)} B"
        }
    }

    private fun formatNumber(value: Double): String {
        val rounded = (value * 100.0).roundToInt() / 100.0
        return when {
            rounded % 1.0 == 0.0 -> rounded.toInt().toString()
            (rounded * 10.0) % 1.0 == 0.0 -> String.format(Locale.US, "%.1f", rounded)
            else -> String.format(Locale.US, "%.2f", rounded)
        }
    }

    /** 剥离 KG 云盘文件名后缀及重复的「歌手 - 」前缀，原始 name 仍保存在 metadata 中供取链使用。 */
    fun cleanKgDisplayTitle(rawName: String, artist: String): String {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) return "未知歌曲"
        val dotIndex = trimmed.lastIndexOf('.')
        val noExt = if (dotIndex > 0 && trimmed.substring(dotIndex + 1).lowercase(Locale.ROOT) in KNOWN_AUDIO_EXTENSIONS) {
            trimmed.substring(0, dotIndex).trim()
        } else {
            trimmed
        }
        val cleanArtist = artist.trim()
        if (cleanArtist.isNotEmpty()) {
            val prefix = "$cleanArtist - "
            if (noExt.startsWith(prefix, ignoreCase = true) && noExt.length > prefix.length) {
                return noExt.substring(prefix.length).trim()
            }
        }
        return noExt.ifEmpty { trimmed }
    }

    /** 仅根据可靠文件扩展名推断标签，绝不根据 KG bitrate=4 或 WY bitrate=999000 推断无损。 */
    fun inferGradeFromExtension(extOrFileName: String?): LocalAudioGrade? {
        val raw = extOrFileName?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (raw.isEmpty()) return null
        val ext = if ('.' in raw) raw.substringAfterLast('.') else raw
        return when (ext) {
            "flac" -> LocalAudioGrade.FLAC
            "mp3" -> LocalAudioGrade.MP3
            else -> null
        }
    }

    fun normalizeKgDurationMs(rawTimelen: Long): Long? {
        if (rawTimelen <= 0L) return null
        return if (rawTimelen > 10_000L) rawTimelen else rawTimelen * 1000L
    }

    private val KNOWN_AUDIO_EXTENSIONS = setOf(
        "mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "ape", "wma", "aiff", "dsf", "dff",
    )
}
