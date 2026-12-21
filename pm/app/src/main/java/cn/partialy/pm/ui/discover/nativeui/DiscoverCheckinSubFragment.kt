package cn.partialy.pm.ui.discover.nativeui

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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.databinding.FragmentDiscoverCheckinBinding
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.checkin.CheckinLogItemDto
import cn.partialy.pm.network.checkin.CheckinRepository
import cn.partialy.pm.network.checkin.CheckinRewardItemDto
import cn.partialy.pm.network.checkin.CheckinStatusDto
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.dialog.CheckinHistorySheet
import cn.partialy.pm.ui.dialog.ExtraQuotaHistorySheet
import cn.partialy.pm.download.quota.SongDownloadQuotaRepository
import com.google.android.material.bottomsheet.BottomSheetDialog
import cn.partialy.pm.ui.message.PmMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import kotlin.math.roundToInt

/**
 * 发现页 Tab 1：原生每日签到（定稿方案 A：7 天连签阶梯 Hero 卡 + 当月日历 + 双列直达卡 + 规则说明）。
 */
@AndroidEntryPoint
class DiscoverCheckinSubFragment : Fragment() {

    private var _binding: FragmentDiscoverCheckinBinding? = null
    private val binding get() = _binding!!

    private val viewModel: DiscoverNativeViewModel by viewModels(
        ownerProducer = { requireParentFragment() },
    )

    @Inject lateinit var checkinRepository: CheckinRepository
    @Inject lateinit var quotaRepository: SongDownloadQuotaRepository
    private var recordsSheet: BottomSheetDialog? = null

    private var topInsetPx: Int = 0
    private var bottomInsetPx: Int = 0
    private var horizontalSafeInsets: Pair<Int, Int> = 0 to 0
    private var selectedDayKey: String? = null
    private var lastRenderedState: DiscoverNativeUiState? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentDiscoverCheckinBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initStaticChrome()
        setupInteractions()
        observeHostInsets()
        observeState()
    }

    override fun onDestroyView() {
        recordsSheet?.dismiss()
        recordsSheet = null
        _binding = null
        super.onDestroyView()
    }

    private fun initStaticChrome() {
        val ctx = requireContext()
        val emerald = DiscoverSemanticPalette.tone(ctx, "emerald")
        val sky = DiscoverSemanticPalette.tone(ctx, "sky")
        binding.calendarSectionBar.background = DiscoverSemanticPalette.pillBackground(emerald.iconEnd)
        binding.rulesSectionBar.background = DiscoverSemanticPalette.pillBackground(sky.iconEnd)
        binding.calendarCheckedCountPill.background = DiscoverSemanticPalette.pillBackground(
            ColorUtils.setAlphaComponent(emerald.accent, 32),
        )
        binding.calendarSelectedDayBar.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted))
            setStroke(dp(1), ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline))
        }

        binding.checkinQuotaTile.background = DiscoverSemanticPalette.cardBackground(ctx, "sky", 16f)
        binding.checkinQuotaIconWrap.background = DiscoverSemanticPalette.iconBackground(ctx, "sky", 10f)
        binding.checkinHistoryTile.background = DiscoverSemanticPalette.cardBackground(ctx, "emerald", 16f)
        binding.checkinHistoryIconWrap.background = DiscoverSemanticPalette.iconBackground(ctx, "emerald", 10f)
        binding.calendarPanelCard?.background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(ContextCompat.getColor(ctx, R.color.pm_sheet_surface))
            setStroke(dp(1).coerceAtLeast(1), ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline))
        }

        val weekdays = listOf("日", "一", "二", "三", "四", "五", "六")
        val tertiary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary)
        binding.calendarWeekHeader.removeAllViews()
        for (w in weekdays) {
            binding.calendarWeekHeader.addView(
                TextView(ctx).apply {
                    text = w
                    textSize = 11f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(tertiary)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(4), 0, dp(4))
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
    }

    private fun setupInteractions() {
        binding.checkinSwipeRefresh.setOnRefreshListener {
            viewModel.refreshAll(initial = false)
        }
        binding.checkinScrollView.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, _ ->
                (parentFragment as? DiscoverTabHost)?.onTabScrolled(
                    DiscoverNativeFragment.TAB_CHECKIN,
                    scrollY.coerceAtLeast(0),
                )
            },
        )
        binding.checkinQuotaTile.setOnClickListener { openExtraQuotaHistory() }
        binding.checkinHistoryTile.setOnClickListener { openHistorySheet() }
    }

    private fun observeHostInsets() {
        val host = parentFragment as? DiscoverTabHost ?: return
        binding.root.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (_binding != null && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                applyScrollPadding()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    host.topChromeInsetFlow.collectLatest { top ->
                        topInsetPx = top
                        applyScrollPadding()
                    }
                }
                launch {
                    host.bottomChromeInsetFlow.collectLatest { bottom ->
                        bottomInsetPx = bottom
                        applyScrollPadding()
                    }
                }
                launch {
                    host.horizontalSafeInsetFlow.collectLatest { safeInsets ->
                        horizontalSafeInsets = safeInsets
                        applyScrollPadding()
                    }
                }
            }
        }
    }

    private fun applyScrollPadding() {
        val b = _binding ?: return
        val ctx = context ?: return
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
        val isTabletTwoPane = b.calendarPanelCard != null
        // 手机布局内容容器已含 16dp 左右 padding，平板双栏布局无内置左右 padding，统一对齐 36dp 基线。
        val extraSidePad = when {
            isTabletTwoPane -> dp(PmAdaptiveMetrics.TABLET_WIDE_HORIZONTAL_PADDING_DP)
            useTabletWidePad -> dp(PmAdaptiveMetrics.TABLET_WIDE_HORIZONTAL_PADDING_DP - 16)
            else -> 0
        }
        val topPad = topInsetPx + dp(8)
        val bottomPad = bottomInsetPx + dp(18)
        b.checkinScrollView.setPadding(
            horizontalSafeInsets.first + extraSidePad,
            topPad,
            horizontalSafeInsets.second + extraSidePad,
            bottomPad,
        )
        b.checkinSwipeRefresh.setProgressViewOffset(false, topPad, topPad + dp(48))
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collectLatest { state ->
                    binding.checkinSwipeRefresh.isRefreshing = state.refreshing
                    lastRenderedState = state
                    render(state)
                }
            }
        }
    }

    private fun render(state: DiscoverNativeUiState) {
        val ctx = requireContext()
        val status = state.checkinStatus
        val loggedIn = state.loggedIn
        val enabled = status?.enabled != false
        val signed = loggedIn && status?.checkedInToday == true
        val rewards = status?.rewards?.takeIf { it.isNotEmpty() } ?: defaultRewards()
        val streak = if (loggedIn) (status?.currentStreak ?: 0) else 0
        val totalDays = if (loggedIn) (status?.totalDays ?: 0) else 0
        val completedCycle = if (loggedIn) (status?.completedCycleDays ?: 0).coerceIn(0, 7) else 0
        val nextCycleDay = if (loggedIn) (status?.nextCycleDay ?: 1).coerceIn(1, 7) else 1
        val extraRemaining = state.quota?.extraRemaining ?: status?.extraRemaining ?: 0L
        val todayReward = status?.todayReward
            ?: rewards.firstOrNull { it.day == if (signed) completedCycle.coerceAtLeast(1) else nextCycleDay }
            ?: rewards.first()

        renderHeroCard(
            loggedIn = loggedIn,
            enabled = enabled,
            signed = signed,
            submitting = state.checkinSubmitting,
            streak = streak,
            totalDays = totalDays,
            completedCycle = completedCycle,
            nextCycleDay = nextCycleDay,
            todayReward = todayReward,
            rewards = rewards,
        )

        renderCalendar(status, loggedIn, enabled, signed, todayReward)

        binding.checkinQuotaTileSub.text = if (loggedIn) "剩余 $extraRemaining 次 ›" else "登录查看 ›"
        binding.checkinHistoryTileSub.text = if (loggedIn) "累计 $totalDays 天 ›" else "查看流水 ›"

        val rulesText = status?.rulesNote?.trim()?.takeIf { it.isNotBlank() }
            ?: "1. 每日 00:00（北京时间）刷新签到资格，连续签到满 7 天后次日自动开启新一轮循环奖励。\n" +
                "2. 签到获得的额外下载次数为永久有效，优先在每日基础下载配额用尽后自动抵扣。\n" +
                "3. 若中途断签，连续签到天数将从第 1 天重新计算，历史已领取奖励不受影响。"
        binding.checkinRulesText.text = rulesText
    }

    private fun renderHeroCard(
        loggedIn: Boolean,
        enabled: Boolean,
        signed: Boolean,
        submitting: Boolean,
        streak: Int,
        totalDays: Int,
        completedCycle: Int,
        nextCycleDay: Int,
        todayReward: CheckinRewardItemDto,
        rewards: List<CheckinRewardItemDto>,
    ) {
        val ctx = requireContext()
        val amber = DiscoverSemanticPalette.tone(ctx, "amber")
        val emerald = DiscoverSemanticPalette.tone(ctx, "emerald")
        val sky = DiscoverSemanticPalette.tone(ctx, "sky")
        val mutedFill = ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted)
        val hairline = ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline)
        val secondary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary)
        val tertiary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary)

        val toneKey = when {
            !loggedIn -> "sky"
            !enabled -> "muted"
            signed -> "emerald"
            else -> "amber"
        }
        binding.checkinHeroCard.background = if (toneKey == "muted") {
            GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(mutedFill)
                setStroke(dp(1), hairline)
            }
        } else {
            DiscoverSemanticPalette.cardBackground(ctx, toneKey, 18f)
        }

        val activeAccent = when (toneKey) {
            "sky" -> sky.accent
            "emerald" -> emerald.accent
            "muted" -> secondary
            else -> amber.accent
        }
        val activeStroke = when (toneKey) {
            "sky" -> sky.stroke
            "emerald" -> emerald.stroke
            "muted" -> hairline
            else -> amber.stroke
        }

        binding.checkinHeroKicker.setTextColor(activeAccent)
        binding.checkinHeroKicker.text = when {
            !loggedIn -> "每日签到 · 领永久额外下载配额"
            !enabled -> "每日签到 · 暂未开放"
            signed -> "今日已签到 · 明天 00:00 刷新"
            nextCycleDay == 7 -> "连签冲刺 · 今日解锁第 7 天大奖"
            else -> "每日签到 · 7 天一轮阶梯加成"
        }

        binding.checkinHeroStreakNum.text = if (loggedIn) streak.toString() else "--"
        binding.checkinHeroStreakUnit.text = if (loggedIn) "天连签 · 累计 $totalDays 天" else "登录后累计连签"
        val nextReward = rewards.firstOrNull { it.day == nextCycleDay } ?: rewards.first()
        binding.checkinHeroSub.text = when {
            !loggedIn -> "连续签到 7 天可领额外无损下载次数与 VIP 体验"
            !enabled -> "管理员已暂时关闭签到活动，历史奖励不受影响"
            signed -> "明日连签第 $nextCycleDay 天，可领 ${nextReward.displayLabel()}"
            else -> "再签 ${(7 - completedCycle).coerceAtLeast(1)} 天即可解锁第 7 天终极大奖"
        }

        binding.checkinTodayRewardPill.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(ColorUtils.setAlphaComponent(activeAccent, 32))
            setStroke(dp(1), activeStroke)
        }
        binding.checkinTodayRewardLabel.text = if (signed) "今日已领" else "今日可领"
        binding.checkinTodayRewardVal.text = todayReward.shortLabel()
        binding.checkinTodayRewardVal.setTextColor(activeAccent)

        // 7 天阶梯
        renderLadder(
            rewards = rewards,
            loggedIn = loggedIn,
            signed = signed,
            completedCycle = completedCycle,
            nextCycleDay = nextCycleDay,
        )

        // 主 CTA 按钮
        val cta = binding.checkinPrimaryCta
        when {
            !loggedIn -> {
                cta.text = "登录账号 · 立即领取今日奖励"
                cta.setTextColor(Color.WHITE)
                cta.background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(sky.iconStart, sky.iconEnd),
                ).apply { cornerRadius = 999f * resources.displayMetrics.density }
                cta.isEnabled = true
                cta.setOnClickListener { LoginActivity.start(ctx) }
            }
            !enabled -> {
                cta.text = "签到活动暂未开启"
                cta.setTextColor(tertiary)
                cta.background = DiscoverSemanticPalette.pillBackground(mutedFill, hairline, dp(1))
                cta.isEnabled = false
                cta.setOnClickListener(null)
            }
            signed -> {
                cta.text = "今日已签 · 已获 ${todayReward.displayLabel()}"
                cta.setTextColor(emerald.accent)
                cta.background = DiscoverSemanticPalette.pillBackground(
                    ColorUtils.setAlphaComponent(emerald.accent, 34),
                    emerald.stroke,
                    dp(1),
                )
                cta.isEnabled = false
                cta.setOnClickListener(null)
            }
            else -> {
                cta.text = if (submitting) "签到中…" else "立即签到 · 领取 ${todayReward.displayLabel()}"
                cta.setTextColor(Color.WHITE)
                cta.background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(amber.iconStart, amber.iconEnd),
                ).apply { cornerRadius = 999f * resources.displayMetrics.density }
                cta.isEnabled = !submitting
                cta.setOnClickListener {
                    if (!submitting) {
                        viewModel.performCheckin(
                            onSuccess = { msg -> PmMessage.success(this, msg) },
                            onError = { msg -> PmMessage.error(this, msg) },
                        )
                    }
                }
            }
        }
    }

    private fun renderLadder(
        rewards: List<CheckinRewardItemDto>,
        loggedIn: Boolean,
        signed: Boolean,
        completedCycle: Int,
        nextCycleDay: Int,
    ) {
        val ctx = requireContext()
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val container = binding.checkinLadderRow
        container.removeAllViews()

        val amber = DiscoverSemanticPalette.tone(ctx, "amber")
        val emerald = DiscoverSemanticPalette.tone(ctx, "emerald")
        val primary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary)
        val secondary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary)
        val tertiary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary)
        val muted = ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted)

        val normalized = (1..7).map { d ->
            rewards.firstOrNull { it.day == d } ?: CheckinRewardItemDto(day = d, extraQuota = d + 1)
        }

        normalized.forEachIndexed { idx, reward ->
            val day = reward.day
            val isDone = loggedIn && day <= completedCycle
            val isToday = loggedIn && !signed && day == nextCycleDay
            val isDay7 = day == 7

            val node = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(2), dp(7), dp(2), dp(6))
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    when {
                        isToday -> {
                            setColor(if (isNight) ColorUtils.setAlphaComponent(amber.iconStart, 56) else Color.argb(235, 255, 255, 255))
                            setStroke(dp(1), amber.iconEnd)
                        }
                        isDone -> {
                            setColor(ColorUtils.setAlphaComponent(emerald.iconEnd, 34))
                            setStroke(dp(1), emerald.stroke)
                        }
                        isDay7 -> {
                            setColor(if (isNight) Color.argb(18, 255, 255, 255) else Color.argb(135, 255, 255, 255))
                            setStroke(dp(1), amber.stroke)
                        }
                        else -> {
                            setColor(if (isNight) Color.argb(14, 255, 255, 255) else Color.argb(122, 255, 255, 255))
                            setStroke(dp(1), Color.argb(16, 15, 23, 42))
                        }
                    }
                }
            }

            node.addView(
                TextView(ctx).apply {
                    text = if (isToday) "今日" else "第${day}天"
                    textSize = 9.5f
                    setTypeface(typeface, if (isToday) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(
                        when {
                            isToday -> amber.accent
                            isDone -> emerald.accent
                            else -> tertiary
                        },
                    )
                    includeFontPadding = false
                    maxLines = 1
                },
            )

            val circleSize = dp(24)
            val iconHolder = FrameLayout(ctx).apply {
                background = when {
                    isDone -> GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(emerald.iconStart, emerald.iconEnd)).apply {
                        shape = GradientDrawable.OVAL
                    }
                    isToday || isDay7 -> GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(amber.iconStart, amber.iconEnd)).apply {
                        shape = GradientDrawable.OVAL
                    }
                    else -> GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(muted)
                    }
                }
            }
            if (isDone) {
                iconHolder.addView(
                    ImageView(ctx).apply {
                        setImageResource(R.drawable.ic_check_24)
                        setColorFilter(Color.WHITE)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    FrameLayout.LayoutParams(dp(13), dp(13), Gravity.CENTER),
                )
            } else {
                iconHolder.addView(
                    TextView(ctx).apply {
                        text = if (isDay7) "V" else day.toString()
                        textSize = 10.5f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(if (isToday || isDay7) Color.WHITE else secondary)
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                    },
                    FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
                )
            }
            node.addView(
                iconHolder,
                LinearLayout.LayoutParams(circleSize, circleSize).apply {
                    topMargin = dp(4)
                    bottomMargin = dp(4)
                },
            )

            node.addView(
                TextView(ctx).apply {
                    text = reward.shortLabel()
                    textSize = 9f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(
                        when {
                            isDone -> emerald.accent
                            isDay7 -> amber.accent
                            else -> primary
                        },
                    )
                    includeFontPadding = false
                    maxLines = 1
                },
            )

            container.addView(
                node,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (idx == normalized.lastIndex) 0 else dp(4)
                    if (isToday) bottomMargin = dp(2)
                },
            )
        }
    }

    private fun renderCalendar(
        status: CheckinStatusDto?,
        loggedIn: Boolean,
        enabled: Boolean,
        signed: Boolean,
        todayReward: CheckinRewardItemDto,
    ) {
        val ctx = requireContext()
        val bjTz = TimeZone.getTimeZone("Asia/Shanghai")
        val nowCal = Calendar.getInstance(bjTz)
        var year = nowCal.get(Calendar.YEAR)
        var month = nowCal.get(Calendar.MONTH) + 1 // 1..12
        var todayNum = nowCal.get(Calendar.DAY_OF_MONTH)

        val serverDay = status?.serverDay?.trim().orEmpty()
        if (Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(serverDay)) {
            val parts = serverDay.split("-")
            year = parts[0].toIntOrNull() ?: year
            month = parts[1].toIntOrNull() ?: month
            todayNum = parts[2].toIntOrNull() ?: todayNum
        }

        val logMap = LinkedHashMap<String, CheckinLogItemDto>()
        if (loggedIn) {
            status?.monthLogs.orEmpty().forEach { log ->
                if (log.checkinDay.isNotBlank()) logMap[log.checkinDay] = log
            }
            // 兜底：若旧服务端未返回 monthLogs，用 recentLogs 补全本月记录
            if (logMap.isEmpty()) {
                val monthPrefix = String.format(Locale.US, "%04d-%02d-", year, month)
                status?.recentLogs.orEmpty().forEach { log ->
                    if (log.checkinDay.startsWith(monthPrefix)) logMap[log.checkinDay] = log
                }
            }
        }

        binding.calendarMonthTitle.text = "${year} 年 ${month} 月"
        binding.calendarCheckedCountPill.text = if (loggedIn) "本月已签 ${logMap.size} 天" else "登录后记录"

        // 若选中的日期不在当前月 logMap 中，自动选中最新一条已签记录
        if (selectedDayKey != null && !logMap.containsKey(selectedDayKey)) {
            selectedDayKey = null
        }

        val firstCal = Calendar.getInstance(bjTz).apply {
            set(year, month - 1, 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val firstWeekday = firstCal.get(Calendar.DAY_OF_WEEK) - 1 // 0=Sun..6=Sat
        val daysInMonth = firstCal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val prevCal = (firstCal.clone() as Calendar).apply { add(Calendar.MONTH, -1) }
        val prevMonthDays = prevCal.getActualMaximum(Calendar.DAY_OF_MONTH)

        data class DayCell(val outside: Boolean, val dayNum: Int, val dayKey: String?)

        val cells = ArrayList<DayCell>(42)
        for (i in firstWeekday - 1 downTo 0) {
            cells.add(DayCell(outside = true, dayNum = prevMonthDays - i, dayKey = null))
        }
        for (d in 1..daysInMonth) {
            val key = String.format(Locale.US, "%04d-%02d-%02d", year, month, d)
            cells.add(DayCell(outside = false, dayNum = d, dayKey = key))
        }
        var trailing = 1
        while (cells.size % 7 != 0) {
            cells.add(DayCell(outside = true, dayNum = trailing++, dayKey = null))
        }

        val primary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary)
        val tertiary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary)
        val brand = ContextCompat.getColor(ctx, R.color.mine_refreshed_brand)
        val brandSoft = ContextCompat.getColor(ctx, R.color.mine_refreshed_brand_soft)
        val emerald = DiscoverSemanticPalette.tone(ctx, "emerald")
        val amber = DiscoverSemanticPalette.tone(ctx, "amber")

        val rowsContainer = binding.calendarRowsContainer
        rowsContainer.removeAllViews()

        for (rowIdx in 0 until cells.size / 7) {
            val rowView = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (colIdx in 0 until 7) {
                val cell = cells[rowIdx * 7 + colIdx]
                val slot = FrameLayout(ctx)
                val log = cell.dayKey?.let { logMap[it] }
                val isToday = !cell.outside && cell.dayNum == todayNum
                val isFuture = !cell.outside && cell.dayNum > todayNum
                val isChecked = log != null
                val isSelected = isChecked && cell.dayKey == selectedDayKey

                val cellBtn = FrameLayout(ctx).apply {
                    clipChildren = false
                    clipToPadding = false
                    alpha = if (cell.outside) 0.26f else 1f
                    background = GradientDrawable().apply {
                        cornerRadius = dp(14).toFloat()
                        when {
                            isSelected -> {
                                setColor(ColorUtils.setAlphaComponent(emerald.accent, 34))
                                setStroke(dp(2), amber.iconEnd)
                            }
                            isToday && isChecked -> {
                                setColor(ColorUtils.setAlphaComponent(emerald.accent, 34))
                                setStroke(dp(2), emerald.iconEnd)
                            }
                            isToday -> {
                                setColor(brandSoft)
                                setStroke(dp(2), brand)
                            }
                            isChecked -> {
                                setColor(ColorUtils.setAlphaComponent(emerald.accent, 28))
                            }
                            else -> setColor(Color.TRANSPARENT)
                        }
                    }
                }

                val inner = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                }
                inner.addView(
                    TextView(ctx).apply {
                        text = cell.dayNum.toString()
                        textSize = 14f
                        setTypeface(typeface, if (isToday || isChecked) Typeface.BOLD else Typeface.NORMAL)
                        setTextColor(
                            when {
                                isToday && isChecked -> emerald.accent
                                isToday -> brand
                                isFuture -> tertiary
                                else -> primary
                            },
                        )
                        includeFontPadding = false
                        gravity = Gravity.CENTER
                    },
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ),
                )

                val rewardMiniText: String? = when {
                    log != null -> when {
                        log.vipDaysGranted > 0 -> "V+${log.vipDaysGranted}"
                        log.extraQuotaGranted > 0 -> "+${log.extraQuotaGranted}"
                        else -> null
                    }
                    isToday && enabled && !signed -> when {
                        todayReward.hasVip() -> "V+"
                        todayReward.hasExtraQuota() -> "+${todayReward.extraQuota}"
                        else -> null
                    }
                    else -> null
                }
                // 奖励文字和签到勾使用同一个居中横排，不再覆盖日期右上角。
                if (rewardMiniText != null || isChecked) {
                    val rewardRow = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                    }
                    if (rewardMiniText != null) {
                        rewardRow.addView(
                            TextView(ctx).apply {
                                text = rewardMiniText
                                textSize = 9f
                                setTypeface(typeface, Typeface.BOLD)
                                setTextColor(if (rewardMiniText.startsWith("V")) amber.accent else brand)
                                includeFontPadding = false
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                gravity = Gravity.CENTER
                            },
                            LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                            ),
                        )
                    }
                    if (isChecked) {
                        val checkBadge = FrameLayout(ctx).apply {
                            background = GradientDrawable(
                                GradientDrawable.Orientation.TL_BR,
                                intArrayOf(emerald.iconStart, emerald.iconEnd),
                            ).apply { shape = GradientDrawable.OVAL }
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        }
                        checkBadge.addView(
                            ImageView(ctx).apply {
                                setImageResource(R.drawable.ic_check_24)
                                setColorFilter(Color.WHITE)
                            },
                            FrameLayout.LayoutParams(dp(8), dp(8), Gravity.CENTER),
                        )
                        rewardRow.addView(checkBadge, LinearLayout.LayoutParams(dp(12), dp(12)).apply {
                            marginStart = if (rewardMiniText != null) dp(2) else 0
                        })
                    }
                    inner.addView(rewardRow, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(2) })
                }

                cellBtn.addView(
                    inner,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    ),
                )

                if (isChecked) {
                    cellBtn.contentDescription = "${cell.dayKey}，已签到，${log?.displayRewardLabel().orEmpty()}"
                    cellBtn.isClickable = true
                    cellBtn.isFocusable = true
                    cellBtn.setOnClickListener {
                        selectedDayKey = if (selectedDayKey == cell.dayKey) null else cell.dayKey
                        lastRenderedState?.let { render(it) }
                    }
                }

                slot.addView(
                    cellBtn,
                    FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(46), Gravity.CENTER).apply {
                        marginStart = dp(2)
                        marginEnd = dp(2)
                        topMargin = dp(3)
                        bottomMargin = dp(3)
                    },
                )
                rowView.addView(slot, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            rowsContainer.addView(rowView)
        }

        val selectedLog = selectedDayKey?.let { logMap[it] }
        if (selectedLog != null) {
            binding.calendarSelectedDayBar.isVisible = true
            binding.calendarSelectedDayMeta.text = "${selectedLog.checkinDay} · 连签第 ${selectedLog.streakDays} 天（周期第 ${selectedLog.cycleDay} 天）"
            binding.calendarSelectedDayReward.text = selectedLog.displayRewardLabel()
        } else {
            binding.calendarSelectedDayBar.isVisible = false
        }
    }

    private fun openExtraQuotaHistory() {
        val act = activity ?: return
        if (!AccountSessionStore.read(act).loggedIn) {
            LoginActivity.start(act)
            return
        }
        if (recordsSheet?.isShowing == true) return
        recordsSheet = ExtraQuotaHistorySheet.show(
            activity = act,
            scope = viewLifecycleOwner.lifecycleScope,
            repository = quotaRepository,
        )
    }

    private fun openHistorySheet() {
        val act = activity ?: return
        if (!AccountSessionStore.read(act).loggedIn) {
            LoginActivity.start(act)
            return
        }
        val state = viewModel.uiState.value
        val streak = state.checkinStatus?.currentStreak ?: 0
        val totalDays = state.checkinStatus?.totalDays ?: 0
        val extraRemaining = state.quota?.extraRemaining ?: state.checkinStatus?.extraRemaining ?: 0L
        if (recordsSheet?.isShowing == true) return
        recordsSheet = CheckinHistorySheet.show(
            activity = act,
            scope = viewLifecycleOwner.lifecycleScope,
            checkinRepository = checkinRepository,
            streak = streak,
            totalDays = totalDays,
            extraRemaining = extraRemaining,
        )
    }

    private fun defaultRewards(): List<CheckinRewardItemDto> = listOf(
        CheckinRewardItemDto(day = 1, rewardType = "extra_quota", extraQuota = 2),
        CheckinRewardItemDto(day = 2, rewardType = "extra_quota", extraQuota = 3),
        CheckinRewardItemDto(day = 3, rewardType = "extra_quota", extraQuota = 4),
        CheckinRewardItemDto(day = 4, rewardType = "extra_quota", extraQuota = 5),
        CheckinRewardItemDto(day = 5, rewardType = "extra_quota", extraQuota = 6),
        CheckinRewardItemDto(day = 6, rewardType = "extra_quota", extraQuota = 8),
        CheckinRewardItemDto(day = 7, rewardType = "both", extraQuota = 10, vipDays = 3),
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}
