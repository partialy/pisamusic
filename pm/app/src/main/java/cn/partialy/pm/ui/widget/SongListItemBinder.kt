package cn.partialy.pm.ui.widget

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.HapticFeedbackConstants
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemSongListBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.ui.local.LocalTrackBadges
import cn.partialy.pm.utils.SongCoverUrl
import coil.load

/** 歌曲行中可按页面需要隐藏或禁用的操作。 */
data class SongListItemOptions(
    val showLove: Boolean = true,
    val showDownload: Boolean = true,
    val showMore: Boolean = true,
    val enabled: Boolean = true,
    val showKuwoMusicServiceLabel: Boolean = false,
    val localPresentation: Boolean = false,
    val localBadges: LocalTrackBadges? = null,
)

/** 歌曲行的操作回调；未提供的回调会移除对应 View 的旧监听。 */
data class SongListItemActions(
    val onClick: ((SongInfo) -> Unit)? = null,
    val onLongClick: ((SongInfo) -> Unit)? = null,
    val onLoveClick: ((SongInfo) -> Unit)? = null,
    val onDownloadClick: ((SongInfo) -> Unit)? = null,
    val onMoreClick: ((SongInfo) -> Unit)? = null,
)

/** 当前播放歌曲及其播放状态。 */
data class SongListPlaybackState(
    val currentSong: SongInfo? = null,
    val isPlaying: Boolean = false,
) {
    /** 以音源和歌曲 ID 判断歌曲是否为当前歌曲。 */
    fun isCurrent(song: SongInfo): Boolean = currentSong?.let {
        it.type == song.type && it.id == song.id
    } ?: false
}

/**
 * 统一歌曲行的 ViewBinding 封装，负责将每次绑定完整还原，避免 RecyclerView 复用残留。
 */
class SongListItemBinder(private val binding: ItemSongListBinding) {

    private val normalSongNameColor: ColorStateList = binding.songNameTextView.textColors
    private val normalSingerColor: ColorStateList = binding.singerTextView.textColors

    /**
     * 绑定一首歌曲及其页面特有展示状态。
     *
     * @param displayTitle 非空时替换默认歌名展示。
     * @param displayArtist 非空时替换默认歌手展示。
     */
    fun bind(
        song: SongInfo,
        displayTitle: CharSequence? = null,
        displayArtist: CharSequence? = null,
        liked: Boolean = false,
        options: SongListItemOptions = SongListItemOptions(),
        playbackState: SongListPlaybackState = SongListPlaybackState(),
        actions: SongListItemActions = SongListItemActions(),
    ) = with(binding) {
        val isCurrent = playbackState.isCurrent(song)
        val context = root.context
        val showLove = options.showLove && MusicSourceRuntime.can(song.type, MusicCapability.FAVORITE)
        val showDownload = options.showDownload && MusicSourceRuntime.can(song.type, MusicCapability.DOWNLOAD)

        val playable = song.playable && MusicSourceRuntime.can(song.type, MusicCapability.PLAY)

        songNameTextView.text = displayTitle ?: song.name
        singerTextView.text = if (song.type == SongType.LOCAL && !song.playable) "当前设备无文件" else displayArtist ?: song.artist
        applyTextColors(isCurrent)
        SongSourceTagBinder.bind(
            songSourceTagTextView,
            song.type,
            active = playable,
            showKuwoMusicServiceLabel = options.showKuwoMusicServiceLabel,
        )
        defaultSongSubtitle.isVisible = !options.localPresentation
        localSongSubtitle.isVisible = options.localPresentation
        if (options.localPresentation) {
            localSinger.text = displayArtist ?: song.artist
            localSinger.setTextColor(singerTextView.textColors)
            SongSourceTagBinder.bind(localSourceTag, song.type, active = playable)
            val grade = options.localBadges?.grade
            localGradeTag.isVisible = grade != null
            grade?.let { bindLocalBadge(localGradeTag, it.label, it.color) }
            localLyricTag.isVisible = options.localBadges?.hasLyrics == true
            if (localLyricTag.isVisible) {
                bindLocalBadge(localLyricTag, context.getString(R.string.local_music_lyric_badge), R.color.pm_local_badge_lyric)
            }
        }
        coverImageView.load(SongCoverUrl.getSongCoverData(song, SongCoverUrl.SIZE_SMALL)) {
            crossfade(true)
            placeholder(R.drawable.default_music_cover)
            error(R.drawable.default_music_cover)
            fallback(R.drawable.default_music_cover)
        }

        currentSongCoverMask.visibility = if (isCurrent) View.VISIBLE else View.GONE
        playingSpectrumView.setPlaybackState(isCurrent, playbackState.isPlaying)

        btnLove.visibility = if (showLove) View.VISIBLE else View.GONE
        btnDownload.visibility = if (showDownload) View.VISIBLE else View.GONE
        btnMore.visibility = if (options.showMore) View.VISIBLE else View.GONE
        val normalActionTint = ContextCompat.getColorStateList(context, R.color.home_tab_unselected)
        btnLove.setImageResource(if (liked) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24)
        btnLove.imageTintList = if (liked) {
            ContextCompat.getColorStateList(context, R.color.red)
        } else {
            normalActionTint
        }
        btnDownload.imageTintList = normalActionTint
        btnMore.imageTintList = normalActionTint

        root.alpha = if (options.enabled && playable) ENABLED_ALPHA else DISABLED_ALPHA
        bindAction(root, song, options.enabled && playable, actions.onClick)
        root.setOnLongClickListener(if (options.enabled && actions.onLongClick != null) {
            View.OnLongClickListener {
                root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                actions.onLongClick.invoke(song)
                true
            }
        } else null)
        bindAction(btnLove, song, options.enabled && showLove, actions.onLoveClick)
        bindAction(btnDownload, song, options.enabled && showDownload, actions.onDownloadClick)
        bindAction(btnMore, song, options.enabled && options.showMore, actions.onMoreClick)
    }

    private fun bindLocalBadge(view: TextView, text: String, colorRes: Int) {
        val color = ContextCompat.getColor(view.context, colorRes)
        val density = view.resources.displayMetrics.density
        view.text = text
        view.setTextColor(color)
        view.textSize = 9f
        view.gravity = Gravity.CENTER
        view.includeFontPadding = false
        view.minimumHeight = (16 * density).toInt()
        view.setPadding((3 * density).toInt(), 0, (3 * density).toInt(), 0)
        view.background = GradientDrawable().apply {
            cornerRadius = 3 * density
            setStroke(1, ColorUtils.setAlphaComponent(color, 100))
            setColor(ColorUtils.setAlphaComponent(color, 25))
        }
    }

    private fun applyTextColors(isCurrent: Boolean) = with(binding) {
        if (isCurrent) {
            val primary = ContextCompat.getColor(root.context, R.color.primary)
            songNameTextView.setTextColor(primary)
            singerTextView.setTextColor(primary)
        } else {
            songNameTextView.setTextColor(normalSongNameColor)
            singerTextView.setTextColor(normalSingerColor)
        }
    }

    private fun bindAction(
        view: View,
        song: SongInfo,
        allowed: Boolean,
        action: ((SongInfo) -> Unit)?,
    ) {
        view.setOnClickListener(null)
        val enabled = allowed && action != null
        view.isEnabled = enabled
        if (view is ImageButton) {
            view.alpha = if (enabled) ENABLED_ALPHA else DISABLED_BUTTON_ALPHA
        }
        if (enabled) view.setOnClickListener { action?.invoke(song) }
    }

    private companion object {
        const val ENABLED_ALPHA = 1f
        const val DISABLED_ALPHA = 0.56f
        const val DISABLED_BUTTON_ALPHA = 0.4f
    }
}
