package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.model.*
import cn.partialy.pm.network.artist.ArtistRepository
import cn.partialy.pm.ui.artist.ArtistAlbumDetailViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
internal class ArtistAlbumDetailActivity : ArtistListHostActivity() {
    @Inject lateinit var repository: ArtistRepository
    private val viewModel: ArtistAlbumDetailViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val album = runCatching {
            ArtistAlbum(ArtistAlbumKey(SongType.valueOf(intent.getStringExtra("source").orEmpty()), intent.getStringExtra("albumId").orEmpty()),
                intent.getStringExtra("title").orEmpty(), intent.getStringExtra("cover"), intent.getStringExtra("release"),
                intent.getLongExtra("count", -1).takeIf { it >= 0 })
        }.getOrNull() ?: run { finish(); return }
        binding.artistTabs.isVisible = false
        binding.artistRolesScroll.isVisible = false
        binding.artistSort.isVisible = false
        binding.heroFavorite.isVisible = false
        binding.artistMore.isVisible = false
        binding.heroPlay.text = "播放专辑"
        binding.artistSource.isClickable = false
        viewModel.start(album)
        lifecycleScope.launch {
            viewModel.state.collect { s ->
                val a = s.album ?: return@collect
                bindHeader(a.title, a.key.source, a.coverUrl,
                    listOfNotNull(a.artists.takeIf { it.isNotEmpty() }?.joinToString(" / ") { it.name },
                        a.releaseDate, a.trackCount?.let { "$it 首歌曲" }).joinToString(" · "), false)
                renderSongs(s.songs)
            }
        }
    }
    override fun currentSongs() = viewModel.state.value.songs.items
    override fun play(selected: SongInfo?) {
        val s = viewModel.state.value
        val a = s.album ?: return
        val loaded = s.songs.items
        queue.play(a.key.source, "album:${a.key.source}:${a.key.albumId}", a.title, loaded,
            s.songs.nextKey, s.songs.initialized, selected) { repository.albumTracks(a.key, it) }
    }
    override fun onQueryChanged() = renderSongs(viewModel.state.value.songs)
    override fun refresh() = viewModel.refresh()
    override fun next() = viewModel.next()
    companion object {
        fun start(context: Context, album: ArtistAlbum) {
            AppActivityTransitions.startMiniPlayerPage(context, Intent(context, ArtistAlbumDetailActivity::class.java).apply {
                putExtra("source", album.key.source.name); putExtra("albumId", album.key.albumId); putExtra("title", album.title)
                putExtra("cover", album.coverUrl); putExtra("release", album.releaseDate); putExtra("count", album.trackCount ?: -1L)
            })
        }
    }
}
