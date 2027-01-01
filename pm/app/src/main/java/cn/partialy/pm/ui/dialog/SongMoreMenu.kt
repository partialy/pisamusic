package cn.partialy.pm.ui.dialog

import android.view.View
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.listen.supportsListenTogether
import androidx.fragment.app.FragmentActivity
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.R
import cn.partialy.pm.activity.ShareDetailActivity
import cn.partialy.pm.activity.SongCommentsActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.toCanonicalSong
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenu
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager

data class SongMoreMenuDependencies(
    val musicController: MusicController,
    val loveManager: LoveManager,
    val playlistCollectionManager: PlaylistCollectionManager,
    val onDownloadClick: (SongInfo) -> Unit,
    val showShare: Boolean = true,
    val showPlayNext: Boolean = true,
    val showDownload: Boolean = true,
    val showDetail: Boolean = true,
    val allowQueueTarget: Boolean = true,
    val onShareClick: ((SongInfo) -> Unit)? = null,
    val onListenTogetherClick: ((SongInfo) -> Unit)? = null,
    val extraItems: List<ActionMenuItem> = emptyList(),
    val onlineSong: SongInfo? = null,
)

/**
 * 歌曲「更多」：下一首播放、下载、收藏、添加到自建歌单。
 */
object SongMoreMenu {

    fun showAddToTargets(
        activity: FragmentActivity,
        song: SongInfo,
        musicController: MusicController,
        playlistCollectionManager: PlaylistCollectionManager,
        allowQueueTarget: Boolean = true,
    ) {
        var newPlaylistCreated = false
        AddToPlaylistBottomSheet.show(
            activity,
            listOf(song),
            musicController,
            playlistCollectionManager,
            allowQueueTarget = allowQueueTarget && song.playable,
            onNewPlaylistCreated = { newPlaylistCreated = true },
            onResult = { result ->
                if (newPlaylistCreated && result.added.size == 1 && result.failed.isEmpty()) {
                    PmMessage.success(activity, R.string.local_playlist_created_song_added)
                } else {
                    val message = activity.getString(R.string.online_batch_add_result, result.added.size, result.existing.size, result.failed.size)
                    if (result.failed.isNotEmpty()) PmMessage.warning(activity, message)
                    else PmMessage.success(activity, message)
                }
            },
        )
    }

    fun show(activity: FragmentActivity, song: SongInfo, deps: SongMoreMenuDependencies) {
        val actions = buildActionItems(activity, song, deps, includeComments = true)
        if (actions.isEmpty()) return
        ActionMenuBottomSheet.show(
            activity = activity,
            items = actions,
            bindHeader = { root -> SongInfoHeaderBinder.bind(root, song) },
        )
    }

    /** 以锚点卡片（PmAnchoredMenu）在按钮旁弹出，图标与动作完全复用同一套业务定义。 */
    fun showAnchored(
        anchor: View,
        activity: FragmentActivity,
        song: SongInfo,
        deps: SongMoreMenuDependencies,
    ): PmAnchoredPopupHandle? {
        val actions = buildActionItems(activity, song, deps)
        if (actions.isEmpty()) return null
        val menuItems = actions.map { item ->
            PmAnchoredMenuItem(
                title = item.text,
                iconRes = item.iconRes,
                danger = item.colorRes == R.color.red || item.colorRes == R.color.pm_dialog_danger,
                dimmed = item.dimmed,
                onClick = item.onClick,
            )
        }
        return PmAnchoredMenu.show(
            anchor = anchor,
            items = menuItems,
            minWidthDp = 148,
            maxWidthDp = 228,
            topOffsetDp = 38,
        )
    }

    private fun buildActionItems(
        activity: FragmentActivity,
        song: SongInfo,
        deps: SongMoreMenuDependencies,
        includeComments: Boolean = false,
    ): List<ActionMenuItem> = buildList {
        val localMode = MusicSourceRuntime.isLocalMode()
        val online = deps.onlineSong ?: song
        if (deps.showPlayNext && song.playable && (song.type == cn.partialy.pm.model.SongType.LOCAL || MusicSourceRuntime.can(song.type, MusicCapability.PLAY))) {
            add(ActionMenuItem(R.drawable.ic_play_next_24, activity.getString(R.string.song_more_play_next)) {
                deps.musicController.addPlayNext(song)
                PmMessage.success(activity, R.string.toast_song_added_to_play_next)
            })
        }
        val liked = deps.loveManager.isSongInLoveList(song)
        if (deps.showDownload && SongOnlineAction.DOWNLOAD.isAvailable(online)) {
            add(ActionMenuItem(R.drawable.ic_download_24, activity.getString(R.string.song_more_download)) {
                deps.onDownloadClick(online)
            })
        }
        if (MusicSourceRuntime.can(song.type, MusicCapability.FAVORITE)) add(ActionMenuItem(
            iconRes = if (liked) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24,
            text = activity.getString(
                if (liked) R.string.song_more_cancel_favorite else R.string.song_more_favorite,
            ),
            colorRes = if (liked) R.color.red else null,
        ) {
            val nextLiked = deps.loveManager.toggleLikeStatus(song)
            PmMessage.success(activity, activity.getString(if (nextLiked) R.string.share_favorited else R.string.share_unfavorited))
        })
        if (MusicSourceRuntime.can(song.type, MusicCapability.PLAYLIST)) add(ActionMenuItem(
            R.drawable.ic_add_to_playlist_24,
            activity.getString(R.string.song_more_add_to_playlist),
        ) {
            showAddToTargets(activity, song, deps.musicController, deps.playlistCollectionManager, deps.allowQueueTarget)
        })
        if (!localMode) {
            deps.onListenTogetherClick?.takeIf { song.supportsListenTogether() && MusicSourceRuntime.can(song.type, MusicCapability.PLAY) }?.let { onListenTogetherClick ->
                add(ActionMenuItem(
                    R.drawable.ic_listen_together_24,
                    activity.getString(R.string.listen_together_title),
                ) {
                    onListenTogetherClick(song)
                })
            }
        }
        if (!localMode && cn.partialy.pm.ui.artist.ArtistNavigator.canOpen(song)) {
            add(ActionMenuItem(R.drawable.ic_vocal_24, "查看歌手") {
                cn.partialy.pm.ui.artist.ArtistNavigator.openSong(activity, song)
            })
        }
        if (includeComments && activity is BaseActivity && SongOnlineAction.COMMENTS.isAvailable(online)) {
            add(ActionMenuItem(R.drawable.ic_comment_24, activity.getString(R.string.view_song_comments)) {
                if (activity is BaseDownloadActivity) {
                    activity.runOnlineSongAction(song, SongOnlineAction.COMMENTS, expected = online)
                } else {
                    SongCommentsActivity.start(activity, online)
                }
            })
        }
        if (deps.showDetail) {
            add(ActionMenuItem(
                R.drawable.ic_detail_24,
                activity.getString(R.string.song_more_detail),
            ) {
                ShareDetailActivity.startSongDetail(activity, song.toCanonicalSong())
            })
        }
        if (deps.showShare && SongOnlineAction.SHARE.isAvailable(online)) {
            add(ActionMenuItem(
                R.drawable.ic_share_24,
                activity.getString(R.string.song_more_share),
            ) {
                deps.onShareClick?.invoke(online) ?: ShareBottomSheet.showSong(activity, online)
            })
        }
        if (!localMode) {
            cn.partialy.pm.nfc.ui.NfcUiLauncher.songAction(song)?.let { action ->
                add(ActionMenuItem(R.drawable.ic_nfc_24, "写入 NFC") {
                    cn.partialy.pm.nfc.ui.NfcUiLauncher.write(activity, action, song.name, song.artist)
                })
            }
        }
        addAll(deps.extraItems)
    }

}
