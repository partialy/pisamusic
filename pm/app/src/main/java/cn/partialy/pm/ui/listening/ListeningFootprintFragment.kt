package cn.partialy.pm.ui.listening

import cn.partialy.pm.ui.widget.SongSourceTagBinder
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityListeningFootprintBinding
import cn.partialy.pm.listening.ListeningInsightsDto
import cn.partialy.pm.listening.ListeningSourceShareDto
import cn.partialy.pm.listening.ListeningTimeSlotsDto
import cn.partialy.pm.listening.ListeningTrackStatDto
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.home.MiniPlayerPageTransition
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.SecondaryEnterTransitionDeferrer
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.resolveSecondaryListBottomPadding
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
import cn.partialy.pm.ui.search.SearchHeaderScrollPolicy
import dagger.hilt.android.AndroidEntryPoint
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 原生「听歌足迹」二级浏览页。
 * - 范式一悬浮清透磨砂顶栏（响应外观设置四项联动）+ 独立悬浮 MiniPlayer
 * - Violet 听歌等级与总时长 Hero 卡
 * - 近 7 / 30 天每日去重时长趋势柱状图（自研 ListeningTrendChartView，点击查看当日分钟数）
 * - 听歌习惯双卡（Sky 时段偏好 + Emerald PM/Yixi 双端占比）
 * - 音源分布条 + 可排序/筛选的常听曲目榜（点击直接驱动播放）
 */
@AndroidEntryPoint
class ListeningFootprintFragment : Fragment(), PmSecondaryPageFragment {

    private val viewModel: ListeningFootprintViewModel by viewModels()
    private var _binding: ActivityListeningFootprintBinding? = null
    private val binding get() = checkNotNull(_binding)
    private lateinit var trackAdapter: ListeningFootprintTrackAdapter
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null

    private var statusBarTopPx: Int = 0
    private var topChromeHeightPx: Int = 0
    private var lastScrollY: Int = 0

    private var imeBinding: PmImeBindingHandle? = null
    private var sharedBottomInsetPx = 0
    private var systemBottomInsetPx = 0
    private var isSecondaryForeground = false
    private val enterTransitionDeferrer = SecondaryEnterTransitionDeferrer()

    override val enterTransitionPostponeTimeoutMs: Long
        get() = enterTransitionDeferrer.postponeTimeoutMs(secondaryHost != null)

    override val isSecondaryEnterContentReady: Boolean
        get() = enterTransitionDeferrer.isContentReady

    private val secondaryHost
        get() = if (arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY) == true) {
            context?.findSecondaryPageHost()
        } else {
            null
        }

    private val hostActivity get() = requireActivity() as BaseDownloadActivity
    private val musicController get() = hostActivity.musicController

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivityListeningFootprintBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.headerGlassView.bindBackdropSource(binding.backdropContainer)

        setupInsets()
        initStaticVisuals()
        setupInteractions()
        if (secondaryHost == null) {
            setupMiniPlayer()
        } else {
            binding.homeMiniPlayer.root.isVisible = false
        }
        observeSharedBottomInset()
        observeState()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            binding.headerGlassView.applyAppearanceFromPrefs()
            updateGlassBounds()
            syncHeaderGlass(notifyBackdrop = true)
            if (isSecondaryForeground) applySystemBarAppearance()
            viewModel.refresh(initial = true)
        }
    }

    override fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {
        enterTransitionDeferrer.onTransitionStateChanged(isAnimating) { _binding != null }
    }

    override fun onDestroyView() {
        enterTransitionDeferrer.reset()
        imeBinding?.dispose()
        imeBinding = null
        binding.headerGlassView.bindBackdropSource(null)
        binding.footprintScrollView.setOnScrollChangeListener(null as NestedScrollView.OnScrollChangeListener?)
        binding.tracksRecycler.adapter = null
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        _binding = null
        super.onDestroyView()
    }

    private fun setupInsets() {
        val headerBasePx = dp(52)
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val miniOverlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
        val usesSharedMiniPlayer = secondaryHost != null

        imeBinding = binding.footprintRoot.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = PmImeAnimationStrategy.NONE,
            onSystemBarsChanged = { insets ->
                statusBarTopPx = insets.top
                systemBottomInsetPx = insets.bottom
                binding.statusBarSpacer.updateLayoutParams { height = statusBarTopPx }
                topChromeHeightPx = statusBarTopPx + headerBasePx

                if (!usesSharedMiniPlayer) {
                    binding.homeMiniPlayer.root.updateLayoutParams<FrameLayout.LayoutParams> {
                        bottomMargin = insets.bottom + miniBottomBase + miniOverlapPx
                    }
                }
                applyBottomInset()
                val topPad = topChromeHeightPx + dp(8)
                binding.footprintSwipeRefresh.setProgressViewOffset(false, topPad, topPad + dp(48))
                updateGlassBounds()
                syncHeaderGlass(notifyBackdrop = true)
            },
        )
    }

    private fun applyBottomInset() {
        val miniHeight = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val miniMargin = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val fallback = systemBottomInsetPx + miniHeight + miniMargin + dp(24)
        binding.footprintScrollView.updatePadding(
            top = topChromeHeightPx + dp(8),
            bottom = requireContext().resolveSecondaryListBottomPadding(sharedBottomInsetPx, fallback),
        )
    }

    private fun initStaticVisuals() {
        val violet = DiscoverSemanticPalette.tone(requireContext(), "violet")
        val sky = DiscoverSemanticPalette.tone(requireContext(), "sky")
        val emerald = DiscoverSemanticPalette.tone(requireContext(), "emerald")
        val amber = DiscoverSemanticPalette.tone(requireContext(), "amber")
        val rose = DiscoverSemanticPalette.tone(requireContext(), "rose")
        val muted = ContextCompat.getColor(requireContext(), R.color.mine_refreshed_surface_muted)
        val hairline = ContextCompat.getColor(requireContext(), R.color.mine_refreshed_hairline)

        binding.footprintStateIconWrap.background = DiscoverSemanticPalette.cardBackground(requireContext(), "violet", 20f)
        binding.footprintStateActionBtn.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(violet.iconStart, violet.iconEnd),
        ).apply { cornerRadius = 999f * resources.displayMetrics.density }

        binding.footprintHeroCard.background = DiscoverSemanticPalette.cardBackground(requireContext(), "violet", 18f)
        binding.heroLevelPill.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(violet.iconStart, violet.iconEnd),
        ).apply { cornerRadius = 999f * resources.displayMetrics.density }
        binding.heroLevelTrack.background = DiscoverSemanticPalette.pillBackground(
            ColorUtils.setAlphaComponent(violet.accent, 36),
        )
        binding.heroLevelFill.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(violet.iconStart, violet.iconEnd),
        ).apply { cornerRadius = 999f }
        binding.heroMetricsDivider.setBackgroundColor(violet.stroke)

        binding.trendSectionBar.background = DiscoverSemanticPalette.pillBackground(violet.iconEnd)
        binding.trendRangeToggle.background = DiscoverSemanticPalette.pillBackground(muted)
        binding.trendSelectedPill.background = DiscoverSemanticPalette.pillBackground(
            ColorUtils.setAlphaComponent(violet.accent, 30),
        )

        binding.habitSectionBar.background = DiscoverSemanticPalette.pillBackground(sky.iconEnd)
        binding.habitTimeCard.background = DiscoverSemanticPalette.cardBackground(requireContext(), "sky", 16f)
        binding.habitDeviceCard.background = DiscoverSemanticPalette.cardBackground(requireContext(), "emerald", 16f)

        binding.sourceSectionBar.background = DiscoverSemanticPalette.pillBackground(amber.iconEnd)
        binding.tracksSectionBar.background = DiscoverSemanticPalette.pillBackground(rose.iconEnd)

        binding.tracksLoadMoreBtn.background = DiscoverSemanticPalette.pillBackground(muted, hairline, dp(1))

        // 构建音源筛选胶囊
        val sourceChips = listOf(
            ListeningFootprintUiState.SOURCE_ALL to "全部音源",
            "kg" to SongSourceTagBinder.fullLabel("kg"),
            "kg-lite" to SongSourceTagBinder.fullLabel("kg-lite"),
            "wy" to SongSourceTagBinder.fullLabel("wy"),
            "cloud" to SongSourceTagBinder.fullLabel("cloud"),
            "local" to SongSourceTagBinder.fullLabel("local"),
            "kw" to SongSourceTagBinder.fullLabel("kw"),
        )
        binding.tracksSourceChips.removeAllViews()
        sourceChips.forEachIndexed { idx, (key, label) ->
            val chip = TextView(requireContext()).apply {
                tag = key
                text = label
                textSize = 11.5f
                setTypeface(typeface, Typeface.BOLD)
                includeFontPadding = false
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener { viewModel.selectSourceFilter(key) }
            }
            binding.tracksSourceChips.addView(
                chip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginEnd = if (idx == sourceChips.lastIndex) 0 else dp(6)
                },
            )
        }
    }

    private fun setupInteractions() {
        binding.backButton.setOnClickListener { closePage() }
        binding.infoButton.setOnClickListener { showMethodologyDialog() }

        binding.footprintSwipeRefresh.setOnRefreshListener {
            viewModel.refresh(initial = false)
        }

        binding.footprintScrollView.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, _ ->
                lastScrollY = scrollY.coerceAtLeast(0)
                syncHeaderGlass(notifyBackdrop = false)
            },
        )

        binding.trendRange7Btn.setOnClickListener { viewModel.selectDaysRange(7) }
        binding.trendRange30Btn.setOnClickListener { viewModel.selectDaysRange(30) }
        binding.trendChartView.setOnBarSelectedListener { idx, _ ->
            viewModel.selectBar(idx)
        }

        binding.sortDurationBtn.setOnClickListener {
            viewModel.selectSort(ListeningFootprintUiState.SORT_LISTENED_MS)
        }
        binding.sortPlayCountBtn.setOnClickListener {
            viewModel.selectSort(ListeningFootprintUiState.SORT_PLAY_COUNT)
        }
        binding.sortRecentBtn.setOnClickListener {
            viewModel.selectSort(ListeningFootprintUiState.SORT_LAST_LISTENED)
        }

        trackAdapter = ListeningFootprintTrackAdapter { track, list ->
            playFootprintTrack(track, list)
        }
        binding.tracksRecycler.layoutManager = LinearLayoutManager(requireContext())
        binding.tracksRecycler.adapter = trackAdapter
        binding.tracksRecycler.itemAnimator = null

        binding.tracksLoadMoreBtn.setOnClickListener {
            viewModel.loadMoreTracks()
        }
    }

    private fun setupMiniPlayer() {
        miniPlayerBinder = HomeMiniPlayerBinder(
            activity = hostActivity,
            mini = binding.homeMiniPlayer,
            musicController = musicController,
            transitionCompanionsProvider = {
                listOf(binding.topChrome, binding.headerGlassView).map { view ->
                    MiniPlayerPageTransition.CompanionTarget(
                        view,
                        MiniPlayerPageTransition.CompanionTarget.Direction.UP,
                    )
                }
            },
        ).apply {
            setupClicks()
            startObserving(viewLifecycleOwner)
        }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collectLatest { state ->
                    binding.footprintSwipeRefresh.isRefreshing = state.refreshing
                    val ready = !state.loggedIn || state.insights != null || (!state.loading && state.errorMessage != null)
                    enterTransitionDeferrer.runOrDeferLatest(
                        key = "uiState",
                        fragment = this@ListeningFootprintFragment,
                        host = secondaryHost,
                        markReady = ready,
                    ) {
                        if (_binding != null) render(state)
                    }
                }
            }
        }
    }

    private fun render(state: ListeningFootprintUiState) {
        if (!state.loggedIn) {
            binding.footprintLoadingWrap.isVisible = false
            binding.footprintContentWrap.isVisible = false
            binding.footprintStateWrap.isVisible = true
            binding.footprintStateTitle.text = "登录同步你的听歌足迹"
            binding.footprintStateDesc.text = "自动汇总Pisa Music手机端与Pisa Music桌面端听歌时长、趋势图谱、时段习惯与最爱循环曲目"
            binding.footprintStateActionBtn.text = "立即登录"
            binding.footprintStateActionBtn.setOnClickListener { LoginActivity.start(requireActivity()) }
            return
        }

        if (state.loading && state.insights == null) {
            binding.footprintLoadingWrap.isVisible = true
            binding.footprintStateWrap.isVisible = false
            binding.footprintContentWrap.isVisible = false
            return
        }

        val insights = state.insights
        if (insights == null) {
            binding.footprintLoadingWrap.isVisible = false
            binding.footprintContentWrap.isVisible = false
            binding.footprintStateWrap.isVisible = true
            binding.footprintStateTitle.text = "听歌足迹加载失败"
            binding.footprintStateDesc.text = state.errorMessage ?: "请检查网络后下拉重试"
            binding.footprintStateActionBtn.text = "重新加载"
            binding.footprintStateActionBtn.setOnClickListener { viewModel.refresh(initial = true) }
            return
        }

        val totalMs = insights.summary?.totalMs ?: 0L
        if (totalMs <= 0L && insights.overview.trackCount <= 0 && state.tracks.isEmpty()) {
            binding.footprintLoadingWrap.isVisible = false
            binding.footprintContentWrap.isVisible = false
            binding.footprintStateWrap.isVisible = true
            binding.footprintStateTitle.text = "还没有记录到听歌足迹"
            binding.footprintStateDesc.text = "播放任意歌曲超过 30 秒后，这里将自动生成你的专属听歌等级、趋势图表与常听榜单"
            binding.footprintStateActionBtn.text = "去听歌"
            binding.footprintStateActionBtn.setOnClickListener { closePage() }
            return
        }

        binding.footprintLoadingWrap.isVisible = false
        binding.footprintStateWrap.isVisible = false
        binding.footprintContentWrap.isVisible = true

        renderHero(insights)
        renderTrend(insights, state.daysRange, state.selectedBarIndex)
        renderHabits(insights)
        renderSources(insights.sources)
        renderTracksSection(state)
    }

    private fun renderHero(insights: ListeningInsightsDto) {
        val summary = insights.summary
        val totalMinutes = summary?.totalMinutes ?: 0L
        if (totalMinutes >= 60L) {
            val hours = totalMinutes / 60.0
            binding.heroTotalMain.text = String.format(Locale.US, "%.1f", hours).removeSuffix(".0")
            binding.heroTotalUnit.text = "小时 · ${formatNumber(totalMinutes)} 分钟"
        } else {
            binding.heroTotalMain.text = totalMinutes.toString()
            binding.heroTotalUnit.text = "分钟"
        }

        val level = summary?.level
        val lvNum = level?.level ?: 1
        binding.heroLevelPill.text = "Lv.$lvNum ${levelTitle(lvNum)}"

        val minMin = level?.minMinutes ?: 0L
        val maxMin = level?.maxMinutes
        val progressRatio = if (maxMin == null || maxMin <= minMin) {
            1f
        } else {
            ((totalMinutes - minMin).toFloat() / (maxMin - minMin).toFloat()).coerceIn(0.04f, 1f)
        }
        binding.heroLevelTrack.post {
            val w = binding.heroLevelTrack.width
            if (w > 0) {
                val targetW = (w * progressRatio).roundToInt().coerceAtLeast(dp(8))
                if (binding.heroLevelFill.layoutParams.width != targetW) {
                    binding.heroLevelFill.layoutParams = binding.heroLevelFill.layoutParams.apply {
                        width = targetW
                    }
                }
            }
        }
        binding.heroLevelLeftMeta.text = "当前 Lv.$lvNum（${formatNumber(minMin)} 分钟起）"
        binding.heroLevelRightMeta.text = if (maxMin == null) {
            "已达最高听歌等级"
        } else {
            val remain = (maxMin + 1L - totalMinutes).coerceAtLeast(1L)
            "距 Lv.${lvNum + 1} 还差 ${formatNumber(remain)} 分钟"
        }

        binding.heroMetricTracks.text = "${formatNumber(insights.overview.trackCount.toLong())} 首"
        binding.heroMetricCompletion.text = "${insights.overview.completionRate}%"
        binding.heroMetricArtist.text = insights.overview.topArtist?.takeIf { it.isNotBlank() } ?: "--"
    }

    private fun renderTrend(insights: ListeningInsightsDto, daysRange: Int, selectedIndex: Int) {
        val violet = DiscoverSemanticPalette.tone(requireContext(), "violet")
        val elevated = ContextCompat.getColor(requireContext(), R.color.mine_refreshed_canvas_bg)
        val secondary = ContextCompat.getColor(requireContext(), R.color.mine_refreshed_text_secondary)

        fun styleRangeBtn(view: TextView, active: Boolean) {
            view.setTextColor(if (active) violet.accent else secondary)
            view.background = if (active) {
                DiscoverSemanticPalette.pillBackground(elevated)
            } else {
                null
            }
        }
        styleRangeBtn(binding.trendRange7Btn, daysRange == 7)
        styleRangeBtn(binding.trendRange30Btn, daysRange == 30)

        val periodHours = insights.overview.periodTotalMs / 3_600_000.0
        val periodStr = if (periodHours >= 1.0) {
            "${String.format(Locale.US, "%.1f", periodHours).removeSuffix(".0")} 小时"
        } else {
            "${(insights.overview.periodTotalMs / 60_000L)} 分钟"
        }
        binding.trendSummaryText.text = "周期累计 $periodStr · 日均 ${insights.overview.dailyAvgMinutes} 分钟"

        val points = insights.dailyTrend
        val safeIdx = if (points.isEmpty()) -1 else selectedIndex.coerceIn(0, points.lastIndex)
        if (safeIdx in points.indices) {
            val pt = points[safeIdx]
            binding.trendSelectedPill.isVisible = true
            binding.trendSelectedPill.text = "${formatDayShort(pt.dayKey)} · ${pt.minutes} 分钟"
        } else {
            binding.trendSelectedPill.isVisible = false
        }

        binding.trendChartView.setData(points, safeIdx, animate = true)
    }

    private fun renderHabits(insights: ListeningInsightsDto) {
        renderTimeSlots(insights.timeSlots)

        val platforms = insights.platforms
        val androidPct = (platforms.androidRatio * 100.0).roundToInt().coerceIn(0, 100)
        val desktopPct = if (platforms.androidMs + platforms.desktopMs > 0L) (100 - androidPct) else 0
        binding.habitDevicePmVal.text = "$androidPct% · ${formatHoursShort(platforms.androidMs)}"
        binding.habitDeviceYixiVal.text = "$desktopPct% · ${formatHoursShort(platforms.desktopMs)}"

        val emerald = DiscoverSemanticPalette.tone(requireContext(), "emerald")
        val bar = binding.habitDeviceBar
        bar.removeAllViews()
        val pmW = platforms.androidMs.coerceAtLeast(0L)
        val yixiW = platforms.desktopMs.coerceAtLeast(0L)
        if (pmW + yixiW <= 0L) {
            bar.addView(
                View(requireContext()).apply {
                    background = DiscoverSemanticPalette.pillBackground(
                        ColorUtils.setAlphaComponent(emerald.accent, 45),
                    )
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
            )
        } else {
            if (pmW > 0L) {
                bar.addView(
                    View(requireContext()).apply {
                        background = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(emerald.iconStart, emerald.iconEnd),
                        ).apply { cornerRadius = 999f }
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, pmW.toFloat()).apply {
                        if (yixiW > 0L) marginEnd = dp(3)
                    },
                )
            }
            if (yixiW > 0L) {
                bar.addView(
                    View(requireContext()).apply {
                        background = DiscoverSemanticPalette.pillBackground(
                            ColorUtils.setAlphaComponent(emerald.iconEnd, 82),
                        )
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, yixiW.toFloat()),
                )
            }
        }
    }

    private fun renderTimeSlots(timeSlots: ListeningTimeSlotsDto) {
        val sky = DiscoverSemanticPalette.tone(requireContext(), "sky")
        val secondary = ContextCompat.getColor(requireContext(), R.color.mine_refreshed_text_secondary)

        val persona = when (timeSlots.peakSlot) {
            "morning" -> "清晨醒耳党"
            "afternoon" -> "午后漫游党"
            "evening" -> "傍晚放松党"
            "late_night" -> "深夜沉浸党"
            else -> "均衡听歌党"
        }
        binding.habitTimePersona.text = persona
        binding.habitTimeSub.text = timeSlots.peakHour?.let { hour ->
            String.format(Locale.US, "%02d:00 为全天听歌峰值", hour)
        } ?: "继续听歌解锁你的时段画像"

        val slotNames = mapOf(
            "morning" to "清晨",
            "afternoon" to "午后",
            "evening" to "傍晚",
            "late_night" to "深夜",
        )
        val slotList = if (timeSlots.slots.isNotEmpty()) {
            timeSlots.slots
        } else {
            listOf("morning", "afternoon", "evening", "late_night").map {
                cn.partialy.pm.listening.ListeningTimeSlotDto(key = it)
            }
        }
        val maxMs = slotList.maxOfOrNull { it.listenedMs }?.coerceAtLeast(1L) ?: 1L

        val container = binding.habitTimeSlotBars
        container.removeAllViews()
        for (slot in slotList) {
            val isPeak = slot.key == timeSlots.peakSlot && slot.listenedMs > 0L
            val col = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            }
            val barH = if (slot.listenedMs <= 0L) {
                dp(6)
            } else {
                (dp(30) * (slot.listenedMs.toFloat() / maxMs.toFloat())).roundToInt().coerceIn(dp(6), dp(30))
            }
            val barView = View(requireContext()).apply {
                background = if (isPeak) {
                    GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(sky.iconStart, sky.iconEnd),
                    ).apply { cornerRadius = dp(5).toFloat() }
                } else {
                    GradientDrawable().apply {
                        cornerRadius = dp(5).toFloat()
                        setColor(ColorUtils.setAlphaComponent(sky.iconStart, 72))
                    }
                }
            }
            col.addView(barView, LinearLayout.LayoutParams(dp(16), barH))
            col.addView(
                TextView(requireContext()).apply {
                    text = slotNames[slot.key] ?: slot.key
                    textSize = 9.5f
                    setTypeface(typeface, if (isPeak) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (isPeak) sky.accent else secondary)
                    includeFontPadding = false
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(4) },
            )
            container.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        }
    }

    private fun renderSources(sources: List<ListeningSourceShareDto>) {
        if (sources.isEmpty()) {
            binding.sourceDistSection.isVisible = false
            return
        }
        binding.sourceDistSection.isVisible = true
        val bar = binding.footprintSourceBar
        bar.removeAllViews()

        val legendParts = ArrayList<String>(sources.size)
        sources.forEachIndexed { idx, item ->
            val pct = (item.ratio * 100.0).roundToInt().coerceAtLeast(1)
            val color = when (item.source.lowercase(Locale.ROOT)) {
                "kg" -> 0xFF38BDF8.toInt()
                "kg-lite" -> 0xFFA855F7.toInt()
                "wy" -> 0xFFF43F5E.toInt()
                "cloud" -> 0xFF14B8A6.toInt()
                "local" -> 0xFF67C23A.toInt()
                "kw" -> 0xFFF59E0B.toInt()
                else -> 0xFF64748B.toInt()
            }
            val label = SongSourceTagBinder.fullLabel(item.source).ifBlank { "—" }
            legendParts.add("$label $pct%")
            bar.addView(
                View(requireContext()).apply {
                    background = DiscoverSemanticPalette.pillBackground(color)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, item.listenedMs.coerceAtLeast(1L).toFloat()).apply {
                    if (idx < sources.lastIndex) marginEnd = dp(2)
                },
            )
        }
        binding.footprintSourceLegend.text = legendParts.joinToString("  ·  ")
    }

    private fun renderTracksSection(state: ListeningFootprintUiState) {
        val primary = ContextCompat.getColor(requireContext(), R.color.mine_refreshed_text_primary)
        val tertiary = ContextCompat.getColor(requireContext(), R.color.mine_refreshed_text_tertiary)
        val secondary = ContextCompat.getColor(requireContext(), R.color.mine_refreshed_text_secondary)
        val muted = ContextCompat.getColor(requireContext(), R.color.mine_refreshed_surface_muted)
        val hairline = ContextCompat.getColor(requireContext(), R.color.mine_refreshed_hairline)
        val violet = DiscoverSemanticPalette.tone(requireContext(), "violet")

        binding.tracksTotalText.text = "共 ${state.tracksTotal} 首"

        fun styleSortTab(view: TextView, active: Boolean) {
            view.setTextColor(if (active) primary else tertiary)
            view.setTypeface(Typeface.DEFAULT, if (active) Typeface.BOLD else Typeface.NORMAL)
        }
        styleSortTab(binding.sortDurationBtn, state.sortBy == ListeningFootprintUiState.SORT_LISTENED_MS)
        styleSortTab(binding.sortPlayCountBtn, state.sortBy == ListeningFootprintUiState.SORT_PLAY_COUNT)
        styleSortTab(binding.sortRecentBtn, state.sortBy == ListeningFootprintUiState.SORT_LAST_LISTENED)

        for (i in 0 until binding.tracksSourceChips.childCount) {
            val chip = binding.tracksSourceChips.getChildAt(i) as? TextView ?: continue
            val active = chip.tag == state.sourceFilter
            if (active) {
                chip.setTextColor(violet.accent)
                chip.background = DiscoverSemanticPalette.pillBackground(
                    ColorUtils.setAlphaComponent(violet.accent, 32),
                    violet.stroke,
                    dp(1),
                )
            } else {
                chip.setTextColor(secondary)
                chip.background = DiscoverSemanticPalette.pillBackground(muted, hairline, dp(1))
            }
        }

        binding.tracksLoadingIndicator.isVisible = state.tracksLoading && state.tracks.isEmpty()
        binding.tracksEmptyHint.isVisible = !state.tracksLoading && state.tracks.isEmpty()
        binding.tracksRecycler.isVisible = state.tracks.isNotEmpty()
        trackAdapter.submit(state.tracks, state.sortBy)

        binding.tracksLoadMoreBtn.isVisible = state.tracksHasMore && state.tracks.isNotEmpty()
        binding.tracksLoadMoreBtn.text = if (state.tracksLoadingMore) "正在加载更多…" else "加载更多常听曲目"
        binding.tracksLoadMoreBtn.isEnabled = !state.tracksLoadingMore
    }

    private fun playFootprintTrack(track: ListeningTrackStatDto, allTracks: List<ListeningTrackStatDto>) {
        val playableSongs = ArrayList<SongInfo>(allTracks.size)
        var targetIndex = 0
        for (item in allTracks) {
            val song = toSongInfo(item) ?: continue
            if (item.source == track.source && item.songId == track.songId) {
                targetIndex = playableSongs.size
            }
            playableSongs.add(song)
        }
        val selected = playableSongs.getOrNull(targetIndex)
        if (selected == null) {
            PmMessage.info(this, "该本地记录暂不支持跨设备直接播放")
            return
        }
        musicController.setPlayListLazy(
            playableSongs,
            targetIndex,
            origin = QueueOriginMetadata("listening_footprint", "听歌足迹"),
        )
        musicController.play(selected, autoPlay = true)
        PmMessage.success(this, "正在播放：${selected.name}")
    }

    private fun toSongInfo(item: ListeningTrackStatDto): SongInfo? {
        val type = when (item.source.lowercase(Locale.ROOT)) {
            "kg" -> SongType.KG
            "kg-lite" -> SongType.KGL
            "wy" -> SongType.WY
            "kw" -> SongType.KW
            "cloud" -> SongType.CLOUD
            else -> return null
        }
        if (item.songId.isBlank()) return null
        return SongInfo(
            id = item.songId,
            type = type,
            name = item.title.ifBlank { "未知歌曲" },
            artist = item.artist.ifBlank { "未知歌手" },
            coverUrl = item.coverUrl.orEmpty(),
            album = item.album.takeIf { it.isNotBlank() },
            duration = item.durationMs?.div(1000L)?.toInt(),
            durationMs = item.durationMs,
        )
    }

    private fun showMethodologyDialog() {
        PmMinimalDialog.show(
            context = requireActivity(),
            title = "听歌足迹统计说明",
            message = "1. 双端去重合并：自动汇总 Pisa Music手机端与 Pisa Music桌面端有效播放片段，多端同时播放的重叠时间段仅计入一次。\n\n" +
                "2. 播放与完播判定：单次播放超过 30 秒（短曲目超过 50%）计入 1 次有效播放；完整播至自然结束计入完播。\n\n" +
                "3. 等级规则：按累计有效听歌分钟数实时匹配服务端听歌等级区间。",
            messageGravity = Gravity.START,
            confirmText = "知道了",
        )
    }

    private fun updateGlassBounds() {
        if (topChromeHeightPx <= 0) return
        val featherPx = ceil(binding.headerGlassView.effectiveFeatherHeightPx).toInt()
        val totalHeight = (topChromeHeightPx + featherPx).coerceAtLeast(1)
        if (binding.headerGlassView.layoutParams.height != totalHeight) {
            binding.headerGlassView.updateLayoutParams { height = totalHeight }
        }
    }

    private fun syncHeaderGlass(notifyBackdrop: Boolean) {
        if (topChromeHeightPx <= 0) {
            binding.headerGlassView.glassProgress = 0f
            return
        }
        val state = SearchHeaderScrollPolicy.resolveParadigmOne(
            scrollYPx = lastScrollY.toFloat(),
            density = resources.displayMetrics.density,
        )
        binding.headerGlassView.activeSolidHeightPx = topChromeHeightPx.toFloat()
        binding.headerGlassView.glassProgress = state.glassProgress
        if (notifyBackdrop && state.glassProgress > 0.001f) {
            binding.headerGlassView.notifyBackdropChanged()
        }
    }

    private fun levelTitle(level: Int): String = when {
        level <= 1 -> "初遇旋律"
        level == 2 -> "微风听客"
        level == 3 -> "耳畔常伴"
        level == 4 -> "节拍捕手"
        level == 5 -> "声景行者"
        level == 6 -> "黑胶收藏家"
        level == 7 -> "乐林漫步"
        level == 8 -> "声浪共振"
        level == 9 -> "灵魂共鸣"
        else -> "永恒知音"
    }

    private fun formatDayShort(dayKey: String): String {
        val parts = dayKey.split("-")
        return if (parts.size == 3) {
            "${parts[1].toIntOrNull() ?: parts[1]}月${parts[2].toIntOrNull() ?: parts[2]}日"
        } else {
            dayKey
        }
    }

    private fun formatHoursShort(ms: Long): String {
        val hours = ms / 3_600_000.0
        return if (hours >= 1.0) {
            "${String.format(Locale.US, "%.1f", hours).removeSuffix(".0")}h"
        } else {
            "${(ms / 60_000L)}m"
        }
    }

    private fun formatNumber(value: Long): String = NumberFormat.getNumberInstance(Locale.CHINA).format(value)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        isSecondaryForeground = isForeground
        if (_binding == null) return
        if (isForeground) {
            applySystemBarAppearance()
        }
    }

    private fun applySystemBarAppearance() {
        if (!shouldApplySecondarySystemBarAppearance(secondaryHost)) return
        val view = _binding?.root ?: return
        val host = activity as? BaseDownloadActivity ?: return
        if (host.isEmbeddedPlayerOpen()) return
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(host.window, view).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private fun closePage() {
        val host = secondaryHost
        if (host != null) {
            host.closeSecondaryPage(this)
        } else {
            activity?.finish()
        }
    }

    private fun observeSharedBottomInset() {
        val host = secondaryHost ?: return
        sharedBottomInsetPx = host.secondaryBottomContentInsetFlow.value
        applyBottomInset()
        viewLifecycleOwner.lifecycleScope.launch {
            host.secondaryBottomContentInsetFlow.collect { inset ->
                sharedBottomInsetPx = inset
                applyBottomInset()
            }
        }
    }

    companion object {
        const val ROUTE_TAG = "listening_footprint"
    }
}
