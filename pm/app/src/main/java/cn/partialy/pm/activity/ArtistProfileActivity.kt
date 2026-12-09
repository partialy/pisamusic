package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Parcelable
import android.widget.TextView
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.model.*
import cn.partialy.pm.network.artist.ArtistRepository
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.ui.artist.*
import cn.partialy.pm.ui.dialog.ArtistPickerBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import cn.partialy.pm.ui.widget.anchoredmenu.*
import cn.partialy.pm.utils.artist.FavoriteArtistManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
internal class ArtistProfileActivity : ArtistListHostActivity() {
    @Inject lateinit var repository: ArtistRepository
    @Inject lateinit var favorites: FavoriteArtistManager
    private val viewModel: ArtistProfileViewModel by viewModels()
    private lateinit var albumsAdapter: ArtistAlbumAdapter
    private lateinit var biographyAdapter: ArtistBiographyAdapter
    private lateinit var tabs: PmAnimatedTextTabs
    private var lastTab: ArtistTab? = null
    private var lastKey: ArtistKey? = null
    private var lastRoleState: Pair<Set<ArtistRole>, ArtistRole>? = null
    private data class ScrollKey(val tab: ArtistTab, val role: ArtistRole? = null, val sort: ArtistSongSort? = null)
    private var lastScrollKey: ScrollKey? = null
    private val scrollPositions = mutableMapOf<ScrollKey, Parcelable>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val args = savedInstanceState ?: intent.extras ?: run { finish(); return }
        val source = runCatching { SongType.valueOf(args.getString("source").orEmpty()) }.getOrNull()
        val ref = source?.let { ArtistRef.create(it, args.getString("artistId"), args.getString("artistName"), args.getString("avatar")) }
            ?: run { finish(); return }
        albumsAdapter = ArtistAlbumAdapter { ArtistAlbumDetailActivity.start(this, it) }
        biographyAdapter = ArtistBiographyAdapter { start(this, it) }
        val labels = listOf(binding.tabSongs, binding.tabAlbums, binding.tabBiography)
        tabs = PmAnimatedTextTabs(binding.artistTabs, labels, labels, getColor(R.color.primary), getColor(R.color.text_secondary),
            0.94f, dp(24), dp(3), dp(2), GradientDrawable().apply { setColor(getColor(R.color.primary)); cornerRadius = dp(3).toFloat() }, updateWeight = true)
        labels.forEachIndexed { index, label -> label.setOnClickListener { viewModel.selectTab(ArtistTab.entries[index]) } }
        binding.artistSource.setOnClickListener {
            val current = viewModel.state.value.ref ?: return@setOnClickListener
            PmAnchoredSelect.show(binding.artistSource,
                listOf(SongType.KG, SongType.WY, SongType.QQ).map {
                    PmAnchoredSelectOption(it, artistSourceName(it), enabled = repository.available(it))
                }, current.key.source) { viewModel.switchSource(it) }
        }
        binding.artistMore.setOnClickListener { showMore() }
        binding.heroFavorite.setOnClickListener { toggleFavorite() }
        binding.artistSort.setOnClickListener {
            val state = viewModel.state.value
            PmAnchoredSelect.show(binding.artistSort, ArtistSongSort.entries.map {
                PmAnchoredSelectOption(it, if (it == ArtistSongSort.HOT) "热门" else "最新")
            }, state.sort) { viewModel.selectSongs(state.role, it) }
        }
        val tab = runCatching { ArtistTab.valueOf(args.getString("tab").orEmpty()) }.getOrDefault(ArtistTab.SONGS)
        val sort = runCatching { ArtistSongSort.valueOf(args.getString("sort").orEmpty()) }.getOrDefault(ArtistSongSort.HOT)
        val role = runCatching { ArtistRole.valueOf(args.getString("role").orEmpty()) }.getOrDefault(ArtistRole.SING)
        viewModel.start(ref, tab, role = role, sort = sort)
        lifecycleScope.launch { viewModel.state.collect { render(it) } }
        lifecycleScope.launch { viewModel.events.collect { PmMessage.info(this@ArtistProfileActivity, it) } }
        lifecycleScope.launch { favorites.favorites.collect { renderFavorite() } }
    }

    private fun render(state: ArtistProfileState) {
        val ref = state.ref ?: return
        if (lastKey != ref.key) {
            lastKey = ref.key
            lastTab = null
            lastScrollKey = null
            scrollPositions.clear()
            closeSearch()
            binding.artistAppBar.setExpanded(true, false)
            binding.artistRecycler.scrollToPosition(0)
        }
        val stats = state.detail?.summary?.stats ?: ArtistStats(songCount = state.songs.total, albumCount = state.albums.total)
        bindHeader(ref.name, ref.key.source, ref.avatarUrl ?: state.detail?.coverUrl, stats.label())
        binding.artistSource.alpha = if (state.switching) 0.5f else 1f
        binding.heroPlay.isEnabled = MusicSourceRuntime.can(ref.key.source, MusicCapability.PLAY)
        renderFavorite()
        val scrollKey = if (state.tab == ArtistTab.SONGS) ScrollKey(state.tab, state.role, state.sort) else ScrollKey(state.tab)
        val restoreScroll = lastScrollKey != scrollKey
        if (restoreScroll) {
            if (query.isBlank()) lastScrollKey?.let { key ->
                binding.artistRecycler.layoutManager?.onSaveInstanceState()?.let { scrollPositions[key] = it }
            }
            lastScrollKey = scrollKey
        }
        if (lastTab != state.tab) {
            lastTab = state.tab
            tabs.animateTo(state.tab.ordinal)
        }
        if (restoreScroll) closeSearch()
        binding.artistTools.isVisible = state.tab != ArtistTab.BIOGRAPHY
        binding.artistPlayAll.isVisible = state.tab == ArtistTab.SONGS
        binding.artistPlayLabel.isVisible = state.tab == ArtistTab.SONGS
        binding.artistSort.isVisible = state.tab == ArtistTab.SONGS
        binding.artistBatch.isVisible = state.tab == ArtistTab.SONGS
        binding.artistRolesScroll.isVisible = state.tab == ArtistTab.SONGS && state.roles.size > 1
        binding.artistSort.text = if (state.sort == ArtistSongSort.HOT) "热门" else "最新"
        val roleState = state.roles to state.role
        if (lastRoleState != roleState) {
            lastRoleState = roleState
            binding.artistRoles.removeAllViews()
            ArtistRole.entries.filter { it in state.roles }.forEach { role ->
                val chip = TextView(this).apply {
                    text = role.title
                    textSize = 13f
                    gravity = android.view.Gravity.CENTER
                    setPadding(dp(14), 0, dp(14), 0)
                    setTextColor(getColor(if (state.role == role) R.color.primary else R.color.text_secondary))
                    setBackgroundResource(if (state.role == role) R.drawable.bg_pm_artist_secondary_action else android.R.color.transparent)
                    setOnClickListener { viewModel.selectSongs(role, viewModel.state.value.sort) }
                }
                binding.artistRoles.addView(chip, android.widget.LinearLayout.LayoutParams(-2, dp(32)))
            }
        }
        when (state.tab) {
            ArtistTab.SONGS -> renderSongs(state.songs)
            ArtistTab.ALBUMS -> {
                if (binding.artistRecycler.adapter !== albumsAdapter) {
                    binding.artistRecycler.layoutManager = GridLayoutManager(this, 2)
                    binding.artistRecycler.adapter = albumsAdapter
                }
                val list = state.albums.items.filter { query.isBlank() || it.title.contains(query, true) }
                albumsAdapter.submitList(list) {
                    if (restoreScroll && lastScrollKey == scrollKey) restorePosition(scrollKey)
                }
                showState(state.albums.loading, list.isEmpty(), state.albums.error, "暂无专辑")
            }
            ArtistTab.BIOGRAPHY -> {
                if (binding.artistRecycler.adapter !== biographyAdapter) {
                    binding.artistRecycler.layoutManager = LinearLayoutManager(this)
                    binding.artistRecycler.adapter = biographyAdapter
                }
                biographyAdapter.submit(state.biography)
                showState(state.biographyLoading, state.biography == null, state.biographyError, "暂无百科")
            }
        }
        if (restoreScroll && state.tab != ArtistTab.ALBUMS) restorePosition(scrollKey)
    }
    private fun restorePosition(key: ScrollKey) {
        val manager = binding.artistRecycler.layoutManager ?: return
        val saved = scrollPositions[key]
        if (saved != null) manager.onRestoreInstanceState(saved) else binding.artistRecycler.scrollToPosition(0)
    }
    private fun renderFavorite() {
        val ref = viewModel.state.value.ref ?: return
        binding.heroFavorite.text = if (favorites.isFavorited(ref.key)) "已收藏" else "收藏"
    }
    private fun toggleFavorite() {
        val ref = viewModel.state.value.ref ?: return
        lifecycleScope.launch {
            try { favorites.toggle(ref)?.let { PmMessage.success(this@ArtistProfileActivity, if (it) "已收藏歌手" else "已取消收藏") } }
            catch (_: Exception) { PmMessage.error(this@ArtistProfileActivity, "收藏操作失败") }
        }
    }
    private fun showMore() {
        val state = viewModel.state.value
        val ref = state.ref ?: return
        val items = buildList {
            add(PmAnchoredMenuItem(if (favorites.isFavorited(ref.key)) "取消收藏" else "收藏歌手", R.drawable.ic_love_24) { toggleFavorite() })
            if (state.candidates.size > 1) add(PmAnchoredMenuItem("切换同名歌手", R.drawable.ic_more_vert_24) {
                ArtistPickerBottomSheet.show(this@ArtistProfileActivity, "选择同名歌手", state.candidates.map { it.ref }, viewModel::switchCandidate)
            })
            add(PmAnchoredMenuItem("刷新", R.drawable.ic_info_24) { refresh() })
        }
        PmAnchoredMenu.show(binding.artistMore, items)
    }
    override fun currentSongs() = viewModel.state.value.songs.items
    override fun play(selected: SongInfo?) = playRole(false, selected)
    override fun playHero() = playRole(true, null)
    private fun playRole(hero: Boolean, selected: SongInfo?) {
        val s = viewModel.state.value
        val ref = s.ref ?: return
        val role = if (hero) ArtistRole.SING else s.role
        val sort = if (hero) ArtistSongSort.HOT else s.sort
        val section = if (s.role == role && s.sort == sort) s.songs else ArtistSection()
        val loaded = section.items
        queue.play(ref.key.source, "artist:${ref.key.source}:${ref.key.artistId}:${role.name}:${sort.name}",
            ref.name, loaded, section.nextKey, section.initialized, selected) {
            repository.songs(ref.key, role, sort, it)
        }
    }
    override fun onQueryChanged() { if (::albumsAdapter.isInitialized && ::tabs.isInitialized) render(viewModel.state.value) }
    override fun refresh() = viewModel.refresh()
    override fun next() = viewModel.next()
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val s = viewModel.state.value
        s.ref?.let { putRef(outState, it) }
        outState.putString("tab", s.tab.name); outState.putString("sort", s.sort.name); outState.putString("role", s.role.name)
    }
    override fun onDestroy() { if (::tabs.isInitialized) tabs.dispose(); super.onDestroy() }
    companion object {
        private fun putRef(bundle: Bundle, ref: ArtistRef) {
            bundle.putString("source", ref.key.source.name); bundle.putString("artistId", ref.key.artistId)
            bundle.putString("artistName", ref.name); bundle.putString("avatar", ref.avatarUrl)
        }
        fun start(context: Context, ref: ArtistRef) {
            val extras = Bundle().apply { putRef(this, ref) }
            AppActivityTransitions.startMiniPlayerPage(context, Intent(context, ArtistProfileActivity::class.java).putExtras(extras))
        }
    }
}
