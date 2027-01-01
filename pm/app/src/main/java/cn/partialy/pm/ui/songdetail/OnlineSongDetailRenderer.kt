package cn.partialy.pm.ui.songdetail

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.widget.ImageView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ContentOnlineSongDetailPrimaryBinding
import cn.partialy.pm.databinding.ContentOnlineSongDetailSecondaryBinding
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.listen.supportsListenTogether
import cn.partialy.pm.localmedia.OfflineSongFile
import cn.partialy.pm.model.CanonicalSong
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.artist.ArtistNavigator
import cn.partialy.pm.ui.dialog.ImagePreviewDialog
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.dialog.SongOnlineAction
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.playlistdetail.PlaylistCoverRequestBinder
import cn.partialy.pm.ui.playlistdetail.requestablePlaylistCoverCandidates
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.utils.SongCoverUrl
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 在线歌曲详情渲染器：复用宿主全站淡蓝白氛围渐变与范式一磨砂顶栏，
 * 对齐 online-song-detail-redesign.html（精致封面舞台 + 4 列单层语义快捷动作 + 无框档案）。
 */
internal class OnlineSongDetailRenderer(
    private val activity: BaseDownloadActivity,
    private val playlists: PlaylistCollectionManager,
    private val onScrollChanged: (offsetPx: Int) -> Unit,
    private val openLocalDetail: (CanonicalSong) -> Unit,
) {
    private val primary = ContentOnlineSongDetailPrimaryBinding.inflate(activity.layoutInflater)
    private val secondary = ContentOnlineSongDetailSecondaryBinding.inflate(activity.layoutInflater)
    private var coverBinder: PlaylistCoverRequestBinder? = null
    private var localCopyJob: Job? = null
    private var generation = 0
    private var disposed = false
    private var currentSong: SongInfo? = null
    private var currentCover: Any? = null
    private var localCopy: OfflineSongFile? = null

    val columnsHost: SongDetailColumnsHost = createSongDetailColumns(
        context = activity,
        primary = primary.root,
        secondary = secondary.root,
        primaryWeight = 0.42f,
        onScrollChanged = onScrollChanged,
    ).apply {
        root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val wide = PmAdaptiveMetrics.isLandscape(activity) && v.width >= dp(720f)
            val preferred = activity.resources.getDimensionPixelSize(
                if (wide) R.dimen.online_song_detail_cover_size_wide else R.dimen.online_song_detail_cover_size,
            )
            val available = (v.width - dp(36f)).coerceAtLeast(1)
            val perColumn = if (wide) ((available - dp(R.dimen.song_detail_column_gap)) * 0.42f).toInt() else available
            val size = preferred.coerceAtMost(perColumn.coerceAtLeast(1))
            if (primary.onlineDetailHeroCover.layoutParams.width != size) {
                primary.onlineDetailHeroCover.updateLayoutParams { width = size; height = size }
            }
        }
    }

    init {
        styleStaticViews()
    }

    fun render(
        song: SongInfo?,
        title: String,
        artist: String,
        album: String,
        durationMs: Long?,
        source: String,
        coverUrl: String,
        shared: Boolean,
        sharer: String?,
    ): View {
        val token = ++generation
        localCopyJob?.cancel()
        localCopyJob = null
        coverBinder?.dispose()
        coverBinder = null
        localCopy = null
        currentCover = null

        val sourceType = OnlineSongDetailActions.resolveSourceType(source)
        val safeSong = OnlineSongDetailActions.onlineSong(song, sourceType)
        val displayType = sourceType ?: safeSong?.type
        currentSong = safeSong

        val name = title.ifBlank { safeSong?.name.orEmpty() }
        val artistText = artist.ifBlank { safeSong?.artist.orEmpty() }
        val albumText = album.ifBlank { safeSong?.album.orEmpty() }
        val snapshotDurationMs = durationMs?.takeIf { it > 0L }
            ?: safeSong?.durationMs
            ?: safeSong?.duration?.toLong()?.takeIf { it > 0L }?.times(1000L)
        val durationText = OnlineSongDetailActions.formatDuration(snapshotDurationMs)
        val placeholder = activity.getString(R.string.online_song_detail_empty_value)

        bindSharer(shared, sharer)
        bindCover(displayType, coverUrl.ifBlank { safeSong?.coverUrl.orEmpty() })

        primary.onlineDetailSongName.text = name
        primary.onlineDetailArtistButton.text = artistText.ifBlank { placeholder }
        primary.onlineDetailMetaDuration.text = durationText
        primary.onlineDetailMetaDuration.isVisible = durationText.isNotEmpty()
        val albumLabel = albumText.takeIf { it.isNotBlank() }
            ?.let { activity.getString(R.string.online_song_detail_album_prefix, it) }.orEmpty()
        primary.onlineDetailMetaAlbum.text = albumLabel
        primary.onlineDetailMetaAlbum.isVisible = albumLabel.isNotEmpty()
        primary.onlineDetailMetaDot.isVisible = durationText.isNotEmpty() && albumLabel.isNotEmpty()

        displayType?.let { type ->
            SongSourceTagBinder.bind(primary.onlineDetailSourceTag, type, useFullLabel = true)
            SongSourceTagBinder.bind(secondary.onlineDetailInfoSourceTag, type, useFullLabel = true)
            val fullLabel = SongSourceTagBinder.fullLabel(type)
            primary.onlineDetailSourceTag.contentDescription = fullLabel
            secondary.onlineDetailInfoSourceTag.contentDescription = fullLabel
        } ?: run {
            SongSourceTagBinder.hide(primary.onlineDetailSourceTag)
            SongSourceTagBinder.hide(secondary.onlineDetailInfoSourceTag)
        }

        bindPlayAndFavorite(safeSong)
        bindQuickActions(safeSong)
        bindArchive(safeSong, artistText.ifBlank { placeholder }, albumText.ifBlank { placeholder }, durationText.ifBlank { placeholder })
        bindMoreActions(safeSong)
        observeLocalCopy(token, safeSong, name, artistText, albumText, snapshotDurationMs)
        return columnsHost.root
    }

    fun showMore(anchor: View) {
        if (disposed) return
        val song = currentSong
        if (song == null) {
            PmMessage.warning(activity, R.string.online_song_detail_read_only)
            return
        }
        SongMoreMenu.showAnchored(
            anchor = anchor,
            activity = activity,
            song = song,
            deps = SongMoreMenuDependencies(
                musicController = activity.musicController,
                loveManager = activity.loveManager,
                playlistCollectionManager = playlists,
                onDownloadClick = { activity.runOnlineSongAction(song, SongOnlineAction.DOWNLOAD, expected = song) },
                onListenTogetherClick = { OnlineSongDetailActions.listenTogether(activity, song) },
                onShareClick = { activity.runOnlineSongAction(song, SongOnlineAction.SHARE, expected = song) },
                showDetail = false,
                onlineSong = song,
            ),
        )
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        generation++
        localCopyJob?.cancel()
        localCopyJob = null
        coverBinder?.dispose()
        coverBinder = null
        currentSong = null
        currentCover = null
        localCopy = null
    }

    private fun styleStaticViews() {
        primary.onlineDetailSharerPill.background = OnlineSongDetailActions.roundedDrawable(
            fill = ColorUtils.setAlphaComponent(color(R.color.mine_refreshed_canvas_elevated), 0xCC),
            stroke = color(R.color.search_hairline),
            radiusDp = 999f,
            context = activity,
        )
        primary.onlineDetailHeroCover.shapeAppearanceModel =
            primary.onlineDetailHeroCover.shapeAppearanceModel.toBuilder().setAllCornerSizes(dp(20f).toFloat()).build()
        primary.onlineDetailFavoriteButton.background = OnlineSongDetailActions.roundedDrawable(
            fill = color(R.color.search_surface_muted),
            stroke = color(R.color.search_hairline),
            radiusDp = 24f,
            context = activity,
        )
        primary.onlineDetailFavoriteButton.imageTintList = ColorStateList.valueOf(color(R.color.search_text_primary))

        styleIconBadge(secondary.onlineDetailDownloadIcon, R.color.mine_card_emerald_icon_start, R.color.mine_card_emerald_icon_end, 9f)
        styleIconBadge(secondary.onlineDetailPlaylistIcon, R.color.mine_card_sky_icon_start, R.color.mine_card_sky_icon_end, 9f)
        styleIconBadge(secondary.onlineDetailCommentIcon, R.color.home_card_violet_icon_start, R.color.home_card_violet_icon_end, 9f)
        styleIconBadge(secondary.onlineDetailShareIcon, R.color.mine_card_amber_icon_start, R.color.mine_card_amber_icon_end, 9f)
        styleIconBadge(secondary.onlineDetailLocalCopyIcon, R.color.mine_card_emerald_icon_start, R.color.mine_card_emerald_icon_end, 10f)
    }

    private fun styleIconBadge(icon: ImageView, startRes: Int, endRes: Int, radiusDp: Float) {
        icon.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(color(startRes), color(endRes)),
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
        }
        icon.setColorFilter(Color.WHITE)
    }

    private fun bindSharer(shared: Boolean, sharer: String?) {
        val label = sharer?.trim().orEmpty()
        primary.onlineDetailSharerPill.isVisible = shared && label.isNotEmpty()
        if (primary.onlineDetailSharerPill.isVisible) {
            primary.onlineDetailSharerPill.text = activity.getString(R.string.online_song_detail_shared_by, label)
        }
    }

    private fun bindCover(sourceType: SongType?, coverUrl: String) {
        val sanitized = SongCoverUrl.getRawRemoteCover(coverUrl)
        currentCover = requestablePlaylistCoverCandidates(sourceType, sanitized).firstOrNull()
        primary.onlineDetailHeroCover.setOnClickListener {
            val data = currentCover ?: return@setOnClickListener
            ImagePreviewDialog.showSingle(activity, data, activity.getString(R.string.online_song_detail_cover_preview))
        }
        coverBinder = PlaylistCoverRequestBinder(primary.onlineDetailHeroCover, R.drawable.default_music_cover).also {
            it.bind(sourceType, sanitized)
        }
    }

    private fun bindPlayAndFavorite(song: SongInfo?) {
        val playable = OnlineSongDetailActions.canPlay(song)
        val radius24 = dp(24f).toFloat()
        primary.onlineDetailPlayButton.background = if (playable) {
            GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(color(R.color.mine_card_sky_icon_start), color(R.color.search_brand)),
            ).apply { cornerRadius = radius24 }
        } else {
            OnlineSongDetailActions.roundedDrawable(
                fill = color(R.color.search_surface_muted),
                radiusDp = 24f,
                context = activity,
            )
        }
        primary.onlineDetailPlayButton.isEnabled = playable
        primary.onlineDetailPlayButton.isClickable = playable
        primary.onlineDetailPlayButton.setOnClickListener { OnlineSongDetailActions.play(activity, currentSong) }
        primary.onlineDetailPlayLabel.setText(
            if (playable) R.string.online_song_detail_play_now else R.string.online_song_detail_play_unavailable,
        )
        val playIconColor = if (playable) Color.WHITE else color(R.color.search_text_tertiary)
        primary.onlineDetailPlayLabel.setTextColor(playIconColor)
        primary.onlineDetailPlayIcon.setColorFilter(playIconColor)
        primary.onlineDetailUnplayableNotice.setText(
            if (song == null) R.string.online_song_detail_read_only else R.string.online_song_detail_unplayable_notice,
        )
        primary.onlineDetailUnplayableNotice.isVisible = !playable

        val favEnabled = OnlineSongDetailActions.canFavorite(song)
        val liked = OnlineSongDetailActions.isLiked(activity, song)
        val danger = color(R.color.pm_dialog_danger)
        primary.onlineDetailFavoriteButton.isEnabled = favEnabled
        primary.onlineDetailFavoriteButton.isClickable = favEnabled
        primary.onlineDetailFavoriteButton.alpha = if (favEnabled) 1f else 0.45f
        primary.onlineDetailFavoriteButton.background = OnlineSongDetailActions.roundedDrawable(
            fill = if (liked) ColorUtils.setAlphaComponent(danger, 0x1C) else color(R.color.search_surface_muted),
            stroke = if (liked) ColorUtils.setAlphaComponent(danger, 0x3D) else color(R.color.search_hairline),
            radiusDp = 24f,
            context = activity,
        )
        primary.onlineDetailFavoriteButton.setImageResource(
            if (liked) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24,
        )
        primary.onlineDetailFavoriteButton.imageTintList =
            ColorStateList.valueOf(if (liked) danger else color(R.color.search_text_primary))
        primary.onlineDetailFavoriteButton.setOnClickListener {
            OnlineSongDetailActions.toggleFavorite(activity, currentSong)
            bindPlayAndFavorite(currentSong)
        }
    }

    private fun bindQuickActions(song: SongInfo?) {
        val hasCopy = localCopy != null
        secondary.onlineDetailDownloadLabel.setText(
            if (hasCopy) R.string.online_song_detail_downloaded else R.string.online_song_detail_download,
        )
        secondary.onlineDetailDownloadIcon.setImageResource(
            if (hasCopy) R.drawable.ic_downloaded_24 else R.drawable.ic_download_24,
        )
        setTileEnabled(secondary.onlineDetailActionDownload, SongOnlineAction.DOWNLOAD.isAvailable(song)) {
            OnlineSongDetailActions.download(activity, currentSong)
        }
        setTileEnabled(
            secondary.onlineDetailActionPlaylist,
            song != null && MusicSourceRuntime.can(song.type, MusicCapability.PLAYLIST),
        ) { OnlineSongDetailActions.addToPlaylist(activity, currentSong, playlists) }
        setTileEnabled(secondary.onlineDetailActionComment, SongOnlineAction.COMMENTS.isAvailable(song)) {
            OnlineSongDetailActions.comments(activity, currentSong)
        }
        setTileEnabled(secondary.onlineDetailActionShare, SongOnlineAction.SHARE.isAvailable(song)) {
            OnlineSongDetailActions.share(activity, currentSong)
        }
    }

    private fun setTileEnabled(tile: View, enabled: Boolean, onClick: () -> Unit) {
        tile.isEnabled = enabled
        tile.isClickable = enabled
        tile.alpha = if (enabled) 1f else 0.45f
        tile.setOnClickListener { if (tile.isEnabled) onClick() }
    }

    private fun bindArchive(song: SongInfo?, artist: String, album: String, duration: String) {
        secondary.onlineDetailInfoArtistValue.text = artist
        secondary.onlineDetailInfoAlbumValue.text = album
        secondary.onlineDetailInfoDurationValue.text = duration
        val canOpenArtist = song != null && ArtistNavigator.canOpen(song)
        primary.onlineDetailArtistChevron.isVisible = canOpenArtist
        primary.onlineDetailArtistContainer.isClickable = canOpenArtist
        primary.onlineDetailArtistContainer.isFocusable = canOpenArtist
        primary.onlineDetailArtistContainer.setOnClickListener {
            if (canOpenArtist) OnlineSongDetailActions.openArtist(activity, currentSong)
        }
        secondary.onlineDetailInfoArtistRow.isEnabled = canOpenArtist
        secondary.onlineDetailInfoArtistRow.isClickable = canOpenArtist
        secondary.onlineDetailInfoArtistChevron.isVisible = canOpenArtist
        secondary.onlineDetailInfoArtistRow.setOnClickListener {
            if (canOpenArtist) OnlineSongDetailActions.openArtist(activity, currentSong)
        }
    }

    private fun bindMoreActions(song: SongInfo?) {
        val canPlay = OnlineSongDetailActions.canPlay(song)
        val localMode = MusicSourceRuntime.isLocalMode()
        val canListenTogether = canPlay && !localMode && song != null && song.supportsListenTogether()
        val canNfc = song != null && !localMode &&
            cn.partialy.pm.nfc.ui.NfcUiLauncher.songAction(song) != null
        setRowEnabled(secondary.onlineDetailMorePlayNextRow, canPlay) {
            OnlineSongDetailActions.playNext(activity, currentSong)
        }
        setRowEnabled(secondary.onlineDetailMoreListenTogetherRow, canListenTogether) {
            OnlineSongDetailActions.listenTogether(activity, currentSong)
        }
        setRowEnabled(secondary.onlineDetailMoreNfcRow, canNfc) {
            OnlineSongDetailActions.writeNfc(activity, currentSong)
        }
    }

    private fun setRowEnabled(row: View, enabled: Boolean, onClick: () -> Unit) {
        row.isEnabled = enabled
        row.isClickable = enabled
        row.alpha = if (enabled) 1f else 0.45f
        row.setOnClickListener { if (row.isEnabled) onClick() }
    }

    private fun observeLocalCopy(
        token: Int,
        song: SongInfo?,
        title: String,
        artist: String,
        album: String,
        durationMs: Long?,
    ) {
        secondary.onlineDetailLocalCopyBanner.isVisible = false
        val target = song ?: return
        localCopyJob = activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val result = try {
                    val copy = OnlineSongDetailActions.findPlayableCopy(activity, target)
                    copy?.let {
                        val bytes = withContext(Dispatchers.IO) { DownloadReadAccess.stat(activity, it.reference).size }
                        it to bytes
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (disposed || token != generation) return@repeatOnLifecycle
                localCopy = result?.first
                bindQuickActions(currentSong)
                secondary.onlineDetailLocalCopyBanner.isVisible = result != null
                if (result != null) {
                    val (copy, bytes) = result
                    secondary.onlineDetailLocalCopySubtitle.text = bytes?.let {
                        activity.getString(R.string.online_song_detail_local_copy_size, formatFileSize(activity, it))
                    } ?: activity.getString(R.string.online_song_detail_local_copy_sub)
                    secondary.onlineDetailLocalCopyBanner.setOnClickListener {
                        openLocalDetail(OnlineSongDetailActions.localSnapshot(copy, target, title, artist, album, durationMs))
                    }
                }
            }
        }
    }

    private fun color(res: Int): Int = ContextCompat.getColor(activity, res)

    private fun dp(res: Int): Int = activity.resources.getDimensionPixelSize(res)

    private fun dp(value: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value, activity.resources.displayMetrics,
    ).toInt()
}
