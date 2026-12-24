package cn.partialy.pm.recognition

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import java.util.Locale

data class AudioMatchRequest(
    val pcmBase64: String,
    val mode: String = "dual",
)

data class AudioMatchResponse(
    val code: Int = 0,
    val msg: String? = null,
    val success: Boolean = false,
    val data: AudioMatchResultDto? = null,
)

data class AudioMatchResultDto(
    val primary: AudioMatchTrackDto? = null,
    val candidates: List<AudioMatchTrackDto> = emptyList(),
    val sources: AudioMatchSourcesDto? = null,
)

data class AudioMatchSourcesDto(
    val wy: AudioMatchSourceStatusDto? = null,
    val kg: AudioMatchSourceStatusDto? = null,
)

data class AudioMatchSourceStatusDto(
    val attempted: Boolean = false,
    val matched: Boolean = false,
    val count: Int = 0,
    val error: String? = null,
)

data class AudioMatchTrackDto(
    val source: String = "",
    val id: String = "",
    val name: String = "",
    val artist: String = "",
    val artists: List<String> = emptyList(),
    val album: String = "",
    val coverUrl: String = "",
    val durationMs: Long? = null,
    val startTimeMs: Long? = null,
    val kgMixSongId: String? = null,
    val dist: String? = null,
) {
    fun toSongInfo(): SongInfo? {
        val songType = when (source.trim().lowercase(Locale.ROOT)) {
            "wy" -> SongType.WY
            "kg" -> SongType.KG
            else -> return null
        }
        val cleanId = id.trim()
        val cleanName = name.trim()
        if (cleanId.isEmpty() || cleanName.isEmpty()) return null
        val durationSec = durationMs?.takeIf { it > 0L }?.let { ((it + 500L) / 1000L).toInt().coerceAtLeast(1) }
        return SongInfo(
            id = cleanId,
            type = songType,
            name = cleanName,
            artist = artist.ifBlank { artists.joinToString(" / ") },
            coverUrl = coverUrl,
            album = album.takeIf { it.isNotBlank() },
            duration = durationSec,
            kgMixSongId = kgMixSongId?.takeIf { it.isNotBlank() },
        )
    }

    fun formattedOffset(): String? {
        val ms = startTimeMs ?: return null
        if (ms <= 0L) return null
        val totalSec = ms / 1000L
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d", min, sec)
    }
}

data class SongRecognitionHistoryItem(
    val recordId: String,
    val recognizedAt: Long,
    val track: AudioMatchTrackDto,
)
