package cn.partialy.pm.network.metadata

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.config.MusicApiOperation
import cn.partialy.pm.network.config.MusicApiRoute
import cn.partialy.pm.network.config.MusicApiRoutePolicy
import cn.partialy.pm.network.config.logMusicApiRoute
import cn.partialy.pm.network.nativeapi.NativeMusicClient
import cn.partialy.pm.network.nativeapi.qq.QqNativeClient
import cn.partialy.pm.model.kglPlaybackFields
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.kw.KwRepository
import cn.partialy.pm.network.kw.KwSearchItem
import cn.partialy.pm.network.musicservice.MusicServiceApi
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.qq.QqApiService
import cn.partialy.pm.network.qq.QqTrackMapper
import cn.partialy.pm.network.search.toSearchTrackRow
import cn.partialy.pm.network.wy.WySongDto
import com.google.gson.Gson
import com.google.gson.JsonObject
import javax.inject.Inject
import javax.inject.Singleton

internal object ExactKwSongMatcher {
    fun find(rows: List<KwSearchItem>, id: String): KwSearchItem? =
        rows.take(20).firstOrNull { it.id.toString() == id }
}

/** 只恢复歌曲元数据，不取链。调用方独立指定业务能力。 */
@Singleton
class ExactSongMetadataRepository @Inject constructor(
    private val api: MusicServiceApi,
    private val qq: QqApiService,
    private val music: MusicServiceRepository,
    private val kw: KwRepository,
    private val config: ConfigManager,
    private val native: NativeMusicClient,
    private val qqNative: QqNativeClient,
) {
    suspend fun resolve(type: SongType, id: String, songName: String? = null,
        capability: MusicCapability = MusicCapability.SEARCH, fresh: Boolean = false): SongInfo {
        require(id.isNotBlank())
        require(capability == MusicCapability.SEARCH || capability == MusicCapability.PLAY || capability == MusicCapability.LYRICS)
        check(MusicSourceRuntime.can(type, capability)) { "当前音源已停用" }
        val runtime = config.getRuntimeBootstrapState()
        val ticket = config.musicApiRouteTicket()
        val decision = MusicApiRoutePolicy.decide(ticket, type.toCanonicalSource(), MusicApiOperation.METADATA)
        if (type in setOf(SongType.KG, SongType.KGL, SongType.WY, SongType.QQ)) {
            logMusicApiRoute(ticket, decision.source, decision.operation, decision.route)
        }
        val song = when (type) {
            SongType.KW -> {
                check(MusicSourceRuntime.can(type, MusicCapability.SEARCH) && runtime.musicSources?.kuwo?.legacySearch != false) { "酷我 W 搜索已停用" }
                val result = kw.search(requireNotNull(songName), page = 1, limit = 20, forceRefresh = fresh).getOrThrow()
                ExactKwSongMatcher.find(result.list, id)
                    ?.toSearchTrackRow()?.toSongInfo() ?: error("前20首搜索结果中未找到该歌曲")
            }
            SongType.KG, SongType.KGL -> if (decision.route == MusicApiRoute.DIRECT) {
                native.exactKgHash(type, id, decision.cacheNamespace, fresh) { config.requireMusicApiRouteCurrent(ticket) }
            } else resolveKg(type, id, runtime)
            SongType.WY -> if (decision.route == MusicApiRoute.DIRECT) {
                native.exactWy(id, decision.cacheNamespace, fresh) { config.requireMusicApiRouteCurrent(ticket) }
                    ?: error("未找到指定歌曲")
            } else {
                val data = unwrap(api.nfcWyDetail(runtime, id))
                check(data.int("code") == 200) { "网易歌曲详情查询失败" }
                val item = data.getAsJsonArray("songs")?.firstOrNull {
                    it.isJsonObject && it.asJsonObject.str("id") == id
                } ?: error("未找到指定歌曲")
                Gson().fromJson(item, WySongDto::class.java).toSearchTrackRow()?.toSongInfo()
                    ?: error("歌曲信息不完整")
            }
            SongType.QQ -> if (decision.route == MusicApiRoute.DIRECT) {
                val dto = qqNative.querySongDetail(id)?.takeIf {
                    if (id.all(Char::isDigit)) it.id?.toString() == id else it.mid == id
                }
                dto?.let(QqTrackMapper::toSearchTrackRow)?.toSongInfo() ?: error("未找到指定歌曲")
            } else {
                val active = music.runtimeFor(MusicServiceSource.QQ, capability) ?: error("QQ 音乐已停用")
                val dto = if (id.all(Char::isDigit)) {
                    qq.querySong(active, id).checkedData().tracks.orEmpty().firstOrNull { it.id?.toString() == id }
                } else qq.getSongDetail(active, id).checkedData().track?.takeIf { it.mid == id }
                dto?.let(QqTrackMapper::toSearchTrackRow)?.toSongInfo() ?: error("未找到指定歌曲")
            }
            else -> error("暂不支持该音源")
        }
        if (type in setOf(SongType.KG, SongType.KGL, SongType.WY, SongType.QQ)) config.requireMusicApiRouteCurrent(ticket)
        check(matches(type, id, song) && song.name.isNotBlank()) { "歌曲信息不完整或 ID 不一致" }
        return song
    }

    private suspend fun resolveKg(type: SongType, id: String, runtime: ConfigManager.RuntimeBootstrapState): SongInfo {
        val data = unwrap(api.nfcKgDetail(runtime, id))
        check(data.int("status") == 1 && data.int("error_code") == 0) { "酷狗歌曲详情查询失败" }
        val row = data.getAsJsonArray("data")?.firstOrNull {
            it.isJsonObject && it.asJsonObject.str("hash").equals(id, ignoreCase = true)
        }?.asJsonObject ?: error("未找到指定歌曲")
        val info = row.getAsJsonObject("info") ?: error("歌曲信息不完整")
        val artist = row.str("singername")
        val rawName = row.str("name")
        val name = if (artist.isNotBlank()) rawName.removePrefix("$artist - ") else rawName
        val duration = info.str("duration").toLongOrNull()?.takeIf { it > 0 }
        val mixSongId = row.str("album_audio_id").takeIf { it.isNotBlank() && it != "0" }
        return SongInfo(id, type, name, artist, info.str("image"),
            album = row.str("albumname"), duration = duration?.let { (it / 1000).toInt() },
            durationMs = duration, kgMixSongId = mixSongId.takeIf { type == SongType.KG },
            musicServiceExtra = if (type == SongType.KGL) mapOf(
                "album_id" to row.str("album_id"), "album_audio_id" to mixSongId.orEmpty(),
            ).kglPlaybackFields() else null,
        )
    }

    fun matches(type: SongType, id: String, song: SongInfo): Boolean = song.type == type && when (type) {
        SongType.KG, SongType.KGL -> song.id.equals(id, ignoreCase = true)
        SongType.QQ -> song.id == id || song.musicServiceExtra?.get("song_id") == id
        else -> song.id == id
    }

    private fun unwrap(raw: JsonObject): JsonObject {
        if (raw.has("success")) {
            check(raw.get("success")?.asBoolean == true && raw.int("code") == 0) { "歌曲详情查询失败" }
            return raw.getAsJsonObject("data") ?: error("歌曲详情响应为空")
        }
        return raw
    }

    private fun JsonObject.str(key: String): String =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
    private fun JsonObject.int(key: String): Int? = str(key).toIntOrNull()
}
