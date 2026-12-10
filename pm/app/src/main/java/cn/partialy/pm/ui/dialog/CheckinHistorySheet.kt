package cn.partialy.pm.ui.dialog

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetCheckinHistoryBinding
import cn.partialy.pm.databinding.ItemCheckinHistoryRowBinding
import cn.partialy.pm.network.checkin.CheckinLogItemDto
import cn.partialy.pm.network.checkin.CheckinRepository
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * 每日签到记录 Sheet（对齐 PM 视觉规范）：
 * - PmBottomSheet 24dp 顶圆角 + 右上角圆形关闭按钮
 * - 顶部 3 列 Emerald 单层汇总卡（当前连签 / 累计签到 / 永久额外配额）
 * - 全部记录 / 含 VIP 奖励 / 下载配额 三态筛选胶囊
 * - 日期方块徽章 + 双语义奖励胶囊 + 分页加载更多
 */
object CheckinHistorySheet {

    private enum class HistoryFilter { ALL, VIP, EXTRA }

    private const val PAGE_SIZE = 20

    fun show(
        activity: Activity,
        scope: CoroutineScope,
        checkinRepository: CheckinRepository,
        streak: Int,
        totalDays: Int,
        extraRemaining: Long,
    ): BottomSheetDialog {
        val sheet = PmBottomSheet.createDialog(activity)
        val binding = BottomSheetCheckinHistoryBinding.inflate(LayoutInflater.from(activity))
        sheet.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        PmBottomSheet.configureExpanded(sheet, maxHeightFraction = 0.78f)

        val density = activity.resources.displayMetrics.density
        val emerald = DiscoverSemanticPalette.tone(activity, "emerald")
        val muted = ContextCompat.getColor(activity, R.color.mine_refreshed_surface_muted)
        val hairline = ContextCompat.getColor(activity, R.color.mine_refreshed_hairline)
        val secondary = ContextCompat.getColor(activity, R.color.mine_refreshed_text_secondary)

        // 顶部关闭按钮圆底 + 3 列 Emerald 单层汇总卡
        binding.checkinHistoryCloseButton.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(muted)
        }
        binding.checkinHistoryMetricsCard.background = DiscoverSemanticPalette.cardBackground(activity, "emerald", 16f)
        binding.checkinHistoryDivider1.setBackgroundColor(emerald.stroke)
        binding.checkinHistoryDivider2.setBackgroundColor(emerald.stroke)
        binding.checkinHistoryRetryBtn.background = DiscoverSemanticPalette.pillBackground(
            ColorUtils.setAlphaComponent(emerald.accent, 30),
            emerald.stroke,
            (1f * density).roundToInt().coerceAtLeast(1),
        )

        binding.checkinHistoryMetricStreak.text = "$streak 天"
        binding.checkinHistoryMetricTotal.text = "$totalDays 天"
        binding.checkinHistoryMetricExtra.text = "$extraRemaining 次"

        var currentFilter = HistoryFilter.ALL
        val allLoaded = ArrayList<CheckinLogItemDto>()
        var nextOffset = 0
        var hasMore = false
        var loading = false
        var loadJob: Job? = null

        lateinit var historyAdapter: HistoryAdapter

        fun styleFilterChip(view: TextView, active: Boolean) {
            if (active) {
                view.setTextColor(emerald.accent)
                view.background = DiscoverSemanticPalette.pillBackground(
                    ColorUtils.setAlphaComponent(emerald.accent, 32),
                    emerald.stroke,
                    (1f * density).roundToInt().coerceAtLeast(1),
                )
            } else {
                view.setTextColor(secondary)
                view.background = DiscoverSemanticPalette.pillBackground(
                    muted,
                    hairline,
                    (1f * density).roundToInt().coerceAtLeast(1),
                )
            }
        }

        fun applyFilterAndRender(errorText: String? = null) {
            styleFilterChip(binding.checkinFilterAll, currentFilter == HistoryFilter.ALL)
            styleFilterChip(binding.checkinFilterVip, currentFilter == HistoryFilter.VIP)
            styleFilterChip(binding.checkinFilterExtra, currentFilter == HistoryFilter.EXTRA)

            if (errorText != null && allLoaded.isEmpty()) {
                binding.checkinHistoryRecycler.isVisible = false
                binding.checkinHistoryEmptyWrap.isVisible = true
                binding.checkinHistoryEmpty.text = errorText
                binding.checkinHistoryRetryBtn.isVisible = true
                return
            }

            val filtered = when (currentFilter) {
                HistoryFilter.ALL -> allLoaded
                HistoryFilter.VIP -> allLoaded.filter { it.vipDaysGranted > 0 }
                HistoryFilter.EXTRA -> allLoaded.filter { it.extraQuotaGranted > 0 }
            }

            if (filtered.isEmpty() && !loading) {
                binding.checkinHistoryRecycler.isVisible = false
                binding.checkinHistoryEmptyWrap.isVisible = true
                binding.checkinHistoryEmpty.text = if (allLoaded.isEmpty()) {
                    "暂无签到记录，快去完成今日签到吧"
                } else {
                    "该筛选下暂无签到记录"
                }
                binding.checkinHistoryRetryBtn.isVisible = false
            } else {
                binding.checkinHistoryEmptyWrap.isVisible = false
                binding.checkinHistoryRecycler.isVisible = true
                historyAdapter.submit(
                    list = filtered,
                    showLoadMore = hasMore,
                    loadingMore = loading && allLoaded.isNotEmpty(),
                )
            }
        }

        fun fetchPage(reset: Boolean) {
            if (loading) return
            loading = true
            if (reset) {
                nextOffset = 0
                hasMore = false
                allLoaded.clear()
                binding.checkinHistoryProgress.isVisible = true
                binding.checkinHistoryEmptyWrap.isVisible = false
                binding.checkinHistoryRecycler.isVisible = false
            } else {
                applyFilterAndRender()
            }

            loadJob?.cancel()
            loadJob = scope.launch {
                runCatching { checkinRepository.getHistory(offset = nextOffset, limit = PAGE_SIZE) }
                    .fold(
                        onSuccess = { page ->
                            loading = false
                            if (!sheet.isShowing) return@fold
                            binding.checkinHistoryProgress.isVisible = false
                            if (reset) allLoaded.clear()
                            val existingIds = allLoaded.mapTo(HashSet()) { it.id }
                            for (item in page.list) {
                                if (item.id.isBlank() || existingIds.add(item.id)) {
                                    allLoaded.add(item)
                                }
                            }
                            nextOffset += page.list.size
                            hasMore = page.hasMore && page.list.isNotEmpty()
                            applyFilterAndRender()
                        },
                        onFailure = { err ->
                            loading = false
                            if (err is CancellationException) throw err
                            if (!sheet.isShowing) return@fold
                            binding.checkinHistoryProgress.isVisible = false
                            val msg = err.message?.takeIf { it.isNotBlank() } ?: "加载签到记录失败"
                            if (allLoaded.isEmpty()) {
                                applyFilterAndRender(errorText = msg)
                            } else {
                                PmMessage.error(activity, msg, dialog = sheet)
                                applyFilterAndRender()
                            }
                        },
                    )
            }
        }

        historyAdapter = HistoryAdapter(onLoadMoreClick = { fetchPage(reset = false) })
        binding.checkinHistoryRecycler.layoutManager = LinearLayoutManager(activity)
        binding.checkinHistoryRecycler.adapter = historyAdapter
        binding.checkinHistoryCloseButton.setOnClickListener { sheet.dismiss() }
        binding.checkinHistoryRetryBtn.setOnClickListener { fetchPage(reset = true) }

        binding.checkinFilterAll.setOnClickListener {
            if (currentFilter != HistoryFilter.ALL) {
                currentFilter = HistoryFilter.ALL
                applyFilterAndRender()
            }
        }
        binding.checkinFilterVip.setOnClickListener {
            if (currentFilter != HistoryFilter.VIP) {
                currentFilter = HistoryFilter.VIP
                applyFilterAndRender()
            }
        }
        binding.checkinFilterExtra.setOnClickListener {
            if (currentFilter != HistoryFilter.EXTRA) {
                currentFilter = HistoryFilter.EXTRA
                applyFilterAndRender()
            }
        }

        applyFilterAndRender()
        fetchPage(reset = true)

        sheet.setOnDismissListener {
            loadJob?.cancel()
        }
        sheet.show()
        PmMessage.register(sheet)
        return sheet
    }

    private class HistoryAdapter(
        private val onLoadMoreClick: () -> Unit,
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private val items = ArrayList<CheckinLogItemDto>()
        private var showLoadMore: Boolean = false
        private var loadingMore: Boolean = false
        private val timeFormat = SimpleDateFormat("HH:mm", Locale.CHINA).apply {
            timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        }

        fun submit(list: List<CheckinLogItemDto>, showLoadMore: Boolean, loadingMore: Boolean) {
            items.clear()
            items.addAll(list)
            this.showLoadMore = showLoadMore
            this.loadingMore = loadingMore
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size + if (showLoadMore) 1 else 0

        override fun getItemViewType(position: Int): Int =
            if (position < items.size) TYPE_ROW else TYPE_FOOTER

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val ctx = parent.context
            val density = ctx.resources.displayMetrics.density
            if (viewType == TYPE_FOOTER) {
                val wrap = FrameLayout(ctx).apply {
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    setPadding(0, (10 * density).roundToInt(), 0, (4 * density).roundToInt())
                }
                val btn = TextView(ctx).apply {
                    gravity = Gravity.CENTER
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary))
                    background = DiscoverSemanticPalette.pillBackground(
                        ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted),
                        ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline),
                        (1f * density).roundToInt().coerceAtLeast(1),
                    )
                }
                wrap.addView(btn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (36 * density).roundToInt()))
                return FooterHolder(wrap, btn)
            }
            val binding = ItemCheckinHistoryRowBinding.inflate(LayoutInflater.from(ctx), parent, false)
            return RowHolder(binding)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (holder is FooterHolder) {
                holder.button.text = if (loadingMore) "正在加载更早记录…" else "加载更早签到记录"
                holder.button.isEnabled = !loadingMore
                holder.button.setOnClickListener {
                    if (!loadingMore) onLoadMoreClick()
                }
                return
            }
            val rowHolder = holder as RowHolder
            val item = items[position]
            val ctx = rowHolder.binding.root.context
            val density = ctx.resources.displayMetrics.density
            val hasVip = item.vipDaysGranted > 0
            val hasExtra = item.extraQuotaGranted > 0

            val parts = item.checkinDay.split("-")
            val monthStr = parts.getOrNull(1)?.toIntOrNull()?.let { "${it}月" } ?: "--"
            val dayStr = parts.getOrNull(2)?.takeIf { it.isNotBlank() } ?: "--"

            rowHolder.binding.historyDayMonth.text = monthStr
            rowHolder.binding.historyDayNum.text = dayStr

            if (hasVip) {
                val amber = DiscoverSemanticPalette.tone(ctx, "amber")
                rowHolder.binding.historyDayBadge.background = DiscoverSemanticPalette.cardBackground(ctx, "amber", 12f)
                rowHolder.binding.historyDayNum.setTextColor(amber.accent)
            } else {
                rowHolder.binding.historyDayBadge.background = GradientDrawable().apply {
                    cornerRadius = 12f * density
                    setColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted))
                    setStroke((1f * density).roundToInt().coerceAtLeast(1), ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline))
                }
                rowHolder.binding.historyDayNum.setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary))
            }

            rowHolder.binding.historyTitle.text = "${item.checkinDay} · 连签第 ${item.streakDays} 天"
            val timeText = item.createdAt.takeIf { it > 0L }?.let { " · ${timeFormat.format(Date(it))}" }.orEmpty()
            rowHolder.binding.historySub.text = "周期第 ${item.cycleDay} 天$timeText"

            val extraPill = rowHolder.binding.historyExtraPill
            val vipPill = rowHolder.binding.historyVipPill
            if (hasExtra) {
                extraPill.isVisible = true
                extraPill.text = "下载 +${item.extraQuotaGranted} 次"
                extraPill.background = DiscoverSemanticPalette.pillBackground(
                    ContextCompat.getColor(ctx, R.color.mine_refreshed_brand_soft),
                )
            } else if (!hasVip) {
                extraPill.isVisible = true
                extraPill.text = item.displayRewardLabel()
                extraPill.background = DiscoverSemanticPalette.pillBackground(
                    ContextCompat.getColor(ctx, R.color.mine_refreshed_brand_soft),
                )
            } else {
                extraPill.isVisible = false
            }

            if (hasVip) {
                vipPill.isVisible = true
                vipPill.text = "VIP +${item.vipDaysGranted} 天"
                vipPill.background = DiscoverSemanticPalette.pillBackground(
                    ContextCompat.getColor(ctx, R.color.firefly_soft),
                )
            } else {
                vipPill.isVisible = false
            }

            rowHolder.binding.historyRowDivider.isVisible = position < items.lastIndex
        }

        private class RowHolder(val binding: ItemCheckinHistoryRowBinding) : RecyclerView.ViewHolder(binding.root)
        private class FooterHolder(view: View, val button: TextView) : RecyclerView.ViewHolder(view)

        private companion object {
            const val TYPE_ROW = 1
            const val TYPE_FOOTER = 2
        }
    }
}
