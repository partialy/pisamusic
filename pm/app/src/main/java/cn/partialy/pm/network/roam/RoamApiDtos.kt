package cn.partialy.pm.network.roam

import androidx.annotation.Keep
import cn.partialy.pm.model.ArtistRef
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.qq.QqSongDto
import cn.partialy.pm.network.wy.WySongDto
import com.google.gson.annotations.SerializedName

@Keep
data class WyStyleSongResponse(
    val code: Int? = null,
    val data: WyStyleSongData? = null,
)

@Keep
data class WyStyleSongData(
    val page: WyStyleSongPage? = null,
    val songs: List<WySongDto>? = null,
)

@Keep
data class WyStyleSongPage(
    val cursor: Int? = null,
    val size: Int? = null,
    val total: Int? = null,
    val more: Boolean? = null,
)

@Keep
data class QqRadarRecommendData(
    val songs: List<QqSongDto>? = null,
    @SerializedName("has_more") val hasMore: Boolean? = null,
)

/**
 * 将网易云曲风接口返回的歌曲 DTO 转为标准 [SongInfo]。
 */
fun WySongDto.toRoamSongInfoOrNull(): SongInfo? {
    if (id <= 0L) return null
    val title = name.trim()
    if (title.isBlank()) return null
    val artist = ar
        .mapNotNull { it.name.trim().takeIf(String::isNotBlank) }
        .joinToString(" / ")
    val rawCover = al?.picUrl?.trim().orEmpty()
    val coverUrl = when {
        rawCover.startsWith("//") -> "https:$rawCover"
        rawCover.startsWith("http://") -> "https://${rawCover.removePrefix("http://")}"
        else -> rawCover
    }
    val durationMs = dt?.takeIf { it > 0L } ?: duration?.takeIf { it > 0L }
    val durationSec = durationMs?.let { (it / 1000L).toInt().takeIf { sec -> sec > 0 } }
    val artistRefs = ar
        .mapNotNull { ArtistRef.create(SongType.WY, it.id.takeIf { aid -> aid > 0L }?.toString(), it.name) }
        .distinctBy { it.key }
        .takeIf { it.isNotEmpty() }
    return SongInfo(
        id = id.toString(),
        type = SongType.WY,
        name = title,
        artist = artist,
        coverUrl = coverUrl,
        album = al?.name?.trim()?.takeIf(String::isNotBlank),
        duration = durationSec,
        durationMs = durationMs,
        artists = artistRefs,
    )
}
