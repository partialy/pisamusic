package cn.partialy.pm.network.api

import androidx.annotation.Keep
import com.google.gson.annotations.SerializedName

enum class KgLiteQualityState(val wireValue: String) {
    AVAILABLE("available"),
    LOCKED("locked"),
    MISSING("missing"),
    UNKNOWN("unknown"),
    ;

    companion object {
        fun fromWire(raw: String?): KgLiteQualityState = when (raw?.trim()?.lowercase()) {
            "available" -> AVAILABLE
            "locked" -> LOCKED
            "missing" -> MISSING
            else -> UNKNOWN
        }
    }
}

@Keep
data class KgLiteQualityItemDto(
    val key: String = "",
    val value: String = "",
    val state: String = "unknown",
    val exists: Boolean = false,
    val obtainable: Boolean = false,
    val needVip: Boolean = false,
    val requireVipType: String? = null,
    val freeListen: Boolean = false,
    val rawStatus: Int? = null,
    val failProcess: Int? = null,
    val bitrate: Int? = null,
    val extName: String? = null,
    val size: Long? = null,
) {
    fun parsedState(): KgLiteQualityState = KgLiteQualityState.fromWire(state)
}

@Keep
data class KgLiteSongQualitiesPayload(
    val songId: String = "",
    val qualities: List<KgLiteQualityItemDto> = emptyList(),
)

/**
 * 兼容标准系统响应信封 `{ success, code, msg, data: { songId, qualities } }`
 * 以及直接返回 `{ songId, qualities }` 的结构。
 */
@Keep
data class KgLiteSongQualitiesResponse(
    val success: Boolean? = null,
    val code: Int? = null,
    val msg: String? = null,
    val data: KgLiteSongQualitiesPayload? = null,
    @SerializedName("songId") val rootSongId: String? = null,
    @SerializedName("qualities") val rootQualities: List<KgLiteQualityItemDto>? = null,
) {
    fun resolvePayload(): KgLiteSongQualitiesPayload? {
        if (success == false) return null
        if (code != null && code != 0) return null
        data?.let { return it }
        if (rootQualities != null) {
            return KgLiteSongQualitiesPayload(
                songId = rootSongId.orEmpty(),
                qualities = rootQualities,
            )
        }
        return null
    }
}
