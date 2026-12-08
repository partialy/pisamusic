package cn.partialy.pm.nfc.playback

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.kw.KwRepository
import cn.partialy.pm.network.personalcloud.isPersonalCloud
import cn.partialy.pm.network.musicservice.MusicServiceApi
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.qq.QqApiService
import cn.partialy.pm.network.qq.QqTrackMapper
import cn.partialy.pm.network.search.toSearchTrackRow
import cn.partialy.pm.network.wy.WySongDto
import cn.partialy.pm.nfc.protocol.NfcAction
import cn.partialy.pm.nfc.protocol.NfcActionProtocol
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.utils.loveUtil.LoveManager
import com.google.gson.Gson
import com.google.gson.JsonObject
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NfcSongResolver @Inject constructor(
    private val api: MusicServiceApi,
    private val qq: QqApiService,
    private val music: MusicServiceRepository,
    private val kw: KwRepository,
    private val config: ConfigManager,
    private val controller: MusicController,
    private val love: LoveManager,
) {
    suspend fun resolve(action: NfcAction.PlaySong, fresh: Boolean = false): SongInfo {
        NfcActionProtocol.build(action)
        val type = SongType.valueOf(action.source.uppercase(java.util.Locale.ROOT))
        check(MusicSourceRuntime.can(type, MusicCapability.PLAY)) { "当前音源已停用" }
        // KW 必须走 W 搜索；不能让本地快照掩盖前 20 条未命中。
        if (type != SongType.KW && !fresh) {
            love.awaitPreloaded()
            (listOfNotNull(controller.currentSong.value) + controller.playList.value + love.loveListFlow.value)
                .firstOrNull { it.type == type && matches(action, it) && valid(it) }?.let { return it }
        }
        val runtime = config.getRuntimeBootstrapState()
        val song = when (type) {
            SongType.KW -> {
                check(MusicSourceRuntime.can(type, MusicCapability.SEARCH) && runtime.musicSources?.kuwo?.legacySearch != false) { "酷我 W 搜索已停用" }
                val result = kw.search(requireNotNull(action.songname), page = 1, limit = 20, forceRefresh = fresh).getOrThrow()
                NfcKwMatcher.find(result.list, action.id)
                    ?.toSearchTrackRow()?.toSongInfo() ?: error("前20首搜索结果中未找到该歌曲")
            }
            SongType.KG -> resolveKg(action.id, runtime)
            SongType.WY -> {
                val data = unwrap(api.nfcWyDetail(runtime, action.id))
                check(data.int("code") == 200) { "网易歌曲详情查询失败" }
                val item = data.getAsJsonArray("songs")?.firstOrNull {
                    it.isJsonObject && it.asJsonObject.str("id") == action.id
                } ?: error("未找到指定歌曲")
                Gson().fromJson(item, WySongDto::class.java).toSearchTrackRow()?.toSongInfo()
                    ?: error("歌曲信息不完整")
            }
            SongType.QQ -> {
                val active = music.runtimeFor(MusicServiceSource.QQ, MusicCapability.PLAY) ?: error("QQ 音乐已停用")
                val dto = if (action.id.all(Char::isDigit)) {
                    qq.querySong(active, action.id).checkedData().tracks.orEmpty().firstOrNull { it.id?.toString() == action.id }
                } else qq.getSongDetail(active, action.id).checkedData().track?.takeIf { it.mid == action.id }
                dto?.let(QqTrackMapper::toSearchTrackRow)?.toSongInfo() ?: error("未找到指定歌曲")
            }
            else -> error("暂不支持该音源")
        }
        check(matches(action, song) && valid(song)) { "歌曲信息不完整或 ID 不一致" }
        return song
    }

    private suspend fun resolveKg(id: String, runtime: ConfigManager.RuntimeBootstrapState): SongInfo {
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
        return SongInfo(id, SongType.KG, name, artist, info.str("image"),
            album = row.str("albumname"), duration = duration?.let { (it / 1000).toInt() },
            durationMs = duration, kgMixSongId = row.str("album_audio_id").takeIf { it.isNotBlank() && it != "0" })
    }

    private fun matches(action: NfcAction.PlaySong, song: SongInfo): Boolean = when (action.source) {
        "kg" -> song.id.equals(action.id, ignoreCase = true)
        "qq" -> song.id == action.id || song.musicServiceExtra?.get("song_id") == action.id
        else -> song.id == action.id
    }

    private fun valid(song: SongInfo): Boolean = !song.isPersonalCloud && song.availableForPlayback && song.name.isNotBlank() &&
        song.artist.isNotBlank() && !song.name.startsWith("Kuwo_Song_")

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
