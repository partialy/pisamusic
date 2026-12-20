package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityFavoritePlaylistsRefreshedBinding
import cn.partialy.pm.databinding.ActivityHomePlaylistListBinding
import cn.partialy.pm.model.CollectedPlaylist
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.HomeRecommendPlaylist
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.home.adapters.HomePlaylistGridAdapter
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.mine.FavoritePlaylistGridAdapter
import cn.partialy.pm.ui.mine.FavoritePlaylistMenu
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.PmSegmentTagStyle
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class FavoritePlaylistsActivity : BaseActivity() {

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private lateinit var layoutMode: SettingsPrefs.LayoutMode
    private var classicBinding: ActivityHomePlaylistListBinding? = null
    private var refreshedBinding: ActivityFavoritePlaylistsRefreshedBinding? = null
    private var classicAdapter: HomePlaylistGridAdapter? = null
    private var refreshedAdapter: FavoritePlaylistGridAdapter? = null
    private var playlistMenu: FavoritePlaylistMenu? = null
    private var searchExpand: PmSearchExpandController? = null
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null

    private var allPlaylists: List<CollectedPlaylist> = emptyList()
    private var selectedSource: String = SOURCE_ALL
    private var searchOpen: Boolean = false
    private var query: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        layoutMode = SettingsPrefs.getLayoutMode(this)
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            refreshedBinding = ActivityFavoritePlaylistsRefreshedBinding.inflate(layoutInflater).also {
                setContentView(it.root)
            }
        } else {
            classicBinding = ActivityHomePlaylistListBinding.inflate(layoutInflater).also {
                setContentView(it.root)
            }
        }
        super.onCreate(savedInstanceState)

        val dark =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !dark, lightNavigationBarIcons = !dark)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (!closeSearch()) finish()
                }
            },
        )

        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            setupRefreshed()
        } else {
            setupClassic()
        }
        observeFavorites()
        playlistCollectionManager.preloadIndexFromDiskAsync()
    }

    override fun onResume() {
        super.onResume()
        if (::layoutMode.isInitialized && layoutMode != SettingsPrefs.getLayoutMode(this)) {
            recreate()
            return
        }
        refreshedBinding?.playlistRecyclerView?.applyAppearanceFromPrefs()
    }

    private fun setupClassic() {
        val binding = classicBinding ?: return
        binding.root.applySystemBarsInsets { insets ->
            binding.statusBarSpacer.updateLayoutParams { height = insets.top }
            binding.playlistRecyclerView.updatePadding(bottom = insets.bottom + dp(20))
            binding.backToTopFab.updateLayoutParams<androidx.constraintlayout.widget.ConstraintLayout.LayoutParams> {
                bottomMargin = insets.bottom + dp(20)
            }
        }
        binding.emptyView.stateKind = PmStateKind.FAVORITE_EMPTY
        binding.emptyView.setText(R.string.mine_playlists_empty)
        binding.titleTextView.setText(R.string.my_favorite_playlists)
        binding.backButton.setOnClickListener { finish() }
        playlistMenu = FavoritePlaylistMenu(
            anchor = binding.searchButton,
            onSearch = { FavoritePlaylistsSearchActivity.start(this) },
            onMultiSelect = { PlaylistManagementActivity.start(this) },
            onImport = { ThirdPartyPlaylistImportActivity.start(this) },
        )
        binding.searchButton.apply {
            isVisible = true
            setImageResource(R.drawable.ic_more_24)
            contentDescription = getString(R.string.more)
            updateLayoutParams { width = dp(48); height = dp(48) }
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnClickListener { playlistMenu?.show() }
        }
        binding.swipeRefreshLayout.isEnabled = false
        binding.progressBar.isVisible = false
        binding.loadMoreProgressBar.isVisible = false
        binding.errorView.isVisible = false

        val adapter = HomePlaylistGridAdapter { item -> openPlaylist(item) }
        classicAdapter = adapter
        binding.playlistRecyclerView.apply {
            val gridLm = GridLayoutManager(this@FavoritePlaylistsActivity, 3)
            layoutManager = gridLm
            this.adapter = adapter
            cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics.attachAdaptiveGrid(
                recyclerView = this,
                layoutManager = gridLm,
                portraitSpan = 3,
                minCardWidthDp = 152,
            )
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    super.onScrolled(recyclerView, dx, dy)
                    val lm = recyclerView.layoutManager as? GridLayoutManager ?: return
                    binding.backToTopFab.isVisible = lm.findFirstVisibleItemPosition() > 8
                }
            })
        }
        binding.backToTopFab.setOnClickListener {
            binding.playlistRecyclerView.smoothScrollToPosition(0)
        }
    }

    private fun setupRefreshed() {
        val binding = refreshedBinding ?: return
        val miniHeightPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val miniOverlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)

        binding.favoritePlaylistsRoot.applySystemBarsInsets { insets ->
            binding.statusBarSpacer.updateLayoutParams { height = insets.top }
            binding.homeMiniPlayer.root.updateLayoutParams<FrameLayout.LayoutParams> {
                bottomMargin = insets.bottom + miniBottomBase + miniOverlapPx
            }
            binding.playlistRecyclerView.updatePadding(
                bottom = insets.bottom + miniHeightPx + miniBottomBase + dp(20),
            )
        }

        binding.backButton.setOnClickListener { if (!closeSearch()) finish() }

        playlistMenu = FavoritePlaylistMenu(
            anchor = binding.btnMoreMenu,
            onSearch = null,
            onMultiSelect = { PlaylistManagementActivity.start(this) },
            onImport = { ThirdPartyPlaylistImportActivity.start(this) },
        )
        binding.btnMoreMenu.setOnClickListener { playlistMenu?.show() }

        searchExpand = PmSearchExpandController(binding.inlineSearchWrap)
        binding.btnInlineSearch.setOnClickListener { if (searchOpen) closeSearch() else openSearch() }
        binding.inlineSearchCollapse.setOnClickListener { closeSearch() }
        binding.inlineSearchClear.setOnClickListener { binding.inlineSearchInput.text?.clear() }
        binding.inlineSearchInput.doAfterTextChanged { editable ->
            val next = editable?.toString()?.trim().orEmpty()
            binding.inlineSearchClear.isVisible = !editable.isNullOrEmpty()
            if (query != next) {
                query = next
                renderRefreshed()
            }
        }
        binding.inlineSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else {
                false
            }
        }

        val fixedStyle = PmSegmentStyle(
            heightDp = 32f,
            insetDp = 2f,
            spacingDp = 2f,
            labelPaddingDp = 8f,
            textSizeSp = 12f,
            equalWidth = true,
        )
        val scrollStyle = fixedStyle.copy(equalWidth = false, labelPaddingDp = 12f)
        binding.sourceSegmentFixed.setStyle(fixedStyle)
        binding.sourceSegmentScrollable.setStyle(scrollStyle)
        val onSourcePicked: (PmSegmentItem) -> Unit = { item ->
            if (selectedSource != item.id) {
                selectedSource = item.id
                renderRefreshed()
            }
        }
        binding.sourceSegmentFixed.onItemSelected = onSourcePicked
        binding.sourceSegmentScrollable.onItemSelected = onSourcePicked

        val adapter = FavoritePlaylistGridAdapter(
            onItemClick = { item -> openPlaylist(item) },
            onItemLongClick = { PlaylistManagementActivity.start(this) },
        )
        refreshedAdapter = adapter
        binding.playlistRecyclerView.apply {
            val gridLm = GridLayoutManager(this@FavoritePlaylistsActivity, 3)
            layoutManager = gridLm
            this.adapter = adapter
            cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics.attachAdaptiveGrid(
                recyclerView = this,
                layoutManager = gridLm,
                portraitSpan = 3,
                minCardWidthDp = 152,
            )
            itemAnimator = null
            applyAppearanceFromPrefs()
        }

        miniPlayerBinder = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@FavoritePlaylistsActivity)
        }
    }

    private fun observeFavorites() {
        lifecycleScope.launch {
            playlistCollectionManager.playlistsFlow.collectLatest { list ->
                allPlaylists = list.filter { it.type != CollectedPlaylistType.LOCAL }
                if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
                    renderRefreshed()
                } else {
                    val items = allPlaylists.map { it.toHomePlaylist() }
                    classicAdapter?.submitList(items)
                    classicBinding?.emptyView?.isVisible = items.isEmpty()
                }
            }
        }
    }

    private fun renderRefreshed() {
        val binding = refreshedBinding ?: return
        val availableSources = collectOrderedSources(allPlaylists)
        if (selectedSource != SOURCE_ALL && selectedSource !in availableSources) {
            selectedSource = SOURCE_ALL
        }

        val showFilter = availableSources.size >= 2
        binding.sourceFilterHost.isVisible = showFilter
        if (showFilter) {
            val segItems = listOf(PmSegmentItem(SOURCE_ALL, "全部")) + availableSources.map { src ->
                PmSegmentItem(src, sourceShortLabel(src), tagStyle = sourceTagStyle(src))
            }
            val useScroll = segItems.size > 4
            binding.sourceSegmentFixed.isVisible = !useScroll
            binding.sourceSegmentScroll.isVisible = useScroll
            if (useScroll) {
                binding.sourceSegmentScrollable.submitItems(segItems, selectedSource, animate = false)
            } else {
                binding.sourceSegmentFixed.submitItems(segItems, selectedSource, animate = false)
            }
        }

        val filtered = allPlaylists
            .filter { selectedSource == SOURCE_ALL || it.type.toCanonicalSource() == selectedSource }
            .filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }
            .map { it.toHomePlaylist() }

        binding.playlistCountText.text = "${filtered.size} 个"
        refreshedAdapter?.submitList(filtered)
        binding.emptyView.isVisible = filtered.isEmpty()
        binding.emptyView.stateKind = if (query.isNotEmpty()) PmStateKind.SEARCH_EMPTY else PmStateKind.FAVORITE_EMPTY
        binding.emptyView.text = if (query.isNotEmpty()) {
            "没有匹配的收藏歌单"
        } else {
            getString(R.string.mine_playlists_empty)
        }
    }

    private fun collectOrderedSources(list: List<CollectedPlaylist>): List<String> {
        val present = list.map { it.type.toCanonicalSource() }.filter { it.isNotBlank() && it != "local" }.toSet()
        val ordered = mutableListOf<String>()
        PREFERRED_SOURCE_ORDER.forEach { if (it in present) ordered += it }
        present.sorted().forEach { if (it !in ordered) ordered += it }
        return ordered
    }

    private fun sourceShortLabel(source: String): String = when (source) {
        "kg" -> "KG"
        "wy" -> "WY"
        "qq" -> "QQ"
        "kw" -> "KW"
        "soda" -> "汽水"
        "migu" -> "咪咕"
        "qianqian" -> "千千"
        "fivesing" -> "5sing"
        "bilibili" -> "B站"
        "apple" -> "Apple"
        "jamendo" -> "Jamendo"
        "joox" -> "JOOX"
        else -> source.uppercase()
    }

    private fun sourceTagStyle(source: String): PmSegmentTagStyle? = when (source) {
        "kg" -> PmSegmentTagStyle(R.color.song_tag_kg_text, R.color.song_tag_kg_fill, R.color.song_tag_kg_border)
        "wy" -> PmSegmentTagStyle(R.color.song_tag_wy_text, R.color.song_tag_wy_fill, R.color.song_tag_wy_border)
        "qq" -> PmSegmentTagStyle(R.color.song_tag_qq_text, R.color.song_tag_qq_fill, R.color.song_tag_qq_border)
        "kw" -> PmSegmentTagStyle(R.color.song_tag_kw_text, R.color.song_tag_kw_fill, R.color.song_tag_kw_border)
        "soda" -> PmSegmentTagStyle(R.color.song_tag_soda_text, R.color.song_tag_soda_fill, R.color.song_tag_soda_border)
        "migu" -> PmSegmentTagStyle(R.color.song_tag_migu_text, R.color.song_tag_migu_fill, R.color.song_tag_migu_border)
        "qianqian" -> PmSegmentTagStyle(R.color.song_tag_qianqian_text, R.color.song_tag_qianqian_fill, R.color.song_tag_qianqian_border)
        "fivesing" -> PmSegmentTagStyle(R.color.song_tag_fivesing_text, R.color.song_tag_fivesing_fill, R.color.song_tag_fivesing_border)
        "bilibili" -> PmSegmentTagStyle(R.color.song_tag_bilibili_text, R.color.song_tag_bilibili_fill, R.color.song_tag_bilibili_border)
        "apple" -> PmSegmentTagStyle(R.color.song_tag_apple_text, R.color.song_tag_apple_fill, R.color.song_tag_apple_border)
        "jamendo" -> PmSegmentTagStyle(R.color.song_tag_jamendo_text, R.color.song_tag_jamendo_fill, R.color.song_tag_jamendo_border)
        "joox" -> PmSegmentTagStyle(R.color.song_tag_joox_text, R.color.song_tag_joox_fill, R.color.song_tag_joox_border)
        else -> null
    }

    private fun openSearch() {
        val binding = refreshedBinding ?: return
        searchOpen = true
        binding.btnInlineSearch.setColorFilter(getColor(R.color.search_brand))
        searchExpand?.show(true, true)
        PmImeActions.showPost(binding.inlineSearchInput)
    }

    private fun closeSearch(): Boolean {
        val binding = refreshedBinding ?: return false
        if (!searchOpen) return false
        searchOpen = false
        binding.btnInlineSearch.setColorFilter(getColor(R.color.search_text_secondary))
        binding.inlineSearchInput.text?.clear()
        binding.inlineSearchInput.clearFocus()
        hideKeyboard()
        searchExpand?.show(false, true)
        return true
    }

    private fun hideKeyboard() {
        val binding = refreshedBinding ?: return
        PmImeActions.hide(binding.inlineSearchInput)
    }

    private fun CollectedPlaylist.toHomePlaylist(): HomeRecommendPlaylist {
        val n = count.coerceAtLeast(0)
        return HomeRecommendPlaylist(
            id = id,
            name = name,
            coverUrl = cover,
            playCountLabel = if (n > 0) getString(R.string.mine_playlist_track_count, n) else "",
            trackCount = n,
            sourceType = type,
        )
    }

    private fun openPlaylist(item: HomeRecommendPlaylist) {
        when (item.sourceType) {
            CollectedPlaylistType.KG, CollectedPlaylistType.IMPORT_KG -> {
                PlaylistDetailActivity.start(
                    context = this,
                    playlistId = item.id,
                    title = item.name,
                    coverUrl = item.coverUrl,
                    playCountLabel = item.playCountLabel,
                    trackCount = item.trackCount,
                )
            }
            CollectedPlaylistType.WY, CollectedPlaylistType.IMPORT_WY -> {
                WyPlaylistDetailActivity.start(
                    context = this,
                    playlistId = item.id,
                    title = item.name,
                    coverUrl = item.coverUrl,
                    playCountLabel = item.playCountLabel,
                    trackCount = item.trackCount,
                    storageType = item.sourceType,
                )
            }
            CollectedPlaylistType.LOCAL -> Unit
            else -> MusicServicePlaylistDetailActivity.start(
                this,
                item.sourceType.name.lowercase(),
                item.id,
                item.name,
                item.coverUrl,
                item.playCountLabel,
                item.trackCount,
            )
        }
    }

    override fun onDestroy() {
        playlistMenu?.dismiss()
        playlistMenu = null
        searchExpand?.dispose()
        searchExpand = null
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        AppActivityTransitions.applyBack(this)
    }

    private fun dp(v: Int): Int = (resources.displayMetrics.density * v).toInt()

    companion object {
        private const val SOURCE_ALL = "all"
        private val PREFERRED_SOURCE_ORDER = listOf("kg", "wy", "qq", "kw", "soda", "migu", "qianqian", "fivesing", "bilibili")

        fun start(context: Context) {
            val intent = Intent(context, FavoritePlaylistsActivity::class.java)
            if (SettingsPrefs.getLayoutMode(context) == SettingsPrefs.LayoutMode.Refreshed) {
                AppActivityTransitions.startMiniPlayerPage(context, intent)
            } else {
                context.startActivity(intent)
                AppActivityTransitions.applyForward(context)
            }
        }
    }
}
