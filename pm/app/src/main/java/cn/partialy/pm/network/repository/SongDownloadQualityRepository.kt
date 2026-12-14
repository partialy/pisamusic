package cn.partialy.pm.network.repository

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.DeviceBoundSystemRequest
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicApiOperation
import cn.partialy.pm.network.config.MusicApiRoute
import cn.partialy.pm.network.config.MusicApiRoutePolicy
import cn.partialy.pm.network.config.logMusicApiRoute
import cn.partialy.pm.network.nativeapi.NativeMusicClient
import cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile
import cn.partialy.pm.network.nativeapi.qq.QqNativeClient
import com.google.gson.JsonObject
import javax.inject.Inject
import javax.inject.Singleton
import retrofit2.HttpException

@Singleton
class SongDownloadQualityRepository @Inject constructor(
    private val api: SystemApiService,
    private val deviceRequest: DeviceBoundSystemRequest,
    private val configManager: ConfigManager,
    private val native: NativeMusicClient,
    private val qqNative: QqNativeClient,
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

        val ticket = configManager.musicApiRouteTicket()
        val decision = MusicApiRoutePolicy.decide(ticket, source, MusicApiOperation.QUALITY_INFO)
        logMusicApiRoute(ticket, source, MusicApiOperation.QUALITY_INFO, decision.route, protocolSource = decision.protocolSource)

        if (decision.route == MusicApiRoute.DIRECT) {
            val entries = when (song.type) {
                SongType.KG -> native.queryKgDownloadQualities(
                    id.trim(),
                    numeric("album_id"),
                    numeric("album_audio_id"),
                    KgProtocolProfile.KG,
                    decision.cacheNamespace,
                )
                SongType.KGL -> native.queryKgDownloadQualities(
                    id.trim(),
                    numeric("album_id"),
                    numeric("album_audio_id"),
                    KgProtocolProfile.KL,
                    decision.cacheNamespace,
                )
                SongType.WY -> native.queryWyDownloadQualities(id.trim(), decision.cacheNamespace)
                SongType.QQ -> qqNative.queryDownloadQualities(id.trim(), decision.cacheNamespace)
                else -> emptyList()
            }
            configManager.requireMusicApiRouteCurrent(ticket)
            return indexQualities(source, entries)
        }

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
            val entries = data.getAsJsonArray("qualities").map { it.asJsonObject }
            indexQualities(source, entries)
        }.also { configManager.requireMusicApiRouteCurrent(ticket) }
    }

    private fun indexQualities(source: String, entries: List<JsonObject>): Map<String, JsonObject> {
        val result = linkedMapOf<String, JsonObject>()
        for (q in entries) {
            if (q.get("exists")?.takeUnless { it.isJsonNull }?.asBoolean != true) continue
            val value = q.get("quality")?.takeUnless { it.isJsonNull }?.asString ?: continue
            val prefix = if (source == "wy") "wy-level" else source
            result["$prefix:$value"] = q
            if (source == "wy") {
                if (value == "standard") result["wy-br:128000"] = q
                if (value == "higher") result["wy-br:192000"] = q
                if (value == "exhigh") result["wy-br:320000"] = q
                if (value == "lossless") result["wy-br:999000"] = q
            }
        }
        return result
    }
}
