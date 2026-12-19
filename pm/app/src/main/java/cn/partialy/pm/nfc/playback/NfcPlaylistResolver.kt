package cn.partialy.pm.nfc.playback

import cn.partialy.pm.activity.toSongInfoOrNull
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.cookie.WyCookieRepository
import cn.partialy.pm.network.cookie.model.toSongInfoOrNull
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.nfc.protocol.NfcAction
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.utils.loveUtil.LoveManager
import javax.inject.Inject
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

class NfcPlaylistResolver @Inject constructor(
    private val kg: KgRepository,
    private val wy: WyCookieRepository,
    private val music: MusicServiceRepository,
    private val love: LoveManager,
) {
    data class Target(val songs: List<SongInfo>, val origin: QueueOriginMetadata)

    suspend fun favorites(): Target {
        love.awaitPreloaded()
        return Target(love.playbackSongs().filter(SongInfo::availableForPlayback),
            QueueOriginMetadata("favorite_songs", "我的收藏"))
    }

    suspend fun resolve(action: NfcAction.PlayPlaylist): Target {
        val type = SongType.valueOf(action.source.uppercase(java.util.Locale.ROOT))
        check(MusicSourceRuntime.can(type, MusicCapability.PLAY)) { "当前音源已停用" }
        val id = action.id
        val sourceId = "nfc_${action.source}_$id"
        val songs = mutableListOf<SongInfo>()
        val seen = hashSetOf<String>()
        val origin = when (type) {
            SongType.KG -> {
                val meta = kg.getPlaylistMetadata(id).getOrThrow()
                var page = 1
                while (true) {
                    coroutineContext.ensureActive()
                    check(page <= 200) { "歌单过大或分页未结束" }
                    val data = kg.getPlaylistTrackAll(id, page, 100, forceRefresh = true).getOrThrow().data
                        ?: error("歌单曲目响应为空")
                    val rows = data.tracks ?: error("歌单曲目响应为空")
                    if (rows.isEmpty()) break
                    val keys = rows.map { it.pageKey() }
                    check(keys.any { it.isNotBlank() && seen.add(it) }.also { seen.addAll(keys) } || rows.size < 100) { "歌单分页重复" }
                    songs += rows.mapNotNull { it.toSongInfoOrNull() }
                    if (rows.size < 100) break
                    page++
                }
                QueueOriginMetadata(sourceId, meta.name, meta.pic)
            }
            SongType.WY -> {
                val sessionKey = wy.playlistSessionKey()
                val meta = wy.getPlaylistMetadata(id).getOrThrow()
                var offset = 0
                while (true) {
                    coroutineContext.ensureActive()
                    check(offset < 20000) { "歌单过大或分页未结束" }
                    val data = wy.getPlaylistTrackAll(id, 100, offset, forceRefresh = true, expectedSessionKey = sessionKey).getOrThrow()
                    check(data.code == 200) { "歌单曲目查询失败" }
                    val rows = data.songs ?: error("歌单曲目响应为空")
                    if (rows.isEmpty()) break
                    val keys = rows.mapNotNull { it.id?.toString() }
                    check(keys.any { seen.add(it) }.also { seen.addAll(keys) } || rows.size < 100) { "歌单分页重复" }
                    songs += rows.mapNotNull { it.toSongInfoOrNull() }
                    offset += rows.size
                    if (rows.size < 100) break
                }
                QueueOriginMetadata(sourceId, meta.name, meta.coverImgUrl)
            }
            SongType.KW, SongType.QQ -> {
                val source = requireNotNull(MusicServiceSource.forSongType(type))
                val link = if (type == SongType.QQ) "https://y.qq.com/n/ryqq/playlist/$id" else "https://www.kuwo.cn/playlist_detail/$id"
                val (meta, rows) = music.parsePlaylist(source, link)
                check(meta.id == id) { "歌单 ID 不一致" }
                songs += rows.map { it.toSongInfo() }
                QueueOriginMetadata(sourceId, meta.name, meta.cover)
            }
            else -> error("暂不支持该音源")
        }
        return Target(songs.filter(SongInfo::availableForPlayback).distinctBy { it.type to it.id }, origin)
    }
}
