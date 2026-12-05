package cn.partialy.pm.activity

import android.app.Activity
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
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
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
import cn.partialy.pm.model.SearchTrackRow
import cn.partialy.pm.model.SongType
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
import cn.partialy.pm.ui.web.LocalGenericErrorWebViewController
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.ceil
import kotlin.math.roundToInt

@AndroidEntryPoint
class SearchActivity : BaseDownloadActivity() {
    protected override val defaultActivityTransitionEnabled: Boolean = false

    private lateinit var binding: ActivitySearchBinding
    private val viewModel: SearchViewModel by viewModels()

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
    private var errorWebController: LocalGenericErrorWebViewController? = null
    private var searchScreenMode: SearchScreenMode = SearchScreenMode.INITIAL
    private var shouldRequestInitialSearchFocus = true
    private var suppressSearchTextWatcher = false
    private var isSearchFieldScrolledStyle = false

    private var statusBarTopPx: Int = 0
    private var headerBarHeightPx: Int = 0
    private var resultsTabBarHeightPx: Int = 0
    private var listBottomPaddingPx: Int = 0

    private val playbackSuccessNotifier by lazy {
        SongPlaybackSuccessNotifier(this, musicController) { song ->
            PmMessage.success(this, getString(R.string.search_start_playing, song.name))
        }
    }

    /** 0 单曲，1 歌单 */
    private var searchResultCategory: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        val actionKeyword = intent.getStringExtra(EXTRA_ACTION_KEYWORD)?.takeIf { it.isNotBlank() }
        shouldRequestInitialSearchFocus = savedInstanceState == null && actionKeyword == null
        binding = ActivitySearchBinding.inflate(layoutInflater)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)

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
                else available.firstOrNull { it.songType.name.equals(requestedSource, true) }
            if (selected == null) {
                PmMessage.warning(this, "当前音源不可搜索")
            } else {
                viewModel.setSearchSource(selected)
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
        errorWebController = LocalGenericErrorWebViewController(
            binding.searchErrorWebView,
            onRetry = { retryCurrentSearch() },
            onFeedback = { FeedbackActivity.start(this) },
        ).also { it.attach() }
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
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.clear_search_history)
                .setMessage(R.string.clear_search_history_confirm)
                .setPositiveButton(R.string.dialog_ok) { _, _ ->
                    viewModel.clearSearchHistory()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
        binding.refreshRecommendButton.setOnClickListener {
            binding.refreshRecommendIcon.animate()
                .rotationBy(360f)
                .setDuration(320L)
                .start()
            viewModel.refreshGuessKeywords()
        }
    }

    private fun setupSearchResultTabs() {
        binding.tabSearchSongContainer.setOnClickListener {
            selectSearchResultCategory(0)
        }
        binding.tabSearchPlaylistContainer.setOnClickListener {
            selectSearchResultCategory(1)
            val kw = viewModel.currentSearchKeyword().ifBlank {
                binding.searchEditText.text.toString().trim()
            }
            viewModel.searchPlaylist(kw, isNewSearch = true)
        }
    }

    private fun setupSourcePicker() {
        binding.searchSourceCard.setOnClickListener {
            showSourceDropdown()
        }
    }

    private fun showSourceDropdown() {
        viewModel.refreshSearchSources()
        val options = viewModel.availableSearchSources()
        if (options.isEmpty()) return
        val current = viewModel.searchSource.value ?: SearchSource.KG
        val selectOptions = options.map { source ->
            val sourceName = when (source) {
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
            PmAnchoredSelectOption(
                value = source,
                label = null,
                bindLeadingTag = { tag -> bindSearchSourceTag(tag, source) },
                contentDescription = getString(R.string.search_source_option_cd, sourceName),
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
            onSelected = { source -> viewModel.setSearchSource(source) },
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
            onDownloadClick = { row ->
                onDownloadClick(row.toSongInfo())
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
            adapter = ConcatAdapter(searchResultsAdapter, songLoadMoreAdapter)
        }
        addScrollPagination(
            binding.searchResultsRecyclerView,
            category = 0,
            dataCount = { searchResultsAdapter.itemCount },
            footerState = viewModel::songPageFooterState,
            pageKey = viewModel::songPageRequestKey,
            loadMore = { viewModel.loadMoreResults() },
        )

        searchPlaylistAdapter = SearchPlaylistAdapter { item ->
            when (item.source) {
                SongType.KG -> {
                    PlaylistDetailActivity.start(
                        context = this,
                        playlistId = item.id,
                        title = item.name,
                        coverUrl = item.coverUrl,
                        playCountLabel = buildPlaylistPlayCountLabel(item.playCount),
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
                        suggestionsAdapter.submitSuggestions("", emptyList())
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

        viewModel.searchSource.observe(this) { source ->
            binding.searchSourceCard.visibility = if (source == null) View.GONE else View.VISIBLE
            binding.searchEditText.hint = getString(
                if (source == null) R.string.music_source_none_available
                else R.string.search_field_hint,
            )
            if (source != null) bindSearchSourceTag(binding.searchSourceLabel, source)
            if (searchResultCategory == 1) {
                binding.root.post {
                    if (searchResultCategory == 1 && viewModel.searchSource.value == source) {
                        val keyword = viewModel.currentSearchKeyword().ifBlank {
                            binding.searchEditText.text.toString().trim()
                        }
                        viewModel.searchPlaylist(keyword, isNewSearch = true)
                    }
                }
            }
            renderSearchScreen()
        }

        viewModel.isLoading.observe(this) {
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

    private fun updateSearchResultTabUi(selectedIndex: Int) {
        val selectedColor = ContextCompat.getColor(this, R.color.search_text_primary)
        val unselectedColor = ContextCompat.getColor(this, R.color.search_text_tertiary)
        binding.tabSearchSong.setTextColor(if (selectedIndex == 0) selectedColor else unselectedColor)
        binding.tabSearchSong.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (selectedIndex == 0) 16.5f else 15f)
        binding.tabSearchSongUnderline.visibility = if (selectedIndex == 0) View.VISIBLE else View.INVISIBLE

        binding.tabSearchPlaylist.setTextColor(if (selectedIndex == 1) selectedColor else unselectedColor)
        binding.tabSearchPlaylist.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (selectedIndex == 1) 16.5f else 15f)
        binding.tabSearchPlaylistUnderline.visibility = if (selectedIndex == 1) View.VISIBLE else View.INVISIBLE
    }

    private fun selectSearchResultCategory(index: Int) {
        searchResultCategory = index
        updateSearchResultTabUi(index)
        renderSearchScreen()
    }

    private fun performSearch(keyword: String) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) {
            PmMessage.warning(this, R.string.search_empty_keyword)
            return
        }
        viewModel.search(trimmed)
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
        searchScreenMode = SearchScreenMode.INITIAL
        renderSearchScreen()
    }

    private fun showSuggestions() {
        searchScreenMode = SearchScreenMode.SUGGESTIONS
        renderSearchScreen()
    }

    private fun showSearchResults() {
        searchScreenMode = SearchScreenMode.RESULTS
        selectSearchResultCategory(0)
    }

    private fun renderSearchScreen() {
        if (!::searchResultsAdapter.isInitialized || !::searchPlaylistAdapter.isInitialized) return

        val inResults = searchScreenMode == SearchScreenMode.RESULTS
        val isPlaylist = searchResultCategory == 1
        val initialLoading = inResults && if (isPlaylist) {
            viewModel.isPlaylistLoading.value == true
        } else {
            viewModel.isLoading.value == true
        }
        val fatalError = inResults && !initialLoading && if (isPlaylist) {
            viewModel.playlistSearchFailed.value == true && searchPlaylistAdapter.currentList.isEmpty()
        } else {
            viewModel.searchFailed.value == true && searchResultsAdapter.currentList.isEmpty()
        }
        val source = viewModel.searchSource.value
        val trackEmpty = inResults && !isPlaylist && !initialLoading &&
            !fatalError && viewModel.isLoadingMore.value != true && viewModel.searchFailed.value != true &&
            searchResultsAdapter.currentList.isEmpty()
        val playlistEmpty = inResults &&
            isPlaylist &&
            !initialLoading &&
            !fatalError &&
            searchPlaylistAdapter.currentList.isEmpty()

        binding.searchContentScrollView.isVisible = searchScreenMode == SearchScreenMode.INITIAL
        binding.suggestionsRecyclerView.isVisible = searchScreenMode == SearchScreenMode.SUGGESTIONS
        binding.searchResultsTabBar.isVisible = inResults
        binding.searchResultsFrame.isVisible = inResults
        binding.searchResultsRecyclerView.isVisible = inResults && !isPlaylist && !initialLoading && !fatalError
        binding.searchPlaylistRecyclerView.isVisible = inResults && isPlaylist && !initialLoading && !fatalError && !playlistEmpty
        binding.searchPlaylistEmptyView.isVisible = playlistEmpty
        binding.searchTrackEmptyView.isVisible = trackEmpty
        binding.searchInitialLoading.root.isVisible = initialLoading
        if (initialLoading) {
            // 复用歌单详情状态行，默认隐藏的旋转指示器需要显式打开。
            binding.searchInitialLoading.statusProgressBar.visibility = View.VISIBLE
            binding.searchInitialLoading.statusTextView.setText(R.string.pm_loading_message)
        }
        binding.searchErrorWebView.isVisible = fatalError
        songLoadMoreAdapter.submitState(
            if (inResults && !isPlaylist && !initialLoading && !fatalError && searchResultsAdapter.itemCount > 0)
                viewModel.songPageFooterState() else SearchPageFooterState.HIDDEN,
        )
        playlistLoadMoreAdapter.submitState(
            if (inResults && isPlaylist && !initialLoading && !fatalError && searchPlaylistAdapter.itemCount > 0)
                viewModel.playlistPageFooterState() else SearchPageFooterState.HIDDEN,
        )

        if (playlistEmpty) {
            val unsupported = source?.supportsPlaylistSearch == false
            binding.searchPlaylistEmptyView.setText(
                if (unsupported) R.string.search_playlist_unsupported_other_source
                else R.string.search_playlist_empty,
            )
        }

        if (initialLoading || fatalError) {
            errorWebController?.resetRetryUi()
        }

        syncHeaderChrome(notifyBackdrop = true)
    }

    private fun retryCurrentSearch() {
        val keyword = viewModel.currentSearchKeyword().ifBlank {
            binding.searchEditText.text.toString().trim()
        }
        if (keyword.isBlank()) {
            PmMessage.warning(this, R.string.search_empty_keyword)
            errorWebController?.resetRetryUi()
            return
        }
        searchScreenMode = SearchScreenMode.RESULTS
        if (searchResultCategory == 1) {
            viewModel.loadMorePlaylistResults(fromButton = true)
        } else {
            viewModel.loadMoreResults(fromButton = true)
        }
        renderSearchScreen()
    }

    private fun showKeyboardForSearchInput() {
        binding.searchEditText.requestFocus()
        val inputMethodManager = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        inputMethodManager.showSoftInput(binding.searchEditText, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.searchEditText.windowToken, 0)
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
        sourcePopup?.dismissImmediate()
        sourcePopup = null
        errorWebController?.detach()
        errorWebController = null
        val wv = binding.searchErrorWebView
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.stopLoading()
        wv.loadUrl("about:blank")
        wv.removeAllViews()
        wv.destroy()
        homeMiniPlayerBinder?.onDestroy()
        homeMiniPlayerBinder = null
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.dim_and_scale_in, R.anim.slide_up_to_top)
    }

    companion object {
        private const val EXTRA_ACTION_KEYWORD = "pm_action_keyword"
        private const val EXTRA_ACTION_SOURCE = "pm_action_source"
        private const val DEFAULT_HEADER_BAR_HEIGHT_DP = 52f
        private const val DEFAULT_RESULTS_TAB_HEIGHT_DP = 46f

        fun start(context: Context, keyword: String? = null, source: String? = null) {
            val intent = Intent(context, SearchActivity::class.java).apply {
                if (keyword != null) putExtra(EXTRA_ACTION_KEYWORD, keyword)
                if (source != null) putExtra(EXTRA_ACTION_SOURCE, source)
            }
            context.startActivity(intent)
            (context as Activity).overridePendingTransition(
                R.anim.slide_down_from_top,
                R.anim.dim_and_scale_out,
            )
        }
    }

    private enum class SearchScreenMode {
        INITIAL,
        SUGGESTIONS,
        RESULTS,
    }
}
