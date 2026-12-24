package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import android.widget.FrameLayout
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.widget.PmLoadingAnimationView
import android.view.Gravity
import android.graphics.drawable.GradientDrawable
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.ui.widget.PmRetainedViewPagerAdapter
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivitySearchBinding
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.CanonicalPlaylist
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.ui.dialog.PlaylistActionBottomSheet
import cn.partialy.pm.model.SearchTrackRow
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.supportsArtistProfile
import cn.partialy.pm.ui.artist.ArtistRowAdapter
import cn.partialy.pm.ui.artist.ArtistSearchViewModel
import cn.partialy.pm.ui.widget.PmStateMessageView
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.message.SongPlaybackSuccessNotifier
import cn.partialy.pm.ui.search.SearchHeaderScrollPolicy
import cn.partialy.pm.ui.search.SearchLoadMoreAdapter
import cn.partialy.pm.ui.search.SearchPageFooterState
import cn.partialy.pm.ui.search.SearchSource
import cn.partialy.pm.ui.search.SearchViewModel
import cn.partialy.pm.ui.search.adapter.SearchHotRankAdapter
import cn.partialy.pm.ui.search.adapter.SearchPlaylistAdapter
import cn.partialy.pm.ui.search.adapter.SearchRecommendAdapter
import cn.partialy.pm.ui.search.adapter.SearchResultsAdapter
import cn.partialy.pm.ui.search.adapter.SuggestionsAdapter
import cn.partialy.pm.ui.widget.PmCapsuleItem
import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import com.google.android.material.chip.Chip
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.ceil
import kotlin.math.roundToInt

@AndroidEntryPoint
class SearchActivity : BaseDownloadActivity() {

    private lateinit var binding: ActivitySearchBinding
    private val viewModel: SearchViewModel by viewModels()
    private val artistSearch: ArtistSearchViewModel by viewModels()
    private lateinit var artistResults: cn.partialy.pm.ui.widget.PmTopFadingRecyclerView
    private lateinit var artistEmpty: PmStateMessageView
    private lateinit var artistAdapter: ArtistRowAdapter
    private lateinit var artistDirectAdapter: ArtistRowAdapter

    @Inject
    lateinit var love: LoveManager

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private lateinit var searchResultsAdapter: SearchResultsAdapter
    private lateinit var suggestionsAdapter: SuggestionsAdapter
    private lateinit var searchRecommendAdapter: SearchRecommendAdapter
    private lateinit var searchHotRankAdapter: SearchHotRankAdapter
    private lateinit var searchPlaylistAdapter: SearchPlaylistAdapter
    private val songLoadMoreAdapter = SearchLoadMoreAdapter { viewModel.loadMoreResults(fromButton = true) }
    private val playlistLoadMoreAdapter = SearchLoadMoreAdapter { viewModel.loadMorePlaylistResults(fromButton = true) }
    private var homeMiniPlayerBinder: HomeMiniPlayerBinder? = null
    private var sourcePopup: PmAnchoredPopupHandle? = null
    private var searchScreenMode: SearchScreenMode = SearchScreenMode.INITIAL
    private var shouldRequestInitialSearchFocus = true
    private var suppressSearchTextWatcher = false
    private var isSearchFieldScrolledStyle = false
    private var hasRenderedSourceCapsules = false

    private var statusBarTopPx: Int = 0
    private var headerBarHeightPx: Int = 0
    private var resultsTabBarHeightPx: Int = 0
    private var listBottomPaddingPx: Int = 0

    private val playbackSuccessNotifier by lazy {
        SongPlaybackSuccessNotifier(this, musicController) { song ->
            PmMessage.success(this, getString(R.string.search_start_playing, song.name))
        }
    }

    /** 0 单曲，1 歌单，2 歌手 */
    private var searchResultCategory: Int = 0
    private lateinit var resultsPager: ViewPager2
    private lateinit var resultPages: List<FrameLayout>
    private lateinit var resultPageLoading: List<PmLoadingAnimationView>
    private var resultTabMotion: PmAnimatedTextTabs? = null
    private val resultPageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
            resultTabMotion?.setProgress(position + positionOffset)
            if (searchScreenMode == SearchScreenMode.RESULTS && position == 0 && positionOffset > 0.02f) {
                viewModel.ensurePlaylistSearch(viewModel.currentSearchKeyword())
            }
        }
        override fun onPageSelected(position: Int) {
            searchResultCategory = position
            if (searchScreenMode == SearchScreenMode.RESULTS && position == 1) {
                viewModel.ensurePlaylistSearch(viewModel.currentSearchKeyword())
            }
            if (position == 2 && searchScreenMode == SearchScreenMode.RESULTS) startArtistSearch()
            renderSearchScreen()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val actionKeyword = intent.getStringExtra(EXTRA_ACTION_KEYWORD)?.takeIf { it.isNotBlank() }
        shouldRequestInitialSearchFocus = savedInstanceState == null && actionKeyword == null
        binding = ActivitySearchBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState, onDrawerEntered = ::requestInitialSearchFocus)

        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)

        val density = resources.displayMetrics.density
        headerBarHeightPx = (DEFAULT_HEADER_BAR_HEIGHT_DP * density).roundToInt()
        resultsTabBarHeightPx = (DEFAULT_RESULTS_TAB_HEIGHT_DP * density).roundToInt()

        setupHeaderChrome()
        applySearchInsets()
        setupHeader()
        setupSearchResultTabs()
        setupSourcePicker()
        setupRecyclerViews()
        observeSongListPlaybackState(musicController, searchResultsAdapter)
        setupErrorView()
        setupSearchEditText()
        observeViewModel()

        viewModel.loadHotSearchKeywords()
        setupSearchHistory()
        viewModel.loadSearchHistory()
        loveManager = love

        if (savedInstanceState == null && actionKeyword != null) {
            val requestedSource = intent.getStringExtra(EXTRA_ACTION_SOURCE)
            val available = viewModel.availableSearchSources()
            val selected = if (requestedSource == null) viewModel.searchSource.value?.takeIf { it in available } ?: available.firstOrNull()
                else available.firstOrNull {
                    it.songType.toCanonicalSource().equals(requestedSource, true) ||
                        it.songType.name.equals(requestedSource, true)
                }
            if (selected == null) {
                PmMessage.warning(this, "当前音源不可搜索")
            } else {
                if (requestedSource != null || selected != viewModel.searchSource.value) {
                    viewModel.setSearchSource(selected, persist = false)
                }
                setSearchKeywordText(actionKeyword, triggerSuggestions = false)
                performSearch(actionKeyword)
            }
        }

        homeMiniPlayerBinder = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@SearchActivity)
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshSearchSources()
        if (::binding.isInitialized) {
            applyHeaderAppearanceSettings()
        }
    }

    override fun onEnterAnimationComplete() {
        super.onEnterAnimationComplete()
        if (!isInActivityDrawer) requestInitialSearchFocus()
    }

    private fun requestInitialSearchFocus() {
        if (!shouldRequestInitialSearchFocus) return

        shouldRequestInitialSearchFocus = false
        binding.searchEditText.post {
            if (isFinishing || isDestroyed) return@post
            showKeyboardForSearchInput()
        }
    }

    private fun setupHeaderChrome() {
        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.headerGlassView.bindBackdropSource(binding.backdropContainer)
        binding.searchResultsRecyclerView.applyAppearanceFromPrefs()
        binding.searchPlaylistRecyclerView.applyAppearanceFromPrefs()

        binding.searchHeaderBar.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val h = bottom - top
            if (h > 0 && h != headerBarHeightPx) {
                headerBarHeightPx = h
                updateChromeMetrics()
            }
        }
        binding.searchResultsTabBar.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val h = bottom - top
            if (h > 0 && h != resultsTabBarHeightPx) {
                resultsTabBarHeightPx = h
                updateChromeMetrics()
            }
        }
        binding.searchContentScrollView.setOnScrollChangeListener { _, _, _, _, _ ->
            syncHeaderChrome(notifyBackdrop = true)
        }
        updateChromeMetrics()
    }

    private fun applyHeaderAppearanceSettings() {
        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.searchResultsRecyclerView.applyAppearanceFromPrefs()
        binding.searchPlaylistRecyclerView.applyAppearanceFromPrefs()
        updateChromeMetrics()
    }

    private fun updateChromeMetrics() {
        val headerOnlyHeightPx = (statusBarTopPx + headerBarHeightPx).coerceAtLeast(0)
        val resultsTopOffsetPx = (headerOnlyHeightPx + resultsTabBarHeightPx).coerceAtLeast(0)

        if (binding.searchContentScrollView.paddingTop != headerOnlyHeightPx ||
            binding.searchContentScrollView.paddingBottom != listBottomPaddingPx
        ) {
            binding.searchContentScrollView.updatePadding(
                top = headerOnlyHeightPx,
                bottom = listBottomPaddingPx,
            )
        }
        if (binding.suggestionsRecyclerView.paddingTop != headerOnlyHeightPx ||
            binding.suggestionsRecyclerView.paddingBottom != listBottomPaddingPx
        ) {
            binding.suggestionsRecyclerView.updatePadding(
                top = headerOnlyHeightPx,
                bottom = listBottomPaddingPx,
            )
        }
        binding.searchResultsFrame.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            if (topMargin != resultsTopOffsetPx) {
                topMargin = resultsTopOffsetPx
            }
        }

        val maxGlassHeight = headerOnlyHeightPx + ceil(binding.headerGlassView.effectiveFeatherHeightPx).toInt()
        if (binding.headerGlassView.layoutParams.height != maxGlassHeight) {
            binding.headerGlassView.updateLayoutParams { height = maxGlassHeight }
        }

        syncHeaderChrome(notifyBackdrop = true)
    }

    private fun syncHeaderChrome(notifyBackdrop: Boolean) {
        if (searchScreenMode == SearchScreenMode.RESULTS) {
            // 范式二：搜索框 + Tab/音源行固定透明不磨砂，由下方列表独立滚动并启用顶部羽化
            binding.headerGlassView.isVisible = false
            binding.headerGlassView.glassProgress = 0f
            applySearchFieldStyle(scrolled = false)
            return
        }

        // 范式一：发现态 / 联想态启用清透磨砂 + 底部羽化
        binding.headerGlassView.isVisible = true
        val scrollYPx = when (searchScreenMode) {
            SearchScreenMode.INITIAL -> binding.searchContentScrollView.scrollY.toFloat()
            SearchScreenMode.SUGGESTIONS -> binding.suggestionsRecyclerView.computeVerticalScrollOffset().toFloat()
            SearchScreenMode.RESULTS -> 0f
        }
        val state = SearchHeaderScrollPolicy.resolveParadigmOne(
            scrollYPx = scrollYPx,
            density = resources.displayMetrics.density,
        )
        val headerOnlyHeightPx = (statusBarTopPx + headerBarHeightPx).coerceAtLeast(0)
        binding.headerGlassView.activeSolidHeightPx = headerOnlyHeightPx.toFloat()
        binding.headerGlassView.glassProgress = state.glassProgress
        applySearchFieldStyle(scrolled = state.useScrolledFieldStyle)
        if (notifyBackdrop && state.glassProgress > 0.001f) {
            binding.headerGlassView.notifyBackdropChanged()
        }
    }

    private fun applySearchFieldStyle(scrolled: Boolean) {
        if (isSearchFieldScrolledStyle == scrolled) return
        isSearchFieldScrolledStyle = scrolled
        val padStart = binding.searchLayout.paddingStart
        val padTop = binding.searchLayout.paddingTop
        val padEnd = binding.searchLayout.paddingEnd
        val padBottom = binding.searchLayout.paddingBottom
        binding.searchLayout.setBackgroundResource(
            if (scrolled) R.drawable.bg_search_pill_scrolled else R.drawable.bg_search_pill,
        )
        binding.searchLayout.setPaddingRelative(padStart, padTop, padEnd, padBottom)
    }

    private fun setupErrorView() {
        binding.searchErrorView.setActions(
            onRetry = ::retryCurrentSearch,
            secondaryLabel = R.string.drawer_feedback,
            onSecondary = { FeedbackActivity.start(this) },
        )
    }

    private fun applySearchInsets() {
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val overlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
        val miniHeightPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        binding.searchRoot.applySystemBarsInsets { insets ->
            statusBarTopPx = insets.top
            binding.statusBarSpacer.updateLayoutParams { height = insets.top }

            binding.homeMiniPlayer.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = miniBottomBase + overlapPx + insets.bottom
            }

            listBottomPaddingPx = miniHeightPx + miniBottomBase + insets.bottom
            binding.searchResultsRecyclerView.updatePadding(bottom = listBottomPaddingPx)
            binding.searchPlaylistRecyclerView.updatePadding(bottom = listBottomPaddingPx)
            updateChromeMetrics()
        }
    }

    private fun setupHeader() {
        binding.searchBackButton.setOnClickListener { finish() }
        binding.songRecognitionButton.setOnClickListener {
            PmImeActions.hide(binding.searchEditText)
            cn.partialy.pm.recognition.SongRecognitionActivity.start(this)
        }
        binding.clearInputButton.setOnClickListener {
            setSearchKeywordText("", triggerSuggestions = false)
            showInitialContent()
            showKeyboardForSearchInput()
        }
        binding.searchSubmitTextView.setOnClickListener {
            val keyword = binding.searchEditText.text.toString().trim()
            if (keyword.isEmpty()) {
                PmMessage.warning(this, R.string.search_empty_keyword)
            } else {
                performSearch(keyword)
            }
        }
        binding.clearHistoryButton.setOnClickListener {
            PmMinimalDialog.show(
                context = this,
                title = getString(R.string.clear_search_history),
                message = getString(R.string.clear_search_history_confirm),
                confirmText = getString(R.string.dialog_ok),
                cancelText = getString(R.string.cancel),
                confirmColor = ContextCompat.getColor(this, R.color.pm_dialog_danger),
                onConfirm = { viewModel.clearSearchHistory() },
            )
        }
        binding.refreshRecommendButton.setOnClickListener {
            binding.refreshRecommendIcon.animate()
                .rotationBy(360f)
                .setDuration(320L)
                .start()
            viewModel.refreshGuessKeywords()
        }
    }

    private fun setupSearchResultTabs() = with(binding) {
        resultPages = List(3) { FrameLayout(this@SearchActivity) }
        artistAdapter = ArtistRowAdapter({ ArtistProfileActivity.start(this@SearchActivity, it) })
        artistDirectAdapter = ArtistRowAdapter({ ArtistProfileActivity.start(this@SearchActivity, it) })
        artistResults = cn.partialy.pm.ui.widget.PmTopFadingRecyclerView(this@SearchActivity).apply {
            layoutManager = LinearLayoutManager(this@SearchActivity)
            adapter = artistAdapter
            clipToPadding = false
            applyAppearanceFromPrefs()
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dy > 0 && !recyclerView.canScrollVertically(1) && artistSearch.state.value.page.error == null) artistSearch.next()
                }
            })
        }
        artistEmpty = PmStateMessageView(this@SearchActivity).apply { visibility = View.GONE }
        resultPages[2].addView(artistResults, FrameLayout.LayoutParams(-1,-1))
        resultPages[2].addView(artistEmpty, FrameLayout.LayoutParams(-1,-2,Gravity.CENTER))
        fun mount(view: View, page: FrameLayout) {
            val params = view.layoutParams as FrameLayout.LayoutParams
            (view.parent as ViewGroup).removeView(view)
            page.addView(view, params)
        }
        mount(searchResultsRecyclerView, resultPages[0])
        mount(searchTrackEmptyView, resultPages[0])
        mount(searchPlaylistRecyclerView, resultPages[1])
        mount(searchPlaylistEmptyView, resultPages[1])
        resultPageLoading = resultPages.map { page ->
            PmLoadingAnimationView(this@SearchActivity).apply {
                visibility = View.GONE
                val size = (32 * resources.displayMetrics.density).roundToInt()
                page.addView(this, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            }
        }
        resultsPager = ViewPager2(this@SearchActivity).apply {
            id = View.generateViewId()
            isSaveEnabled = false
            adapter = PmRetainedViewPagerAdapter(resultPages)
            offscreenPageLimit = 1
        }
        searchResultsFrame.addView(resultsPager, 0, FrameLayout.LayoutParams(-1, -1))
        tabSearchSongUnderline.visibility = View.INVISIBLE
        tabSearchPlaylistUnderline.visibility = View.INVISIBLE
        tabSearchSong.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
        tabSearchPlaylist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
        val density = resources.displayMetrics.density
        val strip = tabSearchSongContainer.parent as ViewGroup
        resultTabMotion = PmAnimatedTextTabs(
            strip, listOf(tabSearchSongContainer, tabSearchPlaylistContainer, tabSearchArtistContainer),
            listOf(tabSearchSong, tabSearchPlaylist, tabSearchArtist),
            getColor(R.color.search_text_primary), getColor(R.color.search_text_tertiary),
            15f / 16.5f, (20 * density).roundToInt(), (3 * density).roundToInt(),
            strip.paddingBottom,
            GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xff38bdf8.toInt(), getColor(R.color.blue_selected))).apply {
                cornerRadius = 2 * density
            }, indicatorAnchor = tabSearchSongUnderline
        ).also { it.setProgress(0f) }
        resultsPager.registerOnPageChangeCallback(resultPageCallback)
        tabSearchSongContainer.setOnClickListener { selectSearchResultCategory(0) }
        tabSearchPlaylistContainer.setOnClickListener { selectSearchResultCategory(1) }
        tabSearchArtistContainer.setOnClickListener { selectSearchResultCategory(2) }
        updateArtistAvailability()
        lifecycleScope.launch { artistSearch.state.collect { renderArtistSearch() } }
    }

    private fun setupSourcePicker() {
        binding.searchSourceCard.setOnClickListener {
            showSourceDropdown()
        }
        binding.searchSourceCapsuleStrip.onItemClick = { item ->
            val source = viewModel.availableSearchSources().firstOrNull { it.name == item.id }
            if (source != null) {
                viewModel.setSearchSource(
                    source,
                    persist = true,
                    reSearchIfKeywordPresent = searchScreenMode == SearchScreenMode.RESULTS,
                )
            }
        }
        renderSourceCapsuleStrip(
            sources = viewModel.availableSources.value.orEmpty(),
            selected = viewModel.searchSource.value,
        )
    }

    private fun renderSourceCapsuleStrip(
        sources: List<SearchSource>,
        selected: SearchSource?,
    ) {
        binding.searchSourceCapsuleStrip.isVisible = sources.isNotEmpty()
        if (sources.isEmpty()) return
        val items = sources.map { source ->
            PmCapsuleItem(
                id = source.name,
                label = SongSourceTagBinder.shortLabel(
                    context = this,
                    type = source.songType,
                    showKuwoMusicServiceLabel = source.showsMusicServiceKuwoLabel,
                ),
                dotColor = SongSourceTagBinder.dotColor(this, source.songType),
                contentDescription = getString(
                    R.string.search_source_option_cd,
                    searchSourceDisplayName(source),
                ),
            )
        }
        val animate = hasRenderedSourceCapsules
        binding.searchSourceCapsuleStrip.submitItems(
            items = items,
            selectedId = selected?.name,
            scrollToSelected = selected != null,
            animateScroll = animate,
        )
        hasRenderedSourceCapsules = true
    }

    private fun searchSourceDisplayName(source: SearchSource): String = when (source) {
        SearchSource.KGL -> "酷狗概念版"
        SearchSource.KW -> getString(R.string.search_source_kw_name)
        SearchSource.KUWO_MUSIC_SERVICE -> getString(R.string.search_source_kw_music_service_name)
        SearchSource.QQ -> getString(R.string.search_source_qq_name)
        SearchSource.SODA -> getString(R.string.search_source_soda_name)
        SearchSource.MIGU -> getString(R.string.search_source_migu_name)
        SearchSource.QIANQIAN -> getString(R.string.search_source_qianqian_name)
        SearchSource.FIVESING -> getString(R.string.search_source_fivesing_name)
        SearchSource.BILIBILI -> getString(R.string.search_source_bilibili_name)
        SearchSource.APPLE -> getString(R.string.search_source_apple_name)
        SearchSource.JAMENDO -> getString(R.string.search_source_jamendo_name)
        SearchSource.JOOX -> getString(R.string.search_source_joox_name)
        SearchSource.KG, SearchSource.WY -> source.name
    }

    private fun showSourceDropdown() {
        viewModel.refreshSearchSources()
        val options = viewModel.availableSearchSources()
        if (options.isEmpty()) return
        val current = viewModel.searchSource.value ?: options.first()
        val selectOptions = options.map { source ->
            PmAnchoredSelectOption(
                value = source,
                label = null,
                bindLeadingTag = { tag -> bindSearchSourceTag(tag, source) },
                contentDescription = getString(
                    R.string.search_source_option_cd,
                    searchSourceDisplayName(source),
                ),
            )
        }
        val anchorWidthDp = (binding.searchSourceCard.width / resources.displayMetrics.density).toInt()
        sourcePopup = PmAnchoredSelect.show(
            anchor = binding.searchSourceCard,
            options = selectOptions,
            selectedValue = current,
            arrowView = binding.searchSourceArrow,
            minWidthDp = anchorWidthDp.coerceAtLeast(88),
            maxWidthDp = 148,
            horizontalAlign = PmAnchoredHorizontalAlign.END,
            topOffsetDp = 40,
            onSelected = { source -> viewModel.setSearchSource(source, persist = true) },
        )
    }

    private fun bindSearchSourceTag(tag: TextView, source: SearchSource) {
        SongSourceTagBinder.bind(
            tag,
            source.songType,
            showKuwoMusicServiceLabel = source.showsMusicServiceKuwoLabel,
        )
    }

    private fun setupRecyclerViews() {
        searchResultsAdapter = SearchResultsAdapter(
            onItemClick = { row ->
                addToListAndPlay(row)
            },

            onMoreClick = { row ->
                SongMoreMenu.show(
                    this,
                    row.toSongInfo(),
                    SongMoreMenuDependencies(
                        musicController = musicController,
                        loveManager = love,
                        playlistCollectionManager = playlistCollectionManager,
                        onDownloadClick = { startSongDownloadFlow(it) },
                    ),
                )
            },
        )

        binding.searchResultsRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@SearchActivity)
            adapter = ConcatAdapter(artistDirectAdapter, searchResultsAdapter, songLoadMoreAdapter)
        }
        addScrollPagination(
            binding.searchResultsRecyclerView,
            category = 0,
            dataCount = { searchResultsAdapter.itemCount },
            footerState = viewModel::songPageFooterState,
            pageKey = viewModel::songPageRequestKey,
            loadMore = { viewModel.loadMoreResults() },
        )

        searchPlaylistAdapter = SearchPlaylistAdapter(onMoreClick = { item ->
            PlaylistActionBottomSheet.show(
                activity = this,
                playlist = CanonicalPlaylist(id = item.id, source = item.source.toCanonicalSource(), name = item.name,
                    desc = item.description, cover = item.coverUrl, song_count = item.songCount, play_count = item.playCount.toString()),
                manager = playlistCollectionManager,
            )
        }) { item ->
            when (item.source) {
                SongType.KG -> {
                    PlaylistDetailActivity.start(
                        context = this,
                        playlistId = item.id,
                        title = item.name,
                        coverUrl = item.coverUrl,
                        playCountLabel = buildPlaylistPlayCountLabel(item.playCount),
                        publicOnly = true,
                    )
                }
                SongType.WY -> {
                    WyPlaylistDetailActivity.start(
                        context = this,
                        playlistId = item.id,
                        title = item.name,
                        coverUrl = item.coverUrl,
                        playCountLabel = buildPlaylistPlayCountLabel(item.playCount),
                        trackCount = item.songCount,
                        storageType = CollectedPlaylistType.WY,
                        publicOnly = true,
                    )
                }
                else -> {
                    MusicServicePlaylistDetailActivity.start(this, item.source.name.lowercase(), item.id, item.name, item.coverUrl, item.description, item.songCount)
                }
            }
        }
        binding.searchPlaylistRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@SearchActivity)
            adapter = ConcatAdapter(searchPlaylistAdapter, playlistLoadMoreAdapter)
        }
        addScrollPagination(
            binding.searchPlaylistRecyclerView,
            category = 1,
            dataCount = { searchPlaylistAdapter.itemCount },
            footerState = viewModel::playlistPageFooterState,
            pageKey = viewModel::playlistPageRequestKey,
            loadMore = { viewModel.loadMorePlaylistResults() },
        )

        suggestionsAdapter = SuggestionsAdapter(
            onItemClick = { suggestion ->
                setSearchKeywordText(suggestion, triggerSuggestions = false)
                performSearch(suggestion)
            },
            onFillClick = { suggestion ->
                setSearchKeywordText(suggestion, triggerSuggestions = true)
                showKeyboardForSearchInput()
            },
        )
        binding.suggestionsRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@SearchActivity)
            adapter = suggestionsAdapter
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    syncHeaderChrome(notifyBackdrop = true)
                }
            })
        }

        searchRecommendAdapter = SearchRecommendAdapter { keyword ->
            setSearchKeywordText(keyword, triggerSuggestions = false)
            performSearch(keyword)
        }
        binding.hotSearchRecyclerView.apply {
            layoutManager = GridLayoutManager(this@SearchActivity, 2)
            adapter = searchRecommendAdapter
            itemAnimator = null
        }

        searchHotRankAdapter = SearchHotRankAdapter { keyword ->
            setSearchKeywordText(keyword, triggerSuggestions = false)
            performSearch(keyword)
        }
        binding.hotRankRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@SearchActivity)
            adapter = searchHotRankAdapter
            itemAnimator = null
        }
    }

    private fun addScrollPagination(
        recyclerView: RecyclerView,
        category: Int,
        dataCount: () -> Int,
        footerState: () -> SearchPageFooterState,
        pageKey: () -> Pair<Int, Int>,
        loadMore: () -> Unit,
    ) {
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            private var pending = false

            override fun onScrolled(view: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || pending || searchResultCategory != category ||
                    searchScreenMode != SearchScreenMode.RESULTS || footerState() != SearchPageFooterState.READY
                ) return

                val layoutManager = view.layoutManager as LinearLayoutManager
                val count = dataCount()
                if (count == 0 || layoutManager.findLastVisibleItemPosition() < count - 1) return

                val scheduledPage = pageKey()
                pending = true
                view.post {
                    pending = false
                    if (searchResultCategory == category && searchScreenMode == SearchScreenMode.RESULTS &&
                        scheduledPage == pageKey() &&
                        count == dataCount() && footerState() == SearchPageFooterState.READY
                    ) {
                        loadMore()
                    }
                }
            }
        })
    }

    private fun setupSearchEditText() {
        binding.searchEditText.apply {
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    val keyword = text.toString().trim()
                    if (keyword.isEmpty()) {
                        PmMessage.warning(this@SearchActivity, R.string.search_empty_keyword)
                    } else {
                        performSearch(keyword)
                    }
                    true
                } else {
                    false
                }
            }

            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    val keyword = s?.toString().orEmpty()
                    binding.clearInputButton.isVisible = keyword.isNotEmpty()
                    if (suppressSearchTextWatcher) return
                    if (keyword.trim().isNotEmpty()) {
                        suggestionsAdapter.submitSuggestions(keyword, emptyList())
                        viewModel.getSuggestions(keyword)
                        showSuggestions()
                    } else {
                        showInitialContent()
                    }
                }
            })
        }
    }

    private fun setSearchKeywordText(keyword: String, triggerSuggestions: Boolean) {
        suppressSearchTextWatcher = !triggerSuggestions
        binding.searchEditText.setText(keyword)
        binding.searchEditText.setSelection(keyword.length)
        binding.clearInputButton.isVisible = keyword.isNotEmpty()
        suppressSearchTextWatcher = false
    }

    private fun observeViewModel() {
        viewModel.searchResults.observe(this) { results ->
            searchResultsAdapter.submitList(results) {
                renderSearchScreen()
            }
        }

        viewModel.suggestions.observe(this) { suggestions ->
            val currentInput = binding.searchEditText.text?.toString().orEmpty()
            suggestionsAdapter.submitSuggestions(currentInput, suggestions)
        }

        viewModel.guessKeywords.observe(this) { guessItems ->
            binding.hotSearchLayout.isVisible = guessItems.isNotEmpty()
            searchRecommendAdapter.submitList(guessItems)
        }

        viewModel.hotRankKeywords.observe(this) { rankItems ->
            binding.hotRankLayout.isVisible = rankItems.isNotEmpty()
            searchHotRankAdapter.submitList(rankItems)
        }

        viewModel.searchPlaylistResults.observe(this) { list ->
            searchPlaylistAdapter.submitList(list) {
                renderSearchScreen()
            }
        }

        viewModel.availableSources.observe(this) { sources ->
            renderSourceCapsuleStrip(
                sources = sources,
                selected = viewModel.searchSource.value,
            )
        }

        viewModel.searchSource.observe(this) { source ->
            binding.searchResultsRecyclerView.scrollToPosition(0)
            binding.searchPlaylistRecyclerView.scrollToPosition(0)
            binding.searchSourceCard.visibility = if (source == null) View.GONE else View.VISIBLE
            binding.searchEditText.hint = getString(
                if (source == null) R.string.music_source_none_available
                else R.string.search_field_hint,
            )
            if (source != null) bindSearchSourceTag(binding.searchSourceLabel, source)
            renderSourceCapsuleStrip(
                sources = viewModel.availableSources.value.orEmpty(),
                selected = source,
            )
            updateArtistAvailability()
            if (searchScreenMode == SearchScreenMode.RESULTS) startArtistSearch()
            if (searchScreenMode == SearchScreenMode.RESULTS && searchResultCategory == 1) {
                binding.root.post {
                    if (searchScreenMode == SearchScreenMode.RESULTS && searchResultCategory == 1 && viewModel.searchSource.value == source) {
                        val keyword = viewModel.currentSearchKeyword().ifBlank {
                            binding.searchEditText.text.toString().trim()
                        }
                        viewModel.ensurePlaylistSearch(keyword)
                    }
                }
            }
            renderSearchScreen()
        }

        viewModel.isLoading.observe(this) { loading ->
            if (loading && searchScreenMode == SearchScreenMode.RESULTS && searchResultCategory == 1) {
                binding.root.post {
                    if (searchScreenMode == SearchScreenMode.RESULTS && searchResultCategory == 1) {
                        viewModel.ensurePlaylistSearch(viewModel.currentSearchKeyword())
                    }
                }
            }
            renderSearchScreen()
        }

        viewModel.isLoadingMore.observe(this) {
            renderSearchScreen()
        }

        viewModel.searchFailed.observe(this) {
            renderSearchScreen()
        }

        viewModel.isPlaylistLoading.observe(this) {
            renderSearchScreen()
        }

        viewModel.isPlaylistLoadingMore.observe(this) {
            renderSearchScreen()
        }

        viewModel.playlistSearchFailed.observe(this) {
            renderSearchScreen()
        }
    }

    private fun selectSearchResultCategory(index: Int) {
        if (resultsPager.currentItem != index) {
            resultsPager.setCurrentItem(index, searchScreenMode == SearchScreenMode.RESULTS)
        } else {
            searchResultCategory = index
            if (index == 2 && searchScreenMode == SearchScreenMode.RESULTS) startArtistSearch()
            if (index == 1 && searchScreenMode == SearchScreenMode.RESULTS) {
                viewModel.ensurePlaylistSearch(viewModel.currentSearchKeyword())
            }
            resultTabMotion?.setProgress(index.toFloat())
            renderSearchScreen()
        }
    }

    private fun performSearch(keyword: String) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) {
            PmMessage.warning(this, R.string.search_empty_keyword)
            return
        }
        viewModel.getSuggestions("")
        viewModel.search(trimmed)
        artistSearch.start(viewModel.searchSource.value?.songType, trimmed)
        binding.searchResultsRecyclerView.scrollToPosition(0)
        binding.searchPlaylistRecyclerView.scrollToPosition(0)
        showSearchResults()
        hideKeyboard()
    }

    private fun addToListAndPlay(row: SearchTrackRow) {
        lifecycleScope.launch {
            playbackSuccessNotifier.play(row.toSongInfo())
        }
    }

    private fun setupSearchHistory() {
        viewModel.searchHistory.observe(this) { historyList ->
            updateSearchHistoryChips(historyList)
        }
    }

    private fun updateSearchHistoryChips(historyList: List<String>) {
        binding.recentSearchLayout.isVisible = historyList.isNotEmpty()
        binding.clearHistoryButton.isVisible = historyList.isNotEmpty()
        binding.recentSearchChipGroup.removeAllViews()

        val density = resources.displayMetrics.density
        val chipBg = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.search_surface_muted))
        val chipStroke = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.search_hairline))
        val textColor = ContextCompat.getColor(this, R.color.search_text_primary)
        val closeTint = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.search_text_tertiary))
        val strokePx = resources.getDimensionPixelSize(R.dimen.search_history_chip_stroke_width)

        historyList.forEach { keyword ->
            val chip = Chip(this).apply {
                text = keyword
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                chipMinHeight = 32f * density
                chipCornerRadius = 999f * density
                setEnsureMinTouchTargetSize(false)
                isCloseIconVisible = true
                closeIconSize = 14f * density
                chipStartPadding = 12f * density
                chipEndPadding = 6f * density
                textStartPadding = 0f
                textEndPadding = 4f * density
                chipBackgroundColor = chipBg
                chipStrokeColor = chipStroke
                chipStrokeWidth = strokePx.toFloat()
                closeIconTint = closeTint
                setOnClickListener {
                    setSearchKeywordText(keyword, triggerSuggestions = false)
                    performSearch(keyword)
                }
                setOnCloseIconClickListener {
                    viewModel.deleteHistoryItem(keyword)
                }
            }
            binding.recentSearchChipGroup.addView(chip)
        }
    }

    private fun showInitialContent() {
        viewModel.getSuggestions("")
        searchScreenMode = SearchScreenMode.INITIAL
        renderSearchScreen()
    }

    private fun showSuggestions() {
        searchScreenMode = SearchScreenMode.SUGGESTIONS
        renderSearchScreen()
    }

    private fun showSearchResults() {
        searchScreenMode = SearchScreenMode.RESULTS
        val category = if (intent.getBooleanExtra(EXTRA_PREFER_PLAYLIST, false)) 1 else 0
        resultsPager.setCurrentItem(category, false)
        selectSearchResultCategory(category)
    }

    private fun renderSearchScreen() {
        if (!::searchResultsAdapter.isInitialized || !::searchPlaylistAdapter.isInitialized) return

        val inResults = searchScreenMode == SearchScreenMode.RESULTS
        val isPlaylist = searchResultCategory == 1
        val isArtist = searchResultCategory == 2
        val initialLoading = inResults && !isArtist && if (isPlaylist) {
            viewModel.isPlaylistLoading.value == true
        } else {
            viewModel.isLoading.value == true
        }
        val fatalError = inResults && !isArtist && !initialLoading && if (isPlaylist) {
            viewModel.playlistSearchFailed.value == true && searchPlaylistAdapter.currentList.isEmpty()
        } else {
            viewModel.searchFailed.value == true && searchResultsAdapter.currentList.isEmpty()
        }
        val source = viewModel.searchSource.value
        val songLoading = viewModel.isLoading.value == true
        val playlistLoading = viewModel.isPlaylistLoading.value == true
        val songError = viewModel.searchFailed.value == true && searchResultsAdapter.currentList.isEmpty()
        val playlistError = viewModel.playlistSearchFailed.value == true && searchPlaylistAdapter.currentList.isEmpty()
        val trackEmpty = inResults && !songLoading && !songError &&
            viewModel.isLoadingMore.value != true && searchResultsAdapter.currentList.isEmpty()
        val playlistRequested = viewModel.hasPlaylistSearch()
        val playlistEmpty = inResults && playlistRequested && !playlistLoading && !playlistError &&
            searchPlaylistAdapter.currentList.isEmpty()

        binding.searchContentScrollView.isVisible = searchScreenMode == SearchScreenMode.INITIAL
        binding.suggestionsRecyclerView.isVisible = searchScreenMode == SearchScreenMode.SUGGESTIONS
        binding.searchResultsTabBar.isVisible = inResults
        binding.searchResultsFrame.isVisible = inResults
        binding.searchResultsRecyclerView.isVisible = !songLoading && !songError
        binding.searchPlaylistRecyclerView.isVisible = playlistRequested && !playlistLoading && !playlistError && !playlistEmpty
        binding.searchPlaylistEmptyView.isVisible = playlistEmpty
        binding.searchTrackEmptyView.isVisible = trackEmpty
        resultPageLoading[0].isVisible = inResults && isPlaylist && songLoading
        resultPageLoading[1].isVisible = inResults && !isPlaylist && (playlistLoading || !playlistRequested)
        renderArtistSearch()
        val activePage = resultPages[searchResultCategory]
        listOf(binding.searchInitialLoading.root, binding.searchErrorView).forEach { view ->
            if (view.parent !== activePage) {
                val params = view.layoutParams as FrameLayout.LayoutParams
                (view.parent as? ViewGroup)?.removeView(view)
                activePage.addView(view, params)
            }
        }
        binding.searchInitialLoading.root.isVisible = initialLoading
        if (initialLoading) {
            binding.searchInitialLoading.statusProgressBar.visibility = View.VISIBLE
            binding.searchInitialLoading.statusTextView.setText(R.string.pm_loading_message)
        }
        if (fatalError) {
            val failure = if (isPlaylist) viewModel.playlistSearchError else viewModel.trackSearchError
            binding.searchErrorView.showFailure(pmPageFailureKind(this, failure))
        } else {
            binding.searchErrorView.isVisible = false
        }
        songLoadMoreAdapter.submitState(
            if (inResults && !songLoading && !songError && searchResultsAdapter.itemCount > 0)
                viewModel.songPageFooterState() else SearchPageFooterState.HIDDEN,
        )
        playlistLoadMoreAdapter.submitState(
            if (inResults && !playlistLoading && !playlistError && searchPlaylistAdapter.itemCount > 0)
                viewModel.playlistPageFooterState() else SearchPageFooterState.HIDDEN,
        )

        if (playlistEmpty) {
            val unsupported = source?.supportsPlaylistSearch == false
            binding.searchPlaylistEmptyView.showIllustration = !unsupported
            binding.searchPlaylistEmptyView.setText(
                if (unsupported) R.string.search_playlist_unsupported_other_source
                else R.string.search_playlist_empty,
            )
        }


        syncHeaderChrome(notifyBackdrop = true)
    }

    private fun updateArtistAvailability() {
        if (!::resultsPager.isInitialized) return
        val source = viewModel.searchSource.value?.songType
        val supported = source?.supportsArtistProfile == true && MusicSourceRuntime.can(source, MusicCapability.SEARCH)
        if (!supported && searchResultCategory == 2) {
            resultsPager.setCurrentItem(0, false)
            searchResultCategory = 0
        }
        binding.tabSearchArtistContainer.isVisible = supported
        (resultsPager.adapter as? PmRetainedViewPagerAdapter)?.setVisiblePageCount(if (supported) 3 else 2)
        if (!supported) artistSearch.start(null, "")
    }

    private fun startArtistSearch() {
        val source = viewModel.searchSource.value?.songType
        artistSearch.start(source, viewModel.currentSearchKeyword().ifBlank { binding.searchEditText.text.toString().trim() })
    }

    private fun renderArtistSearch() {
        if (!::artistAdapter.isInitialized) return
        val s = artistSearch.state.value
        val inResults = searchScreenMode == SearchScreenMode.RESULTS
        val currentSource = viewModel.searchSource.value?.songType
        val matching = inResults && s.source == currentSource && s.keyword == viewModel.currentSearchKeyword()
        val list = if (matching) s.page.items else emptyList()
        artistAdapter.submitList(list)
        artistDirectAdapter.submitList(if (matching) listOfNotNull(s.direct) else emptyList())
        artistResults.updatePadding(bottom = listBottomPaddingPx)
        resultPageLoading[2].isVisible = matching && s.page.loading && list.isEmpty()
        artistEmpty.isVisible = matching && !s.page.loading && (list.isEmpty() || s.page.error != null)
        artistEmpty.stateKind = if (s.page.error != null) PmStateKind.ERROR else PmStateKind.SEARCH_EMPTY
        artistEmpty.text = if (s.page.error != null) "歌手加载失败，点击重试" else "暂无歌手"
        artistEmpty.setOnClickListener { if (s.page.error != null) artistSearch.retry() }
    }

    private fun retryCurrentSearch() {
        val keyword = viewModel.currentSearchKeyword().ifBlank {
            binding.searchEditText.text.toString().trim()
        }
        if (keyword.isBlank()) {
            PmMessage.warning(this, R.string.search_empty_keyword)
            return
        }
        searchScreenMode = SearchScreenMode.RESULTS
        if (searchResultCategory == 2) {
            artistSearch.retry()
        } else if (searchResultCategory == 1) {
            viewModel.loadMorePlaylistResults(fromButton = true)
        } else {
            viewModel.loadMoreResults(fromButton = true)
        }
        renderSearchScreen()
    }

    private fun showKeyboardForSearchInput() {
        PmImeActions.show(binding.searchEditText, requestFocus = true)
    }

    private fun hideKeyboard() {
        PmImeActions.hide(binding.searchEditText)
    }

    private fun buildPlaylistPlayCountLabel(playCount: Long): String {
        if (playCount <= 0L) return "—"
        val num = when {
            playCount >= 100_000_000L -> getString(
                R.string.search_play_count_hundred_million,
                playCount / 100_000_000.0,
            )
            playCount >= 10_000L -> getString(
                R.string.search_play_count_ten_thousand,
                playCount / 10_000.0,
            )
            else -> playCount.toString()
        }
        return getString(R.string.search_play_count, num)
    }

    override fun onDestroy() {
        if (::binding.isInitialized) {
            binding.headerGlassView.bindBackdropSource(null)
        }
        if (::resultsPager.isInitialized) resultsPager.unregisterOnPageChangeCallback(resultPageCallback)
        resultTabMotion?.dispose()
        sourcePopup?.dismissImmediate()
        sourcePopup = null
        homeMiniPlayerBinder?.onDestroy()
        homeMiniPlayerBinder = null
        super.onDestroy()
    }

    override fun applyFinishTransition() {
        overridePendingTransition(R.anim.dim_and_scale_in, R.anim.slide_up_to_top)
    }

    companion object {
        private const val EXTRA_ACTION_KEYWORD = "pm_action_keyword"
        private const val EXTRA_ACTION_SOURCE = "pm_action_source"
        private const val EXTRA_PREFER_PLAYLIST = "search_prefer_playlist"
        private const val DEFAULT_HEADER_BAR_HEIGHT_DP = 52f
        private const val DEFAULT_RESULTS_TAB_HEIGHT_DP = 46f

        fun start(context: Context, keyword: String? = null, source: String? = null, preferPlaylist: Boolean = false) {
            val intent = Intent(context, SearchActivity::class.java).apply {
                if (keyword != null) putExtra(EXTRA_ACTION_KEYWORD, keyword)
                if (source != null) putExtra(EXTRA_ACTION_SOURCE, source)
                if (preferPlaylist) putExtra(EXTRA_PREFER_PLAYLIST, true)
            }
            AppActivityTransitions.startDrawerPage(
                context,
                intent,
                enterAnimation = R.anim.slide_down_from_top,
                useMiniPlayerTransition = true,
            )
        }
    }

    private enum class SearchScreenMode {
        INITIAL,
        SUGGESTIONS,
        RESULTS,
    }
}
