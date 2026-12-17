package cn.partialy.pm.activity

import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.message.PmMessage

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityShareDetailBinding
import cn.partialy.pm.model.CanonicalPlaylist
import cn.partialy.pm.model.CanonicalSong
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.fromCanonicalSourceOrNull
import cn.partialy.pm.model.kglPlaybackFields
import cn.partialy.pm.model.toCollectedPlaylist
import cn.partialy.pm.model.toSongInfo
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.share.SharePublicData
import cn.partialy.pm.share.ShareRepository
import cn.partialy.pm.ui.dialog.ShareBottomSheet
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.mine.MinePlaylistCoverResolver
import cn.partialy.pm.ui.playlistdetail.PlaylistCoverRequestBinder
import cn.partialy.pm.utils.SongCoverUrl
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import coil.load
import com.google.gson.Gson
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class ShareDetailActivity : BaseActivity() {
    @Inject
    lateinit var shareRepository: ShareRepository

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private lateinit var binding: ActivityShareDetailBinding
    private var uuid: String = ""
    private val gson = Gson()
    private var playlistCoverBinder: PlaylistCoverRequestBinder? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityShareDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = true, lightNavigationBarIcons = true)
        val toolbarContentHeightPx = resources.getDimensionPixelSize(R.dimen.share_detail_toolbar_content_height)
        binding.shareDetailRoot.applySystemBarsInsets { insets ->
            binding.shareDetailToolbar.updateLayoutParams {
                height = toolbarContentHeightPx + insets.top
            }
            binding.shareDetailToolbar.updatePadding(top = insets.top)
            binding.shareDetailContent.updatePadding(bottom = insets.bottom)
        }
        binding.shareDetailBackButton.setOnClickListener { finish() }
        binding.shareDetailRetryButton.setOnClickListener { loadShare() }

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
                LOCAL_TYPE_SONG -> renderLocalSong(gson.fromJson(raw, CanonicalSong::class.java))
                LOCAL_TYPE_PLAYLIST -> renderLocalPlaylist(gson.fromJson(raw, CanonicalPlaylist::class.java))
                else -> showError(getString(R.string.share_detail_invalid), getString(R.string.share_detail_invalid_message), false)
            }
        }.isSuccess
    }

    private fun loadShare() {
        showLoading()
        lifecycleScope.launch {
            runCatching { shareRepository.getPublicShare(uuid) }
                .onSuccess { renderShare(it) }
                .onFailure { error ->
                    showError(
                        getString(R.string.share_detail_invalid),
                        error.message?.takeIf { it.isNotBlank() } ?: getString(R.string.share_detail_invalid_message),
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
    }

    private fun showError(title: String, message: String, retry: Boolean, kind: PmStateKind = PmStateKind.ERROR) {
        binding.shareDetailErrorIllustration.stateKind = kind
        binding.shareDetailLoading.isVisible = false
        binding.shareDetailContent.isVisible = false
        binding.shareDetailErrorGroup.isVisible = true
        binding.shareDetailErrorTitle.text = title
        binding.shareDetailErrorText.text = message
        binding.shareDetailRetryButton.isVisible = retry
    }

    private fun renderShare(share: SharePublicData) {
        binding.shareDetailLoading.isVisible = false
        binding.shareDetailErrorGroup.isVisible = false
        binding.shareDetailContent.isVisible = true
        binding.shareDetailName.text = share.title
        binding.shareDetailSubtitle.text = share.description
        if (share.type == "playlist") {
            // 公开分享只能加载网络地址，不能将远端内容作为本机文件引用。
            val remoteCover = share.coverUrl.trim().takeIf {
                it.startsWith("https://") || it.startsWith("http://")
            }.orEmpty()
            bindPlaylistCover(share.source, remoteCover)
            renderPlaylistShare(share)
        } else {
            bindCover(share.source, share.coverUrl)
            renderSongShare(share)
        }
    }

    private fun renderLocalSong(song: CanonicalSong) {
        val safeSong = song.copy(
            cover = if (song.source == "local") "" else SongCoverUrl.getRawRemoteCover(song.cover),
        )
        binding.shareDetailLoading.isVisible = false
        binding.shareDetailErrorGroup.isVisible = false
        binding.shareDetailContent.isVisible = true
        binding.shareDetailName.text = safeSong.name
        binding.shareDetailSubtitle.text = safeSong.singer
        bindCover(safeSong.source, safeSong.cover)
        renderSongDetail(
            song = safeSong.toSongInfo(),
            artist = safeSong.singer,
            album = safeSong.album,
            duration = safeSong.duration.toDouble(),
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
        val song = share.toCanonicalSongOrNull()?.toSongInfo()
        renderSongDetail(
            song = song,
            artist = share.rawString("singer").ifBlank { share.description },
            album = share.rawString("album"),
            duration = share.rawNumber("duration"),
        )
    }

    private fun renderSongDetail(
        song: SongInfo?,
        artist: String,
        album: String,
        duration: Double,
    ) {
        binding.shareDetailToolbarTitle.setText(R.string.share_detail_song_title)
        binding.shareDetailPrimaryButton.setText(R.string.share_detail_play)
        binding.shareDetailSecondaryButton.setText(R.string.share_detail_favorite)
        binding.shareDetailSecondaryButton.isVisible = song?.type != SongType.KGL ||
            MusicSourceRuntime.can(SongType.KGL, MusicCapability.FAVORITE)
        binding.shareDetailPrimaryButton.setIconResource(R.drawable.ic_play_anim_24)
        binding.shareDetailSecondaryButton.setIconResource(R.drawable.ic_love_24)
        SongSourceTagBinder.hide(binding.shareDetailSourceTag)
        binding.shareDetailInfoRow1.text = infoLine(getString(R.string.singer), artist)
        binding.shareDetailInfoRow2.text = infoLine(getString(R.string.share_detail_album), album)
        binding.shareDetailInfoRow3.text = infoLine(getString(R.string.share_detail_duration), formatDuration(duration, song?.durationMs))
        binding.shareDetailPrimaryButton.setOnClickListener {
            if (song == null || song.type == SongType.LOCAL ||
                (song.type == SongType.KGL && !MusicSourceRuntime.can(song.type, MusicCapability.PLAY))
            ) {
                PmMessage.warning(this@ShareDetailActivity, getString(R.string.share_detail_song_unplayable))
                return@setOnClickListener
            }
            musicController.play(song)
            PmMessage.info(this@ShareDetailActivity, getString(R.string.share_detail_playing))
        }
        binding.shareDetailSecondaryButton.setOnClickListener {
            if (song == null) {
                PmMessage.warning(this@ShareDetailActivity, getString(R.string.share_detail_favorite_unavailable))
                return@setOnClickListener
            }
            val liked = loveManager.toggleLikeStatus(song)
            PmMessage.success(this@ShareDetailActivity, if (liked) getString(R.string.share_detail_favorited) else getString(R.string.share_detail_unfavorited))
        }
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

    private fun bindCover(source: String, coverUrl: String) {
        bindPlaylistCover(source, coverUrl)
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

    override fun onDestroy() {
        playlistCoverBinder?.dispose()
        super.onDestroy()
    }

    private fun SharePublicData.toCanonicalSongOrNull(): CanonicalSong? {
        val id = rawString("id").ifBlank { sourceId }
        val source = rawString("source").ifBlank { this.source }
        val name = rawString("name").ifBlank { title }
        val singer = rawString("singer").ifBlank { description }
        if (id.isBlank() || source.isBlank() || name.isBlank()) return null
        val isKgLite = SongType.fromCanonicalSourceOrNull(source) == SongType.KGL
        val durationMs = rawNumber("durationMs").takeIf { isKgLite && it.isFinite() && it > 0.0 }?.toLong()
        return CanonicalSong(
            id = id,
            source = source,
            urlParam = rawString("urlParam").ifBlank { id },
            name = name,
            singer = singer,
            album = rawString("album"),
            cover = SongCoverUrl.getRawRemoteCover(rawString("cover").ifBlank { coverUrl }),
            duration = durationMs?.div(1000L)?.toInt() ?: rawNumber("duration").toInt(),
            durationMs = durationMs,
            musicServiceExtra = if (isKgLite) rawKgLitePlaybackFields() else null,
        )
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

    private fun formatDuration(value: Double, durationMs: Long?): String {
        val raw = value.toLong()
        val seconds = durationMs?.takeIf { it > 0L }?.div(1000L) ?: if (raw > 10_000L) raw / 1000L else raw
        if (seconds <= 0L) return ""
        return "%02d:%02d".format(seconds / 60L, seconds % 60L)
    }

    private fun sourceLabel(source: String): String =
        when (source.trim().lowercase()) {
            "kg" -> getString(R.string.search_source_kg)
            "kg-lite" -> "酷狗概念版"
            "wy" -> getString(R.string.search_source_wy)
            "kw" -> getString(R.string.search_source_kw)
            "qq" -> getString(R.string.search_source_qq_name)
            "soda" -> getString(R.string.search_source_soda_name)
            "migu" -> getString(R.string.search_source_migu_name)
            "qianqian" -> getString(R.string.search_source_qianqian_name)
            "fivesing" -> getString(R.string.search_source_fivesing_name)
            "bilibili" -> getString(R.string.search_source_bilibili_name)
            "apple" -> getString(R.string.search_source_apple_name)
            "jamendo" -> getString(R.string.search_source_jamendo_name)
            "joox" -> getString(R.string.search_source_joox_name)
            "local" -> getString(R.string.source_local_music)
            else -> source.ifBlank { getString(R.string.account_profile_value_placeholder) }
        }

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
        private val intentGson = Gson()

        fun start(context: Context, uuid: String) {
            val intent = Intent(context, ShareDetailActivity::class.java).apply {
                putExtra(EXTRA_UUID, uuid)
            }
            context.startActivity(intent)
            AppActivityTransitions.applyForward(context)
        }

        fun startSongDetail(context: Context, song: CanonicalSong) {
            val intent = Intent(context, ShareDetailActivity::class.java).apply {
                putExtra(EXTRA_LOCAL_TYPE, LOCAL_TYPE_SONG)
                putExtra(EXTRA_LOCAL_JSON, intentGson.toJson(song))
            }
            context.startActivity(intent)
            AppActivityTransitions.applyForward(context)
        }

        fun startPlaylistDetail(context: Context, playlist: CanonicalPlaylist) {
            val intent = Intent(context, ShareDetailActivity::class.java).apply {
                putExtra(EXTRA_LOCAL_TYPE, LOCAL_TYPE_PLAYLIST)
                putExtra(EXTRA_LOCAL_JSON, intentGson.toJson(playlist))
            }
            context.startActivity(intent)
            AppActivityTransitions.applyForward(context)
        }
    }
}
