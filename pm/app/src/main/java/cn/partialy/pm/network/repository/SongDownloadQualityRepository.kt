package cn.partialy.pm.network.repository

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.DeviceBoundSystemRequest
import com.google.gson.JsonObject
import javax.inject.Inject
import javax.inject.Singleton
import retrofit2.HttpException

@Singleton
class SongDownloadQualityRepository @Inject constructor(
    private val api: SystemApiService,
    private val deviceRequest: DeviceBoundSystemRequest,
) {
    companion object {
        fun supports(type: SongType) = type in setOf(SongType.KG, SongType.KGL, SongType.WY, SongType.QQ)
    }

    suspend fun query(song: SongInfo): Map<String, JsonObject> {
        require(supports(song.type))
        val source = song.type.toCanonicalSource()
        val extra = song.musicServiceExtra.orEmpty()
        val id = if (song.type == SongType.QQ) extra["songmid"] ?: song.id else song.id
        fun numeric(key: String) = extra[key]?.takeIf { it.matches(Regex("[0-9]{1,20}")) }
        return deviceRequest.execute { authorization, token ->
            val headers = buildMap {
                put("x-pm-device-token", token)
                if (authorization != null) put("Authorization", authorization)
            }
            val kg = song.type == SongType.KG || song.type == SongType.KGL
            val response = api.getDownloadSongQualities(source, headers, id.trim(),
                if (kg) numeric("album_id") else null,
                if (kg) numeric("album_audio_id") else null)
            if (!response.isSuccessful) throw HttpException(response)
            val root = requireNotNull(response.body())
            check(root.get("code")?.asInt == 0)
            val data = root.getAsJsonObject("data")
            check(data.get("source")?.asString == source && data.get("songId")?.asString.equals(id.trim(), true))
            val result = linkedMapOf<String, JsonObject>()
            for (element in data.getAsJsonArray("qualities")) {
                val q = element.asJsonObject
                if (q.get("exists")?.takeUnless { it.isJsonNull }?.asBoolean != true) continue
                val value = q.get("quality").asString
                val prefix = if (source == "wy") "wy-level" else source
                result["$prefix:$value"] = q
                if (source == "wy") {
                    if (value == "standard") result["wy-br:128000"] = q
                    if (value == "higher") result["wy-br:192000"] = q
                    if (value == "exhigh") result["wy-br:320000"] = q
                    if (value == "lossless") result["wy-br:999000"] = q
                }
            }
            result
        }
    }
}
