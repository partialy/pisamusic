package cn.partialy.pm.network.qq

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import java.util.Locale

internal val qqPlaybackFieldNames = setOf(
    "songmid",
    "song_id",
    "media_mid",
    "song_type",
    "album_mid",
)

private val qqMidPattern = Regex("[A-Za-z0-9]{1,32}")
private val qqNumericIdPattern = Regex("\\d{1,20}")
private val qqSongTypePattern = Regex("\\d{1,4}")
private const val QQ_COVER_HOST = "y.gtimg.cn"

internal fun isValidQqSongMid(value: String?): Boolean {
    val trimmed = value?.trim().orEmpty()
    return qqMidPattern.matches(trimmed) && !qqNumericIdPattern.matches(trimmed)
}

internal fun isValidQqMediaMid(value: String?): Boolean {
    val trimmed = value?.trim().orEmpty()
    return qqMidPattern.matches(trimmed)
}

internal fun isValidQqSongId(value: String?): Boolean {
    val trimmed = value?.trim().orEmpty()
    return qqNumericIdPattern.matches(trimmed)
}

internal fun normalizeQqSongType(value: String?): String? {
    val trimmed = value?.trim().orEmpty()
    if (!qqSongTypePattern.matches(trimmed)) return null
    val num = trimmed.toIntOrNull() ?: return null
    return if (num in 0..1000) num.toString() else null
}

/**
 * 清洗并保留 QQ 取链与封面兜底所需的稳定元数据字段，拒绝临时地址与认证字段。
 */
internal fun Map<String, String>.qqPlaybackFields(): Map<String, String>? {
    if (isEmpty()) return null
    val out = LinkedHashMap<String, String>(5)
    get("songmid")?.trim()?.takeIf(::isValidQqMediaMid)?.let { out["songmid"] = it }
    get("media_mid")?.trim()?.takeIf(::isValidQqMediaMid)?.let { out["media_mid"] = it }
    get("album_mid")?.trim()?.takeIf(::isValidQqMediaMid)?.let { out["album_mid"] = it }
    get("song_id")?.trim()?.takeIf(::isValidQqSongId)?.let { out["song_id"] = it }
    normalizeQqSongType(get("song_type"))?.let { out["song_type"] = it }
    return out.takeIf { it.isNotEmpty() }
}

internal fun SongInfo.qqPlaybackExtra(): Map<String, String>? {
    if (type != SongType.QQ) return null
    val merged = LinkedHashMap<String, String>(5)
    musicServiceExtra?.qqPlaybackFields()?.let(merged::putAll)
    val trimmedId = id.trim()
    if (isValidQqSongMid(trimmedId)) {
        merged.putIfAbsent("songmid", trimmedId)
    }
    return merged.takeIf { it.isNotEmpty() }
}

internal fun normalizeQqPmidToMid(pmid: String?): String? {
    val clean = pmid?.trim().orEmpty().substringBefore('_')
    return clean.takeIf(::isValidQqMediaMid)
}

internal fun buildQqAlbumCoverUrl(albumMid: String?, size: Int = 300): String {
    val cleanMid = albumMid?.trim().orEmpty()
    if (!isValidQqMediaMid(cleanMid)) return ""
    val normalizedSize = when (size) {
        150, 300, 500, 800 -> size
        else -> 300
    }
    return String.format(
        Locale.ROOT,
        "https://%s/music/photo_new/T002R%dx%dM000%s.jpg",
        QQ_COVER_HOST,
        normalizedSize,
        normalizedSize,
        cleanMid,
    )
}

internal fun buildQqSingerCoverUrl(singerMid: String?, size: Int = 300): String {
    val cleanMid = singerMid?.trim().orEmpty()
    if (!isValidQqMediaMid(cleanMid)) return ""
    val normalizedSize = when (size) {
        150, 300, 500, 800 -> size
        else -> 300
    }
    return String.format(
        Locale.ROOT,
        "https://%s/music/photo_new/T001R%dx%dM000%s.jpg",
        QQ_COVER_HOST,
        normalizedSize,
        normalizedSize,
        cleanMid,
    )
}

/**
 * 封面优先级：专辑 mid → 剥离后缀的专辑 pmid → 首个有效歌手 mid / 剥离后缀的歌手 pmid。
 * 注意：pmid 仅用于封面构图，禁止写入取链元数据 album_mid。
 */
internal fun resolveQqTrackCoverUrl(
    album: QqAlbumDto?,
    singers: List<QqSingerDto>?,
    size: Int = 300,
): String {
    album?.mid?.trim()?.takeIf(::isValidQqMediaMid)?.let { return buildQqAlbumCoverUrl(it, size) }
    normalizeQqPmidToMid(album?.pmid)?.let { return buildQqAlbumCoverUrl(it, size) }
    singers.orEmpty().forEach { singer ->
        val singerMid = singer.mid?.trim()?.takeIf(::isValidQqMediaMid)
            ?: normalizeQqPmidToMid(singer.pmid)
        if (singerMid != null) return buildQqSingerCoverUrl(singerMid, size)
    }
    return ""
}
