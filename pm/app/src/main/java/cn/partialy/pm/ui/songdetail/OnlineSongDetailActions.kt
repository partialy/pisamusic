package cn.partialy.pm.ui.songdetail

import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.listen.supportsListenTogether
import cn.partialy.pm.localmedia.OfflineSongFile
import cn.partialy.pm.localmedia.OfflineSongIndex
import cn.partialy.pm.model.CanonicalSong
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.fromCanonicalSourceOrNull
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.nfc.ui.NfcUiLauncher
import cn.partialy.pm.ui.artist.ArtistNavigator
import cn.partialy.pm.ui.dialog.ListenTogetherBottomSheet
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongOnlineAction
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 在线歌曲详情的真实能力判定与现有入口复用，不构造任何替代数据。 */
internal object OnlineSongDetailActions {

    fun resolveSourceType(source: String): SongType? {
        val key = when (source.trim().lowercase()) {
            "kl", "kgl" -> "kg-lite"
            "tx" -> "qq"
            else -> source.trim().lowercase()
        }
        return SongType.fromCanonicalSourceOrNull(key)
    }

    /** 公开分享载荷与非在线身份一律不参与本机引用与在线动作。 */
    fun onlineSong(song: SongInfo?, sourceType: SongType?): SongInfo? =
        song?.takeIf { candidate ->
            candidate.type != SongType.LOCAL &&
                candidate.id.isNotBlank() &&
                (sourceType == null || candidate.type == sourceType)
        }

    fun canPlay(song: SongInfo?): Boolean =
        song != null && song.availableForPlayback && MusicSourceRuntime.can(song.type, MusicCapability.PLAY)

    fun canFavorite(song: SongInfo?): Boolean =
        song != null && MusicSourceRuntime.can(song.type, MusicCapability.FAVORITE)

    fun isLiked(activity: BaseActivity, song: SongInfo?): Boolean =
        song != null && canFavorite(song) && activity.loveManager.isSongInLoveList(song)

    fun play(activity: BaseDownloadActivity, song: SongInfo?) {
        if (!canPlay(song)) return
        val target = song ?: return
        activity.musicController.play(target)
        PmMessage.info(activity, R.string.share_detail_playing)
    }

    fun toggleFavorite(activity: BaseActivity, song: SongInfo?): Boolean? {
        if (!canFavorite(song)) return null
        val target = song ?: return null
        val liked = activity.loveManager.toggleLikeStatus(target)
        PmMessage.success(activity, if (liked) R.string.share_favorited else R.string.share_unfavorited)
        return liked
    }

    fun download(activity: BaseDownloadActivity, song: SongInfo?) {
        if (song == null || !SongOnlineAction.DOWNLOAD.isAvailable(song)) return
        activity.runOnlineSongAction(song, SongOnlineAction.DOWNLOAD, expected = song)
    }

    fun comments(activity: BaseDownloadActivity, song: SongInfo?) {
        if (song == null || !SongOnlineAction.COMMENTS.isAvailable(song)) return
        activity.runOnlineSongAction(song, SongOnlineAction.COMMENTS, expected = song)
    }

    fun share(activity: BaseDownloadActivity, song: SongInfo?) {
        if (song == null || !SongOnlineAction.SHARE.isAvailable(song)) return
        activity.runOnlineSongAction(song, SongOnlineAction.SHARE, expected = song)
    }

    fun addToPlaylist(activity: BaseDownloadActivity, song: SongInfo?, playlists: PlaylistCollectionManager) {
        if (song == null || !MusicSourceRuntime.can(song.type, MusicCapability.PLAYLIST)) return
        SongMoreMenu.showAddToTargets(activity, song, activity.musicController, playlists)
    }

    fun playNext(activity: BaseDownloadActivity, song: SongInfo?) {
        if (!canPlay(song)) return
        val target = song ?: return
        activity.musicController.addPlayNext(target)
        PmMessage.success(activity, R.string.toast_song_added_to_play_next)
    }

    fun listenTogether(activity: BaseDownloadActivity, song: SongInfo?) {
        if (!canPlay(song) || MusicSourceRuntime.isLocalMode()) return
        val target = song ?: return
        if (!target.supportsListenTogether()) return
        ListenTogetherBottomSheet(
            activity = activity,
            musicController = activity.musicController,
            listenTogetherManager = activity.baseListenTogetherManager,
            onOpenScanner = null,
            selectedSong = target,
        ).show()
    }

    fun writeNfc(activity: BaseActivity, song: SongInfo?) {
        if (song == null || MusicSourceRuntime.isLocalMode()) return
        val action = NfcUiLauncher.songAction(song) ?: return
        NfcUiLauncher.write(activity, action, song.name, song.artist)
    }

    fun openArtist(activity: BaseActivity, song: SongInfo?) {
        if (song == null || !ArtistNavigator.canOpen(song)) return
        ArtistNavigator.openSong(activity, song)
    }

    suspend fun findPlayableCopy(context: android.content.Context, song: SongInfo): OfflineSongFile? =
        withContext(Dispatchers.IO) {
            OfflineSongIndex.from(context).findPlayableCopy(song)
        }

    fun localSnapshot(
        copy: OfflineSongFile,
        song: SongInfo,
        title: String,
        artist: String,
        album: String,
        durationMs: Long?,
    ): CanonicalSong = CanonicalSong(
        id = copy.reference,
        source = "local",
        urlParam = copy.reference,
        name = title.ifBlank { song.name },
        singer = artist.ifBlank { song.artist },
        album = album,
        duration = durationMs?.div(1000L)?.toInt() ?: song.duration ?: 0,
        durationMs = durationMs ?: song.durationMs,
    )

    fun formatDuration(durationMs: Long?): String {
        val seconds = durationMs?.takeIf { it > 0L }?.div(1000L) ?: return ""
        return "%02d:%02d".format(seconds / 60L, seconds % 60L)
    }

    fun roundedDrawable(fill: Int, stroke: Int? = null, radiusDp: Float, strokeDp: Float = 1f, context: android.content.Context): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp)
            setColor(fill)
            if (stroke != null) setStroke(dp(context, strokeDp).toInt().coerceAtLeast(1), stroke)
        }

    fun dp(context: android.content.Context, value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics)

    fun tintColor(context: android.content.Context, colorRes: Int, alpha: Int): Int =
        ColorUtils.setAlphaComponent(ContextCompat.getColor(context, colorRes), alpha)
}
