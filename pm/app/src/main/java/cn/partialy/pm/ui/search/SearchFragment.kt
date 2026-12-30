package cn.partialy.pm.ui.search

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.activity.ArtistProfileActivity
import cn.partialy.pm.activity.FeedbackActivity
import cn.partialy.pm.activity.MusicServicePlaylistDetailActivity
import cn.partialy.pm.activity.PlaylistDetailActivity
import cn.partialy.pm.activity.WyPlaylistDetailActivity
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivitySearchBinding
import cn.partialy.pm.model.CanonicalPlaylist
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.SearchTrackRow
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.supportsArtistProfile
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.ui.artist.ArtistRowAdapter
import cn.partialy.pm.ui.artist.ArtistSearchViewModel
import cn.partialy.pm.ui.dialog.PlaylistActionBottomSheet
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.message.SongPlaybackSuccessNotifier
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
import cn.partialy.pm.ui.search.adapter.SearchHotRankAdapter
import cn.partialy.pm.ui.search.adapter.SearchPlaylistAdapter
import cn.partialy.pm.ui.search.adapter.SearchRecommendAdapter
import cn.partialy.pm.ui.search.adapter.SearchResultsAdapter
import cn.partialy.pm.ui.search.adapter.SuggestionsAdapter
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import cn.partialy.pm.ui.widget.PmLoadingAnimationView
import cn.partialy.pm.ui.widget.PmRetainedViewPagerAdapter
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.PmStateMessageView
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@AndroidEntryPoint
class SearchFragment : Fragment(), PmSecondaryPageFragment {

    private var _binding: ActivitySearchBinding? = null
    private val binding get() = checkNotNull(_binding)
    private val hostActivity get() = requireActivity() as BaseDownloadActivity
    private val musicController get() = hostActivity.musicController
    private val love get() = hostActivity.loveManager
    private val isTabletTopLevel: Boolean
        get() = arguments?.getBoolean(ARG_TABLET_TOP_LEVEL) == true &&
            (activity as? cn.partialy.pm.ui.home.TabletTopChromeHost)?.isTabletTopNavMode == true
    private val secondaryHost
        get() = if (arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY) == true) {
            context?.findSecondaryPageHost()
        } else {
            null
        }
    private val useSharedMiniPlayer: Boolean
        get() = isTabletTopLevel || secondaryHost != null
    private var isTabletTopNavCollapsed: Boolean = false
    private var tabletSearchImeVisible: Boolean = false

    private var isSecondaryForeground = false
    private var chrome: SearchPageChrome? = null
    private var playbackSuccessNotifier: SongPlaybackSuccessNotifier? = null

    private val viewModel: SearchViewModel by viewModels()
    private val artistSearch: ArtistSearchViewModel by viewModels()
    private lateinit var artistResults: cn.partialy.pm.ui.widget.PmTopFadingRecyclerView
    private lateinit var artistEmpty: PmStateMessageView
    private lateinit var artistAdapter: ArtistRowAdapter
    private lateinit var artistDirectAdapter: ArtistRowAdapter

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
    private var sourcePicker: SearchSourcePicker? = null
    private var searchScreenMode: SearchScreenMode = SearchScreenMode.INITIAL
    private var shouldRequestInitialSearchFocus = true
    private var suppressSearchTextWatcher = false
    private var pendingExternalSearch: ExternalSearch? = null
    private var preferPlaylistForSearch = false

    private data class ExternalSearch(val keyword: String, val source: String?, val preferPlaylist: Boolean)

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

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivitySearchBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val actionKeyword = arguments?.getString(EXTRA_ACTION_KEYWORD)?.takeIf { it.isNotBlank() }
        val restoredSearch = savedInstanceState ?: arguments?.getBundle(ARG_NARROW_SEARCH_STATE)
        val externalSearch = pendingExternalSearch
        pendingExternalSearch = null
        shouldRequestInitialSearchFocus = restoredSearch == null && actionKeyword == null &&
            externalSearch == null && !isTabletTopLevel
        val sharedHost = secondaryHost
        val tabletHost = activity as? cn.partialy.pm.ui.home.TabletTopChromeHost
        val mainBottomHost = activity as? cn.partialy.pm.ui.home.MainBottomChromeHost
        binding.homeMiniPlayer.root.isVisible = !useSharedMiniPlayer
        if (isTabletTopLevel) {
            isSecondaryForeground = true
            configureTabletTopLevelLayout()
        }
        val pageChrome = SearchPageChrome(
            binding = binding,
            useSharedMiniPlayer = useSharedMiniPlayer,
            isTabletTopLevel = isTabletTopLevel,
            screenMode = { searchScreenMode },
            onBottomInsetChanged = { bottom ->
                if (::artistResults.isInitialized) artistResults.updatePadding(bottom = bottom)
            },
            onImeVisibilityChanged = { visible ->
                tabletSearchImeVisible = visible
                syncTabletSearchCollapseState(animate = true)
            },
        ).also {
            chrome = it
            it.bind()
        }
        if (isTabletTopLevel && tabletHost != null) {
            pageChrome.setTabletTopNavReservedHeightPx(tabletHost.tabletTopChromeReservedHeightFlow.value)
            viewLifecycleOwner.lifecycleScope.launch {
                tabletHost.tabletTopChromeReservedHeightFlow.collect(pageChrome::setTabletTopNavReservedHeightPx)
            }
            if (mainBottomHost != null) {
                pageChrome.setSharedBottomInset(mainBottomHost.bottomContentInsetFlow.value)
                viewLifecycleOwner.lifecycleScope.launch {
                    mainBottomHost.bottomContentInsetFlow.collect(pageChrome::setSharedBottomInset)
                }
            }
        } else if (sharedHost != null) {
            pageChrome.setSharedBottomInset(sharedHost.secondaryBottomContentInsetFlow.value)
            viewLifecycleOwner.lifecycleScope.launch {
                sharedHost.secondaryBottomContentInsetFlow.collect(pageChrome::setSharedBottomInset)
            }
        }

        setupHeader()
        setupSearchResultTabs()
        sourcePicker = SearchSourcePicker(binding, viewModel) { searchScreenMode == SearchScreenMode.RESULTS }
            .also { it.bind() }
        setupRecyclerViews()
        viewLifecycleOwner.observeSongListPlaybackState(musicController, searchResultsAdapter)
        setupErrorView()
        setupSearchEditText()
        observeViewModel()

        viewModel.loadHotSearchKeywords()
        setupSearchHistory()
        viewModel.loadSearchHistory()

        if (externalSearch != null) {
            runExternalSearch(externalSearch)
        } else if (restoredSearch != null) {
            restoreSearch(restoredSearch)
        } else if (actionKeyword != null) {
            applyExternalSearch(
                actionKeyword,
                arguments?.getString(EXTRA_ACTION_SOURCE),
                arguments?.getBoolean(EXTRA_PREFER_PLAYLIST) == true,
            )
        }

        if (!useSharedMiniPlayer) {
            homeMiniPlayerBinder = HomeMiniPlayerBinder(hostActivity, binding.homeMiniPlayer, musicController).apply {
                setupClicks()
                startObserving(viewLifecycleOwner)
            }
        }
        playbackSuccessNotifier = SongPlaybackSuccessNotifier(viewLifecycleOwner, musicController) { song ->
            PmMessage.success(this, getString(R.string.search_start_playing, song.name))
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshSearchSources()
        chrome?.applyAppearance()
        if (isTabletTopLevel) {
            syncTabletSearchCollapseState(animate = false)
        }
        if (isSecondaryForeground) applySystemBarAppearance()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putAll(snapshotSearchState())
    }

    internal fun snapshotSearchState(): Bundle = Bundle().apply {
        putString(STATE_QUERY, _binding?.searchEditText?.text?.toString().orEmpty())
        putString(STATE_SCREEN, searchScreenMode.name)
        putInt(STATE_CATEGORY, searchResultCategory)
        putString(STATE_SOURCE, viewModel.searchSource.value?.name)
        putBoolean(EXTRA_PREFER_PLAYLIST, preferPlaylistForSearch)
    }

    private fun restoreSearch(saved: Bundle) {
        preferPlaylistForSearch = saved.getBoolean(EXTRA_PREFER_PLAYLIST, arguments?.getBoolean(EXTRA_PREFER_PLAYLIST) == true)
        val savedSource = viewModel.availableSearchSources().firstOrNull { it.name == saved.getString(STATE_SOURCE) }
        if (savedSource != null && viewModel.searchSource.value != savedSource) {
            viewModel.setSearchSource(savedSource, persist = false)
        }
        val query = saved.getString(STATE_QUERY).orEmpty()
        val mode = SearchScreenMode.entries.firstOrNull { it.name == saved.getString(STATE_SCREEN) }
        when {
            mode == SearchScreenMode.RESULTS && query.isNotBlank() -> {
                setSearchKeywordText(query, triggerSuggestions = false)
                if (viewModel.currentSearchKeyword() != query) {
                    viewModel.search(query, recordHistory = false)
                }
                searchScreenMode = SearchScreenMode.RESULTS
                val lastCategory = saved.getInt(STATE_CATEGORY)
                val category = lastCategory.takeIf { it in 0 until (resultsPager.adapter?.itemCount ?: 0) } ?: 0
                selectSearchResultCategory(category)
            }
            mode == SearchScreenMode.SUGGESTIONS && query.isNotBlank() -> {
                setSearchKeywordText(query, triggerSuggestions = true)
            }
            else -> showInitialContent()
        }
    }

    internal fun requestInitialSearchFocus() {
        val input = _binding?.searchEditText ?: return
        if (!shouldRequestInitialSearchFocus) return
        shouldRequestInitialSearchFocus = false
        input.post {
            val host = activity ?: return@post
            if (_binding?.searchEditText !== input || host.isFinishing || host.isDestroyed) return@post
            if (secondaryHost == null || isSecondaryForeground) showKeyboardForSearchInput()
        }
    }

    override fun onSecondaryBackPressed(): Boolean {
        val input = _binding?.searchEditText ?: return false
        if (!input.hasFocus() && chrome?.isImeVisible != true && !isTabletTopNavCollapsed) return false
        PmImeActions.hide(input, clearFocus = true)
        tabletSearchImeVisible = false
        syncTabletSearchCollapseState(animate = true)
        return true
    }

    internal fun onTopLevelForegroundChanged(active: Boolean) {
        isSecondaryForeground = active
        if (!active) {
            _binding?.searchEditText?.takeIf { it.hasFocus() }?.let { PmImeActions.hide(it, clearFocus = true) }
            tabletSearchImeVisible = false
            syncTabletSearchCollapseState(animate = false)
            sourcePicker?.dismiss()
            playbackSuccessNotifier?.cancelPending()
        } else {
            applySystemBarAppearance()
            syncTabletSearchCollapseState(animate = false)
        }
    }

    internal fun applyExternalSearch(keyword: String?, source: String?, preferPlaylist: Boolean) {
        val query = keyword?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val request = ExternalSearch(query, source, preferPlaylist)
        if (_binding == null) {
            pendingExternalSearch = request
        } else {
            runExternalSearch(request)
        }
    }

    private fun runExternalSearch(request: ExternalSearch) {
        val available = viewModel.availableSearchSources()
        val source = request.source
        val selected = if (source == null) {
            viewModel.searchSource.value?.takeIf { it in available } ?: available.firstOrNull()
        } else {
            available.firstOrNull {
                it.songType.toCanonicalSource().equals(source, ignoreCase = true) ||
                    it.songType.name.equals(source, ignoreCase = true)
            }
        }
        if (selected == null) {
            PmMessage.warning(this, "当前音源不可搜索")
            return
        }
        if (source != null || selected != viewModel.searchSource.value) {
            viewModel.setSearchSource(selected, persist = false, reSearchIfKeywordPresent = false)
        }
        if (viewModel.searchSource.value != selected) {
            PmMessage.warning(this, "当前音源不可搜索")
            return
        }
        preferPlaylistForSearch = request.preferPlaylist
        setSearchKeywordText(request.keyword, triggerSuggestions = false)
        performSearch(request.keyword)
    }

    private fun configureTabletTopLevelLayout() {
        binding.searchBackButton.isVisible = false
        binding.searchSourceCard.isVisible = false
        // 将 PM 现有无中文短标横向滑动音源胶囊条移入 searchTopChrome，位于搜索框正下方、三态共用。
        val strip = binding.searchSourceCapsuleStrip
        (strip.parent as? ViewGroup)?.removeView(strip)
        val insertIndex = (binding.searchTopChrome.indexOfChild(binding.searchHeaderBar) + 1)
            .coerceIn(0, binding.searchTopChrome.childCount)
        binding.searchTopChrome.addView(
            strip,
            insertIndex,
            android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        val d = resources.displayMetrics.density
        binding.searchHeaderBar.updatePadding(
            left = (4f * d).roundToInt(),
            right = (4f * d).roundToInt(),
        )
        strip.updatePadding(
            left = (4f * d).roundToInt(),
            top = (8f * d).roundToInt(),
            right = (4f * d).roundToInt(),
            bottom = (4f * d).roundToInt(),
        )
        applyTabletCenteredPadding(binding.searchRoot.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels)
        binding.searchRoot.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                applyTabletCenteredPadding(right - left)
            }
        }
    }

    private fun applyTabletCenteredPadding(widthPx: Int) {
        val d = resources.displayMetrics.density
        val (padL, padR) = cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics.computeCenteredHorizontalPaddingPx(
            containerWidthPx = widthPx,
            safeLeftPx = (24f * d).roundToInt(),
            safeRightPx = (24f * d).roundToInt(),
            isLandscape = true,
            density = d,
            maxContentWidthDp = 880f,
        )
        binding.searchTopChrome.updatePadding(left = padL, right = padR)
        binding.searchContentScrollView.updatePadding(left = padL, right = padR)
        binding.suggestionsRecyclerView.updatePadding(left = padL, right = padR)
        binding.searchResultsFrame.updatePadding(left = padL, right = padR)
    }

    private fun syncTabletSearchCollapseState(animate: Boolean) {
        if (!isTabletTopLevel) return
        val b = _binding ?: return
        val collapsed = isSecondaryForeground && isResumed && (b.searchEditText.hasFocus() || tabletSearchImeVisible)
        if (isTabletTopNavCollapsed != collapsed || !animate) {
            isTabletTopNavCollapsed = collapsed
            (activity as? cn.partialy.pm.ui.home.TabletTopChromeHost)
                ?.setTabletTopChromeCollapsedForSearch(collapsed, animate = animate)
            chrome?.setTabletTopNavCollapsed(collapsed, animate = animate)
        }
        updateTabletSearchActionText()
    }

    private fun updateTabletSearchActionText() {
        if (!isTabletTopLevel) return
        val b = _binding ?: return
        val keywordEmpty = b.searchEditText.text?.toString()?.trim().isNullOrEmpty()
        b.searchSubmitTextView.text = if (isTabletTopNavCollapsed && keywordEmpty) {
            "完成"
        } else {
            getString(R.string.search)
        }
    }

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        isSecondaryForeground = isForeground
        if (isForeground) {
            applySystemBarAppearance()
            requestInitialSearchFocus()
        } else {
            _binding?.searchEditText?.takeIf { it.hasFocus() }?.let { PmImeActions.hide(it, clearFocus = true) }
            sourcePicker?.dismiss()
            playbackSuccessNotifier?.cancelPending()
        }
    }

    private fun applySystemBarAppearance() {
        if (!shouldApplySecondarySystemBarAppearance(secondaryHost)) return
        val root = _binding?.root ?: return
        if (hostActivity.isEmbeddedPlayerOpen()) return
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(hostActivity.window, root).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private fun closePage() {
        PmImeActions.hide(_binding?.searchEditText, clearFocus = true)
        val host = secondaryHost
        if (host != null) {
            host.closeSecondaryPage(this)
        } else {
            activity?.finish()
        }
    }

    private fun setupErrorView() {
        binding.searchErrorView.setActions(
            onRetry = ::retryCurrentSearch,
            secondaryLabel = R.string.drawer_feedback,
            onSecondary = { FeedbackActivity.start(requireActivity()) },
        )
    }

    private fun setupHeader() {
        binding.searchBackButton.setOnClickListener { closePage() }
        binding.songRecognitionButton.setOnClickListener {
            PmImeActions.hide(binding.searchEditText)
            cn.partialy.pm.recognition.SongRecognitionActivity.start(requireActivity())
        }
        binding.clearInputButton.setOnClickListener {
            setSearchKeywordText("", triggerSuggestions = false)
            showInitialContent()
            showKeyboardForSearchInput()
        }
        binding.searchSubmitTextView.setOnClickListener {
            val keyword = binding.searchEditText.text.toString().trim()
            if (isTabletTopLevel && isTabletTopNavCollapsed && keyword.isEmpty()) {
                PmImeActions.hide(binding.searchEditText, clearFocus = true)
                tabletSearchImeVisible = false
                syncTabletSearchCollapseState(animate = true)
            } else if (keyword.isEmpty()) {
                PmMessage.warning(this, R.string.search_empty_keyword)
            } else {
                performSearch(keyword)
            }
        }
        binding.clearHistoryButton.setOnClickListener {
            PmMinimalDialog.show(
                context = requireContext(),
                title = getString(R.string.clear_search_history),
                message = getString(R.string.clear_search_history_confirm),
                confirmText = getString(R.string.dialog_ok),
                cancelText = getString(R.string.cancel),
                confirmColor = ContextCompat.getColor(requireContext(), R.color.pm_dialog_danger),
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
        resultPages = List(3) { FrameLayout(requireContext()) }
        artistAdapter = ArtistRowAdapter({ ArtistProfileActivity.start(hostActivity, it) })
        artistDirectAdapter = ArtistRowAdapter({ ArtistProfileActivity.start(hostActivity, it) })
        artistResults = cn.partialy.pm.ui.widget.PmTopFadingRecyclerView(requireContext()).apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = artistAdapter
            clipToPadding = false
            applyAppearanceFromPrefs()
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dy > 0 && !recyclerView.canScrollVertically(1) && artistSearch.state.value.page.error == null) artistSearch.next()
                }
            })
        }
        artistEmpty = PmStateMessageView(requireContext()).apply { visibility = View.GONE }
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
            PmLoadingAnimationView(requireContext()).apply {
                visibility = View.GONE
                val size = (32 * resources.displayMetrics.density).roundToInt()
                page.addView(this, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            }
        }
        resultsPager = ViewPager2(requireContext()).apply {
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
            requireContext().getColor(R.color.search_text_primary), requireContext().getColor(R.color.search_text_tertiary),
            15f / 16.5f, (20 * density).roundToInt(), (3 * density).roundToInt(),
            strip.paddingBottom,
            GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xff38bdf8.toInt(), requireContext().getColor(R.color.blue_selected))).apply {
                cornerRadius = 2 * density
            }, indicatorAnchor = tabSearchSongUnderline
        ).also { it.setProgress(0f) }
        resultsPager.registerOnPageChangeCallback(resultPageCallback)
        tabSearchSongContainer.setOnClickListener { selectSearchResultCategory(0) }
        tabSearchPlaylistContainer.setOnClickListener { selectSearchResultCategory(1) }
        tabSearchArtistContainer.setOnClickListener { selectSearchResultCategory(2) }
        updateArtistAvailability()
        viewLifecycleOwner.lifecycleScope.launch { artistSearch.state.collect { renderArtistSearch() } }
    }

    private fun setupRecyclerViews() {
        searchResultsAdapter = SearchResultsAdapter(
            onItemClick = { row ->
                addToListAndPlay(row)
            },

            onMoreClick = { row ->
                SongMoreMenu.show(
                    hostActivity,
                    row.toSongInfo(),
                    SongMoreMenuDependencies(
                        musicController = musicController,
                        loveManager = love,
                        playlistCollectionManager = playlistCollectionManager,
                        onDownloadClick = hostActivity::startSongDownloadFlow,
                    ),
                )
            },
        )

        binding.searchResultsRecyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = ConcatAdapter(artistDirectAdapter, searchResultsAdapter, songLoadMoreAdapter)
        }
        binding.searchResultsRecyclerView.addSearchScrollPagination(
            isCurrent = { _binding != null && searchResultCategory == 0 && searchScreenMode == SearchScreenMode.RESULTS },
            dataCount = { searchResultsAdapter.itemCount },
            footerState = viewModel::songPageFooterState,
            pageKey = viewModel::songPageRequestKey,
            loadMore = { viewModel.loadMoreResults() },
        )

        searchPlaylistAdapter = SearchPlaylistAdapter(onMoreClick = { item ->
            PlaylistActionBottomSheet.show(
                activity = hostActivity,
                playlist = CanonicalPlaylist(id = item.id, source = item.source.toCanonicalSource(), name = item.name,
                    desc = item.description, cover = item.coverUrl, song_count = item.songCount, play_count = item.playCount.toString()),
                manager = playlistCollectionManager,
            )
        }) { item ->
            when (item.source) {
                SongType.KG -> {
                    PlaylistDetailActivity.start(
                        context = requireContext(),
                        playlistId = item.id,
                        title = item.name,
                        coverUrl = item.coverUrl,
                        playCountLabel = buildPlaylistPlayCountLabel(item.playCount),
                        publicOnly = true,
                    )
                }
                SongType.WY -> {
                    WyPlaylistDetailActivity.start(
                        context = requireContext(),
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
                    MusicServicePlaylistDetailActivity.start(hostActivity, item.source.name.lowercase(), item.id, item.name, item.coverUrl, item.description, item.songCount)
                }
            }
        }
        binding.searchPlaylistRecyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = ConcatAdapter(searchPlaylistAdapter, playlistLoadMoreAdapter)
        }
        binding.searchPlaylistRecyclerView.addSearchScrollPagination(
            isCurrent = { _binding != null && searchResultCategory == 1 && searchScreenMode == SearchScreenMode.RESULTS },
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
            layoutManager = LinearLayoutManager(requireContext())
            adapter = suggestionsAdapter
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    chrome?.syncHeaderChrome(notifyBackdrop = true)
                }
            })
        }

        searchRecommendAdapter = SearchRecommendAdapter { keyword ->
            setSearchKeywordText(keyword, triggerSuggestions = false)
            performSearch(keyword)
        }
        binding.hotSearchRecyclerView.apply {
            layoutManager = GridLayoutManager(requireContext(), if (isTabletTopLevel) 3 else 2)
            adapter = searchRecommendAdapter
            itemAnimator = null
        }

        searchHotRankAdapter = SearchHotRankAdapter(compactGrid = isTabletTopLevel) { keyword ->
            setSearchKeywordText(keyword, triggerSuggestions = false)
            performSearch(keyword)
        }
        binding.hotRankRecyclerView.apply {
            layoutManager = if (isTabletTopLevel) {
                val widthPx = binding.searchRoot.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
                val widthDp = widthPx / resources.displayMetrics.density
                GridLayoutManager(requireContext(), if (widthDp >= 780f) 5 else 4)
            } else {
                LinearLayoutManager(requireContext())
            }
            adapter = searchHotRankAdapter
            itemAnimator = null
        }
    }

    private fun setupSearchEditText() {
        binding.searchEditText.apply {
            isSaveEnabled = false
            setOnFocusChangeListener { _, _ ->
                if (isTabletTopLevel) {
                    syncTabletSearchCollapseState(animate = true)
                }
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    val keyword = text.toString().trim()
                    if (keyword.isEmpty()) {
                        PmMessage.warning(this@SearchFragment, R.string.search_empty_keyword)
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
                    updateTabletSearchActionText()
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
        viewModel.searchResults.observe(viewLifecycleOwner) { results ->
            searchResultsAdapter.submitList(results) {
                renderSearchScreen()
            }
        }

        viewModel.suggestions.observe(viewLifecycleOwner) { suggestions ->
            val currentInput = binding.searchEditText.text?.toString().orEmpty()
            suggestionsAdapter.submitSuggestions(currentInput, suggestions)
        }

        viewModel.guessKeywords.observe(viewLifecycleOwner) { guessItems ->
            binding.hotSearchLayout.isVisible = guessItems.isNotEmpty()
            searchRecommendAdapter.submitList(guessItems)
        }

        viewModel.hotRankKeywords.observe(viewLifecycleOwner) { rankItems ->
            binding.hotRankLayout.isVisible = rankItems.isNotEmpty()
            searchHotRankAdapter.submitList(rankItems)
        }

        viewModel.searchPlaylistResults.observe(viewLifecycleOwner) { list ->
            searchPlaylistAdapter.submitList(list) {
                renderSearchScreen()
            }
        }

        viewModel.availableSources.observe(viewLifecycleOwner) { sources ->
            sourcePicker?.render(
                sources = sources,
                selected = viewModel.searchSource.value,
            )
        }

        viewModel.searchSource.observe(viewLifecycleOwner) { source ->
            binding.searchResultsRecyclerView.scrollToPosition(0)
            binding.searchPlaylistRecyclerView.scrollToPosition(0)
            binding.searchSourceCard.visibility = if (isTabletTopLevel || source == null) View.GONE else View.VISIBLE
            binding.searchEditText.hint = getString(
                if (source == null) R.string.music_source_none_available
                else R.string.search_field_hint,
            )
            if (source != null) sourcePicker?.bindTag(binding.searchSourceLabel, source)
            sourcePicker?.render(
                sources = viewModel.availableSources.value.orEmpty(),
                selected = source,
            )
            updateArtistAvailability()
            if (searchScreenMode == SearchScreenMode.RESULTS) startArtistSearch()
            if (searchScreenMode == SearchScreenMode.RESULTS && searchResultCategory == 1) {
                binding.root.post {
                    if (_binding != null && searchScreenMode == SearchScreenMode.RESULTS && searchResultCategory == 1 && viewModel.searchSource.value == source) {
                        val keyword = viewModel.currentSearchKeyword().ifBlank {
                            binding.searchEditText.text.toString().trim()
                        }
                        viewModel.ensurePlaylistSearch(keyword)
                    }
                }
            }
            renderSearchScreen()
        }

        viewModel.isLoading.observe(viewLifecycleOwner) { loading ->
            if (loading && searchScreenMode == SearchScreenMode.RESULTS && searchResultCategory == 1) {
                binding.root.post {
                    if (_binding != null && searchScreenMode == SearchScreenMode.RESULTS && searchResultCategory == 1) {
                        viewModel.ensurePlaylistSearch(viewModel.currentSearchKeyword())
                    }
                }
            }
            renderSearchScreen()
        }

        viewModel.isLoadingMore.observe(viewLifecycleOwner) {
            renderSearchScreen()
        }

        viewModel.searchFailed.observe(viewLifecycleOwner) {
            renderSearchScreen()
        }

        viewModel.isPlaylistLoading.observe(viewLifecycleOwner) {
            renderSearchScreen()
        }

        viewModel.isPlaylistLoadingMore.observe(viewLifecycleOwner) {
            renderSearchScreen()
        }

        viewModel.playlistSearchFailed.observe(viewLifecycleOwner) {
            renderSearchScreen()
        }
    }

    private fun selectSearchResultCategory(index: Int) {
        if (resultsPager.currentItem != index) {
            searchResultCategory = index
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
        playbackSuccessNotifier?.play(row.toSongInfo())
    }

    private fun setupSearchHistory() {
        viewModel.searchHistory.observe(viewLifecycleOwner) { historyList ->
            binding.renderSearchHistoryChips(
                historyList,
                onSearch = { keyword ->
                    setSearchKeywordText(keyword, triggerSuggestions = false)
                    performSearch(keyword)
                },
                onDelete = viewModel::deleteHistoryItem,
            )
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
        val category = if (preferPlaylistForSearch) 1 else 0
        resultsPager.setCurrentItem(category, false)
        selectSearchResultCategory(category)
    }

    private fun renderSearchScreen() {
        if (_binding == null || !::searchResultsAdapter.isInitialized || !::searchPlaylistAdapter.isInitialized) return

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
            binding.searchErrorView.showFailure(pmPageFailureKind(requireContext(), failure))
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


        chrome?.syncHeaderChrome(notifyBackdrop = true)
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
        if (_binding == null || !::artistAdapter.isInitialized) return
        val s = artistSearch.state.value
        val inResults = searchScreenMode == SearchScreenMode.RESULTS
        val currentSource = viewModel.searchSource.value?.songType
        val matching = inResults && s.source == currentSource && s.keyword == viewModel.currentSearchKeyword()
        val list = if (matching) s.page.items else emptyList()
        artistAdapter.submitList(list)
        artistDirectAdapter.submitList(if (matching) listOfNotNull(s.direct) else emptyList())
        artistResults.updatePadding(bottom = chrome?.listBottomPaddingPx ?: 0)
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
        PmImeActions.hide(binding.searchEditText, clearFocus = isTabletTopLevel)
        if (isTabletTopLevel) {
            tabletSearchImeVisible = false
            syncTabletSearchCollapseState(animate = true)
        }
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

    override fun onDestroyView() {
        chrome?.dispose()
        chrome = null
        if (::resultsPager.isInitialized) {
            resultsPager.unregisterOnPageChangeCallback(resultPageCallback)
            resultsPager.adapter = null
        }
        resultTabMotion?.dispose()
        resultTabMotion = null
        sourcePicker?.dispose()
        sourcePicker = null
        homeMiniPlayerBinder?.onDestroy()
        homeMiniPlayerBinder = null
        playbackSuccessNotifier?.cancelPending()
        playbackSuccessNotifier = null
        listOf(
            binding.searchResultsRecyclerView,
            binding.searchPlaylistRecyclerView,
            binding.suggestionsRecyclerView,
            binding.hotSearchRecyclerView,
            binding.hotRankRecyclerView,
            artistResults,
        ).forEach { list ->
            list.clearOnScrollListeners()
            list.adapter = null
        }
        _binding = null
        super.onDestroyView()
    }

    companion object {
        const val ROUTE_TAG = "global_search"
        const val ARG_TABLET_TOP_LEVEL = "arg_tablet_top_level"
        private const val ARG_NARROW_SEARCH_STATE = "arg_narrow_search_state"
        private const val EXTRA_ACTION_KEYWORD = "pm_action_keyword"
        private const val EXTRA_ACTION_SOURCE = "pm_action_source"
        private const val EXTRA_PREFER_PLAYLIST = "search_prefer_playlist"

        private const val STATE_QUERY = "search_query"
        private const val STATE_SCREEN = "search_screen"
        private const val STATE_CATEGORY = "search_category"
        private const val STATE_SOURCE = "search_source"

        fun newArguments(keyword: String?, source: String?, preferPlaylist: Boolean): Bundle = Bundle().apply {
            putString(EXTRA_ACTION_KEYWORD, keyword)
            putString(EXTRA_ACTION_SOURCE, source)
            putBoolean(EXTRA_PREFER_PLAYLIST, preferPlaylist)
        }

        internal fun argumentsForNarrowWindow(original: Bundle?, state: Bundle?): Bundle =
            (original?.let(::Bundle) ?: Bundle()).apply {
                remove(ARG_TABLET_TOP_LEVEL)
                if (state != null) putBundle(ARG_NARROW_SEARCH_STATE, state)
            }
    }
}
