package cn.partialy.pm.ui.player

import android.view.LayoutInflater
import android.view.View
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.databinding.PlayerPageCoverBinding
import cn.partialy.pm.databinding.PlayerPageLyricsBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.widget.SongSourceTagBinder

/** 仅管理页面视图，不订阅播放器，也不持有歌词下载或音频职责。 */
internal class PlayerPagesController(private val host: ActivityPlayerBinding, restoredPage: Int?) {
    private val context = host.root.context
    val cover = PlayerPageCoverBinding.inflate(LayoutInflater.from(context))
    val lyrics = PlayerPageLyricsBinding.inflate(LayoutInflater.from(context))
    val accompanistLyrics = AccompanistLyricsHost(lyrics.accompanistLyrics)
    private val coverRequest = SongCoverRequestBinder(cover.coverImage, cover.compactDisc::setArtwork)
    private var started = false
    private var songKey: String? = null
    private val pageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            host.pageIndicator.page = position
            updateDiscVisibility()
        }
    }

    init {
        host.playerPager.adapter = PlayerPagesAdapter(listOf(cover.root, lyrics.root))
        host.playerPager.offscreenPageLimit = 1
        host.playerPager.setCurrentItem((restoredPage ?: 0).coerceIn(0, 1), false)
        host.pageIndicator.page = host.playerPager.currentItem
        host.playerPager.registerOnPageChangeCallback(pageCallback)
        cover.coverStage.setOnClickListener { host.playerPager.setCurrentItem(1, true) }
        cover.compactLyrics.setOnClickListener { host.playerPager.setCurrentItem(1, true) }
        cover.coverImage.setImageResource(R.drawable.default_music_cover)
        cover.compactDisc.setArtwork(cover.coverImage.drawable)
    }

    val currentPage: Int get() = host.playerPager.currentItem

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
            if (song == null) SongSourceTagBinder.hide(tag)
            else SongSourceTagBinder.bind(tag, song.type, SongSourceTagBinder.Surface.ON_DARK)
        }
        if (song == null || changed) {
            bindSourceSwitch(false)
        }
        coverRequest.bind(song, crossfade = changed)
        if (switchingSong) cover.coverStage.animateSongChange()
        else if (key == null) cover.coverStage.resetTransition()
    }

    fun bindSourceSwitch(switched: Boolean) {
        for (switchTag in listOf(cover.songSourceSwitchTagTextView, lyrics.songSourceSwitchTagTextView)) {
            if (switched) {
                SongSourceTagBinder.bindSwitchTag(switchTag, SongSourceTagBinder.Surface.ON_DARK)
            } else {
                SongSourceTagBinder.hide(switchTag)
            }
        }
    }

    fun setTogetherActive(active: Boolean) {
        // INVISIBLE 保留标题槽高度，避免入退房间时歌词中线跳变；胶囊仍在原容器原坐标。
        lyrics.headerSongInfo.visibility = if (active) View.INVISIBLE else View.VISIBLE
        cover.coverSongInfo.visibility = if (active) View.INVISIBLE else View.VISIBLE
    }

    fun setPlayback(playing: Boolean) {
        cover.compactDisc.setPlayback(playing)
        accompanistLyrics.setPlaying(playing)
    }
    fun setStarted(started: Boolean) { this.started = started; updateDiscVisibility() }
    private fun updateDiscVisibility() {
        cover.coverStage.setActive(started && currentPage == 0)
        cover.compactDisc.setActive(started && currentPage == 0)
        cover.compactLyrics.setRenderingActive(started && currentPage == 0)
        val lyricsActive = started && currentPage == 1
        lyrics.karaokeLyricsView.setRenderingActive(lyricsActive)
        accompanistLyrics.setRenderingActive(lyricsActive)
    }
    fun release() {
        setStarted(false)
        accompanistLyrics.release()
        coverRequest.dispose()
        cover.compactDisc.setArtwork(null)
        host.playerPager.unregisterOnPageChangeCallback(pageCallback)
        host.playerPager.adapter = null
    }
}
