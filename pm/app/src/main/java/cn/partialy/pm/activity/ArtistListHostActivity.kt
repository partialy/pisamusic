package cn.partialy.pm.activity

import android.os.Bundle
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.content.res.Configuration
import android.widget.FrameLayout
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.view.updateLayoutParams
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityArtistProfileBinding
import cn.partialy.pm.model.*
import cn.partialy.pm.ui.artist.*
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailContentAdapter
import cn.partialy.pm.ui.widget.PmFeatheredGlassView
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import coil.load
import coil.transform.CircleCropTransformation
import coil.transform.RoundedCornersTransformation
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
internal abstract class ArtistListHostActivity : BaseDownloadActivity() {
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    protected lateinit var binding: ActivityArtistProfileBinding
    protected lateinit var songsAdapter: PlaylistDetailContentAdapter
    protected lateinit var queue: ArtistQueueCoordinator
    private lateinit var searchExpand: PmSearchExpandController
    private var searchOpen = false
    private var mini: HomeMiniPlayerBinder? = null
    private var appBarOffset = 0
    private var top = 0
    private var reportedContentError: Throwable? = null
    protected var query = ""
        private set
    protected fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityArtistProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !dark, lightNavigationBarIcons = !dark)
        queue = ArtistQueueCoordinator(lifecycleScope, musicController, { baseListenTogetherManager.state.value.enabled }) {
            PmMessage.info(this, it)
        }
        songsAdapter = PlaylistDetailContentAdapter(
            onSongClick = { play(it) },
            isSongLiked = { loveManager.isSongInLoveList(it) },
            onLoveClick = { loveManager.toggleLikeStatus(it); songsAdapter.notifySongChanged(it) },
            onDownloadClick = ::onDownloadClick,
            onMoreClick = { song ->
                SongMoreMenu.show(this, song, SongMoreMenuDependencies(musicController, loveManager,
                    playlistCollectionManager, ::onDownloadClick))
            },
            onSongLongClick = { showBatch(it) },
        )
        observeSongListPlaybackState(musicController, songsAdapter)
        binding.artistRecycler.layoutManager = LinearLayoutManager(this)
        binding.artistRecycler.adapter = songsAdapter
        binding.artistRecycler.itemAnimator = null
        searchExpand = PmSearchExpandController(binding.artistSearchBar)
        binding.artistSearchInput.doAfterTextChanged { query = it?.toString()?.trim().orEmpty(); onQueryChanged() }
        binding.artistSearch.setOnClickListener { openSearch() }
        binding.artistSearchClose.setOnClickListener { closeSearch() }
        binding.artistBack.setOnClickListener { if (!closeSearch()) finish() }
        binding.artistCompact.setOnClickListener { binding.artistAppBar.setExpanded(true); binding.artistRecycler.scrollToPosition(0) }
        binding.artistPlayAll.setOnClickListener { play(null) }
        binding.artistPlayLabel.setOnClickListener { play(null) }
        binding.heroPlay.setOnClickListener { playHero() }
        binding.artistBatch.setOnClickListener { showBatch(null) }
        binding.artistRefresh.setOnRefreshListener { refresh() }
        binding.artistRefresh.setOnChildScrollUpCallback { _, _ -> appBarOffset < 0 || binding.artistRecycler.canScrollVertically(-1) }
        binding.artistRecycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && query.isEmpty() && !recyclerView.canScrollVertically(1)) next()
            }
        })
        binding.artistGlass.bindBackdropSource(binding.artistBackdrop)
        binding.artistGlass.applyAppearanceFromPrefs()
        binding.artistAppBar.addOnOffsetChangedListener(com.google.android.material.appbar.AppBarLayout.OnOffsetChangedListener { appBar, verticalOffset ->
            appBarOffset = verticalOffset
            val fraction = (-verticalOffset.toFloat() / appBar.totalScrollRange.coerceAtLeast(1)).coerceIn(0f, 1f)
            binding.artistGlass.glassProgress = ((-verticalOffset.toFloat() - dp(4)) / dp(20)).coerceIn(0f, 1f)
            binding.artistCompact.alpha = ((fraction - 0.55f) / 0.45f).coerceIn(0f, 1f)
            binding.artistCompact.isClickable = fraction > 0.6f
            binding.artistGlass.featherEdge = if (fraction >= 0.99f) PmFeatheredGlassView.FeatherEdge.NONE else PmFeatheredGlassView.FeatherEdge.BOTTOM
        })
        binding.root.applySystemBarsInsets { insets ->
            top = insets.top + dp(56)
            binding.artistStatusSpace.updateLayoutParams { height = insets.top }
            binding.artistTopBar.updateLayoutParams { height = top + dp(24) }
            binding.artistGlass.activeSolidHeightPx = top.toFloat()
            binding.heroTopSpace.updateLayoutParams { height = dp(12) }
            binding.artistAppBar.updatePadding(top = top)
            binding.homeMiniPlayer.root.updateLayoutParams<FrameLayout.LayoutParams> {
                bottomMargin = insets.bottom + dp(12)
            }
            binding.artistRecycler.updatePadding(bottom = insets.bottom + dp(100))
        }
        mini = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks(); startObserving(this@ArtistListHostActivity)
        }
        lifecycleScope.launch { loveManager.loveListFlow.collect { songsAdapter.notifyDataSetChanged() } }
    }

    override fun onResume() { super.onResume(); if (::binding.isInitialized) binding.artistGlass.applyAppearanceFromPrefs() }
    protected fun bindHeader(name: String, source: SongType, artwork: String?, stats: String, circle: Boolean = true) {
        binding.artistName.text = name
        binding.artistCompactName.text = name
        binding.artistStats.text = stats
        binding.artistStats.isVisible = stats.isNotBlank()
        SongSourceTagBinder.bind(binding.artistSourceTag, source)
        binding.artistSource.text = artistSourceName(source)
        listOf(binding.artistAvatar, binding.artistCompactAvatar).forEach { image ->
            val url = artwork?.replace("{size}", "480")
            if (image.tag != url) {
                image.tag = url
                image.load(url) {
                    placeholder(R.drawable.default_music_cover); error(R.drawable.default_music_cover)
                    if (circle) transformations(CircleCropTransformation()) else transformations(RoundedCornersTransformation(dp(8).toFloat()))
                }
            }
        }
    }
    protected fun showState(loading: Boolean, empty: Boolean, error: Throwable?, label: String = "暂无内容") {
        binding.artistLoading.isVisible = loading && empty
        binding.artistState.isVisible = empty && !loading
        val failureKind = error?.let { pmPageFailureKind(this, it) }
        binding.artistState.stateKind = when {
            failureKind != null -> failureKind
            query.isNotEmpty() -> PmStateKind.SEARCH_EMPTY
            else -> PmStateKind.LIST_EMPTY
        }
        binding.artistState.text = when {
            failureKind == PmStateKind.NETWORK -> "网络连接失败，点击重试"
            error != null -> "加载失败，点击重试"
            query.isNotEmpty() -> "没有匹配结果"
            else -> label
        }
        binding.artistState.setOnClickListener(if (error != null) View.OnClickListener { refresh() } else null)
        if (!empty && error != null && reportedContentError !== error) {
            reportedContentError = error
            PmMessage.info(this, if (failureKind == PmStateKind.NETWORK) "网络连接失败" else "加载失败")
        } else if (error == null) {
            reportedContentError = null
        }
        if (!loading) binding.artistRefresh.isRefreshing = false
    }
    protected fun renderSongs(section: ArtistSection<SongInfo>) {
        if (binding.artistRecycler.adapter !== songsAdapter) {
            binding.artistRecycler.layoutManager = LinearLayoutManager(this)
            binding.artistRecycler.adapter = songsAdapter
        }
        val visible = section.items.filter { query.isBlank() || it.name.contains(query, true) || it.artist.contains(query, true) || it.album.orEmpty().contains(query, true) }
        songsAdapter.setStaticSongs(visible, R.string.no_data)
        showState(section.loading, visible.isEmpty(), section.error, "暂无歌曲")
        binding.artistPlayLabel.text = section.total?.let { "播放全部（$it）" } ?: "播放全部"
        binding.artistPlayAll.isEnabled = section.items.isNotEmpty()
        binding.artistBatch.isEnabled = visible.isNotEmpty()
    }
    private fun openSearch() {
        searchOpen = true; searchExpand.show(true, true)
        binding.artistSearchInput.requestFocus()
        binding.artistSearchInput.post { (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .showSoftInput(binding.artistSearchInput, InputMethodManager.SHOW_IMPLICIT) }
    }
    protected fun closeSearch(): Boolean {
        if (!searchOpen) return false
        searchOpen = false
        binding.artistSearchInput.text.clear()
        binding.artistSearchInput.clearFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(binding.artistSearchInput.windowToken, 0)
        searchExpand.show(false, true)
        return true
    }
    private fun showBatch(selected: SongInfo?) {
        val items = currentSongs().filter { query.isEmpty() || it.name.contains(query, true) || it.artist.contains(query, true) || it.album.orEmpty().contains(query, true) }
        if (items.isEmpty()) return
        ArtistSongBatchSheet.show(this, items, selected) { chosen ->
            if (chosen.isNotEmpty()) startPlaylistBatchDownloadFlow(chosen)
        }
    }
    protected abstract fun currentSongs(): List<SongInfo>
    protected abstract fun play(selected: SongInfo?)
    protected open fun playHero() = play(null)
    protected abstract fun onQueryChanged()
    protected abstract fun refresh()
    protected abstract fun next()
    override fun onDestroy() {
        queue.cancel()
        searchExpand.dispose()
        mini?.onDestroy()
        super.onDestroy()
    }
}

internal fun artistSourceName(source: SongType): String = when (source) {
    SongType.KG -> "酷狗"; SongType.WY -> "网易云"; SongType.QQ -> "QQ音乐"; else -> source.name
}
