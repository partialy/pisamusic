package cn.partialy.pm.ui.dialog

import cn.partialy.pm.activity.SongCommentsActivity
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime

internal enum class SongOnlineAction {
    COMMENTS, DOWNLOAD, SHARE;

    fun isAvailable(song: SongInfo?): Boolean {
        if (song == null || MusicSourceRuntime.isLocalMode()) return false
        return when (this) {
            COMMENTS -> SongCommentsActivity.supports(song)
            DOWNLOAD -> song.playable && MusicSourceRuntime.can(song.type, MusicCapability.DOWNLOAD)
            SHARE -> MusicSourceRuntime.canShareSong(song.type, song.id)
        }
    }
}
