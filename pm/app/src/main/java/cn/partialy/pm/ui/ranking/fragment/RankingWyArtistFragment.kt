package cn.partialy.pm.ui.ranking.fragment

import android.content.res.Configuration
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
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.ArtistProfileActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityRankingWyArtistBinding
import cn.partialy.pm.model.ArtistRef
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.ranking.RankingArtistItem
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
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
import cn.partialy.pm.ui.ranking.RankingWyArtistAdapter
import cn.partialy.pm.ui.ranking.RankingWyArtistHeroState
import cn.partialy.pm.ui.ranking.RankingWyArtistViewModel
import cn.partialy.pm.ui.search.SearchHeaderScrollPolicy
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowItem
import cn.partialy.pm.ui.widget.pmPageFailureKind
import dagger.hilt.android.AndroidEntryPoint
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 网易云音乐歌手榜 Fragment（范式一：清透磨砂 + 16dp 羽化）。
 * 主宿主内走统一 HyperOS 二级 Fragment 转场与共享迷你播放器；大屏横屏/非主宿主由薄壳 Activity 承载。
 */
@AndroidEntryPoint
class RankingWyArtistFragment : Fragment(), PmSecondaryPageFragment {

    private var _binding: ActivityRankingWyArtistBinding? = null
    private val binding get() = checkNotNull(_binding)
    private val viewModel: RankingWyArtistViewModel by viewModels()
    private lateinit var adapter: RankingWyArtistAdapter
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null
    private var miniPlayerLift: MiniPlayerImeLiftApplier? = null
    private var imeBinding: PmImeBindingHandle? = null
    private var searchExpandController: PmSearchExpandController? = null
    private var areaPopup: PmAnchoredPopupHandle? = null

    private var isTabletMode: Boolean = false
    private var topChromeHeightPx: Int = 0
    private var statusBarTopPx: Int = 0
    private var systemBottomInsetPx: Int = 0
    private var sharedBottomInsetPx: Int? = null
    private var steadyExtraImePx: Int = 0
    private var scrollYPx: Int = 0
    private var searchOpen: Boolean = false
    private var currentQuery: String = ""
    private var isSecondaryForeground: Boolean = false
    private val enterTransitionDeferrer = SecondaryEnterTransitionDeferrer()

    private val highlightRunnableMap = mutableListOf<Runnable>()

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

    private data class AreaOption(val type: Int, val labelRes: Int)

    private val areaOptions = listOf(
        AreaOption(RankingWyArtistViewModel.AREA_ZH, R.string.ranking_lang_zh),
        AreaOption(RankingWyArtistViewModel.AREA_EU, R.string.ranking_lang_en),
        AreaOption(RankingWyArtistViewModel.AREA_KO, R.string.ranking_lang_ko),
        AreaOption(RankingWyArtistViewModel.AREA_JA, R.string.ranking_lang_ja),
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivityRankingWyArtistBinding.inflate(inflater, container, false)
        return binding.root
    }

    @OptIn(UnstableApi::class)
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        isTabletMode = PmAdaptiveMetrics.isTablet(requireContext())

        val sharedHost = secondaryHost
        if (sharedHost == null) {
            isSecondaryForeground = true
        }
        sharedBottomInsetPx = sharedHost?.secondaryBottomContentInsetFlow?.value
        binding.homeMiniPlayer.root.isVisible = sharedHost == null

        setupGlassAndInsets()
        setupHeaderAndSearch()
        setupAreaSelector()
        setupRecyclerView()
        syncHeroBannerAutoScroll()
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
        viewModel.init(arguments?.getString(EXTRA_UPDATE_TEXT).orEmpty())
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            binding.rankingArtistGlassView.applyAppearanceFromPrefs()
            binding.rankingArtistRecyclerView.applyAppearanceFromPrefs()
            updateGlassBounds()
            syncHeaderGlass()
            if (isSecondaryForeground && !hostActivity.isEmbeddedPlayerOpen()) {
                applySystemBarAppearance()
            }
            syncHeroBannerAutoScroll()
        }
    }

    override fun onPause() {
        syncHeroBannerAutoScroll(forcePause = true)
        super.onPause()
    }

    override fun onSecondaryBackPressed(): Boolean {
        if (_binding == null || !searchOpen) return false
        setSearchOpen(false)
        return true
    }

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        isSecondaryForeground = isForeground
        syncHeroBannerAutoScroll()
        val b = _binding ?: return
        if (isForeground) {
            if (!hostActivity.isEmbeddedPlayerOpen()) {
                applySystemBarAppearance()
            }
        } else {
            if (b.rankingArtistSearchInput.hasFocus()) {
                PmImeActions.hide(b.rankingArtistSearchInput, clearFocus = true)
            }
            areaPopup?.dismissImmediate()
            areaPopup = null
        }
    }

    override fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {
        enterTransitionDeferrer.onTransitionStateChanged(isAnimating) { _binding != null }
        syncHeroBannerAutoScroll()
    }

    private fun syncHeroBannerAutoScroll(forcePause: Boolean = false) {
        if (!::adapter.isInitialized) return
        val allowed = !forcePause && isSecondaryForeground && !enterTransitionDeferrer.isAnimating
        adapter.setHeroBannerAutoScrollAllowed(allowed)
    }

    override fun onDestroyView() {
        enterTransitionDeferrer.reset()
        areaPopup?.dismissImmediate()
        areaPopup = null
        highlightRunnableMap.forEach { binding.rankingArtistRecyclerView.removeCallbacks(it) }
        highlightRunnableMap.clear()
        miniPlayerLift?.reset()
        miniPlayerLift = null
        imeBinding?.dispose()
        imeBinding = null
        searchExpandController?.dispose()
        searchExpandController = null
        if (::adapter.isInitialized) {
            adapter.releaseHeroBanner()
        }
        binding.rankingArtistRecyclerView.clearOnScrollListeners()
        binding.rankingArtistRecyclerView.adapter = null
        binding.rankingArtistGlassView.bindBackdropSource(null)
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        scrollYPx = 0
        searchOpen = false
        currentQuery = ""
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

    private fun setupGlassAndInsets() {
        binding.rankingArtistGlassView.applyAppearanceFromPrefs()
        binding.rankingArtistGlassView.bindBackdropSource(binding.rankingArtistBackdrop)
        topChromeHeightPx = resolveTopChromeHeightPx()

        val useSharedMiniPlayer = secondaryHost != null
        if (!useSharedMiniPlayer) {
            miniPlayerLift = MiniPlayerImeLiftApplier(
                binding.homeMiniPlayer.root,
                binding.homeMiniPlayer.miniPlayerGlassView,
            )
        }
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val miniOverlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
        imeBinding = binding.rankingArtistRoot.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = if (useSharedMiniPlayer) PmImeAnimationStrategy.NONE else PmImeAnimationStrategy.ANIMATED_PADDING,
            onSystemBarsChanged = { insets ->
                statusBarTopPx = insets.top
                systemBottomInsetPx = insets.bottom
                binding.rankingArtistStatusBarSpacer.updateLayoutParams { height = statusBarTopPx }
                val nextTopChromeHeight = resolveTopChromeHeightPx()
                val topChanged = nextTopChromeHeight != topChromeHeightPx
                topChromeHeightPx = nextTopChromeHeight
                updateGlassBounds()
                syncHeaderGlass()
                if (topChanged) {
                    scheduleHeroUpdate(markReady = false)
                }
                binding.rankingArtistSwipeRefresh.setProgressViewOffset(
                    false,
                    topChromeHeightPx,
                    topChromeHeightPx + dp(56),
                )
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
        binding.rankingArtistRecyclerView.updatePadding(bottom = bottom)
    }

    private fun resolveTopChromeHeightPx(): Int {
        val tabletAreaH = if (isTabletMode) dp(42) else 0
        return statusBarTopPx + dp(48) + tabletAreaH
    }

    private fun updateGlassBounds() {
        val featherPx = ceil(binding.rankingArtistGlassView.effectiveFeatherHeightPx).toInt()
        val extraSearch = if (searchOpen) dp(46) else 0
        val activeHeight = resolveTopChromeHeightPx() + extraSearch
        binding.rankingArtistGlassView.activeSolidHeightPx = activeHeight.toFloat()
        val totalHeight = (activeHeight + featherPx).coerceAtLeast(1)
        if (binding.rankingArtistGlassView.layoutParams.height != totalHeight) {
            binding.rankingArtistGlassView.updateLayoutParams { height = totalHeight }
        }
    }

    private fun syncHeaderGlass() {
        val state = SearchHeaderScrollPolicy.resolveParadigmOne(
            scrollYPx = scrollYPx.toFloat(),
            density = resources.displayMetrics.density,
        )
        binding.rankingArtistGlassView.glassProgress = if (searchOpen) 1f else state.glassProgress
        updateGlassBounds()
        if (binding.rankingArtistGlassView.glassProgress > 0.001f) {
            binding.rankingArtistGlassView.notifyBackdropChanged()
        }
    }

    private fun setupHeaderAndSearch() {
        searchExpandController = PmSearchExpandController(binding.rankingArtistSearchDrawer)
        binding.rankingArtistBackBtn.setOnClickListener {
            if (!onSecondaryBackPressed()) closePage()
        }
        binding.rankingArtistSearchBtn.setOnClickListener { setSearchOpen(!searchOpen) }
        binding.rankingArtistCancelSearchBtn.setOnClickListener { setSearchOpen(false) }
        binding.rankingArtistClearSearchBtn.setOnClickListener {
            binding.rankingArtistSearchInput.setText("")
            showKeyboard()
        }
        binding.rankingArtistSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else {
                false
            }
        }
        binding.rankingArtistSearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                binding.rankingArtistClearSearchBtn.isVisible = q.isNotEmpty()
                if (q != currentQuery) {
                    currentQuery = q
                    renderArtists()
                }
            }
        })
    }

    private fun setupAreaSelector() {
        binding.rankingArtistTabletAreaContainer.isVisible = isTabletMode
        binding.rankingArtistAreaSelectButton.isVisible = !isTabletMode

        if (isTabletMode) {
            val items = areaOptions.map { option ->
                PmSegmentItem(id = option.type.toString(), label = getString(option.labelRes))
            }
            binding.rankingArtistAreaSegment.setStyle(
                PmSegmentStyle.Standard.copy(
                    heightDp = 32f,
                    labelPaddingDp = 12f,
                    textSizeSp = 12.5f,
                    equalWidth = true,
                ),
            )
            binding.rankingArtistAreaSegment.submitItems(
                value = items,
                selectedId = viewModel.areaType.value.toString(),
                animate = false,
            )
            binding.rankingArtistAreaSegment.onItemSelected = { item ->
                val target = item.id.toIntOrNull()
                if (target != null) {
                    switchArea(target)
                }
            }
        } else {
            binding.rankingArtistAreaSelectButton.setOnClickListener { anchor ->
                val options = areaOptions.map { option ->
                    PmAnchoredSelectOption(value = option.type, label = getString(option.labelRes))
                }
                areaPopup = PmAnchoredSelect.show(
                    anchor = anchor,
                    options = options,
                    selectedValue = viewModel.areaType.value,
                    arrowView = binding.rankingArtistAreaSelectArrow,
                    minWidthDp = 104,
                    maxWidthDp = 160,
                    horizontalAlign = PmAnchoredHorizontalAlign.END,
                    topOffsetDp = 40,
                    onSelected = ::switchArea,
                )
            }
            renderAreaLabel(viewModel.areaType.value)
        }
    }

    private fun switchArea(type: Int) {
        if (searchOpen) {
            setSearchOpen(false)
        }
        binding.rankingArtistRecyclerView.scrollToPosition(0)
        viewModel.selectArea(type)
    }

    private fun renderAreaLabel(type: Int) {
        val labelRes = areaOptions.firstOrNull { it.type == type }?.labelRes ?: R.string.ranking_lang_zh
        binding.rankingArtistAreaSelectLabel.text = getString(labelRes)
    }

    private fun setSearchOpen(open: Boolean) {
        if (searchOpen == open) return
        searchOpen = open
        searchExpandController?.show(open, animate = true)
        if (open) {
            binding.rankingArtistSearchInput.requestFocus()
            showKeyboard()
        } else {
            binding.rankingArtistSearchInput.setText("")
            currentQuery = ""
            hideKeyboard()
            renderArtists()
        }
        syncHeaderGlass()
    }

    private fun setupRecyclerView() {
        adapter = RankingWyArtistAdapter(
            onBannerArtistClick = ::scrollToArtist,
            onArtistClick = ::openArtistProfile,
        )

        binding.rankingArtistSwipeRefresh.setOnRefreshListener {
            viewModel.refresh()
        }

        val lm = LinearLayoutManager(requireContext())
        binding.rankingArtistRecyclerView.apply {
            layoutManager = lm
            adapter = this@RankingWyArtistFragment.adapter
            applyAppearanceFromPrefs()
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    scrollYPx = (scrollYPx + dy).coerceAtLeast(0)
                    if (lm.findFirstVisibleItemPosition() == 0) {
                        val firstView = lm.findViewByPosition(0)
                        if (firstView != null) {
                            scrollYPx = (-firstView.top).coerceAtLeast(0)
                        }
                    }
                    syncHeaderGlass()
                }
            })
        }
    }

    private fun observeViewModel() {
        binding.rankingArtistErrorView.setActions(onRetry = { viewModel.retry() })

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.areaType.collectLatest { type ->
                        if (_binding != null) {
                            renderAreaLabel(type)
                            if (isTabletMode) {
                                binding.rankingArtistAreaSegment.setSelectedId(type.toString(), animate = true)
                            }
                            scheduleHeroUpdate(markReady = false)
                        }
                    }
                }
                launch {
                    viewModel.artists.collectLatest { list ->
                        val ready = list.isNotEmpty()
                        scheduleHeroUpdate(markReady = ready)
                        scheduleArtistsRender(markReady = ready)
                    }
                }
                launch { viewModel.updateText.collectLatest { scheduleHeroUpdate(markReady = false) } }
                launch { viewModel.bannerResetToken.collectLatest { scheduleHeroUpdate(markReady = false) } }
                launch {
                    viewModel.isRefreshing.collectLatest { refreshing ->
                        if (_binding != null) {
                            binding.rankingArtistSwipeRefresh.isRefreshing = refreshing
                        }
                    }
                }
                launch {
                    viewModel.isLoading.collectLatest { loading ->
                        val empty = viewModel.artists.value.isEmpty()
                        if (_binding != null) {
                            binding.rankingArtistLoadingView.isVisible = loading && empty
                        }
                        if (!loading) {
                            scheduleArtistsRender(markReady = true)
                        }
                    }
                }
                launch {
                    viewModel.loadError.collectLatest { err ->
                        val empty = viewModel.artists.value.isEmpty()
                        enterTransitionDeferrer.runOrDeferLatest(
                            key = "error",
                            fragment = this@RankingWyArtistFragment,
                            host = secondaryHost,
                            markReady = err != null,
                        ) {
                            val b = _binding ?: return@runOrDeferLatest
                            if (err != null && empty) {
                                b.rankingArtistErrorView.showFailure(pmPageFailureKind(requireContext(), err))
                            } else {
                                b.rankingArtistErrorView.isVisible = false
                            }
                        }
                    }
                }
            }
        }
    }

    private fun scheduleHeroUpdate(markReady: Boolean) {
        enterTransitionDeferrer.runOrDeferLatest(
            key = "hero",
            fragment = this,
            host = secondaryHost,
            markReady = markReady,
        ) {
            if (_binding != null) updateHeroState()
        }
    }

    private fun scheduleArtistsRender(markReady: Boolean) {
        enterTransitionDeferrer.runOrDeferLatest(
            key = "artists",
            fragment = this,
            host = secondaryHost,
            markReady = markReady,
        ) {
            if (_binding != null) renderArtists()
        }
    }

    private fun updateHeroState() {
        if (!::adapter.isInitialized || _binding == null) return
        val allArtists = viewModel.artists.value
        val bannerArtists = allArtists.take(RankingWyArtistAdapter.MAX_BANNER_ARTISTS)
        val bannerItems = bannerArtists.map { artist ->
            PmCoverFlowItem(
                id = "wy_artist_${viewModel.areaType.value}_${artist.id}_${artist.rank}",
                imageModel = artist.picUrl.takeIf { it.isNotBlank() },
                title = artist.name,
                contentDescription = artist.name,
            )
        }
        val areaLabelRes = areaOptions.firstOrNull { it.type == viewModel.areaType.value }?.labelRes
            ?: R.string.ranking_lang_zh
        val metaParts = buildList {
            add(getString(areaLabelRes))
            viewModel.updateText.value.takeIf { it.isNotBlank() }?.let(::add)
                ?: add(getString(R.string.ranking_wy_artist_entry_sub))
            if (allArtists.isNotEmpty()) {
                add(getString(R.string.ranking_wy_artist_count_format, allArtists.size))
            }
        }
        adapter.updateHero(
            RankingWyArtistHeroState(
                metaText = metaParts.joinToString(" · "),
                topPaddingPx = resolveTopChromeHeightPx() + dp(6),
                bannerItems = bannerItems,
                bannerArtists = bannerArtists,
                bannerResetToken = viewModel.bannerResetToken.value,
            ),
        )
    }

    private fun renderArtists() {
        if (!::adapter.isInitialized || _binding == null) return
        val allArtists = viewModel.artists.value
        val q = currentQuery.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            allArtists
        } else {
            allArtists.filter { it.name.lowercase().contains(q) }
        }
        adapter.submitArtists(filtered)

        val loading = viewModel.isLoading.value
        val refreshing = viewModel.isRefreshing.value
        val hasErr = viewModel.loadError.value != null
        binding.rankingArtistEmptyView.isVisible = filtered.isEmpty() && !loading && !refreshing && !hasErr
        binding.rankingArtistEmptyView.text = if (filtered.isEmpty() && q.isNotEmpty()) {
            getString(R.string.ranking_wy_artist_search_empty)
        } else {
            getString(R.string.ranking_wy_artist_empty)
        }
    }

    private fun scrollToArtist(target: RankingArtistItem) {
        val ctx = context ?: return
        var artistIdx = adapter.currentArtists.indexOfFirst { it.id == target.id }
        if (artistIdx < 0 && searchOpen) {
            setSearchOpen(false)
            artistIdx = adapter.currentArtists.indexOfFirst { it.id == target.id }
        }
        if (artistIdx < 0) return
        val adapterPos = artistIdx + 1
        val lm = binding.rankingArtistRecyclerView.layoutManager as? LinearLayoutManager ?: return
        val topOffsetPx = resolveTopChromeHeightPx() + (if (searchOpen) dp(46) else 0) + dp(4)
        val scroller = object : LinearSmoothScroller(ctx) {
            override fun getVerticalSnapPreference(): Int = SNAP_TO_START
            override fun calculateDyToMakeVisible(view: View?, snapPreference: Int): Int =
                super.calculateDyToMakeVisible(view, snapPreference) + topOffsetPx
        }
        scroller.targetPosition = adapterPos
        lm.startSmoothScroll(scroller)
        lateinit var task: Runnable
        task = Runnable {
            highlightRunnableMap.remove(task)
            if (_binding != null && ::adapter.isInitialized) {
                adapter.pulseHighlightArtist(target)
            }
        }
        highlightRunnableMap.add(task)
        binding.rankingArtistRecyclerView.postDelayed(task, 280L)
    }

    private fun openArtistProfile(artist: RankingArtistItem) {
        val ref = ArtistRef.create(SongType.WY, artist.id, artist.name, artist.picUrl) ?: return
        ArtistProfileActivity.start(requireActivity(), ref)
    }

    private fun showKeyboard() {
        val input = _binding?.rankingArtistSearchInput ?: return
        input.post {
            if (_binding != null) PmImeActions.show(input)
        }
    }

    private fun hideKeyboard() {
        val input = _binding?.rankingArtistSearchInput ?: return
        PmImeActions.hide(input, clearFocus = true)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        const val ROUTE_TAG = "ranking_wy_artist"
        const val EXTRA_UPDATE_TEXT = "ranking.wy_artist.update_text"

        fun newArguments(updateText: String): Bundle = Bundle().apply {
            putString(EXTRA_UPDATE_TEXT, updateText)
        }
    }
}
