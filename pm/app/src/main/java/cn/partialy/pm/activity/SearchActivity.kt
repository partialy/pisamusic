package cn.partialy.pm.activity

import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.message.SongPlaybackSuccessNotifier
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.activity.viewModels
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivitySearchBinding
import cn.partialy.pm.model.SearchSongInfo
import cn.partialy.pm.model.SearchTrackRow
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.search.SearchLoadMoreAdapter
import cn.partialy.pm.ui.search.SearchPageFooterState
import cn.partialy.pm.ui.search.SearchSource
import cn.partialy.pm.ui.search.SearchViewModel
import cn.partialy.pm.ui.search.adapter.SearchPlaylistAdapter
import cn.partialy.pm.ui.search.adapter.SearchRecommendAdapter
import cn.partialy.pm.ui.search.adapter.SearchResultsAdapter
import cn.partialy.pm.ui.search.adapter.SuggestionsAdapter
import cn.partialy.pm.ui.web.LocalGenericErrorWebViewController
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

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
    private lateinit var searchPlaylistAdapter: SearchPlaylistAdapter
    private val songLoadMoreAdapter = SearchLoadMoreAdapter { viewModel.loadMoreResults(fromButton = true) }
    private val playlistLoadMoreAdapter = SearchLoadMoreAdapter { viewModel.loadMorePlaylistResults(fromButton = true) }
    private var homeMiniPlayerBinder: HomeMiniPlayerBinder? = null
    private var sourcePopup: PopupWindow? = null
    private var errorWebController: LocalGenericErrorWebViewController? = null
    private var searchScreenMode: SearchScreenMode = SearchScreenMode.INITIAL
    private var shouldRequestInitialSearchFocus = true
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

        enableEdgeToEdgeSystemBars(lightStatusBarIcons = true, lightNavigationBarIcons = true)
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
                binding.searchEditText.setText(actionKeyword)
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
    }

    override fun onEnterAnimationComplete() {
        super.onEnterAnimationComplete()
        if (!shouldRequestInitialSearchFocus) return

        shouldRequestInitialSearchFocus = false
        binding.searchEditText.post {
            if (isFinishing || isDestroyed) return@post
            binding.searchEditText.requestFocus()
            val inputMethodManager = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            inputMethodManager.showSoftInput(binding.searchEditText, InputMethodManager.SHOW_IMPLICIT)
        }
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
            binding.statusBarSpacer.layoutParams = binding.statusBarSpacer.layoutParams.apply {
                height = insets.top
            }
            val lp = binding.homeMiniPlayer.root.layoutParams as ConstraintLayout.LayoutParams
            // CardView uses translationY = overlap: layout must sit higher by the same amount
            // or the drawn bar extends past the window bottom.
            lp.bottomMargin = miniBottomBase + overlapPx + insets.bottom
            binding.homeMiniPlayer.root.layoutParams = lp

            // Top of visually shifted card is (parentBottom - bottomMargin - height + overlap).
            // With margin = base+overlap+inset, clearance from bottom = height + base + inset.
            val listPadBottom = miniHeightPx + miniBottomBase + insets.bottom
            binding.searchContentScrollView.updatePadding(bottom = listPadBottom)
            binding.suggestionsRecyclerView.updatePadding(bottom = listPadBottom)
            binding.searchResultsRecyclerView.updatePadding(bottom = listPadBottom)
            binding.searchPlaylistRecyclerView.updatePadding(bottom = listPadBottom)
        }
    }

    private fun setupHeader() {
        binding.searchBackButton.setOnClickListener { finish() }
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
            viewModel.loadHotSearchKeywords()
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
        sourcePopup?.dismiss()
        val content = LayoutInflater.from(this).inflate(R.layout.layout_search_source_dropdown, null, false)
        val container = content.findViewById<LinearLayout>(R.id.searchSourceOptionsContainer)
        viewModel.refreshSearchSources()
        val options = viewModel.availableSearchSources()
        if (options.isEmpty()) return
        val current = viewModel.searchSource.value ?: SearchSource.KG
        options.forEach { source ->
            val row = LayoutInflater.from(this).inflate(
                R.layout.item_search_source_option,
                container,
                false,
            )
            val tag = row.findViewById<TextView>(R.id.sourceOptionTag)
            val check = row.findViewById<ImageView>(R.id.sourceOptionCheck)
            bindSearchSourceTag(tag, source)
            check.visibility = if (source == current) View.VISIBLE else View.INVISIBLE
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
            row.contentDescription = getString(R.string.search_source_option_cd, sourceName)
            row.setOnClickListener {
                sourcePopup?.dismiss()
                viewModel.setSearchSource(source)
            }
            container.addView(row)
        }

        val width = binding.searchSourceCard.width.coerceAtLeast((resources.displayMetrics.density * 96).toInt())
        sourcePopup = PopupWindow(
            content,
            width,
            RecyclerView.LayoutParams.WRAP_CONTENT,
            true,
        ).apply {
            isOutsideTouchable = true
            elevation = resources.displayMetrics.density * 8f
        }
        sourcePopup?.showAsDropDown(binding.searchSourceCard, 0, (resources.displayMetrics.density * 6).toInt(), Gravity.END)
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

        suggestionsAdapter = SuggestionsAdapter { suggestion ->
            binding.searchEditText.setText(suggestion)
            performSearch(suggestion)
        }
        binding.suggestionsRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@SearchActivity)
            adapter = suggestionsAdapter
        }

        searchRecommendAdapter = SearchRecommendAdapter { keyword ->
            binding.searchEditText.setText(keyword)
            performSearch(keyword)
        }
        binding.hotSearchRecyclerView.apply {
            layoutManager = GridLayoutManager(this@SearchActivity, 2)
            adapter = searchRecommendAdapter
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
                    val keyword = s?.toString() ?: ""
                    if (keyword.isNotEmpty()) {
                        viewModel.getSuggestions(keyword)
                        showSuggestions()
                    } else {
                        showInitialContent()
                    }
                }
            })
        }
    }

    private fun observeViewModel() {
        viewModel.searchResults.observe(this) { results ->
            searchResultsAdapter.submitList(results) {
                renderSearchScreen()
            }
        }

        viewModel.suggestions.observe(this) { suggestions ->
            suggestionsAdapter.submitList(suggestions)
        }

        viewModel.hotSearchKeywords.observe(this) { hotList ->
            searchRecommendAdapter.submitList(SearchRecommendAdapter.flattenKeywords(hotList))
        }

        viewModel.searchPlaylistResults.observe(this) { list ->
            searchPlaylistAdapter.submitList(list) {
                renderSearchScreen()
            }
        }

        viewModel.searchSource.observe(this) { source ->
            binding.searchSourceCard.visibility = if (source == null) View.GONE else View.VISIBLE
            binding.searchEditText.hint = getString(if (source == null) R.string.music_source_none_available
                else R.string.search_field_hint)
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
        val selectedColor = ContextCompat.getColor(this, R.color.home_tab_selected)
        val unselectedColor = ContextCompat.getColor(this, R.color.home_tab_unselected)
        binding.tabSearchSong.setTextColor(if (selectedIndex == 0) selectedColor else unselectedColor)
        binding.tabSearchSongUnderline.visibility = if (selectedIndex == 0) View.VISIBLE else View.INVISIBLE
        binding.tabSearchSongUnderline.setBackgroundColor(selectedColor)
        binding.tabSearchPlaylist.setTextColor(if (selectedIndex == 1) selectedColor else unselectedColor)
        binding.tabSearchPlaylistUnderline.visibility = if (selectedIndex == 1) View.VISIBLE else View.INVISIBLE
        binding.tabSearchPlaylistUnderline.setBackgroundColor(selectedColor)
    }

    private fun selectSearchResultCategory(index: Int) {
        searchResultCategory = index
        updateSearchResultTabUi(index)
        renderSearchScreen()
    }

    private fun applySearchResultListVisibility() {
        renderSearchScreen()
    }

    private fun refreshPlaylistEmptyState() {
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
        binding.recentSearchLayout.visibility = if (historyList.isEmpty()) View.GONE else View.VISIBLE
        binding.clearHistoryButton.visibility = if (historyList.isEmpty()) View.GONE else View.VISIBLE
        binding.recentSearchChipGroup.removeAllViews()

        val chipBg = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.search_history_chip_bg))
        val chipStroke = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.search_history_chip_stroke))
        val strokePx = resources.getDimensionPixelSize(R.dimen.search_history_chip_stroke_width)

        historyList.forEach { keyword ->
            val chip = Chip(this).apply {
                text = keyword
                isCloseIconVisible = true
                chipBackgroundColor = chipBg
                chipStrokeColor = chipStroke
                chipStrokeWidth = strokePx.toFloat()
                closeIconTint = ColorStateList.valueOf(ContextCompat.getColor(this@SearchActivity, R.color.home_tab_unselected))
                setOnClickListener {
                    binding.searchEditText.setText(keyword)
                    viewModel.search(keyword)
                    showSearchResults()
                    hideKeyboard()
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

        binding.searchContentScrollView.visibility =
            if (searchScreenMode == SearchScreenMode.INITIAL) View.VISIBLE else View.GONE
        binding.suggestionsRecyclerView.visibility =
            if (searchScreenMode == SearchScreenMode.SUGGESTIONS) View.VISIBLE else View.GONE
        binding.searchResultsTabBar.visibility = if (inResults) View.VISIBLE else View.GONE
        binding.searchResultsRecyclerView.visibility =
            if (inResults && !isPlaylist && !initialLoading && !fatalError) View.VISIBLE else View.GONE
        binding.searchPlaylistRecyclerView.visibility =
            if (inResults && isPlaylist && !initialLoading && !fatalError && !playlistEmpty) View.VISIBLE else View.GONE
        binding.searchPlaylistEmptyView.visibility = if (playlistEmpty) View.VISIBLE else View.GONE
        binding.searchTrackEmptyView.visibility = if (trackEmpty) View.VISIBLE else View.GONE
        binding.searchInitialLoading.root.visibility = if (initialLoading) View.VISIBLE else View.GONE
        if (initialLoading) {
            // 复用歌单详情状态行，默认隐藏的旋转指示器需要显式打开。
            binding.searchInitialLoading.statusProgressBar.visibility = View.VISIBLE
            binding.searchInitialLoading.statusTextView.setText(R.string.pm_loading_message)
        }
        binding.searchErrorWebView.visibility = if (fatalError) View.VISIBLE else View.GONE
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
