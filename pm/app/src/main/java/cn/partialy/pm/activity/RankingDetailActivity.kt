package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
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
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityRankingDetailBinding
import cn.partialy.pm.databinding.ItemRankingVolSheetRowBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.ranking.RankingSource
import cn.partialy.pm.model.ranking.RankingSummaryItem
import cn.partialy.pm.model.ranking.RankingTrackItem
import cn.partialy.pm.model.ranking.RankingVolOption
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.mine.playlistSongKey
import cn.partialy.pm.ui.ranking.RankingDetailAdapter
import cn.partialy.pm.ui.ranking.RankingDetailViewModel
import cn.partialy.pm.ui.ranking.RankingFooterState
import cn.partialy.pm.ui.ranking.RankingHeroState
import cn.partialy.pm.ui.search.SearchHeaderScrollPolicy
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowBannerView
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowItem
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 多源榜单详情页（范式一：清透磨砂 + 16dp 羽化 + 大屏横屏 430dp 抽屉）。
 * 差异化能力：
 * - KG：支持往期期数 BottomSheet（严禁展示 volid: 原始字段）与分页加载更多；
 * - WY：一次性全量展示无分页；同时承接 `EXTRA_MODE = MODE_WY_NEW_SONGS` 新歌速递；
 * - QQ：支持榜单规则 BottomSheet 与分页加载更多。
 */
@AndroidEntryPoint
class RankingDetailActivity : BaseDownloadActivity() {

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private lateinit var binding: ActivityRankingDetailBinding
    private val viewModel: RankingDetailViewModel by viewModels()
    private lateinit var adapter: RankingDetailAdapter
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null
    private var searchExpandController: PmSearchExpandController? = null

    private var source: RankingSource = RankingSource.KG
    private var chartId: String = ""
    private var secondaryId: Long? = null
    private var supportsVol: Boolean = false
    private var isWyNewSongsMode: Boolean = false

    private var topChromeHeightPx: Int = 0
    private var statusBarTopPx: Int = 0
    private var scrollYPx: Int = 0
    private var searchOpen: Boolean = false
    private var currentQuery: String = ""

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRankingDetailBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)

        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)

        parseArgs()
        setupGlassAndInsets()
        setupHeaderAndSearch()
        setupRecyclerView()
        setupMiniPlayer()
        setupBackBehavior()
        observeViewModel()
        observeSongListPlaybackState(musicController, adapter)

        viewModel.initChart(
            source = source,
            chartId = chartId,
            secondaryId = secondaryId,
            title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank {
                if (isWyNewSongsMode) getString(R.string.ranking_default_wy_new_songs)
                else getString(R.string.ranking_default_title)
            },
            coverUrl = intent.getStringExtra(EXTRA_COVER_URL).orEmpty(),
            updateText = intent.getStringExtra(EXTRA_UPDATE_TEXT).orEmpty(),
            playCountText = intent.getStringExtra(EXTRA_PLAY_COUNT_TEXT).orEmpty(),
            intro = intent.getStringExtra(EXTRA_INTRO).orEmpty(),
            wyNewSongsMode = isWyNewSongsMode,
            updateCycleSec = intent.getIntExtra(EXTRA_UPDATE_CYCLE_SEC, 0),
        )
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            binding.rankingDetailGlassView.applyAppearanceFromPrefs()
            binding.rankingDetailRecyclerView.applyAppearanceFromPrefs()
            updateGlassBounds()
            syncHeaderGlass()
        }
    }

    override fun onDestroy() {
        searchExpandController?.dispose()
        searchExpandController = null
        binding.rankingDetailRecyclerView.findViewHolderForAdapterPosition(0)
            ?.itemView
            ?.findViewById<PmCoverFlowBannerView>(R.id.heroCoverFlow)
            ?.release()
        binding.rankingDetailGlassView.bindBackdropSource(null)
        super.onDestroy()
    }

    private fun parseArgs() {
        isWyNewSongsMode = intent.getStringExtra(EXTRA_MODE) == MODE_WY_NEW_SONGS
        val sourceName = intent.getStringExtra(EXTRA_SOURCE).orEmpty()
        source = if (isWyNewSongsMode) {
            RankingSource.WY
        } else {
            RankingSource.entries.firstOrNull { it.name == sourceName } ?: RankingSource.KG
        }
        chartId = intent.getStringExtra(EXTRA_CHART_ID).orEmpty()
        secondaryId = if (intent.hasExtra(EXTRA_SECONDARY_ID)) {
            intent.getLongExtra(EXTRA_SECONDARY_ID, 0L).takeIf { it != 0L }
        } else {
            null
        }
        supportsVol = source == RankingSource.KG && intent.getBooleanExtra(EXTRA_SUPPORTS_VOL, false)
    }

    private fun setupGlassAndInsets() {
        binding.rankingDetailGlassView.applyAppearanceFromPrefs()
        binding.rankingDetailGlassView.bindBackdropSource(binding.rankingDetailBackdrop)
        topChromeHeightPx = dp(48)

        val miniHeightPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val miniOverlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
        binding.root.applySystemBarsInsets { insets ->
            statusBarTopPx = insets.top
            binding.rankingDetailStatusBarSpacer.updateLayoutParams { height = statusBarTopPx }
            topChromeHeightPx = statusBarTopPx + dp(48)
            updateGlassBounds()
            syncHeaderGlass()
            updateHeroState()
            val safeBottom = insets.bottom + miniBottomBase
            binding.rankingDetailRecyclerView.updatePadding(bottom = safeBottom + miniHeightPx + dp(16))
            binding.homeMiniPlayer.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = safeBottom + miniOverlapPx
            }
        }
    }

    private fun updateGlassBounds() {
        val featherPx = ceil(binding.rankingDetailGlassView.effectiveFeatherHeightPx).toInt()
        val extraBar = if (binding.rankingDetailStickyBar.isVisible) dp(44) else 0
        val extraSearch = if (searchOpen) dp(46) else 0
        val activeHeight = topChromeHeightPx + extraBar + extraSearch
        binding.rankingDetailGlassView.activeSolidHeightPx = activeHeight.toFloat()
        val totalHeight = (activeHeight + featherPx).coerceAtLeast(1)
        if (binding.rankingDetailGlassView.layoutParams.height != totalHeight) {
            binding.rankingDetailGlassView.updateLayoutParams { height = totalHeight }
        }
    }

    private fun syncHeaderGlass() {
        val state = SearchHeaderScrollPolicy.resolveParadigmOne(
            scrollYPx = scrollYPx.toFloat(),
            density = resources.displayMetrics.density,
        )
        val lm = binding.rankingDetailRecyclerView.layoutManager as? LinearLayoutManager
        val stickyTriggerY = topChromeHeightPx + (if (searchOpen) dp(46) else 0)
        val (pastHero, headerTitleAlpha) = if (lm != null && lm.findFirstVisibleItemPosition() > 0) {
            true to 1f
        } else {
            val heroView = lm?.findViewByPosition(0)
            val heroActionBar = heroView?.findViewById<View>(R.id.heroActionBar)
            val heroTitleView = heroView?.findViewById<View>(R.id.heroTitle)
            val isPast = if (heroView != null && heroActionBar != null) {
                heroView.top + heroActionBar.top <= stickyTriggerY
            } else {
                false
            }
            val titleAlpha = if (isPast) {
                1f
            } else if (heroView != null && heroTitleView != null) {
                val titleBottomInRv = heroView.top + heroTitleView.bottom
                val startFade = stickyTriggerY + dp(48)
                ((startFade - titleBottomInRv).toFloat() / dp(48).toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            isPast to titleAlpha
        }
        binding.rankingDetailStickyBar.isVisible = pastHero && adapter.currentSongs.isNotEmpty()
        binding.rankingDetailHeaderTitle.alpha = headerTitleAlpha
        binding.rankingDetailGlassView.glassProgress = if (pastHero || searchOpen) 1f else state.glassProgress
        updateGlassBounds()
        if (binding.rankingDetailGlassView.glassProgress > 0.001f) {
            binding.rankingDetailGlassView.notifyBackdropChanged()
        }
    }

    private fun setupHeaderAndSearch() {
        searchExpandController = PmSearchExpandController(binding.rankingDetailSearchDrawer)
        binding.rankingDetailBackBtn.setOnClickListener { finish() }
        binding.rankingDetailSearchBtn.setOnClickListener { setSearchOpen(!searchOpen) }
        binding.rankingDetailCancelSearchBtn.setOnClickListener { setSearchOpen(false) }
        binding.rankingDetailClearSearchBtn.setOnClickListener {
            binding.rankingDetailSearchInput.setText("")
            showKeyboard()
        }
        binding.rankingDetailSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else {
                false
            }
        }
        binding.rankingDetailSearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                binding.rankingDetailClearSearchBtn.isVisible = q.isNotEmpty()
                if (q != currentQuery) {
                    currentQuery = q
                    renderTracks()
                }
            }
        })
        binding.stickyPlayAllBtn.setOnClickListener { playAll() }
        binding.stickyMultiSelectBtn.setOnClickListener { openMultiSelect(null) }
    }

    private fun setSearchOpen(open: Boolean) {
        if (searchOpen == open) return
        searchOpen = open
        searchExpandController?.show(open, animate = true)
        if (open) {
            binding.rankingDetailSearchInput.requestFocus()
            showKeyboard()
        } else {
            binding.rankingDetailSearchInput.setText("")
            currentQuery = ""
            hideKeyboard()
            renderTracks()
        }
        syncHeaderGlass()
    }

    private fun setupRecyclerView() {
        adapter = RankingDetailAdapter(
            onPlayAllClick = ::playAll,
            onMultiSelectClick = { openMultiSelect(null) },
            onIssuePillClick = ::showKgVolBottomSheet,
            onRulePillClick = ::showQqRuleBottomSheet,
            onBannerTrackClick = ::scrollToTrack,
            onSongClick = ::playFromSong,
            onSongLongClick = { song -> openMultiSelect(playlistSongKey(song)) },
            isSongLiked = { loveManager.isSongInLoveList(it) },
            onLoveClick = { song ->
                loveManager.toggleLikeStatus(song)
                adapter.notifySongChanged(song)
            },
            onMoreClick = ::openSongMoreMenu,
            onLoadMoreClick = { viewModel.loadMore() },
        )

        val lm = LinearLayoutManager(this)
        binding.rankingDetailRecyclerView.apply {
            layoutManager = lm
            adapter = this@RankingDetailActivity.adapter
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
                    if (dy > 0 && currentQuery.isBlank() && source != RankingSource.WY && !isWyNewSongsMode) {
                        val lastVisible = lm.findLastVisibleItemPosition()
                        if (lastVisible >= this@RankingDetailActivity.adapter.itemCount - 4) {
                            viewModel.loadMore()
                        }
                    }
                }
            })
        }
    }

    @OptIn(UnstableApi::class)
    private fun setupMiniPlayer() {
        miniPlayerBinder = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@RankingDetailActivity)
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
        binding.rankingDetailErrorView.setActions(onRetry = { viewModel.retryInitial() })

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.title.collectLatest { title ->
                        binding.rankingDetailHeaderTitle.text = title
                        updateHeroState()
                    }
                }
                launch { viewModel.coverUrl.collectLatest { updateHeroState() } }
                launch { viewModel.updateText.collectLatest { updateHeroState() } }
                launch { viewModel.playCountText.collectLatest { updateHeroState() } }
                launch { viewModel.issueText.collectLatest { updateHeroState() } }
                launch { viewModel.intro.collectLatest { updateHeroState() } }
                launch { viewModel.total.collectLatest { updateHeroState(); renderTracks() } }
                launch { viewModel.tracks.collectLatest { updateHeroState(); renderTracks() } }
                launch { viewModel.bannerResetToken.collectLatest { updateHeroState() } }
                launch { viewModel.hasMore.collectLatest { renderTracks() } }
                launch { viewModel.isLoadingMore.collectLatest { renderTracks() } }
                launch { viewModel.loadMoreError.collectLatest { renderTracks() } }
                launch {
                    viewModel.isLoading.collectLatest { loading ->
                        val empty = viewModel.tracks.value.isEmpty()
                        binding.rankingDetailLoadingView.isVisible = loading && empty
                        if (!loading) {
                            renderTracks()
                        }
                    }
                }
                launch {
                    viewModel.loadError.collectLatest { err ->
                        val empty = viewModel.tracks.value.isEmpty()
                        if (err != null && empty) {
                            binding.rankingDetailErrorView.showFailure(pmPageFailureKind(this@RankingDetailActivity, err))
                        } else {
                            binding.rankingDetailErrorView.isVisible = false
                        }
                    }
                }
                launch {
                    loveManager.loveListFlow.collect {
                        if (::adapter.isInitialized) adapter.notifyAllTracksChanged()
                    }
                }
            }
        }
    }

    private fun updateHeroState() {
        if (!::adapter.isInitialized) return
        val metaParts = buildList {
            viewModel.updateText.value.takeIf { it.isNotBlank() }?.let(::add)
            viewModel.playCountText.value.takeIf { it.isNotBlank() }?.let {
                add(getString(R.string.ranking_play_count_format, it))
            }
        }
        val total = viewModel.total.value
        val fallbackCover = viewModel.coverUrl.value.takeIf { it.isNotBlank() }
        val bannerTracks = viewModel.tracks.value.take(RankingDetailAdapter.MAX_BANNER_TRACKS)
        val bannerItems = if (bannerTracks.isNotEmpty()) {
            bannerTracks.map { item ->
                PmCoverFlowItem(
                    id = "${item.song.type.name}_${item.song.id}_${item.rank}",
                    imageModel = item.song.coverUrl.takeIf { it.isNotBlank() } ?: fallbackCover,
                    title = item.song.name,
                    contentDescription = "${item.song.name} - ${item.song.artist}",
                )
            }
        } else {
            listOf(
                PmCoverFlowItem(
                    id = "chart_fallback_cover",
                    imageModel = fallbackCover,
                    title = viewModel.title.value,
                    contentDescription = viewModel.title.value,
                ),
            )
        }
        binding.stickyCountText.text = if (total > 0) getString(R.string.ranking_total_count_format, total) else ""
        adapter.updateHero(
            RankingHeroState(
                title = viewModel.title.value,
                coverUrl = viewModel.coverUrl.value,
                metaText = metaParts.joinToString(" · "),
                totalCount = total,
                showIssuePill = supportsVol && source == RankingSource.KG,
                issueLabel = viewModel.issueText.value,
                showRulePill = source == RankingSource.QQ && viewModel.intro.value.isNotBlank(),
                topPaddingPx = topChromeHeightPx + dp(6),
                bannerItems = bannerItems,
                bannerTracks = bannerTracks,
                isCdMode = isWyNewSongsMode,
                bannerResetToken = viewModel.bannerResetToken.value,
            ),
        )
    }

    private fun scrollToTrack(target: RankingTrackItem) {
        var songIdx = adapter.currentSongs.indexOfFirst {
            it.id == target.song.id && it.type == target.song.type
        }
        if (songIdx < 0 && searchOpen) {
            setSearchOpen(false)
            songIdx = adapter.currentSongs.indexOfFirst {
                it.id == target.song.id && it.type == target.song.type
            }
        }
        if (songIdx < 0) return
        val adapterPos = songIdx + 1
        val lm = binding.rankingDetailRecyclerView.layoutManager as? LinearLayoutManager ?: return
        val topOffsetPx = topChromeHeightPx + dp(44) + (if (searchOpen) dp(46) else 0) + dp(4)
        val scroller = object : LinearSmoothScroller(this) {
            override fun getVerticalSnapPreference(): Int = SNAP_TO_START
            override fun calculateDyToMakeVisible(view: View?, snapPreference: Int): Int =
                super.calculateDyToMakeVisible(view, snapPreference) + topOffsetPx
        }
        scroller.targetPosition = adapterPos
        lm.startSmoothScroll(scroller)
        binding.rankingDetailRecyclerView.postDelayed({
            adapter.pulseHighlightSong(target.song)
        }, 280L)
    }

    private fun renderTracks() {
        if (!::adapter.isInitialized) return
        val allTracks = viewModel.tracks.value
        val q = currentQuery.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            allTracks
        } else {
            allTracks.filter { item ->
                item.song.name.lowercase().contains(q) || item.song.artist.lowercase().contains(q)
            }
        }
        val footerState = when {
            q.isNotEmpty() || source == RankingSource.WY || isWyNewSongsMode || allTracks.isEmpty() ->
                RankingFooterState.HIDDEN
            viewModel.isLoadingMore.value -> RankingFooterState.LOADING
            viewModel.loadMoreError.value != null -> RankingFooterState.ERROR
            viewModel.hasMore.value -> RankingFooterState.LOAD_MORE
            else -> RankingFooterState.DONE
        }
        adapter.submitTracks(filtered, footerState, viewModel.total.value.takeIf { it > 0 } ?: allTracks.size)

        val loading = viewModel.isLoading.value
        val hasErr = viewModel.loadError.value != null
        binding.rankingDetailEmptyView.isVisible = filtered.isEmpty() && !loading && !hasErr
        if (filtered.isEmpty() && q.isNotEmpty()) {
            binding.rankingDetailEmptyView.text = getString(R.string.ranking_search_empty)
        } else {
            binding.rankingDetailEmptyView.text = getString(R.string.ranking_track_empty)
        }
    }

    private fun playAll() {
        val playable = adapter.currentSongs.filter { it.playable }
        if (playable.isEmpty()) {
            PmMessage.warning(this, R.string.ranking_no_playable)
            return
        }
        val originId = buildOriginId()
        musicController.setPlayListLazy(
            songs = playable,
            startIndex = 0,
            sourceId = originId,
            origin = QueueOriginMetadata(originId, viewModel.title.value, viewModel.coverUrl.value),
        )
    }

    private fun playFromSong(song: SongInfo) {
        val songs = adapter.currentSongs
        val idx = songs.indexOfFirst { it.id == song.id && it.type == song.type }
        if (idx < 0) return
        val originId = buildOriginId()
        musicController.setPlayListLazy(
            songs = songs,
            startIndex = idx,
            sourceId = originId,
            origin = QueueOriginMetadata(originId, viewModel.title.value, viewModel.coverUrl.value),
        )
    }

    private fun openSongMoreMenu(song: SongInfo) {
        SongMoreMenu.show(
            this,
            song,
            SongMoreMenuDependencies(
                musicController = musicController,
                loveManager = loveManager,
                playlistCollectionManager = playlistCollectionManager,
                onDownloadClick = { startSongDownloadFlow(it) },
            ),
        )
    }

    private fun openMultiSelect(initialSelectedKey: String?) {
        val songs = adapter.currentSongs
        if (songs.isEmpty()) return
        val songType = when (source) {
            RankingSource.KG -> SongType.KG
            RankingSource.WY -> SongType.WY
            RankingSource.QQ -> SongType.QQ
        }
        OnlinePlaylistBatchActivity.start(
            context = this,
            source = songType,
            playlistId = buildOriginId(),
            title = viewModel.title.value,
            songs = songs,
            total = viewModel.total.value.takeIf { it > 0 } ?: songs.size,
            initialSelectedKey = initialSelectedKey,
            snapshotComplete = source == RankingSource.WY || !viewModel.hasMore.value,
            publicOnly = true,
        )
    }

    private fun showKgVolBottomSheet() {
        viewModel.ensureKgVolsLoaded()
        val dialog = PmBottomSheet.createAdaptiveDialog(this, cancelable = true, draggable = true)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(0, dp(10), 0, dp(20))
        }
        val handle = View(this).apply {
            setBackgroundResource(R.drawable.bg_pm_sheet_handle)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12)
            }
        }
        val titleView = TextView(this).apply {
            text = getString(R.string.ranking_issue_sheet_title)
            textSize = 16.5f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@RankingDetailActivity, R.color.mine_refreshed_text_primary))
            setPadding(dp(18), 0, dp(18), dp(10))
        }
        val recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@RankingDetailActivity)
            val maxH = (resources.displayMetrics.heightPixels * 0.52f).roundToInt()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH)
        }
        val sheetAdapter = VolSheetAdapter { option ->
            dialog.dismiss()
            viewModel.selectKgVol(option)
        }
        recycler.adapter = sheetAdapter
        root.addView(handle)
        root.addView(titleView)
        root.addView(recycler)
        dialog.setContentView(root)
        PmBottomSheet.applyAdaptiveNavigationBarInsetPadding(dialog, root)

        val job = lifecycleScope.launch {
            viewModel.kgVols.collectLatest { list ->
                sheetAdapter.submit(list, viewModel.selectedVolId.value)
            }
        }
        dialog.setOnDismissListener { job.cancel() }
        dialog.show()
    }

    private fun showQqRuleBottomSheet() {
        val ruleText = viewModel.intro.value.ifBlank { getString(R.string.ranking_rule_empty) }
        val dialog = PmBottomSheet.createAdaptiveDialog(this, cancelable = true, draggable = true)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(dp(18), dp(10), dp(18), dp(24))
        }
        val handle = View(this).apply {
            setBackgroundResource(R.drawable.bg_pm_sheet_handle)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12)
            }
        }
        val titleView = TextView(this).apply {
            text = getString(R.string.ranking_rule_sheet_title)
            textSize = 16.5f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@RankingDetailActivity, R.color.mine_refreshed_text_primary))
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(12)
            }
        }
        val bodyView = TextView(this).apply {
            text = ruleText
            textSize = 13.5f
            setLineSpacing(dp(4).toFloat(), 1f)
            setTextColor(ContextCompat.getColor(this@RankingDetailActivity, R.color.mine_refreshed_text_secondary))
        }
        scroll.addView(bodyView)
        root.addView(handle)
        root.addView(titleView)
        root.addView(scroll)
        dialog.setContentView(root)
        PmBottomSheet.applyAdaptiveNavigationBarInsetPadding(dialog, root)
        dialog.show()
    }

    private class VolSheetAdapter(
        private val onClick: (RankingVolOption) -> Unit,
    ) : RecyclerView.Adapter<VolSheetAdapter.VH>() {
        private var items: List<RankingVolOption> = emptyList()
        private var selectedVolId: Long? = null

        fun submit(next: List<RankingVolOption>, selectedId: Long?) {
            items = next
            selectedVolId = selectedId
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemRankingVolSheetRowBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.bind(items[position])
        }

        inner class VH(private val binding: ItemRankingVolSheetRowBinding) : RecyclerView.ViewHolder(binding.root) {
            fun bind(option: RankingVolOption) = with(binding) {
                val displayLabel = option.label.ifBlank { "${option.year}" }
                volLabelText.text = displayLabel
                val selected = option.volId == selectedVolId
                volCheckIcon.isVisible = selected
                volLabelText.setTypeface(Typeface.DEFAULT, if (selected) Typeface.BOLD else Typeface.NORMAL)
                root.setOnClickListener { onClick(option) }
            }
        }
    }

    private fun buildOriginId(): String =
        if (isWyNewSongsMode) "rank_wy_new_songs" else "rank_${source.name.lowercase()}_$chartId"

    private fun showKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        binding.rankingDetailSearchInput.post {
            imm.showSoftInput(binding.rankingDetailSearchInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        imm.hideSoftInputFromWindow(binding.rankingDetailSearchInput.windowToken, 0)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        const val EXTRA_MODE = "ranking.detail.mode"
        const val MODE_WY_NEW_SONGS = "wy_new_songs"
        const val EXTRA_SOURCE = "ranking.detail.source"
        const val EXTRA_CHART_ID = "ranking.detail.chart_id"
        const val EXTRA_SECONDARY_ID = "ranking.detail.secondary_id"
        const val EXTRA_TITLE = "ranking.detail.title"
        const val EXTRA_COVER_URL = "ranking.detail.cover_url"
        const val EXTRA_UPDATE_TEXT = "ranking.detail.update_text"
        const val EXTRA_PLAY_COUNT_TEXT = "ranking.detail.play_count_text"
        const val EXTRA_INTRO = "ranking.detail.intro"
        const val EXTRA_SUPPORTS_VOL = "ranking.detail.supports_vol"
        const val EXTRA_UPDATE_CYCLE_SEC = "ranking.detail.update_cycle_sec"

        fun start(context: Context, item: RankingSummaryItem) {
            val intent = Intent(context, RankingDetailActivity::class.java).apply {
                putExtra(EXTRA_SOURCE, item.source.name)
                putExtra(EXTRA_CHART_ID, item.id)
                item.secondaryId?.let { putExtra(EXTRA_SECONDARY_ID, it) }
                putExtra(EXTRA_TITLE, item.name)
                putExtra(EXTRA_COVER_URL, item.coverUrl.ifBlank { item.cardCoverUrl })
                putExtra(EXTRA_UPDATE_TEXT, item.updateText)
                putExtra(EXTRA_PLAY_COUNT_TEXT, item.playCountText)
                putExtra(EXTRA_INTRO, item.intro)
                putExtra(EXTRA_SUPPORTS_VOL, item.supportsVol)
                putExtra(EXTRA_UPDATE_CYCLE_SEC, item.updateCycleSec)
            }
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = true)
        }

        fun startWyNewSongs(context: Context) {
            val intent = Intent(context, RankingDetailActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_WY_NEW_SONGS)
                putExtra(EXTRA_SOURCE, RankingSource.WY.name)
                putExtra(EXTRA_TITLE, context.getString(R.string.ranking_default_wy_new_songs))
            }
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = true)
        }
    }
}
