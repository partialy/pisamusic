package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.model.*
import cn.partialy.pm.ui.artist.ArtistRowAdapter
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.utils.artist.FavoriteArtistManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
internal class FavoriteArtistsActivity : ArtistListHostActivity() {
    @Inject lateinit var favorites: FavoriteArtistManager
    private lateinit var adapter: ArtistRowAdapter
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.artistName.text = "收藏歌手"
        binding.artistCompactName.text = "收藏歌手"
        binding.artistAvatar.isVisible = false
        binding.artistCompactAvatar.isVisible = false
        binding.artistSourceTag.isVisible = false
        binding.artistSource.isVisible = false
        binding.heroPlay.isVisible = false
        binding.heroFavorite.isVisible = false
        binding.artistMore.isVisible = false
        binding.artistTabs.isVisible = false
        binding.artistPlayAll.isVisible = false
        binding.artistPlayLabel.text = "全部歌手"
        binding.artistSort.isVisible = false
        binding.artistBatch.isVisible = false
        adapter = ArtistRowAdapter({ ArtistProfileActivity.start(this, it) }, { ref ->
            lifecycleScope.launch {
                try { favorites.remove(ref.key); PmMessage.success(this@FavoriteArtistsActivity, "已取消收藏") }
                catch (_: Exception) { PmMessage.error(this@FavoriteArtistsActivity, "取消收藏失败") }
            }
        })
        binding.artistRecycler.layoutManager = LinearLayoutManager(this)
        binding.artistRecycler.adapter = adapter
        lifecycleScope.launch { favorites.favorites.collect { render() } }
    }
    private fun render() {
        if (!::adapter.isInitialized) return
        val all = favorites.favorites.value
        binding.artistStats.text = "${all.size} 位歌手"
        val list = all.filter { query.isBlank() || it.ref.name.contains(query, true) }.map { ArtistSummary(it.ref) }
        adapter.submitList(list)
        showState(false, list.isEmpty(), null, "暂无收藏歌手")
        if (query.isBlank()) binding.artistState.stateKind = PmStateKind.FAVORITE_EMPTY
    }
    override fun currentSongs(): List<SongInfo> = emptyList()
    override fun play(selected: SongInfo?) = Unit
    override fun onQueryChanged() = render()
    override fun refresh() { lifecycleScope.launch { favorites.refresh(); render() } }
    override fun next() = Unit
    companion object {
        fun start(context: Context) = AppActivityTransitions.startMiniPlayerPage(context, Intent(context, FavoriteArtistsActivity::class.java))
    }
}
