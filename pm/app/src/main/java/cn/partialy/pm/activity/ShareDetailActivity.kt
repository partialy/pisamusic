package cn.partialy.pm.activity

import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.message.PmMessage

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityShareDetailBinding
import cn.partialy.pm.model.CanonicalPlaylist
import cn.partialy.pm.model.CanonicalSong
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.fromCanonicalSourceOrNull
import cn.partialy.pm.model.kglPlaybackFields
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.model.toCollectedPlaylist
import cn.partialy.pm.model.toSongInfo
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.share.SharePublicData
import cn.partialy.pm.share.ShareRepository
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.dialog.ShareBottomSheet
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.mine.MinePlaylistCoverResolver
import cn.partialy.pm.ui.mine.MineRefreshedChromePolicy
import cn.partialy.pm.ui.playlistdetail.PlaylistCoverRequestBinder
import cn.partialy.pm.utils.SongCoverUrl
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import cn.partialy.pm.ui.songdetail.LocalSongDetailFragment
import cn.partialy.pm.ui.songdetail.OnlineSongDetailActions
import cn.partialy.pm.ui.songdetail.OnlineSongDetailRenderer
import cn.partialy.pm.ui.songdetail.SongDetailColumnsHost
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import com.google.gson.Gson
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class ShareDetailActivity : BaseDownloadActivity() {
    @Inject
    lateinit var shareRepository: ShareRepository

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private lateinit var binding: ActivityShareDetailBinding
    private var uuid: String = ""
    private val gson = Gson()
    private var playlistCoverBinder: PlaylistCoverRequestBinder? = null
    private var onlineSongDetail: OnlineSongDetailRenderer? = null
    private var showingSong = false
    private var toolbarTotalHeightPx = 0
    private var contentInsetLeft = 0
    private var contentInsetRight = 0
    private var contentInsetBottom = 0
    private var lastScrollOffsetPx = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityShareDetailBinding.inflate(layoutInflater)
        val openWide = intent.getStringExtra(EXTRA_LOCAL_TYPE) == LOCAL_TYPE_SONG ||
            savedInstanceState?.getBoolean(STATE_SHOWING_SONG) == true
        val drawerWidth = if (openWide) SONG_DRAWER_WIDTH else PmAdaptiveMetrics.ActivityDrawerWidth.Default
        setDrawerContentView(binding.root, savedInstanceState, drawerWidth)
        val light = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = light, lightNavigationBarIcons = light)
        binding.shareDetailGlass.bindBackdropSource(binding.shareDetailBackdrop)
        val toolbarContentHeightPx = resources.getDimensionPixelSize(R.dimen.share_detail_toolbar_content_height)
        toolbarTotalHeightPx = toolbarContentHeightPx
        binding.shareDetailRoot.applySystemBarsInsets { insets ->
            toolbarTotalHeightPx = toolbarContentHeightPx + insets.top
            contentInsetLeft = insets.left
            contentInsetRight = insets.right
            contentInsetBottom = insets.bottom
            binding.shareDetailToolbar.updateLayoutParams {
                height = toolbarTotalHeightPx
            }
            binding.shareDetailToolbar.updatePadding(top = insets.top)
            binding.shareDetailContent.updatePadding(top = toolbarTotalHeightPx, bottom = insets.bottom)
            syncGlassGeometry()
            dispatchSongDetailInsets()
        }
        binding.shareDetailContent.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            onSongDetailScrollChanged(scrollY)
        }
        binding.shareDetailBackButton.setOnClickListener { finish() }
        binding.shareDetailRetryButton.setOnClickListener { loadShare() }
        binding.shareDetailMoreButton.setOnClickListener { onlineSongDetail?.showMore(it) }
        binding.shareDetailEditButton.setOnClickListener {
            (supportFragmentManager.findFragmentById(R.id.songDetailContainer) as? LocalSongDetailFragment)
                ?.requestEditMetadata()
        }

        if (renderLocalDetailFromIntent()) {
            return
        }

        uuid = intent.getStringExtra(EXTRA_UUID).orEmpty()
        if (uuid.isBlank()) {
            showError(getString(R.string.share_detail_invalid), getString(R.string.share_detail_invalid_message), false)
        } else {
            loadShare()
        }
    }

    private fun renderLocalDetailFromIntent(): Boolean {
        val type = intent.getStringExtra(EXTRA_LOCAL_TYPE).orEmpty()
        val raw = intent.getStringExtra(EXTRA_LOCAL_JSON).orEmpty()
        if (type.isBlank() || raw.isBlank()) return false
        return runCatching {
            when (type) {
                LOCAL_TYPE_SONG -> renderDirectSong(gson.fromJson(raw, CanonicalSong::class.java))
                LOCAL_TYPE_PLAYLIST -> renderLocalPlaylist(gson.fromJson(raw, CanonicalPlaylist::class.java))
                else -> showError(getString(R.string.share_detail_invalid), getString(R.string.share_detail_invalid_message), false)
            }
        }.isSuccess
    }

    private fun loadShare() {
        showLoading()
        lifecycleScope.launch {
            try {
                renderShare(shareRepository.getPublicShare(uuid))
            } catch (e: CancellationException) {
                throw e
            } catch (error: Exception) {
                showError(
                    getString(R.string.share_detail_invalid),
                    getString(R.string.share_detail_invalid_message),
                    true,
                    pmPageFailureKind(this@ShareDetailActivity, error),
                )
            }
        }
    }

    private fun showLoading() {
        binding.shareDetailLoading.isVisible = true
        binding.shareDetailContent.isVisible = false
        binding.shareDetailErrorGroup.isVisible = false
        binding.songDetailContainer.isVisible = false
        binding.shareDetailMoreButton.isVisible = false
        binding.shareDetailEditButton.isVisible = false
    }

    private fun showError(title: String, message: String, retry: Boolean, kind: PmStateKind = PmStateKind.ERROR) {
        binding.shareDetailErrorIllustration.stateKind = kind
        binding.shareDetailLoading.isVisible = false
        binding.shareDetailContent.isVisible = false
        binding.shareDetailErrorGroup.isVisible = true
        binding.shareDetailErrorTitle.text = title
        binding.shareDetailErrorText.text = message
        binding.shareDetailRetryButton.isVisible = retry
        binding.songDetailContainer.isVisible = false
        binding.shareDetailMoreButton.isVisible = false
        binding.shareDetailEditButton.isVisible = false
    }

    private fun renderShare(share: SharePublicData) {
        if (share.type == "playlist") {
            updateActivityDrawerWidth(PmAdaptiveMetrics.ActivityDrawerWidth.Default)
            binding.shareDetailLoading.isVisible = false
            binding.shareDetailErrorGroup.isVisible = false
            binding.shareDetailContent.isVisible = true
            binding.shareDetailName.text = share.title
            binding.shareDetailSubtitle.text = share.description
            val remoteCover = share.coverUrl.trim().takeIf {
                it.startsWith("https://") || it.startsWith("http://")
            }.orEmpty()
            bindPlaylistCover(share.source, remoteCover)
            renderPlaylistShare(share)
        } else {
            renderSongShare(share)
        }
    }

    private fun renderDirectSong(song: CanonicalSong) {
        val type = OnlineSongDetailActions.resolveSourceType(song.source)
        if (type == SongType.LOCAL) {
            showSongPage(local = true)
            if (supportFragmentManager.findFragmentById(R.id.songDetailContainer) == null) {
                supportFragmentManager.beginTransaction()
                    .replace(R.id.songDetailContainer, LocalSongDetailFragment.newInstance(song.copy(cover = "")))
                    .commitNow()
            }
            return
        }
        val cover = SongCoverUrl.getRawRemoteCover(song.cover)
        val online = type?.let { song.copy(source = it.toCanonicalSource(), cover = cover).toSongInfo() }
        renderOnlineSong(
            song = online,
            title = song.name,
            artist = song.singer,
            album = song.album,
            durationMs = durationMillis(song.duration.toDouble(), song.durationMs),
            source = type?.toCanonicalSource().orEmpty(),
            coverUrl = cover,
        )
    }

    private fun renderLocalPlaylist(playlist: CanonicalPlaylist) {
        binding.shareDetailLoading.isVisible = false
        binding.shareDetailErrorGroup.isVisible = false
        binding.shareDetailContent.isVisible = true
        binding.shareDetailName.text = playlist.name
        binding.shareDetailSubtitle.text = playlist.desc
        val fallbackRes = when {
            playlist.source == "local" && playlist.id == "favorite_songs" -> R.drawable.my_favorites_cover_peach
            playlist.source == "local" -> MinePlaylistCoverResolver.defaultLocalCoverRes()
            else -> R.drawable.default_playlist_cover
        }
        bindPlaylistCover(playlist.source, playlist.cover, fallbackRes)
        renderPlaylistDetail(
            playlist = playlist,
            source = playlist.source,
            songCount = playlist.song_count,
            info3Label = getString(R.string.share_detail_id),
            info3 = playlist.id,
            secondaryAction = PlaylistSecondaryAction.Share,
        )
    }

    private fun renderSongShare(share: SharePublicData) {
        val snapshot = share.toCanonicalSongOrNull()
        renderOnlineSong(
            song = snapshot?.toSongInfo(),
            title = snapshot?.name ?: share.title,
            artist = snapshot?.singer ?: share.description,
            album = snapshot?.album ?: share.rawString("album"),
            durationMs = durationMillis(share.rawNumber("duration"), snapshot?.durationMs),
            source = snapshot?.source.orEmpty(),
            coverUrl = snapshot?.cover ?: SongCoverUrl.getRawRemoteCover(share.coverUrl),
            shared = true,
            sharer = share.sharer.displayName,
        )
    }

    override fun onResume() {
        super.onResume()
        binding.shareDetailGlass.applyAppearanceFromPrefs()
        syncGlassGeometry()
        onSongDetailScrollChanged(lastScrollOffsetPx)
    }

    internal fun applyCurrentInsetsTo(host: SongDetailColumnsHost) {
        host.applyContentInsets(toolbarTotalHeightPx, contentInsetLeft, contentInsetRight, contentInsetBottom)
    }

    internal fun onSongDetailScrollChanged(offsetPx: Int) {
        val clamped = offsetPx.coerceAtLeast(0)
        lastScrollOffsetPx = clamped
        val progress = MineRefreshedChromePolicy.ambientGlassProgress(clamped.toFloat(), resources.displayMetrics.density)
        binding.shareDetailGlass.glassProgress = progress
        if (progress > 0.001f) binding.shareDetailGlass.notifyBackdropChanged()
    }

    private fun syncGlassGeometry() {
        if (toolbarTotalHeightPx <= 0) return
        binding.shareDetailGlass.activeSolidHeightPx = toolbarTotalHeightPx.toFloat()
        val glassHeight = toolbarTotalHeightPx + ceil(binding.shareDetailGlass.effectiveFeatherHeightPx).toInt()
        if (binding.shareDetailGlass.layoutParams.height != glassHeight) {
            binding.shareDetailGlass.updateLayoutParams { height = glassHeight }
        }
    }

    private fun dispatchSongDetailInsets() {
        onlineSongDetail?.columnsHost?.let(::applyCurrentInsetsTo)
        (supportFragmentManager.findFragmentById(R.id.songDetailContainer) as? LocalSongDetailFragment)
            ?.applyContentInsets(toolbarTotalHeightPx, contentInsetLeft, contentInsetRight, contentInsetBottom)
    }

    private fun renderOnlineSong(
        song: SongInfo?,
        title: String,
        artist: String,
        album: String,
        durationMs: Long?,
        source: String,
        coverUrl: String,
        shared: Boolean = false,
        sharer: String? = null,
    ) {
        showSongPage(local = false)
        onlineSongDetail?.dispose()
        binding.songDetailContainer.removeAllViews()
        val renderer = OnlineSongDetailRenderer(
            activity = this,
            playlists = playlistCollectionManager,
            onScrollChanged = ::onSongDetailScrollChanged,
            openLocalDetail = { localSong -> startSongDetail(this, localSong) },
        )
        onlineSongDetail = renderer
        applyCurrentInsetsTo(renderer.columnsHost)
        binding.shareDetailMoreButton.isVisible = song != null
        val page = renderer.render(song, title, artist, album, durationMs, source, coverUrl, shared, sharer)
        binding.songDetailContainer.addView(page, MATCH_PARENT, MATCH_PARENT)
    }

    internal fun setLocalEditActionVisible(visible: Boolean) {
        binding.shareDetailEditButton.isVisible = visible
    }

    private fun showSongPage(local: Boolean) {
        showingSong = true
        updateActivityDrawerWidth(SONG_DRAWER_WIDTH)
        binding.shareDetailLoading.isVisible = false
        binding.shareDetailErrorGroup.isVisible = false
        binding.shareDetailContent.isVisible = false
        binding.songDetailContainer.isVisible = true
        binding.shareDetailEditButton.isVisible = false
        binding.shareDetailToolbarTitle.setText(if (local) R.string.local_song_detail_title else R.string.share_detail_song_title)
        val textColor = ContextCompat.getColor(this, R.color.search_text_primary)
        binding.shareDetailToolbarTitle.setTextColor(textColor)
        binding.shareDetailBackButton.imageTintList = ColorStateList.valueOf(textColor)
        onSongDetailScrollChanged(0)
    }

    private fun renderPlaylistShare(share: SharePublicData) {
        val playlist = share.toCanonicalPlaylistOrNull()
        renderPlaylistDetail(
            playlist = playlist,
            source = share.source,
            songCount = share.rawNumber("song_count").takeIf { it > 0 }?.toInt() ?: 0,
            info3Label = getString(R.string.share_detail_sharer),
            info3 = share.sharer.displayName,
            secondaryAction = PlaylistSecondaryAction.Favorite,
        )
    }

    private fun renderPlaylistDetail(
        playlist: CanonicalPlaylist?,
        source: String,
        songCount: Int,
        info3Label: String,
        info3: String,
        secondaryAction: PlaylistSecondaryAction,
    ) {
        binding.shareDetailToolbarTitle.setText(R.string.share_detail_playlist_title)
        binding.shareDetailPrimaryButton.setText(R.string.share_detail_open_playlist)
        binding.shareDetailPrimaryButton.setIconResource(R.drawable.ic_playlist_24)
        binding.shareDetailSecondaryButton.isVisible = true
        bindSourceTag(source)
        binding.shareDetailInfoRow2.text = infoLine(getString(R.string.share_detail_song_count), songCount.takeIf { it > 0 }?.toString().orEmpty())
        binding.shareDetailInfoRow3.text = infoLine(info3Label, info3)
        binding.shareDetailPrimaryButton.setOnClickListener {
            if (playlist == null) {
                PmMessage.warning(this@ShareDetailActivity, getString(R.string.share_detail_playlist_unavailable))
                return@setOnClickListener
            }
            openPlaylist(playlist)
        }
        when (secondaryAction) {
            PlaylistSecondaryAction.Share -> bindPlaylistShareAction(playlist)
            PlaylistSecondaryAction.Favorite -> bindPlaylistFavoriteAction(playlist)
        }
    }

    private fun bindSourceTag(source: String) {
        binding.shareDetailInfoRow1.setText(R.string.region)
        val type = SongType.fromCanonicalSourceOrNull(source)
            ?: runCatching { SongType.valueOf(source.trim().uppercase()) }.getOrNull()
        if (type == null) {
            SongSourceTagBinder.hide(binding.shareDetailSourceTag)
            return
        }
        SongSourceTagBinder.bind(binding.shareDetailSourceTag, type)
        binding.shareDetailSourceTag.contentDescription = sourceLabel(source)
    }

    private fun bindPlaylistShareAction(playlist: CanonicalPlaylist?) {
        binding.shareDetailSecondaryButton.setText(R.string.song_more_share)
        binding.shareDetailSecondaryButton.setIconResource(R.drawable.ic_share_24)
        binding.shareDetailSecondaryButton.setOnClickListener {
            if (playlist == null) {
                PmMessage.warning(this@ShareDetailActivity, getString(R.string.share_detail_playlist_unavailable))
                return@setOnClickListener
            }
            ShareBottomSheet.showPlaylist(this, playlist)
        }
    }

    private fun bindPlaylistFavoriteAction(playlist: CanonicalPlaylist?) {
        val normalizedSource = playlist?.source?.trim()?.lowercase()
        val canFavoriteOnline = normalizedSource in setOf("kg", "wy") || MusicServiceSource.entries.any {
            it.platform == normalizedSource && MusicSourceRuntime.can(it.songType, MusicCapability.PLAYLIST_TRACKS)
        }
        if (playlist == null || !canFavoriteOnline) {
            binding.shareDetailSecondaryButton.setText(R.string.share_detail_favorite)
            binding.shareDetailSecondaryButton.setIconResource(R.drawable.ic_love_24)
            binding.shareDetailSecondaryButton.setOnClickListener {
                PmMessage.warning(this@ShareDetailActivity, getString(R.string.share_detail_playlist_favorite_unavailable))
            }
            return
        }

        fun existingFavorite() = when (normalizedSource) {
            "kg" -> playlistCollectionManager.findKgLikeCollected(playlist.id)
            "wy" -> playlistCollectionManager.findWyLikeCollected(playlist.id)
            else -> playlistCollectionManager.getCollectedPlaylist(playlist.toCollectedPlaylist().type, playlist.id)
        }

        fun renderFavoriteState() {
            val collected = existingFavorite() != null
            binding.shareDetailSecondaryButton.setText(
                if (collected) R.string.song_more_cancel_favorite else R.string.share_detail_favorite,
            )
            binding.shareDetailSecondaryButton.setIconResource(
                if (collected) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24,
            )
        }

        renderFavoriteState()
        binding.shareDetailSecondaryButton.setOnClickListener {
            val existing = existingFavorite()
            val success = if (existing == null) {
                runCatching {
                    playlistCollectionManager.addNetworkPlaylist(playlist.toCollectedPlaylist())
                }.getOrDefault(false)
            } else {
                playlistCollectionManager.removePlaylist(existing.type, existing.id)
            }
            val message = when {
                !success && existing == null -> R.string.playlist_more_favorite_failed
                !success -> R.string.playlist_more_unfavorite_failed
                existing == null -> R.string.share_detail_favorited
                else -> R.string.share_detail_unfavorited
            }
            if (success) PmMessage.success(this@ShareDetailActivity, getString(message))
            else PmMessage.error(this@ShareDetailActivity, getString(message))
            renderFavoriteState()
        }
    }

    private fun openPlaylist(playlist: CanonicalPlaylist) {
        when (playlist.source.lowercase()) {
            "kg" -> PlaylistDetailActivity.start(
                this,
                playlist.id,
                playlist.name,
                playlist.cover,
                playlist.desc,
                playlist.song_count,
            )
            "wy" -> WyPlaylistDetailActivity.start(
                this,
                playlist.id,
                playlist.name,
                playlist.cover,
                playlist.desc,
                playlist.song_count,
                CollectedPlaylistType.WY,
            )
            "local" -> LocalPlaylistDetailActivity.start(this, playlist.id)
            else -> MusicServicePlaylistDetailActivity.start(this, playlist.source, playlist.id, playlist.name, playlist.cover, playlist.desc, playlist.song_count)
        }
    }

    private fun bindPlaylistCover(source: String, cover: String, fallbackRes: Int = R.drawable.default_playlist_cover) {
        playlistCoverBinder?.dispose()
        playlistCoverBinder = PlaylistCoverRequestBinder(binding.shareDetailCover, fallbackRes).also {
            it.bind(
                SongType.fromCanonicalSourceOrNull(source)
                    ?: runCatching { SongType.valueOf(source.uppercase()) }.getOrNull(),
                cover,
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_SHOWING_SONG, showingSong)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        binding.shareDetailGlass.bindBackdropSource(null)
        onlineSongDetail?.dispose()
        playlistCoverBinder?.dispose()
        super.onDestroy()
    }

    private fun SharePublicData.toCanonicalSongOrNull(): CanonicalSong? {
        val id = rawString("id").ifBlank { sourceId }
        val source = rawString("source").ifBlank { this.source }
        val name = rawString("name").ifBlank { title }
        val singer = rawString("singer").ifBlank { description }
        val type = OnlineSongDetailActions.resolveSourceType(source) ?: return null
        if (type == SongType.LOCAL || name.isBlank() || !isOnlineReference(id)) return null
        val isKgLite = type == SongType.KGL
        val durationMs = rawNumber("durationMs").takeIf { isKgLite && it.isFinite() && it > 0.0 }?.toLong()
        return CanonicalSong(
            id = id,
            source = type.toCanonicalSource(),
            urlParam = rawString("urlParam").takeIf(::isOnlineReference) ?: id,
            name = name,
            singer = singer,
            album = rawString("album"),
            cover = SongCoverUrl.getRawRemoteCover(rawString("cover").ifBlank { coverUrl }),
            duration = durationMs?.div(1000L)?.toInt() ?: rawNumber("duration").toInt(),
            durationMs = durationMs,
            playable = rawJson["playable"] as? Boolean,
            musicServiceExtra = if (isKgLite) rawKgLitePlaybackFields() else null,
        )
    }

    private fun isOnlineReference(reference: String): Boolean {
        val value = reference.trim()
        return value.isNotEmpty() && !value.startsWith('/') && '\\' !in value &&
            "://" !in value && !value.startsWith("file:", ignoreCase = true) && !value.startsWith("content:", ignoreCase = true)
    }

    private fun SharePublicData.rawKgLitePlaybackFields(): Map<String, String>? =
        (rawJson["musicServiceExtra"] as? Map<*, *>)?.mapNotNull { (key, value) ->
            if (key is String && value is String) key to value else null
        }?.toMap()?.kglPlaybackFields()

    private fun SharePublicData.toCanonicalPlaylistOrNull(): CanonicalPlaylist? {
        val id = rawString("id").ifBlank { sourceId }
        val source = rawString("source").ifBlank { this.source }
        val name = rawString("name").ifBlank { title }
        if (id.isBlank() || source.isBlank() || name.isBlank()) return null
        return CanonicalPlaylist(
            id = id,
            source = source,
            name = name,
            desc = rawString("desc").ifBlank { description },
            cover = SongCoverUrl.getRawRemoteCover(rawString("cover").ifBlank { coverUrl }),
            song_count = rawNumber("song_count").toInt(),
        )
    }

    private fun SharePublicData.rawString(key: String): String =
        (rawJson[key] as? String).orEmpty()

    private fun SharePublicData.rawNumber(key: String): Double =
        when (val value = rawJson[key]) {
            is Number -> value.toDouble()
            is String -> value.toDoubleOrNull() ?: 0.0
            else -> 0.0
        }

    private fun infoLine(label: String, value: String): String =
        "$label  ${value.ifBlank { getString(R.string.account_profile_value_placeholder) }}"

    private fun durationMillis(value: Double, durationMs: Long?): Long? = durationMs?.takeIf { it > 0L }
        ?: value.takeIf { it.isFinite() && it > 0.0 }?.let { if (it > 10_000.0) it.toLong() else (it * 1000.0).toLong() }

    private fun sourceLabel(source: String): String =
        if (source.equals("local", ignoreCase = true)) getString(R.string.source_local_music)
        else SongSourceTagBinder.fullLabel(source).ifBlank { getString(R.string.account_profile_value_placeholder) }

    private enum class PlaylistSecondaryAction {
        Share,
        Favorite,
    }

    companion object {
        private const val EXTRA_UUID = "cn.partialy.pm.extra.SHARE_UUID"
        private const val EXTRA_LOCAL_TYPE = "cn.partialy.pm.extra.SHARE_LOCAL_TYPE"
        private const val EXTRA_LOCAL_JSON = "cn.partialy.pm.extra.SHARE_LOCAL_JSON"
        private const val LOCAL_TYPE_SONG = "song"
        private const val LOCAL_TYPE_PLAYLIST = "playlist"
        private const val STATE_SHOWING_SONG = "share_detail_showing_song"
        private val SONG_DRAWER_WIDTH = PmAdaptiveMetrics.ActivityDrawerWidth.FixedDp(960f)
        private val intentGson = Gson()

        fun start(context: Context, uuid: String) {
            val intent = Intent(context, ShareDetailActivity::class.java).apply {
                putExtra(EXTRA_UUID, uuid)
            }
            AppActivityTransitions.startDrawerPage(context, intent)
        }

        fun startSongDetail(context: Context, song: CanonicalSong) {
            val intent = Intent(context, ShareDetailActivity::class.java).apply {
                putExtra(EXTRA_LOCAL_TYPE, LOCAL_TYPE_SONG)
                putExtra(EXTRA_LOCAL_JSON, intentGson.toJson(song))
            }
            AppActivityTransitions.startDrawerPage(context, intent)
        }

        fun startPlaylistDetail(context: Context, playlist: CanonicalPlaylist) {
            val intent = Intent(context, ShareDetailActivity::class.java).apply {
                putExtra(EXTRA_LOCAL_TYPE, LOCAL_TYPE_PLAYLIST)
                putExtra(EXTRA_LOCAL_JSON, intentGson.toJson(playlist))
            }
            AppActivityTransitions.startDrawerPage(context, intent)
        }
    }
}
