package cn.partialy.pm.ui.home.refreshed

import cn.partialy.pm.player.history.QueueOriginMetadata
import android.animation.ValueAnimator
import android.content.res.Configuration
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.FeedbackActivity
import cn.partialy.pm.activity.MainActivity
import cn.partialy.pm.activity.PlaylistDetailActivity
import cn.partialy.pm.activity.WyPlaylistDetailActivity
import cn.partialy.pm.activity.home.HomePlaylistExploreActivity
import cn.partialy.pm.databinding.FragmentRecommendedSongsRefreshedBinding
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.RecommendSongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.base.BaseSongFragment
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.adapters.HomeDailySongGridAdapter
import cn.partialy.pm.ui.home.adapters.HomeRecommendPlaylistAdapter
import cn.partialy.pm.ui.home.viewModels.RecommendedSongsViewModel
import cn.partialy.pm.ui.home.viewModels.TopCardSectionState
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.message.SongPlaybackSuccessNotifier
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import com.airbnb.lottie.LottieDrawable
import dagger.hilt.android.AndroidEntryPoint
import java.util.Calendar
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

private data class RefreshedRecommendUiState(
    val loading: Boolean,
    val failed: Boolean,
    val songs: List<RecommendSongInfo>,
    val playlists: Int,
)

/**
 * 焕新首页 · 「推荐」Tab 页面。
 */
@AndroidEntryPoint
class RecommendedSongsRefreshedFragment : BaseSongFragment(), HomeRefreshedAppearanceObserver {

    @Inject
    lateinit var controller: MusicController

    @Inject
    lateinit var love: LoveManager

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    @Inject
    lateinit var configManager: ConfigManager

    private var _binding: FragmentRecommendedSongsRefreshedBinding? = null
    private val binding get() = _binding!!

    private val viewModel: RecommendedSongsViewModel by viewModels()

    private lateinit var playlistAdapter: HomeRecommendPlaylistAdapter
    private lateinit var dailySongAdapter: HomeDailySongGridAdapter
    private val topCardAdapters = mutableMapOf<Int, HomeDailySongGridAdapter>()

    private var pullRefreshing = false
    private var topCardsRequested = false
    private var topChromeInsetPx = 0
    private var playbackSuccessNotifier: SongPlaybackSuccessNotifier? = null

    private var boundDateKey: String? = null
    private var boundIsNight: Boolean? = null
    private var boundLottieRes: Int = 0
    private var lastResponsiveKey: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        musicController = controller
        loveManager = love
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentRecommendedSongsRefreshedBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        setupDailyRecommendCard()
        setupFeatureEntries()
        setupScrollAndRefresh()
        binding.recommendErrorView.setActions(
            onRetry = { viewModel.refresh() },
            secondaryLabel = R.string.drawer_feedback,
            onSecondary = { FeedbackActivity.start(requireContext()) },
        )
        super.onViewCreated(view, savedInstanceState)
    }

    override fun onResume() {
        super.onResume()
        viewModel.startDayWatcher()
        bindDailyRecommendThemeIfNeeded(force = false)
        syncDateGlassAppearance()
        resumeDailyLottieIfAllowed()
        if (::dailySongAdapter.isInitialized) {
            dailySongAdapter.refreshLoveStates()
        }
        topCardAdapters.values.forEach { it.refreshLoveStates() }
    }

    override fun onPause() {
        viewModel.stopDayWatcher()
        pauseDailyLottie()
        super.onPause()
    }

    override fun onDestroyView() {
        playbackSuccessNotifier?.cancelPending()
        playbackSuccessNotifier = null
        binding.dailyLottieView.removeAllUpdateListeners()
        binding.dailyLottieView.cancelAnimation()
        binding.dailyDateGlassView.bindBackdropSource(null)
        topCardAdapters.clear()
        topCardsRequested = false
        lastResponsiveKey = null
        super.onDestroyView()
        _binding = null
    }

    override fun onHostAppearanceSettingsChanged() {
        if (_binding == null) return
        syncDateGlassAppearance()
    }

    private fun setupDailyRecommendCard() = with(binding) {
        val density = resources.displayMetrics.density
        // 卡片整体圆角严格贴合 800×250 Lottie 内部 r=26 圆角，完整露出右侧品牌 CD
        dailyRecommendCard.clipToOutline = true
        dailyRecommendCard.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val radius = (view.width * (26f / 800f)).coerceAtLeast(16f * density)
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }

        // 无边框磨砂方形日期（采样底层 Lottie，关闭底部羽化）
        dailyDateBox.clipToOutline = true
        dailyDateBox.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, 12f * density)
            }
        }
        dailyDateGlassView.edgeFeatherEnabled = false
        dailyDateGlassView.glassProgress = 1f
        dailyDateGlassView.setSurfaceColors(
            tintColor = ContextCompat.getColor(requireContext(), R.color.home_daily_date_glass_tint),
            fallbackColor = ContextCompat.getColor(requireContext(), R.color.home_daily_date_glass_fallback),
        )
        dailyDateGlassView.bindBackdropSource(dailyLottieView)

        dailyLottieView.setFailureListener { error ->
            Log.w(TAG, "每日推荐 Lottie 加载失败", error)
        }
        dailyLottieView.addAnimatorUpdateListener {
            if (dailyDateGlassView.frostedGlassEnabled && isResumed) {
                dailyDateGlassView.notifyBackdropChanged()
            }
        }

        dailyRecommendCard.setOnClickListener {
            recommendScrollView.post {
                val targetY = (dailySongsSectionHeader.top - topChromeInsetPx).coerceAtLeast(0)
                recommendScrollView.smoothScrollTo(0, targetY)
            }
        }
        dailyPlayButton.setOnClickListener {
            playAllDaily()
        }

        bindDailyRecommendThemeIfNeeded(force = true)
        syncDateGlassAppearance()
    }

    private fun bindDailyRecommendThemeIfNeeded(force: Boolean) {
        val b = _binding ?: return
        val now = Calendar.getInstance()
        val key = HomeDailyRecommendTheme.dateKey(now)
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        if (!force && boundDateKey == key && boundIsNight == isNight) return

        boundDateKey = key
        boundIsNight = isNight

        val spec = HomeDailyRecommendTheme.forCalendar(now)
        val palette = spec.palette(isNight)

        b.dailyWeekText.setText(spec.weekLabelRes)
        b.dailyWeekText.setTextColor(palette.weekColor)
        b.dailyDayText.text = HomeDailyRecommendTheme.formatDayOfMonth(now)
        b.dailyDayText.setTextColor(palette.foregroundColor)

        b.dailyTitleText.setTextColor(palette.foregroundColor)
        b.dailySubtitleText.setText(spec.subtitleRes(isNight))
        b.dailySubtitleText.setTextColor(palette.mutedColor)

        b.dailyPlayLabel.setText(spec.playButtonRes)
        b.dailyPlayLabel.setTextColor(palette.buttonTextColor)
        b.dailyPlayIcon.setColorFilter(palette.buttonTextColor)
        b.dailyPlayButton.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(palette.buttonStartColor, palette.buttonEndColor),
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * resources.displayMetrics.density
        }

        if (boundLottieRes != spec.lottieRes) {
            boundLottieRes = spec.lottieRes
            b.dailyLottieView.setAnimation(spec.lottieRes)
            b.dailyLottieView.repeatCount = LottieDrawable.INFINITE
            if (isResumed) {
                resumeDailyLottieIfAllowed()
            }
        }
    }

    private fun syncDateGlassAppearance() {
        val b = _binding ?: return
        b.dailyDateGlassView.frostedGlassEnabled = SettingsPrefs.isHeaderFrostedGlassEnabled(requireContext())
        b.dailyDateGlassView.edgeFeatherEnabled = false
        b.dailyDateGlassView.notifyBackdropChanged()
    }

    private fun resumeDailyLottieIfAllowed() {
        val b = _binding ?: return
        if (ValueAnimator.areAnimatorsEnabled()) {
            if (!b.dailyLottieView.isAnimating) {
                b.dailyLottieView.resumeAnimation()
            }
        } else {
            b.dailyLottieView.pauseAnimation()
            b.dailyLottieView.progress = 0f
        }
    }

    private fun pauseDailyLottie() {
        _binding?.dailyLottieView?.pauseAnimation()
    }

    private fun setupFeatureEntries() {
        binding.cardCloudSpace.setOnClickListener {
            (parentFragment as? HomeRefreshedTabHost)?.selectTab(2, true)
                ?: (activity as? MainActivity)?.openHomeCloudTab()
        }
        binding.cardRadarPlaylist.setOnClickListener {
            HomePlaylistExploreActivity.start(requireActivity())
        }
        binding.btnMorePlaylists.setOnClickListener {
            (parentFragment as? HomeRefreshedTabHost)?.selectTab(3, true)
                ?: HomePlaylistExploreActivity.start(requireActivity())
        }
        binding.btnPlayAllDaily.setOnClickListener { playAllDaily() }
    }

    private fun setupScrollAndRefresh() {
        val host = parentFragment as? HomeRefreshedTabHost
        val density = resources.displayMetrics.density
        val topExtraPx = (6f * density).roundToInt()
        val fallbackBottomPadPx = (128f * density).roundToInt()

        fun applyTopInset(insetPx: Int) {
            topChromeInsetPx = insetPx
            binding.recommendScrollView.updatePadding(
                top = insetPx + topExtraPx,
            )
            binding.recommendSwipeRefreshLayout.setProgressViewOffset(
                false,
                insetPx,
                insetPx + (48f * density).roundToInt(),
            )
        }

        binding.recommendScrollView.updatePadding(bottom = fallbackBottomPadPx)

        if (host != null) {
            viewLifecycleOwner.lifecycleScope.launch {
                viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    launch {
                        host.topChromeInsetFlow.collectLatest { inset ->
                            applyTopInset(inset)
                        }
                    }
                    launch {
                        host.bottomChromeInsetFlow.collectLatest { inset ->
                            binding.recommendScrollView.updatePadding(
                                bottom = if (inset > 0) inset else fallbackBottomPadPx,
                            )
                        }
                    }
                    launch {
                        host.horizontalSafeInsetFlow.collectLatest { (safeLeft, safeRight) ->
                            if (binding.recommendScrollView.paddingLeft != safeLeft ||
                                binding.recommendScrollView.paddingRight != safeRight
                            ) {
                                binding.recommendScrollView.updatePadding(
                                    left = safeLeft,
                                    right = safeRight,
                                )
                                syncResponsiveLayout(force = true)
                            }
                        }
                    }
                }
            }
        } else {
            applyTopInset(resources.getDimensionPixelSize(R.dimen.home_header_bar_height))
        }

        binding.recommendScrollView.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (_binding != null && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                syncResponsiveLayout(force = false)
            }
        }

        binding.recommendScrollView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            host?.onTabScrolled(0, scrollY)
        }
        binding.recommendSwipeRefreshLayout.setOnRefreshListener {
            (activity as? MainActivity)?.refreshStartupFromHome()
            pullRefreshing = true
            topCardsRequested = false
            viewModel.refresh()
        }
    }

    override fun setupRecyclerView() {
        playbackSuccessNotifier = SongPlaybackSuccessNotifier(viewLifecycleOwner, musicController) { song ->
            PmMessage.success(this, getString(R.string.search_start_playing, song.name))
        }
        playlistAdapter = HomeRecommendPlaylistAdapter { item ->
            when (item.sourceType) {
                CollectedPlaylistType.WY, CollectedPlaylistType.IMPORT_WY -> {
                    WyPlaylistDetailActivity.start(
                        context = requireActivity(),
                        playlistId = item.id,
                        title = item.name,
                        coverUrl = item.coverUrl,
                        playCountLabel = item.playCountLabel,
                        trackCount = item.trackCount,
                        storageType = CollectedPlaylistType.WY,
                        publicOnly = true,
                    )
                }
                else -> {
                    PlaylistDetailActivity.start(
                        requireActivity(),
                        playlistId = item.id,
                        title = item.name,
                        coverUrl = item.coverUrl,
                        playCountLabel = item.playCountLabel,
                        trackCount = item.trackCount,
                        publicOnly = true,
                    )
                }
            }
        }
        dailySongAdapter = createDailySongAdapter()
        adapter = dailySongAdapter

        val dm = resources.displayMetrics
        val isLandscape = PmAdaptiveMetrics.isLandscape(requireContext())
        val initialPlaylistSpan = PmAdaptiveMetrics.computeHomeRecommendPlaylistSpanCount(
            windowHeightPx = dm.heightPixels,
            isLandscape = isLandscape,
            density = dm.density,
        )
        val initialSongSpan = PmAdaptiveMetrics.computeHomeSongGridSpanCount(isLandscape)

        binding.homePlaylistRecyclerView.apply {
            layoutManager = GridLayoutManager(context, initialPlaylistSpan, RecyclerView.HORIZONTAL, false)
            adapter = playlistAdapter
        }
        binding.homeDailySongsRecyclerView.apply {
            layoutManager = GridLayoutManager(context, initialSongSpan, RecyclerView.HORIZONTAL, false)
            adapter = dailySongAdapter
        }
        playlistAdapter.showSkeleton()
        dailySongAdapter.showSkeleton()
        bindTopCardRecyclerView(3, binding.homeTopCardRecyclerView3, initialSongSpan)
        bindTopCardRecyclerView(4, binding.homeTopCardRecyclerView4, initialSongSpan)
        bindTopCardRecyclerView(5, binding.homeTopCardRecyclerView5, initialSongSpan)
        bindTopCardRecyclerView(6, binding.homeTopCardRecyclerView6, initialSongSpan)
        syncResponsiveLayout(force = true)

        viewLifecycleOwner.observeSongListPlaybackState(
            musicController = musicController,
            targetsProvider = {
                buildList {
                    add(dailySongAdapter)
                    addAll(topCardAdapters.values)
                }
            },
        )

        viewLifecycleOwner.lifecycleScope.launch {
            configManager.runtimeChanges.collectLatest {
                val radar = MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST_CATEGORIES) &&
                    MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST_CATEGORY)
                val daily = MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAY) ||
                    MusicSourceRuntime.can(SongType.WY, MusicCapability.PLAY)
                binding.dailyCardContainer.isVisible = daily
                binding.cardRadarPlaylist.isVisible = radar
                binding.btnMorePlaylists.isVisible = radar
                syncResponsiveLayout(force = true)
            }
        }
    }

    override fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            combine(
                viewModel.isLoading,
                viewModel.recommendLoadFailed,
                viewModel.dailyRecommendSongs,
                viewModel.recommendPlaylists,
            ) { loading, failed, songs, playlists ->
                RefreshedRecommendUiState(
                    loading = loading,
                    failed = failed,
                    songs = songs,
                    playlists = playlists.size,
                )
            }.collectLatest { state ->
                binding.recommendSwipeRefreshLayout.isRefreshing = state.loading && pullRefreshing
                val fatalError = !state.loading && state.failed && state.songs.isEmpty() && state.playlists == 0
                val emptySongs = !state.loading && viewModel.recommendationsLoaded && state.songs.isEmpty()
                binding.dailySongsEmptyView.isVisible = emptySongs
                binding.homeDailySongsRecyclerView.isVisible = !emptySongs
                binding.btnPlayAllDaily.isVisible = !emptySongs
                if (fatalError) {
                    binding.recommendErrorView.showFailure(pmPageFailureKind(requireContext(), viewModel.recommendError))
                } else {
                    binding.recommendErrorView.isVisible = false
                }
                binding.recommendScrollView.visibility = if (fatalError) View.INVISIBLE else View.VISIBLE
                renderMainSectionsSkeleton(state.loading, state.songs.isEmpty(), state.playlists == 0)
                if (!state.loading) {
                    pullRefreshing = false
                    binding.recommendSwipeRefreshLayout.isRefreshing = false
                    if (!topCardsRequested && !fatalError) {
                        topCardsRequested = true
                        viewModel.loadTopCardsSequentially()
                    }
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.dailyRecommendSongs.collectLatest { songs ->
                if (songs.isNotEmpty()) {
                    dailySongAdapter.hideSkeleton()
                }
                dailySongAdapter.submitList(songs)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.recommendPlaylists.collectLatest { list ->
                if (list.isNotEmpty()) {
                    playlistAdapter.hideSkeleton()
                }
                playlistAdapter.submitList(list)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.topCardSections.collectLatest { sections ->
                sections.forEach { renderTopCardSection(it) }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            loveManager.loveListFlow.collectLatest {
                if (::dailySongAdapter.isInitialized) {
                    dailySongAdapter.refreshLoveStates()
                }
                topCardAdapters.values.forEach { it.refreshLoveStates() }
            }
        }
    }

    private fun downloadRecommendSong(rec: RecommendSongInfo) {
        val song = rec.convertToSongInfo()
        if (song.album == null) {
            song.album = song.name
        }
        val act = activity
        if (act is MainActivity) {
            act.downloadSong(song)
        } else {
            PmMessage.error(this@RecommendedSongsRefreshedFragment, R.string.download_failed_retry)
        }
    }

    private fun playAllDaily() {
        playbackSuccessNotifier?.cancelPending()
        val songs = viewModel.dailyRecommendSongs.value.map { it.convertToSongInfo() }
        if (songs.isEmpty()) {
            PmMessage.warning(this@RecommendedSongsRefreshedFragment, R.string.playlist_empty_hint)
            return
        }
        musicController.setPlayListLazy(songs, origin = QueueOriginMetadata("daily_recommend", "每日推荐"))
    }

    private fun createDailySongAdapter(): HomeDailySongGridAdapter {
        return HomeDailySongGridAdapter(
            isLiked = { song -> loveManager.isSongInLoveList(song) },
            onItemClick = { rec, _ ->
                playbackSuccessNotifier?.play(rec.convertToSongInfo())
            },
            onLoveClick = { rec, _ ->
                loveManager.toggleLikeStatus(rec.convertToSongInfo())
            },
            onMoreClick = { rec, _ ->
                SongMoreMenu.show(
                    requireActivity(),
                    rec.convertToSongInfo(),
                    SongMoreMenuDependencies(
                        musicController = musicController,
                        loveManager = loveManager,
                        playlistCollectionManager = playlistCollectionManager,
                        onDownloadClick = { downloadRecommendSong(rec) },
                    ),
                )
            },
        )
    }

    private fun bindTopCardRecyclerView(cardId: Int, recyclerView: RecyclerView, initialSpan: Int) {
        val adapter = createDailySongAdapter()
        topCardAdapters[cardId] = adapter
        recyclerView.layoutManager = GridLayoutManager(requireContext(), initialSpan, RecyclerView.HORIZONTAL, false)
        recyclerView.adapter = adapter
    }

    /**
     * 焕新首页响应式布局同步（兼容手机横屏、平板横屏与 P1 平行双栏窄栏动态切换）：
     * - 顶部 1+2 焦点区：横屏宽容器（>= 540dp）改为左每日推荐大卡 + 右上下堆叠双卡；窄栏或竖屏维持竖向 1+2
     * - 推荐歌单：平板横屏与竖屏保持 2 行，仅手机横屏（heightDp < 500）改为 1 行
     * - 今日歌曲与榜单区块：横屏统一降为 3 行横滑，并在容器宽度变化时同步更新卡片宽度
     */
    private fun syncResponsiveLayout(force: Boolean) {
        val b = _binding ?: return
        val ctx = context ?: return
        val dm = resources.displayMetrics
        val density = dm.density
        val isLandscape = PmAdaptiveMetrics.isLandscape(ctx)
        val isTablet = PmAdaptiveMetrics.isTablet(ctx)
        val scrollW = (b.recommendScrollView.width - b.recommendScrollView.paddingLeft - b.recommendScrollView.paddingRight)
            .takeIf { it > 0 } ?: dm.widthPixels
        val rootH = b.root.height.takeIf { it > 0 } ?: dm.heightPixels
        val compactHeight = PmAdaptiveMetrics.isCompactLandscapeHeight(rootH, density)
        val dailyVisible = b.dailyCardContainer.isVisible
        val radarVisible = b.cardRadarPlaylist.isVisible

        val key = "$isLandscape|$isTablet|$scrollW|$rootH|$dailyVisible|$radarVisible"
        if (!force && lastResponsiveKey == key) return
        lastResponsiveKey = key

        val dpInt = { value: Int -> (value * density).roundToInt() }

        // 0. 页面左右安全内容边距（平板横屏对齐顶栏 36dp，手机端保持 16dp）
        val useTabletThreeCardRow = PmAdaptiveMetrics.shouldUseHomeTabletThreeCardRow(
            containerWidthPx = scrollW,
            windowHeightPx = rootH,
            isLandscape = isLandscape,
            density = density,
        )
        val sidePad = if (useTabletThreeCardRow) dpInt(36) else dpInt(16)
        b.featureArrayContainer.updatePadding(left = sidePad, right = sidePad)
        b.playlistsSectionHeader.updatePadding(
            left = sidePad,
            right = if (useTabletThreeCardRow) dpInt(32) else dpInt(10),
        )
        b.dailySongsSectionHeader.updatePadding(
            left = sidePad,
            right = if (useTabletThreeCardRow) dpInt(36) else dpInt(14),
        )
        listOf(b.topCardTitle3, b.topCardTitle4, b.topCardTitle5, b.topCardTitle6).forEach { title ->
            title.updatePadding(left = sidePad, right = sidePad)
        }
        b.homePlaylistRecyclerView.updatePadding(
            left = sidePad,
            right = if (useTabletThreeCardRow) dpInt(28) else dpInt(8),
        )
        val songListStartPad = if (useTabletThreeCardRow) dpInt(24) else dpInt(4)
        val songListEndPad = if (useTabletThreeCardRow) dpInt(28) else dpInt(8)
        listOf(
            b.homeDailySongsRecyclerView,
            b.homeTopCardRecyclerView3,
            b.homeTopCardRecyclerView4,
            b.homeTopCardRecyclerView5,
            b.homeTopCardRecyclerView6,
        ).forEach { rv ->
            rv.updatePadding(left = songListStartPad, right = songListEndPad)
        }

        // 1. 顶部 1+2 焦点区
        val useFeatureSplit = dailyVisible && PmAdaptiveMetrics.shouldUseHomeLandscapeFeatureSplit(
            containerWidthPx = scrollW,
            isLandscape = isLandscape,
            density = density,
        )
        if (dailyVisible && useTabletThreeCardRow) {
            val contentW = (scrollW - b.featureArrayContainer.paddingLeft - b.featureArrayContainer.paddingRight)
                .coerceAtLeast(1)
            val gapPx = dpInt(14)
            val metrics = PmAdaptiveMetrics.computeHomeTabletThreeCardMetrics(
                contentWidthPx = contentW,
                density = density,
                gapPx = gapPx,
            )
            b.featureArrayContainer.orientation = LinearLayout.HORIZONTAL
            b.dailyCardContainer.layoutParams = LinearLayout.LayoutParams(metrics.dailyCardWidthPx, metrics.rowHeightPx)
            b.dailyRecommendCard.updateLayoutParams<ConstraintLayout.LayoutParams> {
                bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
                dimensionRatio = null
            }
            b.subFeatureRow.orientation = LinearLayout.HORIZONTAL
            b.subFeatureRow.layoutParams = LinearLayout.LayoutParams(0, metrics.rowHeightPx, 1f).apply {
                marginStart = gapPx
                topMargin = 0
            }
            b.cardCloudSpace.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f,
            )
            b.cardRadarPlaylist.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f,
            ).apply {
                marginStart = gapPx
                topMargin = 0
            }
            applySubFeatureCardLayout(stackedTall = true, density = density)
        } else if (useFeatureSplit) {
            val contentW = (scrollW - b.featureArrayContainer.paddingLeft - b.featureArrayContainer.paddingRight)
                .coerceAtLeast(1)
            val gapPx = dpInt(10)
            val metrics = PmAdaptiveMetrics.computeHomeFeatureSplitMetrics(
                contentWidthPx = contentW,
                density = density,
                gapPx = gapPx,
                isCompactHeight = compactHeight,
            )
            b.featureArrayContainer.orientation = LinearLayout.HORIZONTAL
            b.dailyCardContainer.layoutParams = LinearLayout.LayoutParams(metrics.dailyCardWidthPx, metrics.rowHeightPx)
            b.dailyRecommendCard.updateLayoutParams<ConstraintLayout.LayoutParams> {
                bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
                dimensionRatio = null
            }
            b.subFeatureRow.orientation = LinearLayout.VERTICAL
            b.subFeatureRow.layoutParams = LinearLayout.LayoutParams(0, metrics.rowHeightPx, 1f).apply {
                marginStart = gapPx
                topMargin = 0
            }
            b.cardCloudSpace.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            b.cardRadarPlaylist.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ).apply {
                marginStart = 0
                topMargin = dpInt(8)
            }
            applySubFeatureCardLayout(stackedTall = false, density = density)
        } else {
            b.featureArrayContainer.orientation = LinearLayout.VERTICAL
            b.dailyCardContainer.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            b.dailyRecommendCard.updateLayoutParams<ConstraintLayout.LayoutParams> {
                bottomToBottom = ConstraintLayout.LayoutParams.UNSET
                dimensionRatio = "800:250"
            }
            b.subFeatureRow.orientation = LinearLayout.HORIZONTAL
            b.subFeatureRow.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = 0
                topMargin = if (dailyVisible) dpInt(9) else 0
            }
            val cardH = dpInt(64)
            b.cardCloudSpace.layoutParams = LinearLayout.LayoutParams(0, cardH, 1f)
            b.cardRadarPlaylist.layoutParams = LinearLayout.LayoutParams(0, cardH, 1f).apply {
                topMargin = 0
                marginStart = dpInt(9)
            }
            applySubFeatureCardLayout(stackedTall = false, density = density)
        }

        // 2. 今日推荐歌单（平板横屏/平行分栏保持 2 行，仅手机横屏改为 1 行；横屏或平板按卡宽计算 1:1 封面行高避免上下压扁）
        val playlistSpan = PmAdaptiveMetrics.computeHomeRecommendPlaylistSpanCount(
            windowHeightPx = rootH,
            isLandscape = isLandscape,
            density = density,
        )
        val playlistHeight = if (isLandscape || isTablet) {
            val cardWidthPx = PmAdaptiveMetrics.computeHomeRecommendPlaylistCardWidthPx(
                containerWidthPx = scrollW,
                isLandscape = isLandscape,
                isTablet = isTablet,
                density = density,
            )
            PmAdaptiveMetrics.computeHomeRecommendPlaylistStripHeightPx(
                cardWidthPx = cardWidthPx,
                spanCount = playlistSpan,
                density = density,
            )
        } else {
            resources.getDimensionPixelSize(R.dimen.home_recommend_playlist_rv_height)
        }
        (b.homePlaylistRecyclerView.layoutManager as? GridLayoutManager)?.let { lm ->
            if (lm.spanCount != playlistSpan) {
                lm.spanCount = playlistSpan
                b.homePlaylistRecyclerView.recycledViewPool.clear()
            }
        }
        if (b.homePlaylistRecyclerView.layoutParams.height != playlistHeight) {
            b.homePlaylistRecyclerView.updateLayoutParams { height = playlistHeight }
        }
        if (::playlistAdapter.isInitialized) {
            playlistAdapter.updateContainerWidth(scrollW)
        }

        // 3. 今日歌曲推荐 + TopCard 3..6（横屏统一降为 3 行，并同步卡片宽度）
        val songSpan = PmAdaptiveMetrics.computeHomeSongGridSpanCount(isLandscape)
        val songStripHeight = if (songSpan == 3) {
            resources.getDimensionPixelSize(R.dimen.home_daily_song_row_height) * 3
        } else {
            resources.getDimensionPixelSize(R.dimen.home_daily_songs_rv_height)
        }
        val songStrips = listOf(
            b.homeDailySongsRecyclerView to (if (::dailySongAdapter.isInitialized) dailySongAdapter else null),
            b.homeTopCardRecyclerView3 to topCardAdapters[3],
            b.homeTopCardRecyclerView4 to topCardAdapters[4],
            b.homeTopCardRecyclerView5 to topCardAdapters[5],
            b.homeTopCardRecyclerView6 to topCardAdapters[6],
        )
        songStrips.forEach { (rv, songAdapter) ->
            (rv.layoutManager as? GridLayoutManager)?.let { lm ->
                if (lm.spanCount != songSpan) {
                    lm.spanCount = songSpan
                    rv.recycledViewPool.clear()
                }
            }
            if (rv.layoutParams.height != songStripHeight) {
                rv.updateLayoutParams { height = songStripHeight }
            }
            songAdapter?.updateContainerWidth(scrollW)
        }
    }

    private fun applySubFeatureCardLayout(stackedTall: Boolean, density: Float) {
        val b = _binding ?: return
        val dpInt = { v: Int -> (v * density).roundToInt() }
        val pairs = listOf(
            arrayOf(b.cloudSpaceContent, b.cloudSpaceIconBox, b.cloudSpaceIcon, b.cloudSpaceTextBox, b.cloudSpaceTitle, b.cloudSpaceDesc),
            arrayOf(b.radarPlaylistContent, b.radarPlaylistIconBox, b.radarPlaylistIcon, b.radarPlaylistTextBox, b.radarPlaylistTitle, b.radarPlaylistDesc),
        )
        pairs.forEach { views ->
            val content = views[0] as LinearLayout
            val iconBox = views[1] as View
            val icon = views[2] as View
            val textBox = views[3] as LinearLayout
            val title = views[4] as android.widget.TextView
            val desc = views[5] as android.widget.TextView
            if (stackedTall) {
                content.orientation = LinearLayout.VERTICAL
                content.gravity = Gravity.TOP or Gravity.START
                content.setPadding(dpInt(20), dpInt(18), dpInt(20), dpInt(18))
                iconBox.updateLayoutParams {
                    width = dpInt(40)
                    height = dpInt(40)
                }
                icon.updateLayoutParams {
                    width = dpInt(20)
                    height = dpInt(20)
                }
                textBox.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ).apply {
                    marginStart = 0
                }
                textBox.gravity = Gravity.BOTTOM
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                desc.updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dpInt(4) }
            } else {
                content.orientation = LinearLayout.HORIZONTAL
                content.gravity = Gravity.CENTER_VERTICAL
                content.setPaddingRelative(dpInt(11), 0, dpInt(10), 0)
                iconBox.updateLayoutParams {
                    width = dpInt(34)
                    height = dpInt(34)
                }
                icon.updateLayoutParams {
                    width = dpInt(18)
                    height = dpInt(18)
                }
                textBox.layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f,
                ).apply {
                    marginStart = dpInt(9)
                }
                textBox.gravity = Gravity.NO_GRAVITY
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                desc.updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dpInt(2) }
            }
        }
    }

    private fun renderTopCardSection(state: TopCardSectionState) {
        val section = when (state.cardId) {
            3 -> binding.topCardSection3
            4 -> binding.topCardSection4
            5 -> binding.topCardSection5
            6 -> binding.topCardSection6
            else -> return
        }
        val title = when (state.cardId) {
            3 -> binding.topCardTitle3
            4 -> binding.topCardTitle4
            5 -> binding.topCardTitle5
            6 -> binding.topCardTitle6
            else -> return
        }
        topCardAdapters[state.cardId]?.submitList(state.songs)
        when {
            state.isLoading && state.songs.isEmpty() -> {
                title.setText(R.string.common_loading_dots)
                topCardAdapters[state.cardId]?.showSkeleton()
                section.visibility = View.VISIBLE
            }
            state.songs.isNotEmpty() && state.title.isNotBlank() -> {
                title.text = state.title
                topCardAdapters[state.cardId]?.hideSkeleton()
                section.visibility = View.VISIBLE
            }
            else -> {
                topCardAdapters[state.cardId]?.hideSkeleton()
                section.visibility = View.GONE
            }
        }
    }

    private fun renderMainSectionsSkeleton(
        loading: Boolean,
        songsEmpty: Boolean,
        playlistsEmpty: Boolean,
    ) {
        if (loading && songsEmpty) {
            dailySongAdapter.showSkeleton()
        } else {
            dailySongAdapter.hideSkeleton()
        }
        if (loading && playlistsEmpty) {
            playlistAdapter.showSkeleton()
        } else {
            playlistAdapter.hideSkeleton()
        }
    }

    private companion object {
        const val TAG = "HomeRecommendRefreshed"
    }
}
