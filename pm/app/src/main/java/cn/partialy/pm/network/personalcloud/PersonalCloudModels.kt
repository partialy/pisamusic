package cn.partialy.pm.network.personalcloud

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.local.LocalAudioGrade

enum class PersonalCloudPlatform(
    val sourceKey: String,
    val tagLabel: String,
    val songType: SongType,
) {
    KG(sourceKey = "kg", tagLabel = "KC", songType = SongType.KG),
    WY(sourceKey = "wy", tagLabel = "YC", songType = SongType.WY),
    ;

    companion object {
        fun fromSourceKey(key: String?): PersonalCloudPlatform? =
            entries.firstOrNull { it.sourceKey.equals(key?.trim(), ignoreCase = true) }
    }
}

data class PersonalCloudCapacity(
    val totalSongs: Int,
    val usedBytes: Long,
    val maxBytes: Long,
)

data class PersonalCloudTrack(
    val platform: PersonalCloudPlatform,
    val stableKey: String,
    val song: SongInfo,
    val audioGrade: LocalAudioGrade?,
    val fileSizeBytes: Long,
    val addTimeMs: Long,
    val kgKvId: String? = null,
    val kgHash: String? = null,
    val kgRawName: String? = null,
    val kgAudioId: String? = null,
    val kgAlbumAudioId: String? = null,
    val kgExt: String? = null,
    val wySongId: String? = null,
    val wyPcId: String? = null,
    val wyMatchType: String? = null,
    val wyFileName: String? = null,
)

data class PersonalCloudPageResult(
    val tracks: List<PersonalCloudTrack>,
    val capacity: PersonalCloudCapacity,
    val hasMore: Boolean,
    val listVer: Long? = null,
)

data class PersonalCloudPlayUrlResult(
    val url: String,
    val backupUrl: String? = null,
    val ext: String? = null,
    val bitrate: Int? = null,
    val size: Long? = null,
)

data class PersonalCloudDeleteResult(
    val succeededKeys: Set<String>,
    val failedCount: Int,
)

class PersonalCloudAuthExpiredException(message: String) : IllegalStateException(message)
