package cn.partialy.pm.nfc.ui

import android.content.Context
import android.content.Intent
import cn.partialy.pm.model.CanonicalPlaylist
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.personalcloud.isPersonalCloud
import cn.partialy.pm.nfc.protocol.NfcAction
import cn.partialy.pm.nfc.protocol.NfcActionProtocol

object NfcUiLauncher {
    internal const val EXTRA_TARGET_URI = "nfc_target_uri"
    internal const val EXTRA_TARGET_TITLE = "nfc_target_title"
    internal const val EXTRA_TARGET_SUBTITLE = "nfc_target_subtitle"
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

    /** 从任意更多菜单回到已存在的 NFC 中心，或新建中心，再进入统一写入页。 */
    fun write(context: Context, action: NfcAction, title: String, subtitle: String = "") {
        val uri = NfcActionProtocol.build(action)
        if (context is NfcCenterActivity) {
            openWriter(context, action, title, subtitle)
            return
        }
        cn.partialy.pm.activity.AppActivityTransitions.startDrawerPage(
            context,
            Intent(context, NfcCenterActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_TARGET_URI, uri)
                putExtra(EXTRA_TARGET_TITLE, title)
                putExtra(EXTRA_TARGET_SUBTITLE, subtitle)
            },
        )
    }

    internal fun openWriter(context: Context, action: NfcAction, title: String, subtitle: String = "") {
        cn.partialy.pm.activity.AppActivityTransitions.startDrawerPage(
            context,
            Intent(context, NfcWriteActivity::class.java).apply {
                putExtra("uri", NfcActionProtocol.build(action))
                putExtra("title", title)
                putExtra("subtitle", subtitle)
            },
        )
    }

    fun read(context: Context) {
        cn.partialy.pm.activity.AppActivityTransitions.startDrawerPage(
            context,
            Intent(context, NfcWriteActivity::class.java).putExtra("read", true),
        )
    }
}
