package cn.partialy.pm.activity

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityArtistProfileBinding
import cn.partialy.pm.databinding.LayoutArtistPagerPageBinding
import cn.partialy.pm.model.*
import cn.partialy.pm.network.artist.ArtistRepository
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.ui.artist.*
import cn.partialy.pm.ui.dialog.ArtistPickerBottomSheet
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.mine.playlistSongKey
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import cn.partialy.pm.ui.widget.PmRetainedViewPagerAdapter
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenu
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.utils.artist.FavoriteArtistManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import coil.load
import com.google.android.material.appbar.AppBarLayout
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.ceil

@AndroidEntryPoint
internal class ArtistProfileActivity : BaseDownloadActivity() {

    @Inject lateinit var repository: ArtistRepository
    @Inject lateinit var favorites: FavoriteArtistManager
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager

    private val viewModel: ArtistProfileViewModel by viewModels()
    private lateinit var binding: ActivityArtistProfileBinding
    private lateinit var queue: ArtistQueueCoordinator
    private lateinit var searchExpand: PmSearchExpandController
    private lateinit var animatedTabs: PmAnimatedTextTabs

    private lateinit var songsPage: LayoutArtistPagerPageBinding
    private lateinit var albumsPage: LayoutArtistPagerPageBinding
    private lateinit var bioPage: LayoutArtistPagerPageBinding
    private lateinit var pagerPages: List<LayoutArtistPagerPageBinding>

    private lateinit var songsHeaderAdapter: ArtistSongsHeaderAdapter
    private lateinit var songsAdapter: ArtistSongAdapter
    private lateinit var songsFooterAdapter: ArtistListFooterAdapter
    private lateinit var albumsAdapter: ArtistAlbumAdapter
    private lateinit var albumsFooterAdapter: ArtistListFooterAdapter
    private lateinit var biographyAdapter: ArtistBiographyAdapter

    private var miniPlayerBinder: HomeMiniPlayerBinder? = null
    private var sourcePopup: PmAnchoredPopupHandle? = null
    private var pageChangeCallback: ViewPager2.OnPageChangeCallback? = null

    private var statusBarTopPx = 0
    private var topChromeHeightPx = 0
    private var stickyTabsHeightPx = 0
    private var listBottomPaddingPx = 0
    private var currentVerticalOffset = 0
    private var miniHeaderShown = false
    private var stickyMerged = false
    private var sourceScrolledStyle = false
    private var searchOpen = false
    private var query = ""

    private var lastArtistKey: ArtistKey? = null
    private var lastLoadedAvatar: String? = null
    private var reportedSongsError: Throwable? = null
    private var reportedAlbumsError: Throwable? = null

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityArtistProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !dark, lightNavigationBarIcons = !dark)

        val args = savedInstanceState ?: intent.extras ?: run { finish(); return }
        val source = runCatching { SongType.valueOf(args.getString(EXTRA_SOURCE).orEmpty()) }.getOrNull()
        val ref = source?.let {
            ArtistRef.create(it, args.getString(EXTRA_ARTIST_ID), args.getString(EXTRA_ARTIST_NAME), args.getString(EXTRA_AVATAR))
        } ?: run { finish(); return }

        queue = ArtistQueueCoordinator(
            scope = lifecycleScope,
            music = musicController,
            roomActive = { baseListenTogetherManager.state.value.enabled },
            onMessage = { PmMessage.info(this, it) },
        )

        setupGlassAndInsets()
        setupTopBarAndHero()
        setupTabsAndPager()
        setupInlineSearch()

        miniPlayerBinder = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@ArtistProfileActivity)
        }

        val initialTab = runCatching { ArtistTab.valueOf(args.getString(EXTRA_TAB).orEmpty()) }.getOrDefault(ArtistTab.SONGS)
        val initialSort = runCatching { ArtistSongSort.valueOf(args.getString(EXTRA_SORT).orEmpty()) }.getOrDefault(ArtistSongSort.HOT)
        val initialRole = runCatching { ArtistRole.valueOf(args.getString(EXTRA_ROLE).orEmpty()) }.getOrDefault(ArtistRole.SING)
        viewModel.start(ref, initialTab, role = initialRole, sort = initialSort)

        lifecycleScope.launch { viewModel.state.collect(::render) }
        lifecycleScope.launch { viewModel.events.collect { PmMessage.info(this@ArtistProfileActivity, it) } }
        lifecycleScope.launch { favorites.favorites.collect { renderFavorite() } }
        lifecycleScope.launch { loveManager.loveListFlow.collect { songsAdapter.notifyDataSetChanged() } }
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            binding.headerGlassView.applyAppearanceFromPrefs()
            updateGlassBounds()
            syncHeaderChrome(notifyBackdrop = true)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val state = viewModel.state.value
        state.ref?.let { putRef(outState, it) }
        outState.putString(EXTRA_TAB, state.tab.name)
        outState.putString(EXTRA_SORT, state.sort.name)
        outState.putString(EXTRA_ROLE, state.role.name)
    }

    override fun onDestroy() {
        queue.cancel()
        sourcePopup?.dismissImmediate()
        sourcePopup = null
        pageChangeCallback?.let { if (::binding.isInitialized) binding.artistViewPager.unregisterOnPageChangeCallback(it) }
        pageChangeCallback = null
        if (::animatedTabs.isInitialized) animatedTabs.dispose()
        if (::searchExpand.isInitialized) searchExpand.dispose()
        if (::binding.isInitialized) binding.headerGlassView.bindBackdropSource(null)
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        super.onDestroy()
    }

    private fun setupGlassAndInsets() {
        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.headerGlassView.bindBackdropSource(binding.backdropContainer)

        binding.artistAppBar.addOnOffsetChangedListener(AppBarLayout.OnOffsetChangedListener { _, verticalOffset ->
            currentVerticalOffset = verticalOffset
            syncHeaderChrome(notifyBackdrop = true)
        })
        binding.artistAppBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            syncHeaderChrome(notifyBackdrop = true)
        }
        stickyTabsHeightPx = dp(44)
        binding.stickyTabsShell.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val h = (bottom - top).coerceAtLeast(0)
            if (h > 0 && h != stickyTabsHeightPx) {
                stickyTabsHeightPx = h
                applyPageTopPaddings()
                updateGlassBounds()
                syncHeaderChrome(notifyBackdrop = true)
            }
        }

        val miniHeightPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val miniOverlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
        binding.artistProfileRoot.applySystemBarsInsets { insets ->
            statusBarTopPx = insets.top
            topChromeHeightPx = statusBarTopPx + dp(52)
            binding.statusBarSpacer.updateLayoutParams { height = statusBarTopPx }
            binding.artistCollapsingHeader.minimumHeight = topChromeHeightPx
            binding.artistHero.updatePadding(top = topChromeHeightPx + dp(8))
            binding.homeMiniPlayer.root.updateLayoutParams<FrameLayout.LayoutParams> {
                bottomMargin = insets.bottom + miniBottomBase + miniOverlapPx
            }
            listBottomPaddingPx = insets.bottom + miniHeightPx + miniBottomBase + dp(20)
            applyPageBottomPaddings()
            updateGlassBounds()
            syncHeaderChrome(notifyBackdrop = true)
        }
    }

    private fun setupTopBarAndHero() {
        binding.backButton.setOnClickListener { if (!closeSearch()) finish() }
        binding.navMiniArtist.setOnClickListener {
            binding.artistAppBar.setExpanded(true, true)
            currentPageRecycler().smoothScrollToPosition(0)
        }
        AnchoredPressHelper.attach(binding.sourceSelectCard, pressedScale = 0.95f, pressedAlpha = 0.88f)
        binding.sourceSelectCard.setOnClickListener { showSourceSelector() }
        binding.moreButton.setOnClickListener { showMoreMenu() }
        AnchoredPressHelper.attach(binding.heroPlay, pressedScale = 0.97f, pressedAlpha = 0.9f)
        binding.heroPlay.setOnClickListener { playRole(hero = true, selected = null) }
        AnchoredPressHelper.attach(binding.heroFavorite, pressedScale = 0.96f, pressedAlpha = 0.88f)
        binding.heroFavorite.setOnClickListener { toggleFavorite() }
    }

    private fun setupTabsAndPager() {
        songsPage = LayoutArtistPagerPageBinding.inflate(layoutInflater)
        albumsPage = LayoutArtistPagerPageBinding.inflate(layoutInflater)
        bioPage = LayoutArtistPagerPageBinding.inflate(layoutInflater)
        pagerPages = listOf(songsPage, albumsPage, bioPage)

        songsHeaderAdapter = ArtistSongsHeaderAdapter(
            onPlayAll = { playRole(hero = false, selected = null) },
            onSortSelected = { sort -> viewModel.selectSongs(viewModel.state.value.role, sort) },
            onRoleSelected = { role -> viewModel.selectSongs(role, viewModel.state.value.sort) },
        )
        songsAdapter = ArtistSongAdapter(
            onSongClick = { song -> playRole(hero = false, selected = song) },
            isSongLiked = { loveManager.isSongInLoveList(it) },
            onLoveClick = { song ->
                loveManager.toggleLikeStatus(song)
                songsAdapter.notifySongChanged(song)
            },
            onDownloadClick = ::onDownloadClick,
            onMoreClick = { song ->
                SongMoreMenu.show(
                    this,
                    song,
                    SongMoreMenuDependencies(musicController, loveManager, playlistCollectionManager, ::onDownloadClick),
                )
            },
            onSongLongClick = { song -> openBatch(song) },
        )
        observeSongListPlaybackState(musicController, songsAdapter)
        songsFooterAdapter = ArtistListFooterAdapter { viewModel.next(ArtistTab.SONGS) }

        songsPage.pageRecycler.apply {
            layoutManager = LinearLayoutManager(this@ArtistProfileActivity)
            adapter = ConcatAdapter(songsHeaderAdapter, songsAdapter, songsFooterAdapter)
            itemAnimator = null
            addOnScrollListener(createPageScrollListener(ArtistTab.SONGS))
        }
        songsPage.pageRefresh.setOnRefreshListener { viewModel.refresh(ArtistTab.SONGS) }
        songsPage.pageRefresh.setOnChildScrollUpCallback { _, _ ->
            currentVerticalOffset < 0 || songsPage.pageRecycler.canScrollVertically(-1)
        }

        albumsAdapter = ArtistAlbumAdapter { album -> ArtistAlbumDetailActivity.start(this, album) }
        albumsFooterAdapter = ArtistListFooterAdapter { viewModel.next(ArtistTab.ALBUMS) }
        val albumGridManager = GridLayoutManager(this, 2).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int =
                    if (position >= albumsAdapter.itemCount) 2 else 1
            }
        }
        albumsPage.pageRecycler.apply {
            layoutManager = albumGridManager
            adapter = ConcatAdapter(albumsAdapter, albumsFooterAdapter)
            itemAnimator = null
            updatePadding(left = dp(10), right = dp(10))
            addOnScrollListener(createPageScrollListener(ArtistTab.ALBUMS))
        }
        albumsPage.pageRefresh.setOnRefreshListener { viewModel.refresh(ArtistTab.ALBUMS) }
        albumsPage.pageRefresh.setOnChildScrollUpCallback { _, _ ->
            currentVerticalOffset < 0 || albumsPage.pageRecycler.canScrollVertically(-1)
        }

        biographyAdapter = ArtistBiographyAdapter { ref -> start(this, ref) }
        bioPage.pageRecycler.apply {
            layoutManager = LinearLayoutManager(this@ArtistProfileActivity)
            adapter = biographyAdapter
            itemAnimator = null
            addOnScrollListener(createPageScrollListener(ArtistTab.BIOGRAPHY))
        }
        bioPage.pageRefresh.setOnRefreshListener { viewModel.refresh(ArtistTab.BIOGRAPHY) }
        bioPage.pageRefresh.setOnChildScrollUpCallback { _, _ ->
            currentVerticalOffset < 0 || bioPage.pageRecycler.canScrollVertically(-1)
        }

        val indicator = (ContextCompat.getDrawable(this, R.drawable.bg_search_tab_indicator)?.mutate() as? GradientDrawable)
            ?: GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(getColor(R.color.search_brand))
                cornerRadius = dp(3).toFloat()
            }
        animatedTabs = PmAnimatedTextTabs(
            strip = binding.artistTabStrip,
            items = listOf(binding.tabSongsContainer, binding.tabAlbumsContainer, binding.tabBioContainer),
            labels = listOf(binding.tabSongsLabel, binding.tabAlbumsLabel, binding.tabBioLabel),
            selectedColor = getColor(R.color.search_text_primary),
            normalColor = getColor(R.color.search_text_tertiary),
            normalScale = 15f / 16.5f,
            indicatorWidth = dp(20),
            indicatorHeight = dp(3),
            indicatorBottom = dp(2),
            indicator = indicator,
            updateWeight = true,
        )

        binding.artistViewPager.adapter = PmRetainedViewPagerAdapter(pagerPages.map { it.root })
        binding.artistViewPager.offscreenPageLimit = 2
        pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
                animatedTabs.setProgress(position + positionOffset)
            }

            override fun onPageSelected(position: Int) {
                val tab = ArtistTab.entries[position]
                applyTabChrome(tab)
                if (viewModel.state.value.tab != tab) {
                    viewModel.selectTab(tab)
                }
            }
        }
        pageChangeCallback?.let(binding.artistViewPager::registerOnPageChangeCallback)

        binding.tabSongsContainer.setOnClickListener { binding.artistViewPager.setCurrentItem(0, true) }
        binding.tabAlbumsContainer.setOnClickListener { binding.artistViewPager.setCurrentItem(1, true) }
        binding.tabBioContainer.setOnClickListener { binding.artistViewPager.setCurrentItem(2, true) }
        binding.btnBatchManage.setOnClickListener { openBatch(null) }
        applyPageTopPaddings()
    }

    private fun setupInlineSearch() {
        searchExpand = PmSearchExpandController(binding.inlineSearchWrap)
        binding.btnInlineSearch.setOnClickListener {
            if (searchOpen) closeSearch() else openSearch()
        }
        binding.inlineSearchCollapse.setOnClickListener { closeSearch() }
        binding.inlineSearchClear.setOnClickListener {
            binding.inlineSearchInput.text.clear()
        }
        binding.inlineSearchInput.doAfterTextChanged { editable ->
            val next = editable?.toString()?.trim().orEmpty()
            binding.inlineSearchClear.isVisible = !editable.isNullOrEmpty()
            if (query != next) {
                query = next
                render(viewModel.state.value)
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
    }

    private fun createPageScrollListener(tab: ArtistTab) = object : RecyclerView.OnScrollListener() {
        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
            if (binding.headerGlassView.glassProgress > 0.001f) {
                binding.headerGlassView.notifyBackdropChanged()
            }
            if (dy > 0 && query.isEmpty() && tab != ArtistTab.BIOGRAPHY && !recyclerView.canScrollVertically(1)) {
                val section = if (tab == ArtistTab.SONGS) viewModel.state.value.songs else viewModel.state.value.albums
                if (section.error == null) viewModel.next(tab)
            }
        }
    }

    private fun render(state: ArtistProfileState) {
        val ref = state.ref ?: return
        if (lastArtistKey != ref.key) {
            lastArtistKey = ref.key
            reportedSongsError = null
            reportedAlbumsError = null
            closeSearch()
            binding.artistAppBar.setExpanded(true, false)
            pagerPages.forEach { (it.pageRecycler.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0, 0) }
        }

        // Hero & Top bar
        binding.artistName.text = ref.name
        binding.navMiniName.text = ref.name
        SongSourceTagBinder.bind(binding.artistSourceTag, ref.key.source)
        SongSourceTagBinder.bind(binding.sourceSelectTag, ref.key.source)
        binding.sourceSelectCard.alpha = if (state.switching) 0.5f else 1f
        binding.sourceSelectCard.isClickable = !state.switching

        val stats = state.detail?.summary?.stats ?: ArtistStats(songCount = state.songs.total, albumCount = state.albums.total)
        val statsText = stats.label()
        binding.artistStats.text = statsText
        binding.artistStats.isVisible = statsText.isNotBlank()

        val avatarUrl = (ref.avatarUrl ?: state.detail?.coverUrl)?.replace("{size}", "480")
        if (lastLoadedAvatar != avatarUrl) {
            lastLoadedAvatar = avatarUrl
            binding.artistAvatar.load(avatarUrl) {
                placeholder(R.drawable.default_music_cover)
                error(R.drawable.default_music_cover)
            }
            binding.navMiniAvatar.load(avatarUrl) {
                placeholder(R.drawable.default_music_cover)
                error(R.drawable.default_music_cover)
            }
        }

        val canPlay = MusicSourceRuntime.can(ref.key.source, MusicCapability.PLAY)
        binding.heroPlay.isEnabled = canPlay
        binding.heroPlay.alpha = if (canPlay) 1f else 0.45f
        renderFavorite()

        // Tab counts & active tab sync
        val songTotal = stats.songCount ?: state.songs.total
        val albumTotal = stats.albumCount ?: state.albums.total
        binding.tabSongsCount.text = songTotal?.takeIf { it > 0 }?.let(::formatArtistCount).orEmpty()
        binding.tabSongsCount.isVisible = songTotal != null && songTotal > 0
        binding.tabAlbumsCount.text = albumTotal?.takeIf { it > 0 }?.let(::formatArtistCount).orEmpty()
        binding.tabAlbumsCount.isVisible = albumTotal != null && albumTotal > 0

        if (binding.artistViewPager.currentItem != state.tab.ordinal) {
            binding.artistViewPager.setCurrentItem(state.tab.ordinal, false)
            animatedTabs.setProgress(state.tab.ordinal.toFloat())
        }
        applyTabChrome(state.tab)

        // Page 0: Songs
        val visibleSongs = filterSongs(state.songs.items)
        val headerCount = when {
            query.isNotEmpty() -> "(${visibleSongs.size} 首)"
            state.songs.total != null -> "(${formatArtistCount(state.songs.total)} 首)"
            visibleSongs.isNotEmpty() -> "(${visibleSongs.size} 首)"
            else -> ""
        }
        songsHeaderAdapter.submit(
            ArtistSongsHeaderState(
                countText = headerCount,
                playEnabled = canPlay && state.songs.items.isNotEmpty(),
                sort = state.sort,
                roles = state.roles,
                selectedRole = state.role,
            ),
        )
        val songsFooterState = resolveFooterState(state.songs, visibleSongs.size)
        songsAdapter.submitList(visibleSongs) {
            songsFooterAdapter.submit(songsFooterState)
        }
        binding.btnBatchManage.isEnabled = visibleSongs.isNotEmpty()
        binding.btnBatchManage.alpha = if (visibleSongs.isNotEmpty()) 1f else 0.4f
        renderPageState(
            page = songsPage,
            loading = state.songs.loading,
            empty = visibleSongs.isEmpty(),
            error = state.songs.error,
            emptyLabel = "暂无歌曲",
            onRetry = { viewModel.refresh(ArtistTab.SONGS) },
            reportedError = reportedSongsError,
            onReportError = { reportedSongsError = it },
        )

        // Page 1: Albums
        val visibleAlbums = state.albums.items.filter { query.isBlank() || it.title.contains(query, ignoreCase = true) }
        val wasAlbumsEmpty = albumsAdapter.currentList.isEmpty()
        val albumsFooterState = resolveFooterState(state.albums, visibleAlbums.size)
        albumsAdapter.submitList(visibleAlbums) {
            albumsFooterAdapter.submit(albumsFooterState)
            if (wasAlbumsEmpty && visibleAlbums.isNotEmpty()) {
                (albumsPage.pageRecycler.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0, 0)
            }
        }
        renderPageState(
            page = albumsPage,
            loading = state.albums.loading,
            empty = visibleAlbums.isEmpty(),
            error = state.albums.error,
            emptyLabel = "暂无专辑",
            onRetry = { viewModel.refresh(ArtistTab.ALBUMS) },
            reportedError = reportedAlbumsError,
            onReportError = { reportedAlbumsError = it },
        )

        // Page 2: Biography
        biographyAdapter.submit(state.biography)
        renderPageState(
            page = bioPage,
            loading = state.biographyLoading,
            empty = state.biography == null,
            error = state.biographyError,
            emptyLabel = "暂无百科",
            onRetry = { viewModel.refresh(ArtistTab.BIOGRAPHY) },
            reportedError = null,
            onReportError = {},
        )
    }

    private fun resolveFooterState(section: ArtistSection<*>, visibleCount: Int): ArtistFooterState = when {
        visibleCount == 0 || query.isNotEmpty() -> ArtistFooterState.HIDDEN
        section.loading -> ArtistFooterState.LOADING
        section.error != null -> ArtistFooterState.RETRY
        section.initialized && section.nextKey == null -> ArtistFooterState.END
        else -> ArtistFooterState.HIDDEN
    }

    private fun renderPageState(
        page: LayoutArtistPagerPageBinding,
        loading: Boolean,
        empty: Boolean,
        error: Throwable?,
        emptyLabel: String,
        onRetry: () -> Unit,
        reportedError: Throwable?,
        onReportError: (Throwable?) -> Unit,
    ) {
        page.pageLoading.isVisible = loading && empty
        page.pageState.isVisible = empty && !loading
        val failureKind = error?.let { pmPageFailureKind(this, it) }
        page.pageState.stateKind = when {
            failureKind != null -> failureKind
            query.isNotEmpty() -> PmStateKind.SEARCH_EMPTY
            else -> PmStateKind.LIST_EMPTY
        }
        page.pageState.text = when {
            failureKind == PmStateKind.NETWORK -> "网络连接失败，点击重试"
            error != null -> "加载失败，点击重试"
            query.isNotEmpty() -> "没有匹配结果"
            else -> emptyLabel
        }
        page.pageState.setOnClickListener(if (error != null) View.OnClickListener { onRetry() } else null)
        if (!empty && error != null && reportedError !== error) {
            onReportError(error)
            PmMessage.info(this, if (failureKind == PmStateKind.NETWORK) "网络连接失败" else "加载失败")
        } else if (error == null) {
            onReportError(null)
        }
        if (!loading) page.pageRefresh.isRefreshing = false
    }

    private fun applyTabChrome(tab: ArtistTab) {
        val secondary = getColor(R.color.search_text_secondary)
        val tertiary = getColor(R.color.search_text_tertiary)
        binding.tabSongsCount.setTextColor(if (tab == ArtistTab.SONGS) secondary else tertiary)
        binding.tabAlbumsCount.setTextColor(if (tab == ArtistTab.ALBUMS) secondary else tertiary)
        binding.tabsTools.isVisible = tab != ArtistTab.BIOGRAPHY
        binding.btnBatchManage.isVisible = tab == ArtistTab.SONGS
        binding.inlineSearchInput.hint = if (tab == ArtistTab.ALBUMS) "搜索专辑" else "搜索歌曲"
        if (tab == ArtistTab.BIOGRAPHY && searchOpen) closeSearch()
    }

    private fun renderFavorite() {
        val ref = viewModel.state.value.ref ?: return
        val fav = favorites.isFavorited(ref.key)
        binding.heroFavorite.setBackgroundResource(if (fav) R.drawable.bg_artist_fav_active else R.drawable.bg_artist_fav_normal)
        binding.heroFavoriteIcon.setImageResource(if (fav) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24)
        val tint = getColor(if (fav) R.color.mine_card_rose_accent else R.color.search_text_primary)
        binding.heroFavoriteIcon.setColorFilter(tint)
        binding.heroFavoriteText.setTextColor(tint)
        binding.heroFavoriteText.text = if (fav) "已收藏" else "收藏"
    }

    private fun toggleFavorite() {
        val ref = viewModel.state.value.ref ?: return
        lifecycleScope.launch {
            try {
                favorites.toggle(ref)?.let { added ->
                    PmMessage.success(this@ArtistProfileActivity, if (added) "已收藏歌手" else "已取消收藏")
                }
            } catch (_: Exception) {
                PmMessage.error(this@ArtistProfileActivity, "收藏操作失败")
            }
        }
    }

    private fun showSourceSelector() {
        val current = viewModel.state.value.ref ?: return
        val options = listOf(SongType.KG, SongType.WY, SongType.QQ).map { src ->
            val cdName = when (src) {
                SongType.QQ -> getString(R.string.search_source_qq_name)
                else -> src.name
            }
            PmAnchoredSelectOption(
                value = src,
                label = null,
                bindLeadingTag = { tag -> SongSourceTagBinder.bind(tag, src) },
                contentDescription = getString(R.string.search_source_option_cd, cdName),
                enabled = repository.available(src),
            )
        }
        sourcePopup = PmAnchoredSelect.show(
            anchor = binding.sourceSelectCard,
            options = options,
            selectedValue = current.key.source,
            arrowView = binding.sourceSelectArrow,
            minWidthDp = 82,
            maxWidthDp = 128,
            horizontalAlign = PmAnchoredHorizontalAlign.END,
            topOffsetDp = 36,
            onSelected = { target -> viewModel.switchSource(target) },
        )
    }

    private fun showMoreMenu() {
        val state = viewModel.state.value
        val ref = state.ref ?: return
        val isFav = favorites.isFavorited(ref.key)
        val items = buildList {
            add(
                PmAnchoredMenuItem(
                    title = if (isFav) "取消收藏" else "收藏歌手",
                    iconRes = if (isFav) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24,
                    onClick = { toggleFavorite() },
                ),
            )
            if (state.candidates.size > 1) {
                add(
                    PmAnchoredMenuItem(
                        title = "切换同名歌手",
                        iconRes = R.drawable.ic_shuffle_24,
                        onClick = {
                            ArtistPickerBottomSheet.showSummaries(
                                activity = this@ArtistProfileActivity,
                                title = "切换同名歌手",
                                candidates = state.candidates,
                                currentKey = ref.key,
                                selected = viewModel::switchCandidate,
                            )
                        },
                    ),
                )
            }
            add(
                PmAnchoredMenuItem(
                    title = "复制歌手名",
                    iconRes = R.drawable.ic_copy_24,
                    onClick = { copyArtistName(ref.name) },
                ),
            )
            add(
                PmAnchoredMenuItem(
                    title = "搜索全部",
                    iconRes = R.drawable.ic_search_24,
                    onClick = { SearchActivity.start(this@ArtistProfileActivity, keyword = ref.name, source = ref.key.source.name) },
                ),
            )
            add(
                PmAnchoredMenuItem(
                    title = "刷新",
                    iconRes = R.drawable.ic_refresh_24,
                    onClick = { viewModel.refresh() },
                ),
            )
        }
        PmAnchoredMenu.show(binding.moreButton, items)
    }

    private fun copyArtistName(name: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("artist_name", name))
        PmMessage.success(this, "已复制「$name」")
    }

    private fun openSearch() {
        searchOpen = true
        binding.btnInlineSearch.setColorFilter(getColor(R.color.search_brand))
        searchExpand.show(true, true)
        binding.inlineSearchInput.requestFocus()
        binding.inlineSearchInput.post {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(binding.inlineSearchInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun closeSearch(): Boolean {
        if (!searchOpen) return false
        searchOpen = false
        binding.btnInlineSearch.setColorFilter(getColor(R.color.search_text_secondary))
        binding.inlineSearchInput.text.clear()
        binding.inlineSearchInput.clearFocus()
        hideKeyboard()
        searchExpand.show(false, true)
        return true
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.inlineSearchInput.windowToken, 0)
    }

    private fun openBatch(selected: SongInfo?) {
        val ref = viewModel.state.value.ref ?: return
        val songs = filterSongs(viewModel.state.value.songs.items)
        if (songs.isEmpty()) return
        ArtistSongBatchActivity.start(
            context = this,
            title = ref.name,
            songs = songs,
            initialSelectedKey = selected?.let(::playlistSongKey),
        )
    }

    private fun filterSongs(items: List<SongInfo>): List<SongInfo> =
        if (query.isBlank()) items
        else items.filter {
            it.name.contains(query, ignoreCase = true) ||
                it.artist.contains(query, ignoreCase = true) ||
                it.album.orEmpty().contains(query, ignoreCase = true)
        }

    private fun playRole(hero: Boolean, selected: SongInfo?) {
        val state = viewModel.state.value
        val ref = state.ref ?: return
        val role = if (hero) ArtistRole.SING else state.role
        val sort = if (hero) ArtistSongSort.HOT else state.sort
        val section = if (state.role == role && state.sort == sort) state.songs else ArtistSection()
        queue.play(
            source = ref.key.source,
            queueId = "artist:${ref.key.source}:${ref.key.artistId}:${role.name}:${sort.name}",
            title = ref.name,
            loaded = section.items,
            nextKey = section.nextKey,
            initialized = section.initialized,
            selected = selected,
        ) { cursor -> repository.songs(ref.key, role, sort, cursor) }
    }

    private fun updateGlassBounds() {
        val maxH = topChromeHeightPx + stickyTabsHeightPx + ceil(binding.headerGlassView.effectiveFeatherHeightPx).toInt()
        if (binding.headerGlassView.layoutParams.height != maxH) {
            binding.headerGlassView.updateLayoutParams { height = maxH }
        }
    }

    private fun applyPageTopPaddings() {
        if (!::pagerPages.isInitialized) return
        val safeTop = stickyTabsHeightPx.coerceAtLeast(0)
        pagerPages.forEachIndexed { index, page ->
            val wasAtTop = page.pageRecycler.computeVerticalScrollOffset() <= 0 ||
                !page.pageRecycler.canScrollVertically(-1)
            page.pageRecycler.updatePadding(top = safeTop)
            val stateExtra = if (index == 0) dp(76) else dp(44)
            page.pageLoading.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = safeTop + stateExtra }
            page.pageState.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = safeTop + stateExtra }
            page.pageRefresh.setProgressViewOffset(false, safeTop, safeTop + dp(56))
            if (wasAtTop) {
                page.pageRecycler.post {
                    (page.pageRecycler.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0, 0)
                }
            }
        }
    }

    private fun applyPageBottomPaddings() {
        if (!::pagerPages.isInitialized) return
        pagerPages.forEach { it.pageRecycler.updatePadding(bottom = listBottomPaddingPx) }
    }

    private fun currentPageRecycler(): RecyclerView =
        pagerPages[binding.artistViewPager.currentItem.coerceIn(pagerPages.indices)].pageRecycler

    private fun syncHeaderChrome(notifyBackdrop: Boolean) {
        val scrolledPx = (-currentVerticalOffset).coerceAtLeast(0).toFloat()
        val glassProgress = ((scrolledPx - dp(4)) / dp(28).coerceAtLeast(1)).coerceIn(0f, 1f)
        val appBarBottom = binding.artistAppBar.height + currentVerticalOffset
        val clampedStickyY = appBarBottom.toFloat().coerceAtLeast(topChromeHeightPx.toFloat())
        val totalScrollRange = binding.artistAppBar.totalScrollRange
        val merged = totalScrollRange > 0 && (clampedStickyY - topChromeHeightPx) <= 2f && glassProgress >= 0.94f

        binding.stickyTabsShell.translationY = clampedStickyY
        binding.headerGlassView.activeSolidHeightPx =
            if (merged) (topChromeHeightPx + stickyTabsHeightPx).toFloat() else topChromeHeightPx.toFloat()
        binding.headerGlassView.glassProgress = glassProgress

        if (stickyMerged != merged) {
            stickyMerged = merged
            binding.inlineSearchBox.setBackgroundResource(
                if (merged) R.drawable.bg_pm_search_inline_stuck else R.drawable.bg_pm_search_inline,
            )
        }
        val scrolledPill = glassProgress > 0.35f
        if (sourceScrolledStyle != scrolledPill) {
            sourceScrolledStyle = scrolledPill
            binding.sourceSelectCard.setCardBackgroundColor(
                getColor(if (scrolledPill) R.color.search_field_bg_scrolled else R.color.search_field_bg),
            )
            binding.sourceSelectCard.strokeColor =
                getColor(if (scrolledPill) R.color.search_field_stroke_scrolled else R.color.search_field_stroke)
        }

        val heroTrigger = (binding.artistHero.height - topChromeHeightPx).coerceAtLeast(dp(72))
        val showMini = scrolledPx >= heroTrigger * 0.62f
        if (miniHeaderShown != showMini) {
            miniHeaderShown = showMini
            binding.navMiniArtist.isClickable = showMini
            binding.navMiniArtist.isFocusable = showMini
            binding.navMiniArtist.animate().cancel()
            binding.navMiniArtist.animate()
                .alpha(if (showMini) 1f else 0f)
                .translationY(if (showMini) 0f else dp(6).toFloat())
                .setDuration(180L)
                .start()
        }

        if (notifyBackdrop && glassProgress > 0.001f) {
            binding.headerGlassView.notifyBackdropChanged()
        }
    }

    companion object {
        private const val EXTRA_SOURCE = "source"
        private const val EXTRA_ARTIST_ID = "artistId"
        private const val EXTRA_ARTIST_NAME = "artistName"
        private const val EXTRA_AVATAR = "avatar"
        private const val EXTRA_TAB = "tab"
        private const val EXTRA_SORT = "sort"
        private const val EXTRA_ROLE = "role"

        private fun putRef(bundle: Bundle, ref: ArtistRef) {
            bundle.putString(EXTRA_SOURCE, ref.key.source.name)
            bundle.putString(EXTRA_ARTIST_ID, ref.key.artistId)
            bundle.putString(EXTRA_ARTIST_NAME, ref.name)
            bundle.putString(EXTRA_AVATAR, ref.avatarUrl)
        }

        fun start(context: Context, ref: ArtistRef) {
            val extras = Bundle().apply { putRef(this, ref) }
            AppActivityTransitions.startMiniPlayerPage(context, Intent(context, ArtistProfileActivity::class.java).putExtras(extras))
        }
    }
}
