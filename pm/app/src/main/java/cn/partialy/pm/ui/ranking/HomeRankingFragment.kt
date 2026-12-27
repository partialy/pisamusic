package cn.partialy.pm.ui.ranking

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.ArtistAlbumDetailActivity
import cn.partialy.pm.activity.ArtistProfileActivity
import cn.partialy.pm.activity.RankingDetailActivity
import cn.partialy.pm.activity.RankingNewAlbumsActivity
import cn.partialy.pm.databinding.FragmentHomeRankingBinding
import cn.partialy.pm.databinding.ItemRankingArtistSheetRowBinding
import cn.partialy.pm.model.ArtistAlbum
import cn.partialy.pm.model.ArtistAlbumKey
import cn.partialy.pm.model.ArtistRef
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.ranking.RankingArtistItem
import cn.partialy.pm.model.ranking.RankingHubData
import cn.partialy.pm.model.ranking.RankingNewAlbumItem
import cn.partialy.pm.model.ranking.RankingSectionDisplayMode
import cn.partialy.pm.model.ranking.RankingSource
import cn.partialy.pm.model.ranking.RankingSummaryItem
import cn.partialy.pm.network.ranking.RankingRepository
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.refreshed.HomeRefreshedAppearanceObserver
import cn.partialy.pm.ui.home.refreshed.HomeRefreshedTabHost
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmCapsuleItem
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.PmSegmentTagStyle
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import coil.load
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 焕新首页「排行」Tab（范式二：顶栏透明固定，无页内搜索框）。
 * 支持 KG / WY / QQ 三源纯短标签切换与分组锚点双向滚动联动。
 */
@AndroidEntryPoint
class HomeRankingFragment : Fragment(), HomeRefreshedAppearanceObserver {

    @Inject
    lateinit var musicController: MusicController

    @Inject
    lateinit var loveManager: LoveManager

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    @Inject
    lateinit var rankingRepository: RankingRepository

    private var _binding: FragmentHomeRankingBinding? = null
    private val binding get() = _binding!!

    private val viewModel: RankingViewModel by viewModels()
    private lateinit var adapter: RankingHubAdapter
    private var gridLayoutManager: GridLayoutManager? = null
    private var spacingDecoration: RankingGridSpacingDecoration? = null
    private var sourcePopup: PmAnchoredPopupHandle? = null
    private var horizontalSafeInsets: Pair<Int, Int> = 0 to 0

    // 锚点双向联动状态
    private var sectionKeys: List<String> = emptyList()
    private var activeAnchorKey: String? = null
    private var lockedAnchorKey: String? = null
    private val unlockAnchorRunnable = Runnable { lockedAnchorKey = null }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentHomeRankingBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupHostInsets()
        setupSourceSegment()
        setupAnchorStrip()
        setupRecyclerView()
        setupRefresh()
        observeViewModel()
        observeSongListPlaybackState(musicController, adapter)
    }

    override fun onResume() {
        super.onResume()
        _binding?.rankingRecyclerView?.applyAppearanceFromPrefs()
        viewModel.ensureInitialLoaded()
    }

    override fun onDestroyView() {
        sourcePopup?.dismissImmediate()
        sourcePopup = null
        _binding?.rankingRecyclerView?.removeCallbacks(unlockAnchorRunnable)
        horizontalSafeInsets = 0 to 0
        super.onDestroyView()
        _binding = null
    }

    override fun onHostAppearanceSettingsChanged() {
        _binding?.rankingRecyclerView?.applyAppearanceFromPrefs()
    }

    private fun setupHostInsets() {
        val host = parentFragment as? HomeRefreshedTabHost ?: return
        val density = resources.displayMetrics.density
        val baseTopPx = (6f * density).roundToInt()
        val fallbackBottomPadPx = (128f * density).roundToInt()
        binding.root.setBackgroundColor(Color.TRANSPARENT)
        binding.rankingRecyclerView.updatePadding(bottom = fallbackBottomPadPx)
        binding.rankingRecyclerView.applyAppearanceFromPrefs()
        binding.root.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (_binding != null && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                applyAdaptiveHorizontalPadding()
            }
        }
        applyAdaptiveHorizontalPadding()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    host.topChromeInsetFlow.collectLatest { inset ->
                        binding.rankingTopFilterBar.updatePadding(top = inset + baseTopPx)
                    }
                }
                launch {
                    host.bottomChromeInsetFlow.collectLatest { inset ->
                        binding.rankingRecyclerView.updatePadding(
                            bottom = if (inset > 0) inset else fallbackBottomPadPx,
                        )
                    }
                }
                launch {
                    host.horizontalSafeInsetFlow.collectLatest { safeInsets ->
                        horizontalSafeInsets = safeInsets
                        applyAdaptiveHorizontalPadding()
                    }
                }
            }
        }
    }

    private fun applyAdaptiveHorizontalPadding() {
        val b = _binding ?: return
        val ctx = context ?: return
        if (parentFragment !is HomeRefreshedTabHost) return
        val dm = resources.displayMetrics
        val density = dm.density
        val rootW = b.root.width.takeIf { it > 0 } ?: dm.widthPixels
        val rootH = b.root.height.takeIf { it > 0 } ?: dm.heightPixels
        val useTabletWidePad = PmAdaptiveMetrics.shouldUseTabletWideHorizontalPadding(
            containerWidthPx = rootW,
            windowHeightPx = rootH,
            isLandscape = PmAdaptiveMetrics.isLandscape(ctx),
            density = density,
        )
        val dpInt = { v: Int -> (v * density).roundToInt() }
        val (safeLeft, safeRight) = horizontalSafeInsets
        val pad = if (useTabletWidePad) dpInt(PmAdaptiveMetrics.TABLET_WIDE_HORIZONTAL_PADDING_DP) else dpInt(16)
        b.rankingTopFilterBar.updatePadding(left = pad + safeLeft, right = pad + safeRight)
        b.rankingSourceSegment.isVisible = useTabletWidePad
        b.rankingSourceSelectButton.isVisible = !useTabletWidePad
        if (useTabletWidePad) {
            sourcePopup?.dismissImmediate()
            sourcePopup = null
        }
        val edgeLeft = pad + safeLeft
        val edgeRight = pad + safeRight
        val isLargeScreen = useTabletWidePad ||
            (rootW / density >= PmAdaptiveMetrics.CLOUD_TWO_COLUMN_MIN_WIDTH_DP)
        val targetCols = if (isLargeScreen) 4 else 3
        val dec = spacingDecoration
        var needRedraw = false
        if (gridLayoutManager?.spanCount != targetCols) {
            gridLayoutManager?.spanCount = targetCols
            needRedraw = true
        }
        if (dec != null && (dec.edgeLeftPx != edgeLeft || dec.edgeRightPx != edgeRight ||
                dec.squareColumns != targetCols || dec.twoColumnSongs != isLargeScreen)
        ) {
            dec.edgeLeftPx = edgeLeft
            dec.edgeRightPx = edgeRight
            dec.squareColumns = targetCols
            dec.twoColumnSongs = isLargeScreen
            needRedraw = true
        }
        if (::adapter.isInitialized) {
            adapter.updateHorizontalEdgePadding(edgeLeft, edgeRight)
            if (adapter.updateLayoutMode(targetCols, isLargeScreen)) {
                needRedraw = true
                adapter.notifyDataSetChanged()
            }
        }
        if (needRedraw) {
            b.rankingRecyclerView.invalidateItemDecorations()
        }
    }

    private fun setupSourceSegment() {
        val items = listOf(
            PmSegmentItem(
                id = RankingSource.KG.name,
                label = getString(R.string.ranking_source_kg),
                tagStyle = PmSegmentTagStyle(
                    textColorRes = R.color.song_tag_kg_text,
                    fillColorRes = R.color.song_tag_kg_fill,
                    borderColorRes = R.color.song_tag_kg_border,
                ),
            ),
            PmSegmentItem(
                id = RankingSource.WY.name,
                label = getString(R.string.ranking_source_wy),
                tagStyle = PmSegmentTagStyle(
                    textColorRes = R.color.song_tag_wy_text,
                    fillColorRes = R.color.song_tag_wy_fill,
                    borderColorRes = R.color.song_tag_wy_border,
                ),
            ),
            PmSegmentItem(
                id = RankingSource.QQ.name,
                label = getString(R.string.ranking_source_qq),
                tagStyle = PmSegmentTagStyle(
                    textColorRes = R.color.song_tag_qq_text,
                    fillColorRes = R.color.song_tag_qq_fill,
                    borderColorRes = R.color.song_tag_qq_border,
                ),
            ),
        )
        binding.rankingSourceSegment.setStyle(
            PmSegmentStyle.Standard.copy(
                heightDp = 32f,
                labelPaddingDp = 12f,
                textSizeSp = 12.5f,
                equalWidth = true,
            ),
        )
        binding.rankingSourceSegment.submitItems(items, selectedId = viewModel.source.value.name, animate = false)
        binding.rankingSourceSegment.onItemSelected = { item ->
            val selected = RankingSource.entries.firstOrNull { it.name == item.id }
            if (selected != null) {
                switchRankingSource(selected)
            }
        }

        binding.rankingSourceSelectButton.setOnClickListener { anchor ->
            val options = RankingSource.entries.map { src ->
                PmAnchoredSelectOption(value = src, label = src.name)
            }
            sourcePopup = PmAnchoredSelect.show(
                anchor = anchor,
                options = options,
                selectedValue = viewModel.source.value,
                arrowView = binding.rankingSourceSelectArrow,
                minWidthDp = 104,
                maxWidthDp = 160,
                horizontalAlign = PmAnchoredHorizontalAlign.END,
                topOffsetDp = 40,
                onSelected = ::switchRankingSource,
            )
        }
        renderSourceSelectButton(viewModel.source.value)
    }

    private fun switchRankingSource(selected: RankingSource) {
        lockedAnchorKey = null
        binding.rankingRecyclerView.removeCallbacks(unlockAnchorRunnable)
        binding.rankingRecyclerView.scrollToPosition(0)
        viewModel.selectSource(selected)
    }

    private fun renderSourceSelectButton(source: RankingSource) {
        val b = _binding ?: return
        val ctx = context ?: return
        b.rankingSourceSelectLabel.text = source.name
        val songType = when (source) {
            RankingSource.KG -> SongType.KG
            RankingSource.WY -> SongType.WY
            RankingSource.QQ -> SongType.QQ
        }
        val dotColor = SongSourceTagBinder.dotColor(ctx, songType)
        b.rankingSourceSelectDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
        }
    }

    private fun setupAnchorStrip() {
        binding.rankingAnchorStrip.onItemClick = { item ->
            scrollToSection(item.id)
        }
    }

    private fun setupRecyclerView() {
        adapter = RankingHubAdapter(
            onChartClick = ::openChartDetail,
            onChartPlayClick = ::playChartTopTracks,
            onLangTabClick = { tabId -> viewModel.selectKgNewSongTab(tabId) },
            onSongClick = ::playKgNewSong,
            isSongLiked = { loveManager.isSongInLoveList(it) },
            onLoveClick = { song ->
                loveManager.toggleLikeStatus(song)
                adapter.notifySongChanged(song)
            },
            onMoreClick = ::openSongMoreMenu,
            onWyArtistEntryClick = ::showWyArtistBottomSheet,
            onWyNewSongsEntryClick = ::openWyNewSongsDetail,
            onWyAlbumClick = ::openWyAlbumDetail,
            onOpenAllWyAlbums = { RankingNewAlbumsActivity.start(requireActivity()) },
        )

        val gridLm = GridLayoutManager(requireContext(), 3).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int = adapter.spanSizeAt(position)
            }
        }
        gridLayoutManager = gridLm
        val spacingPx = (9f * resources.displayMetrics.density).roundToInt()
        val trackGapPx = (12f * resources.displayMetrics.density).roundToInt()
        val dec = RankingGridSpacingDecoration(spacingPx, trackGapPx)
        spacingDecoration = dec

        binding.rankingRecyclerView.apply {
            layoutManager = gridLm
            adapter = this@HomeRankingFragment.adapter
            addItemDecoration(dec)
            applyAppearanceFromPrefs()
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    lockedAnchorKey = null
                    removeCallbacks(unlockAnchorRunnable)
                }
                false
            }
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                        lockedAnchorKey = null
                        recyclerView.removeCallbacks(unlockAnchorRunnable)
                    }
                }

                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (sectionKeys.isEmpty() || lockedAnchorKey != null) return
                    val key = if (!recyclerView.canScrollVertically(1)) {
                        sectionKeys.lastOrNull()
                    } else {
                        val firstPos = gridLm.findFirstVisibleItemPosition()
                        if (firstPos == RecyclerView.NO_POSITION) null else this@HomeRankingFragment.adapter.sectionKeyAt(firstPos)
                    }
                    if (key != null && key != activeAnchorKey) {
                        activeAnchorKey = key
                        binding.rankingAnchorStrip.setSelectedId(key, scrollToSelected = true, animateScroll = true)
                    }
                }
            })
        }
    }

    private fun scrollToSection(sectionKey: String) {
        val targetPos = adapter.findSectionHeaderPosition(sectionKey)
        if (targetPos < 0) return
        val b = _binding ?: return
        lockedAnchorKey = sectionKey
        activeAnchorKey = sectionKey
        b.rankingAnchorStrip.setSelectedId(sectionKey, scrollToSelected = true, animateScroll = true)
        b.rankingRecyclerView.removeCallbacks(unlockAnchorRunnable)
        b.rankingRecyclerView.postDelayed(unlockAnchorRunnable, 500L)

        val lm = b.rankingRecyclerView.layoutManager as? GridLayoutManager ?: return
        val smoothScroller = object : LinearSmoothScroller(requireContext()) {
            override fun getVerticalSnapPreference(): Int = SNAP_TO_START
        }
        smoothScroller.targetPosition = targetPos
        lm.startSmoothScroll(smoothScroller)
    }

    private fun setupRefresh() {
        binding.rankingSwipeRefresh.setOnRefreshListener {
            viewModel.refresh()
        }
    }

    private fun observeViewModel() {
        binding.rankingErrorView.setActions(onRetry = { viewModel.refresh() })

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.source.collectLatest { src ->
                        binding.rankingSourceSegment.setSelectedId(src.name, animate = true)
                        renderSourceSelectButton(src)
                    }
                }
                launch {
                    combine(
                        viewModel.hubData,
                        viewModel.kgNewSongTab,
                        viewModel.kgNewSongs,
                        viewModel.wyNewAlbums,
                        viewModel.wyNewAlbumsTotalCount,
                    ) { hub, kgTab, kgSongs, wyAlbums, wyAlbumsTotal ->
                        arrayOf<Any?>(hub, kgTab, kgSongs, wyAlbums, wyAlbumsTotal)
                    }.collectLatest { values ->
                        val hub = values[0] as RankingHubData?
                        val kgTab = values[1] as String
                        @Suppress("UNCHECKED_CAST")
                        val kgSongs = values[2] as List<cn.partialy.pm.model.ranking.RankingTrackItem>
                        @Suppress("UNCHECKED_CAST")
                        val wyAlbums = values[3] as List<RankingNewAlbumItem>
                        val wyAlbumsTotal = values[4] as Int
                        renderHub(hub, kgTab, kgSongs, wyAlbums, wyAlbumsTotal)
                    }
                }
                launch {
                    combine(
                        viewModel.hubData,
                        viewModel.isLoading,
                        viewModel.isRefreshing,
                        viewModel.loadError,
                    ) { hub, loading, refreshing, error ->
                        listOf(hub == null, loading, refreshing, error)
                    }.collectLatest { values ->
                        val empty = values[0] as Boolean
                        val loading = values[1] as Boolean
                        val refreshing = values[2] as Boolean
                        val error = values[3] as Throwable?
                        binding.rankingSwipeRefresh.isRefreshing = refreshing
                        binding.rankingLoadingView.isVisible = loading && empty
                        binding.rankingEmptyView.isVisible = empty && !loading && !refreshing && error == null
                        if (empty && !loading && !refreshing && error != null) {
                            binding.rankingErrorView.showFailure(pmPageFailureKind(requireContext(), error))
                        } else {
                            binding.rankingErrorView.isVisible = false
                        }
                    }
                }
                launch {
                    loveManager.loveListFlow.collect {
                        if (::adapter.isInitialized) {
                            adapter.notifyDataSetChanged()
                        }
                    }
                }
            }
        }
    }

    private fun renderHub(
        hub: RankingHubData?,
        kgTab: String,
        kgSongs: List<cn.partialy.pm.model.ranking.RankingTrackItem>,
        wyAlbums: List<RankingNewAlbumItem>,
        wyAlbumsTotal: Int,
    ) {
        if (hub == null) {
            sectionKeys = emptyList()
            binding.rankingAnchorStrip.visibility = View.INVISIBLE
            adapter.submitRows(emptyList())
            return
        }
        val rows = mutableListOf<RankingHubRow>()
        val anchors = mutableListOf<PmCapsuleItem>()
        val keys = mutableListOf<String>()
        val ctx = requireContext()

        hub.sections.forEachIndexed { index, section ->
            val dotColorRes = resolveSectionDotColorRes(section.key, index)
            keys.add(section.key)
            anchors.add(
                PmCapsuleItem(
                    id = section.key,
                    label = section.title,
                    dotColor = ContextCompat.getColor(ctx, dotColorRes),
                ),
            )
            rows.add(
                RankingHubRow.SectionHeader(
                    sectionKey = section.key,
                    title = section.title,
                    dotColorRes = dotColorRes,
                ),
            )
            when (section.displayMode) {
                RankingSectionDisplayMode.WIDE_LIST -> {
                    section.items.forEach { item ->
                        rows.add(RankingHubRow.WideCard(section.key, item))
                    }
                }
                RankingSectionDisplayMode.GRID_3 -> {
                    section.items.forEachIndexed { idx, item ->
                        rows.add(RankingHubRow.SquareCard(section.key, item, idx))
                    }
                }
                RankingSectionDisplayMode.NEW_SONGS -> {
                    rows.add(RankingHubRow.LangTabs(section.key, kgTab))
                    kgSongs.forEachIndexed { idx, track ->
                        rows.add(RankingHubRow.TrackRow(section.key, track, idx))
                    }
                }
                RankingSectionDisplayMode.WY_DERIVATIVE -> {
                    rows.add(RankingHubRow.WyEntries(section.key, hub.wyArtistUpdateText))
                    val albumsToShow = wyAlbums.ifEmpty { hub.wyNewAlbums }
                    if (albumsToShow.isNotEmpty()) {
                        rows.add(
                            RankingHubRow.WyAlbums(
                                sectionKey = section.key,
                                albums = albumsToShow,
                                totalCount = if (wyAlbumsTotal > 0) wyAlbumsTotal else albumsToShow.size,
                            ),
                        )
                    }
                }
            }
        }

        sectionKeys = keys
        val validActive = activeAnchorKey?.takeIf { it in keys } ?: keys.firstOrNull()
        activeAnchorKey = validActive
        binding.rankingAnchorStrip.visibility = if (anchors.size > 1) View.VISIBLE else View.INVISIBLE
        binding.rankingAnchorStrip.submitItems(
            items = anchors,
            selectedId = validActive,
            scrollToSelected = false,
            animateScroll = false,
        )
        adapter.submitRows(rows)
    }

    private fun openChartDetail(item: RankingSummaryItem) {
        RankingDetailActivity.start(requireActivity(), item)
    }

    private fun openWyNewSongsDetail() {
        RankingDetailActivity.startWyNewSongs(requireActivity())
    }

    private fun playChartTopTracks(item: RankingSummaryItem) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val page = rankingRepository.loadDetailPage(
                    source = item.source,
                    id = item.id,
                    secondaryId = item.secondaryId,
                    page = 1,
                    pageSize = 50,
                    updateText = item.updateText,
                    updateCycleSec = item.updateCycleSec,
                )
                val playable = page.tracks.map { it.song }.filter { it.playable }
                if (playable.isEmpty()) {
                    PmMessage.warning(this@HomeRankingFragment, R.string.ranking_no_playable)
                    return@launch
                }
                val originId = "rank_${item.source.name.lowercase()}_${item.id}"
                musicController.setPlayListLazy(
                    songs = playable,
                    startIndex = 0,
                    sourceId = originId,
                    origin = QueueOriginMetadata(originId, item.name, item.coverUrl),
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                PmMessage.warning(this@HomeRankingFragment, R.string.ranking_load_failed)
            }
        }
    }

    private fun playKgNewSong(song: SongInfo) {
        val songs = viewModel.kgNewSongs.value.map { it.song }
        val idx = songs.indexOfFirst { it.id == song.id && it.type == song.type }
        if (idx < 0) return
        val originId = "rank_kg_new_${viewModel.kgNewSongTab.value}"
        musicController.setPlayListLazy(
            songs = songs,
            startIndex = idx,
            sourceId = originId,
            origin = QueueOriginMetadata(originId, getString(R.string.ranking_wy_new_songs_entry_title), song.coverUrl),
        )
    }

    private fun openSongMoreMenu(song: SongInfo) {
        SongMoreMenu.show(
            requireActivity(),
            song,
            SongMoreMenuDependencies(
                musicController = musicController,
                loveManager = loveManager,
                playlistCollectionManager = playlistCollectionManager,
                onDownloadClick = { target ->
                    val host = activity as? cn.partialy.pm.activity.MainActivity
                    if (host != null) {
                        host.downloadSong(target)
                    } else {
                        PmMessage.error(this@HomeRankingFragment, R.string.download_failed_retry)
                    }
                },
            ),
        )
    }

    private fun openWyAlbumDetail(album: RankingNewAlbumItem) {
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

    private fun showWyArtistBottomSheet() {
        val hostActivity = activity ?: return
        viewModel.loadWyArtistsForSheet()

        val dialog = PmBottomSheet.createAdaptiveDialog(hostActivity, cancelable = true, draggable = true)
        val density = resources.displayMetrics.density
        val rootLayout = android.widget.LinearLayout(hostActivity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            val padTop = (10f * density).roundToInt()
            val padBottom = (20f * density).roundToInt()
            setPadding(0, padTop, 0, padBottom)
        }
        val handle = View(hostActivity).apply {
            setBackgroundResource(R.drawable.bg_pm_sheet_handle)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                (36f * density).roundToInt(),
                (4f * density).roundToInt(),
            ).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                bottomMargin = (12f * density).roundToInt()
            }
        }
        val titleView = android.widget.TextView(hostActivity).apply {
            text = getString(R.string.ranking_wy_artist_sheet_title)
            textSize = 16.5f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(hostActivity, R.color.mine_refreshed_text_primary))
            val padH = (18f * density).roundToInt()
            val padB = (10f * density).roundToInt()
            setPadding(padH, 0, padH, padB)
        }
        val recycler = RecyclerView(hostActivity).apply {
            layoutManager = LinearLayoutManager(hostActivity)
            val maxH = (resources.displayMetrics.heightPixels * 0.56f).roundToInt()
            layoutParams = android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                maxH,
            )
        }
        val sheetAdapter = ArtistSheetAdapter { artist ->
            dialog.dismiss()
            val ref = ArtistRef.create(SongType.WY, artist.id, artist.name, artist.picUrl)
            if (ref != null) {
                ArtistProfileActivity.start(hostActivity, ref)
            }
        }
        recycler.adapter = sheetAdapter
        rootLayout.addView(handle)
        rootLayout.addView(titleView)
        rootLayout.addView(recycler)
        dialog.setContentView(rootLayout)
        PmBottomSheet.applyAdaptiveNavigationBarInsetPadding(dialog, rootLayout)

        val collectJob = viewLifecycleOwner.lifecycleScope.launch {
            viewModel.wyArtists.collectLatest { list ->
                sheetAdapter.submit(list)
            }
        }
        dialog.setOnDismissListener { collectJob.cancel() }
        dialog.show()
    }

    private class ArtistSheetAdapter(
        private val onClick: (RankingArtistItem) -> Unit,
    ) : RecyclerView.Adapter<ArtistSheetAdapter.VH>() {

        private var items: List<RankingArtistItem> = emptyList()

        fun submit(next: List<RankingArtistItem>) {
            items = next
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemRankingArtistSheetRowBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.bind(items[position])
        }

        inner class VH(private val binding: ItemRankingArtistSheetRowBinding) : RecyclerView.ViewHolder(binding.root) {
            fun bind(artist: RankingArtistItem) = with(binding) {
                RankingHubAdapter.bindRankBadge(artistRankText, artist.rank)
                artistNameText.text = artist.name
                artistScoreText.text = artist.scoreText
                artistScoreText.isVisible = artist.scoreText.isNotBlank()
                artistAvatar.load(artist.picUrl) {
                    crossfade(true)
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                    fallback(R.drawable.default_music_cover)
                }
                root.setOnClickListener { onClick(artist) }
            }
        }
    }

    private fun resolveSectionDotColorRes(key: String, index: Int): Int = when {
        key.contains("official", ignoreCase = true) || key.contains("top", ignoreCase = true) || key.contains("hot", ignoreCase = true) ->
            R.color.ranking_dot_red
        key.contains("new", ignoreCase = true) || key.contains("rise", ignoreCase = true) ->
            R.color.ranking_dot_green
        key.contains("global", ignoreCase = true) || key.contains("region", ignoreCase = true) ->
            R.color.ranking_dot_blue
        key.contains("genre", ignoreCase = true) || key.contains("style", ignoreCase = true) || key.contains("scene", ignoreCase = true) ->
            R.color.ranking_dot_purple
        key.contains("feature", ignoreCase = true) || key.contains("media", ignoreCase = true) || key.contains("wy_", ignoreCase = true) ->
            R.color.ranking_dot_orange
        else -> when (index % 5) {
            0 -> R.color.ranking_dot_red
            1 -> R.color.ranking_dot_blue
            2 -> R.color.ranking_dot_green
            3 -> R.color.ranking_dot_orange
            else -> R.color.ranking_dot_purple
        }
    }
}
