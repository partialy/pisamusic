package cn.partialy.pm.ui.ranking.fragment

import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.ArtistAlbumDetailActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityRankingNewAlbumsBinding
import cn.partialy.pm.databinding.ItemRankingAlbumGridCardBinding
import cn.partialy.pm.model.ArtistAlbum
import cn.partialy.pm.model.ArtistAlbumKey
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.ranking.RankingNewAlbumItem
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.MiniPlayerImeLiftApplier
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.SecondaryEnterTransitionDeferrer
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.resolveSecondaryListBottomPadding
import cn.partialy.pm.ui.navigation.isTabletSecondaryDrawerMode
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
import cn.partialy.pm.ui.ranking.RankingNewAlbumsViewModel
import cn.partialy.pm.ui.ranking.RankingNewAlbumsViewModel.Companion.AREA_ALL
import cn.partialy.pm.ui.ranking.RankingNewAlbumsViewModel.Companion.AREA_EU
import cn.partialy.pm.ui.ranking.RankingNewAlbumsViewModel.Companion.AREA_JA
import cn.partialy.pm.ui.ranking.RankingNewAlbumsViewModel.Companion.AREA_KO
import cn.partialy.pm.ui.ranking.RankingNewAlbumsViewModel.Companion.AREA_ZH
import cn.partialy.pm.ui.ranking.RankingNewAlbumsViewModel.Period
import cn.partialy.pm.ui.widget.PmCapsuleItem
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.pmPageFailureKind
import coil.load
import dagger.hilt.android.AndroidEntryPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * WY 新碟上架「查看全部」二级页 Fragment（范式二）。
 * 主宿主内走统一 HyperOS 二级 Fragment 转场与共享迷你播放器；大屏横屏/非主宿主由薄壳 Activity 承载。
 */
@AndroidEntryPoint
class RankingNewAlbumsFragment : Fragment(), PmSecondaryPageFragment {

    private var _binding: ActivityRankingNewAlbumsBinding? = null
    private val binding get() = checkNotNull(_binding)
    private val viewModel: RankingNewAlbumsViewModel by viewModels()
    private lateinit var adapter: AlbumGridAdapter
    private lateinit var gridLayoutManager: GridLayoutManager
    private lateinit var spacingDecoration: GridSpacingDecoration
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null
    private var miniPlayerLift: MiniPlayerImeLiftApplier? = null
    private var imeBinding: PmImeBindingHandle? = null
    private var searchExpandController: PmSearchExpandController? = null

    private var systemBottomInsetPx: Int = 0
    private var sharedBottomInsetPx: Int? = null
    private var steadyExtraImePx: Int = 0
    private var searchOpen: Boolean = false
    private var spanCount: Int = 3
    private var isSecondaryForeground: Boolean = false
    private val enterTransitionDeferrer = SecondaryEnterTransitionDeferrer()

    private val hostActivity get() = requireActivity() as BaseActivity
    private val musicController get() = hostActivity.musicController
    private val secondaryHost
        get() = if (arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY) == true) {
            context?.findSecondaryPageHost()
        } else {
            null
        }

    override val enterTransitionPostponeTimeoutMs: Long
        get() = enterTransitionDeferrer.postponeTimeoutMs(secondaryHost != null)

    override val isSecondaryEnterContentReady: Boolean
        get() = enterTransitionDeferrer.isContentReady

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivityRankingNewAlbumsBinding.inflate(inflater, container, false)
        return binding.root
    }

    @OptIn(UnstableApi::class)
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val sharedHost = secondaryHost
        if (sharedHost == null) {
            isSecondaryForeground = true
        }
        sharedBottomInsetPx = sharedHost?.secondaryBottomContentInsetFlow?.value
        binding.homeMiniPlayer.root.isVisible = sharedHost == null

        setupInsets()
        setupHeaderAndSearch()
        setupFilters()
        setupRecyclerView()
        if (sharedHost != null) {
            viewLifecycleOwner.lifecycleScope.launch {
                sharedHost.secondaryBottomContentInsetFlow.collect { inset ->
                    sharedBottomInsetPx = inset
                    applyListBottomPadding()
                }
            }
        } else {
            miniPlayerBinder = HomeMiniPlayerBinder(hostActivity, binding.homeMiniPlayer, musicController).apply {
                setupClicks()
                startObserving(viewLifecycleOwner)
            }
        }

        observeViewModel()
        viewModel.ensureLoaded()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            binding.wyNewAlbumsRecyclerView.applyAppearanceFromPrefs()
            if (isSecondaryForeground && !hostActivity.isEmbeddedPlayerOpen()) {
                applySystemBarAppearance()
            }
        }
    }

    override fun onSecondaryBackPressed(): Boolean {
        if (_binding == null || !searchOpen) return false
        setSearchOpen(false)
        return true
    }

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        isSecondaryForeground = isForeground
        val b = _binding ?: return
        if (isForeground) {
            if (!hostActivity.isEmbeddedPlayerOpen()) {
                applySystemBarAppearance()
            }
        } else if (b.wyNewAlbumsSearchInput.hasFocus()) {
            PmImeActions.hide(b.wyNewAlbumsSearchInput, clearFocus = true)
        }
    }

    override fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {
        enterTransitionDeferrer.onTransitionStateChanged(isAnimating) { _binding != null }
    }

    override fun onDestroyView() {
        enterTransitionDeferrer.reset()
        miniPlayerLift?.reset()
        miniPlayerLift = null
        imeBinding?.dispose()
        imeBinding = null
        searchExpandController?.dispose()
        searchExpandController = null
        binding.wyNewAlbumsRecyclerView.clearOnScrollListeners()
        binding.wyNewAlbumsRecyclerView.adapter = null
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        searchOpen = false
        _binding = null
        super.onDestroyView()
    }

    private fun applySystemBarAppearance() {
        if (!shouldApplySecondarySystemBarAppearance(secondaryHost)) return
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(hostActivity.window, binding.root).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private fun closePage() {
        hideKeyboard()
        val host = secondaryHost
        if (host != null) {
            host.closeSecondaryPage(this)
        } else {
            activity?.finish()
        }
    }

    private fun setupInsets() {
        val useSharedMiniPlayer = secondaryHost != null
        if (!useSharedMiniPlayer) {
            miniPlayerLift = MiniPlayerImeLiftApplier(
                binding.homeMiniPlayer.root,
                binding.homeMiniPlayer.miniPlayerGlassView,
            )
        }
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val miniOverlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
        imeBinding = binding.wyNewAlbumsRoot.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = if (useSharedMiniPlayer) PmImeAnimationStrategy.NONE else PmImeAnimationStrategy.ANIMATED_PADDING,
            onSystemBarsChanged = { insets ->
                systemBottomInsetPx = insets.bottom
                binding.wyNewAlbumsStatusBarSpacer.updateLayoutParams { height = insets.top }
                if (!useSharedMiniPlayer) {
                    binding.homeMiniPlayer.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                        bottomMargin = insets.bottom + miniBottomBase + miniOverlapPx
                    }
                }
                applyListBottomPadding()
            },
            onInsetsApplied = { _, ime ->
                if (!useSharedMiniPlayer) {
                    miniPlayerLift?.onImeStateChanged(ime)
                    if (!ime.animating && steadyExtraImePx != ime.targetExtraImePx) {
                        steadyExtraImePx = ime.targetExtraImePx
                        applyListBottomPadding()
                    }
                }
            },
            onFrameUpdate = { ime ->
                if (!useSharedMiniPlayer) {
                    miniPlayerLift?.onImeStateChanged(ime)
                }
            },
        )
    }

    private fun applyListBottomPadding() {
        val miniHeightPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val fallback = systemBottomInsetPx + miniBottomBase + miniHeightPx + dp(16)
        val bottom = if (secondaryHost != null) {
            requireContext().resolveSecondaryListBottomPadding(sharedBottomInsetPx ?: 0, fallback)
        } else {
            fallback + steadyExtraImePx
        }
        binding.wyNewAlbumsRecyclerView.updatePadding(bottom = bottom)
    }

    private fun setupHeaderAndSearch() {
        searchExpandController = PmSearchExpandController(binding.wyNewAlbumsSearchDrawer)
        binding.wyNewAlbumsBackBtn.setOnClickListener {
            if (!onSecondaryBackPressed()) closePage()
        }
        binding.wyNewAlbumsSearchBtn.setOnClickListener { setSearchOpen(!searchOpen) }
        binding.wyNewAlbumsCancelSearchBtn.setOnClickListener { setSearchOpen(false) }
        binding.wyNewAlbumsClearSearchBtn.setOnClickListener {
            binding.wyNewAlbumsSearchInput.setText("")
            showKeyboard()
        }
        binding.wyNewAlbumsSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else {
                false
            }
        }
        binding.wyNewAlbumsSearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                binding.wyNewAlbumsClearSearchBtn.isVisible = q.isNotEmpty()
                viewModel.updateQuery(q)
            }
        })
    }

    private fun setSearchOpen(open: Boolean) {
        if (searchOpen == open) return
        searchOpen = open
        searchExpandController?.show(open, animate = true)
        if (open) {
            binding.wyNewAlbumsSearchInput.requestFocus()
            showKeyboard()
        } else {
            binding.wyNewAlbumsSearchInput.setText("")
            viewModel.updateQuery("")
            hideKeyboard()
        }
    }

    private fun setupFilters() {
        binding.wyNewAlbumsPeriodSegment.setStyle(
            PmSegmentStyle.Standard.copy(
                heightDp = 34f,
                labelPaddingDp = 12f,
                textSizeSp = 12.5f,
                equalWidth = true,
            ),
        )
        renderPeriodSegment(viewModel.period.value, 0, 0)
        binding.wyNewAlbumsPeriodSegment.onItemSelected = { item ->
            val target = if (item.id == Period.MONTH.name) Period.MONTH else Period.WEEK
            viewModel.selectPeriod(target)
        }

        renderAreaStrip(viewModel.areaId.value)
        binding.wyNewAlbumsAreaStrip.onItemClick = { item ->
            val targetArea = item.id.toIntOrNull() ?: AREA_ALL
            viewModel.selectArea(targetArea)
        }
    }

    private fun renderPeriodSegment(active: Period, weekCount: Int, monthCount: Int) {
        val items = listOf(
            PmSegmentItem(
                id = Period.WEEK.name,
                label = getString(R.string.ranking_wy_new_albums_week_tab, weekCount),
            ),
            PmSegmentItem(
                id = Period.MONTH.name,
                label = getString(R.string.ranking_wy_new_albums_month_tab, monthCount),
            ),
        )
        binding.wyNewAlbumsPeriodSegment.submitItems(
            value = items,
            selectedId = active.name,
            animate = false,
        )
    }

    private fun renderAreaStrip(activeAreaId: Int) {
        val items = listOf(
            PmCapsuleItem(AREA_ALL.toString(), getString(R.string.ranking_lang_all)),
            PmCapsuleItem(AREA_ZH.toString(), getString(R.string.ranking_lang_zh)),
            PmCapsuleItem(AREA_EU.toString(), getString(R.string.ranking_lang_en)),
            PmCapsuleItem(AREA_JA.toString(), getString(R.string.ranking_lang_ja)),
            PmCapsuleItem(AREA_KO.toString(), getString(R.string.ranking_lang_ko)),
        )
        binding.wyNewAlbumsAreaStrip.submitItems(
            items = items,
            selectedId = activeAreaId.toString(),
            scrollToSelected = false,
            animateScroll = false,
        )
    }

    private fun setupRecyclerView() {
        adapter = AlbumGridAdapter(::openAlbumDetail)
        val initialWidthPx = if (secondaryHost != null && requireContext().isTabletSecondaryDrawerMode()) {
            PmAdaptiveMetrics.computeActivityDrawerWidthPx(
                resources.displayMetrics.widthPixels,
                resources.displayMetrics.density,
            )
        } else {
            resources.displayMetrics.widthPixels
        }
        spanCount = resolveSpanCount(initialWidthPx)
        gridLayoutManager = GridLayoutManager(requireContext(), spanCount)
        spacingDecoration = GridSpacingDecoration(spanCount, dp(10))

        binding.wyNewAlbumsSwipeRefresh.setOnRefreshListener {
            viewModel.refresh()
        }
        binding.wyNewAlbumsRecyclerView.apply {
            layoutManager = gridLayoutManager
            adapter = this@RankingNewAlbumsFragment.adapter
            addItemDecoration(spacingDecoration)
            applyAppearanceFromPrefs()
            addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
                val width = r - l
                if (width > 0 && width != oldR - oldL) {
                    val target = resolveSpanCount(width)
                    if (target != spanCount) {
                        spanCount = target
                        gridLayoutManager.spanCount = target
                        spacingDecoration.spanCount = target
                        invalidateItemDecorations()
                    }
                }
            }
        }
    }

    private fun resolveSpanCount(containerWidthPx: Int): Int {
        val widthDp = containerWidthPx / resources.displayMetrics.density
        return if (widthDp >= PmAdaptiveMetrics.CLOUD_TWO_COLUMN_MIN_WIDTH_DP) 4 else 3
    }

    private fun observeViewModel() {
        binding.wyNewAlbumsErrorView.setActions(onRetry = { viewModel.retry() })

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(
                        viewModel.period,
                        viewModel.weekCount,
                        viewModel.monthCount,
                    ) { period, week, month -> Triple(period, week, month) }
                        .collectLatest { (period, week, month) ->
                            if (_binding != null) renderPeriodSegment(period, week, month)
                        }
                }
                launch {
                    viewModel.areaId.collectLatest { area ->
                        if (_binding != null) {
                            binding.wyNewAlbumsAreaStrip.setSelectedId(
                                area.toString(),
                                scrollToSelected = true,
                                animateScroll = true,
                            )
                        }
                    }
                }
                launch {
                    combine(
                        viewModel.filteredAlbums,
                        viewModel.catalog,
                        viewModel.isLoading,
                        viewModel.isRefreshing,
                        viewModel.loadError,
                    ) { filtered, catalog, loading, refreshing, error ->
                        AlbumUiState(filtered, catalog.totalCount, loading, refreshing, error)
                    }.collectLatest { state ->
                        val ready = state.totalCount > 0 || state.error != null || (!state.loading && !state.refreshing)
                        enterTransitionDeferrer.runOrDeferLatest(
                            key = "albums",
                            fragment = this@RankingNewAlbumsFragment,
                            host = secondaryHost,
                            markReady = ready,
                        ) {
                            val b = _binding ?: return@runOrDeferLatest
                            b.wyNewAlbumsSwipeRefresh.isRefreshing = state.refreshing
                            adapter.submit(state.albums)
                            val catalogEmpty = state.totalCount == 0
                            b.wyNewAlbumsLoadingView.isVisible = state.loading && catalogEmpty
                            if (state.error != null && catalogEmpty && !state.loading && !state.refreshing) {
                                b.wyNewAlbumsErrorView.showFailure(pmPageFailureKind(requireContext(), state.error))
                            } else {
                                b.wyNewAlbumsErrorView.isVisible = false
                            }
                            val showEmpty = state.albums.isEmpty() && !state.loading && !state.refreshing &&
                                !(state.error != null && catalogEmpty)
                            b.wyNewAlbumsEmptyView.isVisible = showEmpty
                            if (showEmpty) {
                                b.wyNewAlbumsEmptyView.text = if (catalogEmpty) {
                                    getString(R.string.ranking_wy_new_albums_empty)
                                } else {
                                    getString(R.string.ranking_wy_new_albums_filter_empty)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private data class AlbumUiState(
        val albums: List<RankingNewAlbumItem>,
        val totalCount: Int,
        val loading: Boolean,
        val refreshing: Boolean,
        val error: Throwable?,
    )

    private fun openAlbumDetail(album: RankingNewAlbumItem) {
        val albumId = album.id.trim().takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) && it != "0" } ?: return
        ArtistAlbumDetailActivity.start(
            requireActivity(),
            ArtistAlbum(
                key = ArtistAlbumKey(SongType.WY, albumId),
                title = album.name,
                coverUrl = album.coverUrl.ifBlank { null },
            ),
        )
    }

    private fun showKeyboard() {
        val input = _binding?.wyNewAlbumsSearchInput ?: return
        input.post {
            if (_binding != null) PmImeActions.show(input)
        }
    }

    private fun hideKeyboard() {
        val input = _binding?.wyNewAlbumsSearchInput ?: return
        PmImeActions.hide(input, clearFocus = true)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private class AlbumGridAdapter(
        private val onClick: (RankingNewAlbumItem) -> Unit,
    ) : RecyclerView.Adapter<AlbumGridAdapter.VH>() {

        private var items: List<RankingNewAlbumItem> = emptyList()
        private val dateFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).apply {
            timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        }

        fun submit(next: List<RankingNewAlbumItem>) {
            if (items == next) return
            items = next
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemRankingAlbumGridCardBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.bind(items[position])
        }

        inner class VH(
            private val binding: ItemRankingAlbumGridCardBinding,
        ) : RecyclerView.ViewHolder(binding.root) {
            fun bind(album: RankingNewAlbumItem) = with(binding) {
                albumGridName.text = album.name
                albumGridArtist.text = album.artist
                albumGridArtist.isVisible = album.artist.isNotBlank()
                val dateText = if (album.publishTime > 0L) dateFormatter.format(Date(album.publishTime)) else ""
                albumGridDate.text = dateText
                albumGridDate.isVisible = dateText.isNotBlank()
                albumGridCover.load(album.coverUrl) {
                    crossfade(true)
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                    fallback(R.drawable.default_music_cover)
                }
                root.setOnClickListener { onClick(album) }
            }
        }
    }

    private class GridSpacingDecoration(
        var spanCount: Int,
        private val spacingPx: Int,
    ) : RecyclerView.ItemDecoration() {
        override fun getItemOffsets(
            outRect: Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State,
        ) {
            val pos = parent.getChildAdapterPosition(view)
            if (pos == RecyclerView.NO_POSITION) return
            val cols = spanCount.coerceAtLeast(1)
            val col = pos % cols
            outRect.left = col * spacingPx / cols
            outRect.right = spacingPx - (col + 1) * spacingPx / cols
        }
    }

    companion object {
        const val ROUTE_TAG = "ranking_new_albums"
    }
}
