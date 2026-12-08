package cn.partialy.pm.nfc.playback

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.metadata.ExactSongMetadataRepository
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.personalcloud.isPersonalCloud
import cn.partialy.pm.nfc.protocol.NfcAction
import cn.partialy.pm.nfc.protocol.NfcActionProtocol
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.utils.loveUtil.LoveManager
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NfcSongResolver @Inject constructor(
    private val metadata: ExactSongMetadataRepository,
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
        val song = metadata.resolve(type, action.id, action.songname, MusicCapability.PLAY, fresh)
        check(matches(action, song) && valid(song)) { "歌曲信息不完整或 ID 不一致" }
        return song
    }

    private fun matches(action: NfcAction.PlaySong, song: SongInfo): Boolean =
        metadata.matches(SongType.valueOf(action.source.uppercase(java.util.Locale.ROOT)), action.id, song)

    private fun valid(song: SongInfo): Boolean = !song.isPersonalCloud && song.availableForPlayback && song.name.isNotBlank() &&
        song.artist.isNotBlank() && !song.name.startsWith("Kuwo_Song_")

}
