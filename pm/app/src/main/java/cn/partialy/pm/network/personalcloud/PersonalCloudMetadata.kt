package cn.partialy.pm.network.personalcloud

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType

object PersonalCloudMetadata {
    const val KEY_IS_PERSONAL_CLOUD = "pm_personal_cloud"
    const val KEY_PLATFORM = "pm_pc_platform"
    const val KEY_KG_HASH = "pm_pc_kg_hash"
    const val KEY_KG_NAME = "pm_pc_kg_name"
    const val KEY_KG_AUDIO_ID = "pm_pc_kg_audio_id"
    const val KEY_KG_ALBUM_AUDIO_ID = "pm_pc_kg_album_audio_id"
    const val KEY_KG_KV_ID = "pm_pc_kg_kv_id"
    const val KEY_KG_EXT = "pm_pc_kg_ext"
    const val KEY_WY_SONG_ID = "pm_pc_wy_song_id"
    const val KEY_WY_PC_ID = "pm_pc_wy_pc_id"
    const val KEY_WY_MATCH_TYPE = "pm_pc_wy_match_type"

    private val allowedKeys = setOf(
        KEY_IS_PERSONAL_CLOUD,
        KEY_PLATFORM,
        KEY_KG_HASH,
        KEY_KG_NAME,
        KEY_KG_AUDIO_ID,
        KEY_KG_ALBUM_AUDIO_ID,
        KEY_KG_KV_ID,
        KEY_KG_EXT,
        KEY_WY_SONG_ID,
        KEY_WY_PC_ID,
        KEY_WY_MATCH_TYPE,
    )

    fun filterFields(extra: Map<String, String>): Map<String, String>? {
        if (extra[KEY_IS_PERSONAL_CLOUD] != "1") return null
        return extra.filterKeys { it in allowedKeys }.takeIf { it.isNotEmpty() }
    }
}

val SongInfo.isPersonalCloud: Boolean
    get() = (type == SongType.KG || type == SongType.WY) &&
        musicServiceExtra?.get(PersonalCloudMetadata.KEY_IS_PERSONAL_CLOUD) == "1"

val SongInfo.personalCloudPlatform: PersonalCloudPlatform?
    get() {
        if (!isPersonalCloud) return null
        return PersonalCloudPlatform.fromSourceKey(musicServiceExtra?.get(PersonalCloudMetadata.KEY_PLATFORM))
            ?: when (type) {
                SongType.KG -> PersonalCloudPlatform.KG
                SongType.WY -> PersonalCloudPlatform.WY
                else -> null
            }
    }

fun Map<String, String>.personalCloudPlaybackFields(): Map<String, String>? =
    PersonalCloudMetadata.filterFields(this)
