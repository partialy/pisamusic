package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityRankingWyArtistBinding
import cn.partialy.pm.model.ArtistRef
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.ranking.RankingArtistItem
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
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
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowBannerView
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowItem
import cn.partialy.pm.ui.widget.pmPageFailureKind
import dagger.hilt.android.AndroidEntryPoint
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 网易云音乐歌手榜独立页（范式一：清透磨砂 + 16dp 羽化 + 大屏横屏 430dp 抽屉）。
 * - 顶部全宽 CoverFlow 图片滚动器（正方形、18dp 圆角、3 秒自动滚动、开启倒影与圆点指示器），点击滚动定位到对应歌手；
 * - 地区切换：手机端使用 `PmAnchoredSelect` 下拉框，平板端使用 `PmSegmentedControl` 分段器（华语 / 欧美 / 韩国 / 日本）。
 */
@AndroidEntryPoint
class RankingWyArtistActivity : BaseActivity() {

    private lateinit var binding: ActivityRankingWyArtistBinding
    private val viewModel: RankingWyArtistViewModel by viewModels()
    private lateinit var adapter: RankingWyArtistAdapter
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null
    private var searchExpandController: PmSearchExpandController? = null
    private var areaPopup: PmAnchoredPopupHandle? = null

    private var isTabletMode: Boolean = false
    private var topChromeHeightPx: Int = 0
    private var statusBarTopPx: Int = 0
    private var scrollYPx: Int = 0
    private var searchOpen: Boolean = false
    private var currentQuery: String = ""

    private data class AreaOption(val type: Int, val labelRes: Int)

    private val areaOptions = listOf(
        AreaOption(RankingWyArtistViewModel.AREA_ZH, R.string.ranking_lang_zh),
        AreaOption(RankingWyArtistViewModel.AREA_EU, R.string.ranking_lang_en),
        AreaOption(RankingWyArtistViewModel.AREA_KO, R.string.ranking_lang_ko),
        AreaOption(RankingWyArtistViewModel.AREA_JA, R.string.ranking_lang_ja),
    )

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRankingWyArtistBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)

        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)

        isTabletMode = PmAdaptiveMetrics.isTablet(this)

        setupGlassAndInsets()
        setupHeaderAndSearch()
        setupAreaSelector()
        setupRecyclerView()
        setupMiniPlayer()
        setupBackBehavior()
        observeViewModel()

        viewModel.init(intent.getStringExtra(EXTRA_UPDATE_TEXT).orEmpty())
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            binding.rankingArtistGlassView.applyAppearanceFromPrefs()
            binding.rankingArtistRecyclerView.applyAppearanceFromPrefs()
            updateGlassBounds()
            syncHeaderGlass()
        }
    }

    override fun onDestroy() {
        areaPopup?.dismissImmediate()
        areaPopup = null
        searchExpandController?.dispose()
        searchExpandController = null
        binding.rankingArtistRecyclerView.findViewHolderForAdapterPosition(0)
            ?.itemView
            ?.findViewById<PmCoverFlowBannerView>(R.id.artistHeroCoverFlow)
            ?.release()
        binding.rankingArtistGlassView.bindBackdropSource(null)
        super.onDestroy()
    }

    private fun setupGlassAndInsets() {
        binding.rankingArtistGlassView.applyAppearanceFromPrefs()
        binding.rankingArtistGlassView.bindBackdropSource(binding.rankingArtistBackdrop)
        topChromeHeightPx = resolveTopChromeHeightPx()

        val miniHeightPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val miniOverlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
        binding.root.applySystemBarsInsets { insets ->
            statusBarTopPx = insets.top
            binding.rankingArtistStatusBarSpacer.updateLayoutParams { height = statusBarTopPx }
            topChromeHeightPx = resolveTopChromeHeightPx()
            updateGlassBounds()
            syncHeaderGlass()
            updateHeroState()
            binding.rankingArtistSwipeRefresh.setProgressViewOffset(
                false,
                topChromeHeightPx,
                topChromeHeightPx + dp(56),
            )
            val safeBottom = insets.bottom + miniBottomBase
            binding.rankingArtistRecyclerView.updatePadding(bottom = safeBottom + miniHeightPx + dp(16))
            binding.homeMiniPlayer.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = safeBottom + miniOverlapPx
            }
        }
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
        binding.rankingArtistBackBtn.setOnClickListener { finish() }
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

        val lm = LinearLayoutManager(this)
        binding.rankingArtistRecyclerView.apply {
            layoutManager = lm
            adapter = this@RankingWyArtistActivity.adapter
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

    @OptIn(UnstableApi::class)
    private fun setupMiniPlayer() {
        miniPlayerBinder = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@RankingWyArtistActivity)
        }
    }

    private fun setupBackBehavior() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (searchOpen) {
                    setSearchOpen(false)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun observeViewModel() {
        binding.rankingArtistErrorView.setActions(onRetry = { viewModel.retry() })

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.areaType.collectLatest { type ->
                        renderAreaLabel(type)
                        if (isTabletMode) {
                            binding.rankingArtistAreaSegment.setSelectedId(type.toString(), animate = true)
                        }
                        updateHeroState()
                    }
                }
                launch {
                    viewModel.artists.collectLatest {
                        updateHeroState()
                        renderArtists()
                    }
                }
                launch { viewModel.updateText.collectLatest { updateHeroState() } }
                launch { viewModel.bannerResetToken.collectLatest { updateHeroState() } }
                launch {
                    viewModel.isRefreshing.collectLatest { refreshing ->
                        binding.rankingArtistSwipeRefresh.isRefreshing = refreshing
                    }
                }
                launch {
                    viewModel.isLoading.collectLatest { loading ->
                        val empty = viewModel.artists.value.isEmpty()
                        binding.rankingArtistLoadingView.isVisible = loading && empty
                        if (!loading) {
                            renderArtists()
                        }
                    }
                }
                launch {
                    viewModel.loadError.collectLatest { err ->
                        val empty = viewModel.artists.value.isEmpty()
                        if (err != null && empty) {
                            binding.rankingArtistErrorView.showFailure(pmPageFailureKind(this@RankingWyArtistActivity, err))
                        } else {
                            binding.rankingArtistErrorView.isVisible = false
                        }
                    }
                }
            }
        }
    }

    private fun updateHeroState() {
        if (!::adapter.isInitialized) return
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
        if (!::adapter.isInitialized) return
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
        var artistIdx = adapter.currentArtists.indexOfFirst { it.id == target.id }
        if (artistIdx < 0 && searchOpen) {
            setSearchOpen(false)
            artistIdx = adapter.currentArtists.indexOfFirst { it.id == target.id }
        }
        if (artistIdx < 0) return
        val adapterPos = artistIdx + 1
        val lm = binding.rankingArtistRecyclerView.layoutManager as? LinearLayoutManager ?: return
        val topOffsetPx = resolveTopChromeHeightPx() + (if (searchOpen) dp(46) else 0) + dp(4)
        val scroller = object : LinearSmoothScroller(this) {
            override fun getVerticalSnapPreference(): Int = SNAP_TO_START
            override fun calculateDyToMakeVisible(view: View?, snapPreference: Int): Int =
                super.calculateDyToMakeVisible(view, snapPreference) + topOffsetPx
        }
        scroller.targetPosition = adapterPos
        lm.startSmoothScroll(scroller)
        binding.rankingArtistRecyclerView.postDelayed({
            adapter.pulseHighlightArtist(target)
        }, 280L)
    }

    private fun openArtistProfile(artist: RankingArtistItem) {
        val ref = ArtistRef.create(SongType.WY, artist.id, artist.name, artist.picUrl) ?: return
        ArtistProfileActivity.start(this, ref)
    }

    private fun showKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        binding.rankingArtistSearchInput.post {
            imm.showSoftInput(binding.rankingArtistSearchInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        imm.hideSoftInputFromWindow(binding.rankingArtistSearchInput.windowToken, 0)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        const val EXTRA_UPDATE_TEXT = "ranking.wy_artist.update_text"

        fun start(context: Context, updateText: String = "") {
            val intent = Intent(context, RankingWyArtistActivity::class.java).apply {
                putExtra(EXTRA_UPDATE_TEXT, updateText)
            }
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = true)
        }
    }
}
