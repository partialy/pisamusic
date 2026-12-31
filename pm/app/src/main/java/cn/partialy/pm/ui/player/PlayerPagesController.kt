package cn.partialy.pm.ui.player

import android.graphics.Rect
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.TouchDelegate
import android.view.View
import android.view.ViewGroup
import androidx.core.view.doOnLayout
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.databinding.PlayerPageCoverBinding
import cn.partialy.pm.databinding.PlayerPageLyricsBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.player.theme.cover.PlayerCoverStageController
import cn.partialy.pm.ui.player.theme.model.ResolvedThemePlan
import cn.partialy.pm.ui.widget.SongSourceTagBinder

/** 仅管理页面视图，不订阅播放器，也不持有歌词下载或音频职责。 */
internal class PlayerPagesController(
    private val host: ActivityPlayerBinding,
    restoredPage: Int?,
    private val onOpenThemeQuickSheet: () -> Unit,
    private val onClassicCoverLongPress: () -> Boolean = { false },
) {
    private val context = host.root.context
    val isLandscapeSplit: Boolean = host.landscapeCoverHost != null && host.landscapeLyricsHost != null
    val cover = PlayerPageCoverBinding.inflate(LayoutInflater.from(context))
    val lyrics = PlayerPageLyricsBinding.inflate(LayoutInflater.from(context))
    val accompanistLyrics = AccompanistLyricsHost(lyrics.accompanistLyrics)
    private val coverStageController = PlayerCoverStageController(cover, onOpenThemeQuickSheet, onClassicCoverLongPress)
    private val coverRequest = SongCoverRequestBinder(cover.coverImage, coverStageController::onArtworkChanged)
    private var started = false
    private var songKey: String? = null
    private var onSourceSwitchClick: (() -> Unit)? = null
    private var onArtistClick: ((SongInfo) -> Unit)? = null
    fun setOnArtistClickListener(listener: (SongInfo) -> Unit) { onArtistClick = listener }
    private val pageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            host.pageIndicator.page = position
            updateDiscVisibility()
        }
    }

    init {
        if (isLandscapeSplit) {
            host.playerPager.visibility = View.GONE
            host.pageIndicator.visibility = View.GONE
            host.landscapeCoverHost?.apply {
                removeAllViews()
                addView(
                    cover.root,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
            host.landscapeLyricsHost?.apply {
                removeAllViews()
                addView(
                    lyrics.root,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
        } else {
            host.playerPager.adapter = PlayerPagesAdapter(listOf(cover.root, lyrics.root))
            host.playerPager.offscreenPageLimit = 1
            host.playerPager.setCurrentItem((restoredPage ?: 0).coerceIn(0, 1), false)
            host.pageIndicator.page = host.playerPager.currentItem
            host.playerPager.registerOnPageChangeCallback(pageCallback)
            cover.compactLyrics.setOnClickListener { host.playerPager.setCurrentItem(1, true) }
        }
        cover.coverImage.setImageResource(R.drawable.default_music_cover)
        coverStageController.onArtworkChanged(cover.coverImage.drawable)
    }

    val currentPage: Int get() = if (isLandscapeSplit) 0 else host.playerPager.currentItem

    fun applyThemePlan(plan: ResolvedThemePlan) {
        coverStageController.applyPlan(plan)
    }

    fun crossfadeCoverPreview(drawable: android.graphics.drawable.Drawable, durationMs: Long = 340L) {
        coverRequest.crossfadePreview(drawable, durationMs)
    }

    fun bindSong(song: SongInfo?) {
        val key = song?.let { "${it.type}:${it.id}" }
        val changed = key != songKey
        val switchingSong = changed && key != null && songKey != null
        songKey = key
        for ((title, artist, tag) in listOf(
            Triple(cover.songTitleTextView, cover.artistTextView, cover.songSourceTagTextView),
            Triple(lyrics.songTitleTextView, lyrics.artistTextView, lyrics.songSourceTagTextView),
        )) {
            title.text = song?.name ?: context.getString(R.string.song_name)
            artist.text = song?.artist ?: context.getString(R.string.singer)
            val canOpenArtist = song != null && cn.partialy.pm.ui.artist.ArtistNavigator.canOpen(song)
            artist.setOnClickListener(if (canOpenArtist) View.OnClickListener { song?.let { onArtistClick?.invoke(it) } } else null)
            artist.isClickable = canOpenArtist
            if (song == null) SongSourceTagBinder.hide(tag)
            else SongSourceTagBinder.bind(tag, song.type, SongSourceTagBinder.Surface.ON_DARK)
        }
        if (song == null) {
            currentLinkedLocalSource = null
            bindSourceSwitch(false)
        } else if (song.type == cn.partialy.pm.model.SongType.LOCAL) {
            bindLinkedLocalSource(cn.partialy.pm.localmedia.OfflineSongIndex.from(context).linkedSource(song))
        } else {
            currentLinkedLocalSource = null
            bindSourceSwitch(lastSourceSwitched)
        }
        coverRequest.bind(song, crossfade = changed)
        coverStageController.onSongBound(key, switchingSong)
    }

    private var currentLinkedLocalSource: cn.partialy.pm.model.SongType? = null
    private var lastSourceSwitched: Boolean = false

    fun bindLinkedLocalSource(linked: cn.partialy.pm.model.SongType?) {
        currentLinkedLocalSource = linked?.takeIf { it != cn.partialy.pm.model.SongType.LOCAL }
        for (switchTag in listOf(cover.songSourceSwitchTagTextView, lyrics.songSourceSwitchTagTextView)) {
            switchTag.setOnClickListener(null)
            switchTag.isClickable = false
            updateSwitchTagTouchDelegate(switchTag, visible = false)
            val target = currentLinkedLocalSource
            if (target != null) {
                SongSourceTagBinder.bind(switchTag, target, SongSourceTagBinder.Surface.ON_DARK, suppressTrialLabel = true)
            } else {
                SongSourceTagBinder.hide(switchTag)
            }
        }
    }

    fun setOnSourceSwitchClickListener(listener: (() -> Unit)?) {
        onSourceSwitchClick = listener
        for (switchTag in listOf(cover.songSourceSwitchTagTextView, lyrics.songSourceSwitchTagTextView)) {
            switchTag.setOnClickListener { onSourceSwitchClick?.invoke() }
        }
    }

    fun bindSourceSwitch(switched: Boolean) {
        lastSourceSwitched = switched
        if (!switched && songKey?.startsWith("${cn.partialy.pm.model.SongType.LOCAL}:") == true) {
            bindLinkedLocalSource(currentLinkedLocalSource)
            return
        }
        for (switchTag in listOf(cover.songSourceSwitchTagTextView, lyrics.songSourceSwitchTagTextView)) {
            if (switched) {
                SongSourceTagBinder.bindSwitchTag(switchTag, SongSourceTagBinder.Surface.ON_DARK)
                switchTag.setOnClickListener { onSourceSwitchClick?.invoke() }
                updateSwitchTagTouchDelegate(switchTag, visible = true)
            } else {
                SongSourceTagBinder.hide(switchTag)
                switchTag.setOnClickListener(null)
                switchTag.isClickable = false
                updateSwitchTagTouchDelegate(switchTag, visible = false)
            }
        }
    }

    private fun updateSwitchTagTouchDelegate(switchTag: View, visible: Boolean) {
        val parent = switchTag.parent as? ViewGroup ?: return
        if (!visible) {
            parent.touchDelegate = null
            return
        }
        val minHitPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            36f,
            switchTag.resources.displayMetrics,
        ).toInt()
        parent.doOnLayout {
            if (switchTag.visibility != View.VISIBLE) {
                parent.touchDelegate = null
                return@doOnLayout
            }
            val bounds = Rect()
            switchTag.getHitRect(bounds)
            val extraW = ((minHitPx - bounds.width()).coerceAtLeast(0)) / 2
            val extraH = ((minHitPx - bounds.height()).coerceAtLeast(0)) / 2
            bounds.inset(-extraW, -extraH)
            parent.touchDelegate = TouchDelegate(bounds, switchTag)
        }
    }

    fun setTogetherActive(active: Boolean) {
        if (isLandscapeSplit) {
            lyrics.headerSongInfo.visibility = View.GONE
            cover.coverSongInfo.visibility = View.VISIBLE
            return
        }
        // INVISIBLE 保留标题槽高度，避免入退房间时歌词中线跳变；胶囊仍在原容器原坐标。
        lyrics.headerSongInfo.visibility = if (active) View.INVISIBLE else View.VISIBLE
        cover.coverSongInfo.visibility = if (active) View.INVISIBLE else View.VISIBLE
    }

    fun setPlayback(playing: Boolean) {
        coverStageController.setPlayback(playing)
        accompanistLyrics.setPlaying(playing)
    }

    fun setStarted(started: Boolean) {
        this.started = started
        updateDiscVisibility()
    }

    private fun updateDiscVisibility() {
        val coverActive = started && (isLandscapeSplit || currentPage == 0)
        coverStageController.setActive(coverActive)
        cover.compactLyrics.setRenderingActive(started && !isLandscapeSplit && currentPage == 0)
        val lyricsActive = started && (isLandscapeSplit || currentPage == 1)
        lyrics.karaokeLyricsView.setRenderingActive(lyricsActive)
        accompanistLyrics.setRenderingActive(lyricsActive)
    }

    fun release() {
        setStarted(false)
        accompanistLyrics.release()
        coverRequest.dispose()
        coverStageController.release()
        if (isLandscapeSplit) {
            host.landscapeCoverHost?.removeAllViews()
            host.landscapeLyricsHost?.removeAllViews()
        } else {
            host.playerPager.unregisterOnPageChangeCallback(pageCallback)
            host.playerPager.adapter = null
        }
    }
}