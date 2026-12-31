package cn.partialy.pm.nfc.ui

import android.content.Context
import android.content.Intent
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.model.CanonicalPlaylist
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.personalcloud.isPersonalCloud
import cn.partialy.pm.nfc.protocol.NfcAction
import cn.partialy.pm.nfc.protocol.NfcActionProtocol

object NfcUiLauncher {
    fun songAction(song: SongInfo): NfcAction.PlaySong? {
        if (song.isPersonalCloud || !song.availableForPlayback) return null
        val action = NfcAction.PlaySong(song.type.toCanonicalSource(), song.id, song.name.takeIf { song.type == SongType.KW })
        return action.takeIf { runCatching { NfcActionProtocol.build(it) }.isSuccess }
    }

    fun playlistAction(playlist: CanonicalPlaylist): NfcAction? {
        val action = if (playlist.source == "local" && playlist.id == "favorite_songs") NfcAction.PlayFavorites
        else NfcAction.PlayPlaylist(playlist.source, playlist.id)
        return action.takeIf { runCatching { NfcActionProtocol.build(it) }.isSuccess }
    }

    /** 从调用页直接打开写入页，关闭后回到调用页。 */
    fun write(context: Context, action: NfcAction, title: String, subtitle: String = "") {
        AppActivityTransitions.startDrawerPage(
            context,
            Intent(context, NfcWriteActivity::class.java).apply {
                putExtra("uri", NfcActionProtocol.build(action))
                putExtra("title", title)
                putExtra("subtitle", subtitle)
            },
        )
    }

    fun read(context: Context) {
        AppActivityTransitions.startDrawerPage(
            context,
            Intent(context, NfcWriteActivity::class.java).putExtra("read", true),
        )
    }
}
