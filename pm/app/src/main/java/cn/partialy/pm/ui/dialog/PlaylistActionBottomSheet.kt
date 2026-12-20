package cn.partialy.pm.ui.dialog

import android.widget.ImageView
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.R
import cn.partialy.pm.activity.ShareDetailActivity
import cn.partialy.pm.activity.PlaylistEditActivity
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.CanonicalPlaylist
import cn.partialy.pm.model.CollectedPlaylist
import cn.partialy.pm.model.toCollectedPlaylist
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.fromCanonicalSourceOrNull
import cn.partialy.pm.ui.playlistdetail.PlaylistCoverRequestBinder
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager

object PlaylistActionBottomSheet {
    fun show(
        activity: FragmentActivity,
        playlist: CanonicalPlaylist,
        deleteTarget: CollectedPlaylist? = null,
        manager: PlaylistCollectionManager? = null,
        onDeleted: () -> Unit = {},
        onConvertToLocal: (() -> Unit)? = null,
        onRefresh: (() -> Unit)? = null,
        allowCollectAndShare: Boolean = true,
        @androidx.annotation.StringRes refreshLabelRes: Int = R.string.request_cache_refresh,
    ) {
        val items = buildList {
            add(ActionMenuItem(R.drawable.ic_detail_24, activity.getString(R.string.song_more_detail)) {
                ShareDetailActivity.startPlaylistDetail(activity, playlist)
            })
            if (allowCollectAndShare && playlist.source.equals("local", ignoreCase = true) &&
                manager?.getCollectedPlaylist(CollectedPlaylistType.LOCAL, playlist.id) != null) {
                add(ActionMenuItem(R.drawable.ic_edit_24, activity.getString(R.string.playlist_edit_action)) {
                    PlaylistEditActivity.start(activity, playlist.id)
                })
            }
            if (allowCollectAndShare) {
                cn.partialy.pm.nfc.ui.NfcUiLauncher.playlistAction(playlist)?.let { action ->
                    add(ActionMenuItem(R.drawable.ic_nfc_24, "写入 NFC") {
                        cn.partialy.pm.nfc.ui.NfcUiLauncher.write(activity, action, playlist.name)
                    })
                }
            }
            if (onRefresh != null) add(ActionMenuItem(R.drawable.ic_restart_24, activity.getString(refreshLabelRes)) { onRefresh() })
            if (allowCollectAndShare) {
                val favoriteTarget = manager?.let { findCollectedPlaylist(it, playlist) }
                val source = cn.partialy.pm.network.musicservice.MusicServiceSource.entries.firstOrNull { it.platform == playlist.source }
                val canCollect = source == null || cn.partialy.pm.network.config.MusicSourceRuntime.can(source.songType, cn.partialy.pm.network.config.MusicCapability.PLAYLIST_TRACKS)
                if (manager != null && playlist.source.lowercase() != "local" && playlist.id.isNotBlank() && (favoriteTarget != null || canCollect)) {
                    add(ActionMenuItem(
                        iconRes = if (favoriteTarget == null) R.drawable.ic_love_24 else R.drawable.ic_love_fill_24,
                        text = activity.getString(
                            if (favoriteTarget == null) R.string.collect_playlist else R.string.song_more_cancel_favorite,
                        ),
                        colorRes = if (favoriteTarget == null) null else R.color.red,
                    ) {
                        toggleFavorite(activity, playlist, favoriteTarget, manager)
                    })
                }
                if (!playlist.source.equals("local", ignoreCase = true) && (playlist.source.lowercase() in listOf("kg", "wy") || cn.partialy.pm.network.musicservice.MusicServiceSource.entries.any { it.platform == playlist.source && cn.partialy.pm.network.config.MusicSourceRuntime.can(it.songType, cn.partialy.pm.network.config.MusicCapability.SHARE) })) {
                    add(ActionMenuItem(R.drawable.ic_share_24, activity.getString(R.string.song_more_share)) {
                        ShareBottomSheet.showPlaylist(activity, playlist)
                    })
                }
                if (onConvertToLocal != null && playlist.source.lowercase() != "local") {
                    add(ActionMenuItem(R.drawable.ic_playlist_24, activity.getString(R.string.playlist_convert_action)) {
                        onConvertToLocal()
                    })
                }
            }
            if (deleteTarget != null && manager != null) {
                add(ActionMenuItem(
                    iconRes = R.drawable.ic_delete_24,
                    text = activity.getString(R.string.mine_playlist_action_delete),
                    colorRes = R.color.red,
                ) {
                    confirmDelete(activity, deleteTarget, manager, onDeleted)
                })
            }
        }
        var coverBinder: PlaylistCoverRequestBinder? = null
        ActionMenuBottomSheet.show(
            activity = activity,
            items = items,
            bindHeader = { root ->
                val title = playlist.name.ifBlank { activity.getString(R.string.mine_playlist_untitled) }
                val description = playlist.desc.ifBlank {
                    activity.getString(R.string.share_playlist_fallback_desc, playlist.source.uppercase(), playlist.song_count)
                }
                root.findViewById<TextView>(R.id.songInfoTitleView).text = title
                root.findViewById<TextView>(R.id.songInfoArtistView).text = description
                val coverView = root.findViewById<ImageView>(R.id.songInfoCoverView)
                coverBinder = PlaylistCoverRequestBinder(coverView).also {
                    it.bind(
                SongType.fromCanonicalSourceOrNull(playlist.source)
                    ?: runCatching { SongType.valueOf(playlist.source.uppercase()) }.getOrNull(),
                playlist.cover,
            )
                }
            },
            onDismiss = { coverBinder?.dispose() },
        )
    }

    private fun findCollectedPlaylist(
        manager: PlaylistCollectionManager,
        playlist: CanonicalPlaylist,
    ): CollectedPlaylist? =
        when (playlist.source.lowercase()) {
            "kg" -> manager.findKgLikeCollected(playlist.id)
            "wy" -> manager.findWyLikeCollected(playlist.id)
            else -> manager.getCollectedPlaylist(playlist.toCollectedPlaylist().type, playlist.id)
        }

    private fun toggleFavorite(
        activity: FragmentActivity,
        playlist: CanonicalPlaylist,
        favoriteTarget: CollectedPlaylist?,
        manager: PlaylistCollectionManager,
    ) {
        if (favoriteTarget == null) {
            val ok = manager.addNetworkPlaylist(playlist.toCollectedPlaylist())
            if (ok) PmMessage.success(activity, R.string.share_detail_favorited)
            else PmMessage.error(activity, R.string.playlist_more_favorite_failed)
            return
        }
        val ok = manager.removePlaylist(favoriteTarget.type, favoriteTarget.id)
        if (ok) PmMessage.success(activity, R.string.share_detail_unfavorited)
        else PmMessage.error(activity, R.string.playlist_more_unfavorite_failed)
    }

    private fun confirmDelete(
        activity: FragmentActivity,
        playlist: CollectedPlaylist,
        manager: PlaylistCollectionManager,
        onDeleted: () -> Unit,
    ) {
        PlaylistDeleteConfirmation.showSingle(activity, playlist, manager, onDeleted)
    }

}
