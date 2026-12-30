package cn.partialy.pm.ui.mine.fragment

import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.MusicServicePlaylistDetailActivity
import cn.partialy.pm.activity.PlaylistDetailActivity
import cn.partialy.pm.activity.PlaylistManagementActivity
import cn.partialy.pm.activity.ThirdPartyPlaylistImportActivity
import cn.partialy.pm.activity.WyPlaylistDetailActivity
import cn.partialy.pm.databinding.ActivityFavoritePlaylistsRefreshedBinding
import cn.partialy.pm.model.CollectedPlaylist
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.HomeRecommendPlaylist
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.MiniPlayerImeLiftApplier
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.mine.FavoritePlaylistGridAdapter
import cn.partialy.pm.ui.mine.FavoritePlaylistMenu
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.PmSecondaryPageHost
import cn.partialy.pm.ui.navigation.SecondaryEnterTransitionDeferrer
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.resolveSecondaryListBottomPadding
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.PmSegmentTagStyle
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 歌单收藏 Fragment（同时支持 MainActivity 二级共享宿主与薄壳 Activity 独立承载）。
 */
@AndroidEntryPoint
class FavoritePlaylistsFragment : Fragment(), PmSecondaryPageFragment {

    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var musicController: MusicController

    private var _binding: ActivityFavoritePlaylistsRefreshedBinding? = null
    private val binding get() = checkNotNull(_binding)

    private var refreshedAdapter: FavoritePlaylistGridAdapter? = null
    private var playlistMenu: FavoritePlaylistMenu? = null
    private var searchExpand: PmSearchExpandController? = null
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null
    private var miniPlayerLift: MiniPlayerImeLiftApplier? = null
    private var imeBindingHandle: PmImeBindingHandle? = null

    private var allPlaylists: List<CollectedPlaylist> = emptyList()
    private var selectedSource: String = SOURCE_ALL
    private var searchOpen: Boolean = false
    private var query: String = ""
    private var latestSystemBottomPx: Int = 0
    private var externalBottomInsetPx: Int = 0
    private var steadyExtraImePx: Int = 0
    private val enterTransitionDeferrer = SecondaryEnterTransitionDeferrer()

    override val enterTransitionPostponeTimeoutMs: Long
        get() = enterTransitionDeferrer.postponeTimeoutMs(hostedInMain)

    override val isSecondaryEnterContentReady: Boolean
        get() = enterTransitionDeferrer.isContentReady

    private val hostedInMain: Boolean
        get() = arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY, false) == true

    private val secondaryHost: PmSecondaryPageHost?
        get() = context?.findSecondaryPageHost()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivityFavoritePlaylistsRefreshedBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val useSharedMiniPlayer = hostedInMain && secondaryHost != null
        setupRefreshed(useSharedMiniPlayer)
        observeFavorites(useSharedMiniPlayer)
        playlistCollectionManager.preloadIndexFromDiskAsync()
        if (hostedInMain) {
            applySystemBarAppearance()
        }
    }

    override fun onResume() {
        super.onResume()
        _binding?.playlistRecyclerView?.applyAppearanceFromPrefs()
    }

    override fun onSecondaryBackPressed(): Boolean = closeSearch()

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        if (isForeground) {
            applySystemBarAppearance()
        } else {
            playlistMenu?.dismiss()
            hideKeyboard()
        }
    }

    override fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {
        enterTransitionDeferrer.onTransitionStateChanged(isAnimating) { _binding != null }
    }

    private fun applySystemBarAppearance() {
        if (!shouldApplySecondarySystemBarAppearance(secondaryHost)) return
        val b = _binding ?: return
        val hostActivity = activity ?: return
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(hostActivity.window, b.root).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    private fun closePage() {
        hideKeyboard()
        playlistMenu?.dismiss()
        if (hostedInMain) {
            val host = secondaryHost
            if (host != null) {
                host.closeSecondaryPage(this)
                return
            }
        }
        activity?.finish()
    }

    private fun setupRefreshed(useSharedMiniPlayer: Boolean) {
        val b = binding
        val hostActivity = requireActivity()

        if (useSharedMiniPlayer) {
            b.homeMiniPlayer.root.isVisible = false
        } else {
            miniPlayerLift = MiniPlayerImeLiftApplier(b.homeMiniPlayer.root, b.homeMiniPlayer.miniPlayerGlassView)
        }

        imeBindingHandle = b.favoritePlaylistsRoot.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = if (useSharedMiniPlayer) PmImeAnimationStrategy.NONE else PmImeAnimationStrategy.ANIMATED_PADDING,
            onSystemBarsChanged = { insets ->
                latestSystemBottomPx = insets.bottom
                b.statusBarSpacer.updateLayoutParams { height = insets.top }
                if (!useSharedMiniPlayer) {
                    val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
                    val miniOverlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
                    b.homeMiniPlayer.root.updateLayoutParams<FrameLayout.LayoutParams> {
                        bottomMargin = insets.bottom + miniBottomBase + miniOverlapPx
                    }
                }
                applyListBottomPadding(useSharedMiniPlayer)
            },
            onInsetsApplied = { _, ime ->
                if (!useSharedMiniPlayer) {
                    miniPlayerLift?.onImeStateChanged(ime)
                    if (!ime.animating && steadyExtraImePx != ime.targetExtraImePx) {
                        steadyExtraImePx = ime.targetExtraImePx
                        applyListBottomPadding(useSharedMiniPlayer = false)
                    }
                }
            },
            onFrameUpdate = { ime ->
                if (!useSharedMiniPlayer) {
                    miniPlayerLift?.onImeStateChanged(ime)
                }
            },
        )

        b.backButton.setOnClickListener { if (!closeSearch()) closePage() }

        playlistMenu = FavoritePlaylistMenu(
            anchor = b.btnMoreMenu,
            onSearch = null,
            onMultiSelect = { activity?.let(PlaylistManagementActivity::start) },
            onImport = { activity?.let(ThirdPartyPlaylistImportActivity::start) },
        )
        b.btnMoreMenu.setOnClickListener { playlistMenu?.show() }

        searchExpand = PmSearchExpandController(b.inlineSearchWrap)
        b.btnInlineSearch.setOnClickListener { if (searchOpen) closeSearch() else openSearch() }
        b.inlineSearchCollapse.setOnClickListener { closeSearch() }
        b.inlineSearchClear.setOnClickListener { b.inlineSearchInput.text?.clear() }
        b.inlineSearchInput.doAfterTextChanged { editable ->
            val next = editable?.toString()?.trim().orEmpty()
            b.inlineSearchClear.isVisible = !editable.isNullOrEmpty()
            if (query != next) {
                query = next
                renderRefreshed()
            }
        }
        b.inlineSearchInput.setOnEditorActionListener { _, actionId, _ ->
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
        b.sourceSegmentFixed.setStyle(fixedStyle)
        b.sourceSegmentScrollable.setStyle(scrollStyle)
        val onSourcePicked: (PmSegmentItem) -> Unit = { item ->
            if (selectedSource != item.id) {
                selectedSource = item.id
                renderRefreshed()
            }
        }
        b.sourceSegmentFixed.onItemSelected = onSourcePicked
        b.sourceSegmentScrollable.onItemSelected = onSourcePicked

        val adapter = FavoritePlaylistGridAdapter(
            onItemClick = { item -> openPlaylist(item) },
            onItemLongClick = { activity?.let(PlaylistManagementActivity::start) },
        )
        refreshedAdapter = adapter
        b.playlistRecyclerView.apply {
            val gridLm = GridLayoutManager(hostActivity, 3)
            layoutManager = gridLm
            this.adapter = adapter
            PmAdaptiveMetrics.attachAdaptiveGrid(
                recyclerView = this,
                layoutManager = gridLm,
                portraitSpan = 3,
                minCardWidthDp = 152,
            )
            itemAnimator = null
            applyAppearanceFromPrefs()
        }

        if (!useSharedMiniPlayer) {
            miniPlayerBinder = HomeMiniPlayerBinder(hostActivity as BaseActivity, b.homeMiniPlayer, musicController).apply {
                setupClicks()
                startObserving(viewLifecycleOwner)
            }
        }
    }

    private fun applyListBottomPadding(useSharedMiniPlayer: Boolean) {
        val b = _binding ?: return
        val miniHeightPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val fallbackBottom = latestSystemBottomPx + miniHeightPx + miniBottomBase + dp(20)
        val resolvedBottom = if (useSharedMiniPlayer) {
            requireContext().resolveSecondaryListBottomPadding(externalBottomInsetPx, fallbackBottom)
        } else {
            fallbackBottom + steadyExtraImePx
        }
        b.playlistRecyclerView.updatePadding(bottom = resolvedBottom)
    }

    private fun observeFavorites(useSharedMiniPlayer: Boolean) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    playlistCollectionManager.playlistsFlow.collectLatest { list ->
                        allPlaylists = list.filter { it.type != CollectedPlaylistType.LOCAL }
                        enterTransitionDeferrer.runOrDeferLatest(
                            key = "playlists",
                            fragment = this@FavoritePlaylistsFragment,
                            host = secondaryHost,
                            markReady = true,
                        ) {
                            if (_binding != null) renderRefreshed()
                        }
                    }
                }
                if (useSharedMiniPlayer) {
                    val host = secondaryHost ?: return@repeatOnLifecycle
                    launch {
                        host.secondaryBottomContentInsetFlow.collectLatest { inset ->
                            externalBottomInsetPx = inset
                            applyListBottomPadding(useSharedMiniPlayer = true)
                        }
                    }
                }
            }
        }
    }

    private fun renderRefreshed() {
        val b = _binding ?: return
        val availableSources = collectOrderedSources(allPlaylists)
        if (selectedSource != SOURCE_ALL && selectedSource !in availableSources) {
            selectedSource = SOURCE_ALL
        }

        val showFilter = availableSources.size >= 2
        b.sourceFilterHost.isVisible = showFilter
        if (showFilter) {
            val segItems = listOf(PmSegmentItem(SOURCE_ALL, "全部")) + availableSources.map { src ->
                PmSegmentItem(src, sourceShortLabel(src), tagStyle = sourceTagStyle(src))
            }
            val useScroll = segItems.size > 4
            b.sourceSegmentFixed.isVisible = !useScroll
            b.sourceSegmentScroll.isVisible = useScroll
            if (useScroll) {
                b.sourceSegmentScrollable.submitItems(segItems, selectedSource, animate = false)
            } else {
                b.sourceSegmentFixed.submitItems(segItems, selectedSource, animate = false)
            }
        }

        val filtered = allPlaylists
            .filter { selectedSource == SOURCE_ALL || it.type.toCanonicalSource() == selectedSource }
            .filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }
            .map { it.toHomePlaylist() }

        b.playlistCountText.text = "${filtered.size} 个"
        refreshedAdapter?.submitList(filtered)
        b.emptyView.isVisible = filtered.isEmpty()
        b.emptyView.stateKind = if (query.isNotEmpty()) PmStateKind.SEARCH_EMPTY else PmStateKind.FAVORITE_EMPTY
        b.emptyView.text = if (query.isNotEmpty()) {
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
        val b = _binding ?: return
        val ctx = context ?: return
        searchOpen = true
        b.btnInlineSearch.setColorFilter(ContextCompat.getColor(ctx, R.color.search_brand))
        searchExpand?.show(true, true)
        PmImeActions.showPost(b.inlineSearchInput)
    }

    private fun closeSearch(): Boolean {
        val b = _binding ?: return false
        if (!searchOpen) return false
        val ctx = context ?: return false
        searchOpen = false
        b.btnInlineSearch.setColorFilter(ContextCompat.getColor(ctx, R.color.search_text_secondary))
        b.inlineSearchInput.text?.clear()
        b.inlineSearchInput.clearFocus()
        hideKeyboard()
        searchExpand?.show(false, true)
        return true
    }

    private fun hideKeyboard() {
        val b = _binding ?: return
        PmImeActions.hide(b.inlineSearchInput)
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
        val hostActivity = activity ?: return
        when (item.sourceType) {
            CollectedPlaylistType.KG, CollectedPlaylistType.IMPORT_KG -> {
                PlaylistDetailActivity.start(
                    context = hostActivity,
                    playlistId = item.id,
                    title = item.name,
                    coverUrl = item.coverUrl,
                    playCountLabel = item.playCountLabel,
                    trackCount = item.trackCount,
                )
            }
            CollectedPlaylistType.WY, CollectedPlaylistType.IMPORT_WY -> {
                WyPlaylistDetailActivity.start(
                    context = hostActivity,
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
                hostActivity,
                item.sourceType.name.lowercase(),
                item.id,
                item.name,
                item.coverUrl,
                item.playCountLabel,
                item.trackCount,
            )
        }
    }

    override fun onDestroyView() {
        enterTransitionDeferrer.reset()
        miniPlayerLift?.reset()
        miniPlayerLift = null
        imeBindingHandle?.dispose()
        imeBindingHandle = null
        playlistMenu?.dismiss()
        playlistMenu = null
        searchExpand?.dispose()
        searchExpand = null
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        _binding?.playlistRecyclerView?.adapter = null
        refreshedAdapter = null
        super.onDestroyView()
        _binding = null
    }

    private fun dp(v: Int): Int = (resources.displayMetrics.density * v).toInt()

    companion object {
        const val ROUTE_TAG = "favorite_playlists"
        private const val SOURCE_ALL = "all"
        private val PREFERRED_SOURCE_ORDER = listOf("kg", "wy", "qq", "kw", "soda", "migu", "qianqian", "fivesing", "bilibili")

        fun newInstance(hostedInMain: Boolean = false) = FavoritePlaylistsFragment().apply {
            arguments = Bundle().apply {
                putBoolean(ARG_HOSTED_IN_MAIN_SECONDARY, hostedInMain)
            }
        }
    }
}
