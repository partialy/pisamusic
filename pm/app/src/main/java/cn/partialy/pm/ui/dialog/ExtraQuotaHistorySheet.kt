package cn.partialy.pm.ui.dialog

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetCheckinHistoryBinding
import cn.partialy.pm.databinding.ItemCheckinHistoryRowBinding
import cn.partialy.pm.download.quota.ExtraQuotaHistoryItem
import cn.partialy.pm.download.quota.SongDownloadQuotaRepository
import cn.partialy.pm.network.auth.AccountSessionStore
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

/** 永久额外配额收支流水。复用签到记录 Sheet 容器、日期徽章与分页列表，不持久化账号流水。 */
object ExtraQuotaHistorySheet {
    private const val PAGE_SIZE = 20

    fun show(
        activity: Activity,
        scope: CoroutineScope,
        repository: SongDownloadQuotaRepository,
        onDismiss: (() -> Unit)? = null,
    ): BottomSheetDialog {
        val session = AccountSessionStore.read(activity)
        require(session.loggedIn) { "请先登录" }
        val ownerId = session.user.id
        val generation = AccountSessionStore.libraryGeneration
        fun sameOwner(): Boolean {
            val current = AccountSessionStore.read(activity)
            return current.loggedIn && current.user.id == ownerId &&
                AccountSessionStore.libraryGeneration == generation
        }

        val sheet = PmBottomSheet.createDialog(activity)
        val binding = BottomSheetCheckinHistoryBinding.inflate(LayoutInflater.from(activity))
        val emerald = DiscoverSemanticPalette.tone(activity, "emerald")
        val sky = DiscoverSemanticPalette.tone(activity, "sky")
        val muted = ContextCompat.getColor(activity, R.color.mine_refreshed_surface_muted)
        val density = activity.resources.displayMetrics.density
        binding.checkinHistoryTitle.text = "永久额外配额记录"
        binding.checkinHistoryCloseButton.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(muted)
        }
        binding.checkinHistoryMetricsCard.background = DiscoverSemanticPalette.cardBackground(activity, "sky", 16f)
        (binding.checkinHistoryMetricStreak.parent as View).isVisible = false
        (binding.checkinHistoryMetricTotal.parent as View).isVisible = false
        binding.checkinHistoryDivider1.isVisible = false
        binding.checkinHistoryDivider2.isVisible = false
        // 不使用页面可能残留的上一账号快照，余额独立读取当前账号。
        binding.checkinHistoryMetricExtra.text = "—"
        binding.checkinHistoryMetricExtra.setTextColor(sky.accent)
        binding.checkinHistoryRetryBtn.background = DiscoverSemanticPalette.pillBackground(
            ColorUtils.setAlphaComponent(emerald.accent, 30), emerald.stroke, density.roundToInt().coerceAtLeast(1),
        )

        val records = ArrayList<ExtraQuotaHistoryItem>()
        val ids = HashSet<String>()
        var offset = 0
        var hasMore = true
        var loading = false
        var failed = false
        var closed = false
        var job: Job? = null
        var balanceJob: Job? = null
        var balanceLoaded = false
        val layout = LinearLayoutManager(activity)
        val adapter = LedgerAdapter()
        binding.checkinHistoryRecycler.layoutManager = layout
        binding.checkinHistoryRecycler.adapter = adapter

        fun render() {
            binding.checkinHistoryProgress.isVisible = loading && records.isEmpty()
            binding.checkinHistoryEmptyWrap.isVisible = !loading && records.isEmpty()
            binding.checkinHistoryRecycler.isVisible = records.isNotEmpty()
            binding.checkinHistoryEmpty.text = if (failed) "加载配额记录失败" else "暂无永久额外配额记录"
            binding.checkinHistoryRetryBtn.isVisible = failed && records.isEmpty()
            adapter.submit(records, if (records.isEmpty()) null else when {
                loading -> "正在加载…"
                failed -> "加载失败，点击重试"
                hasMore -> "加载更早记录"
                else -> "没有更多记录了"
            }, !loading && (failed || hasMore))
        }

        fun loadBalance() {
            if (balanceLoaded || balanceJob?.isActive == true || closed || !sameOwner()) return
            balanceJob = scope.launch {
                try {
                    val quota = repository.queryCurrentQuota()
                    if (!closed && sameOwner()) {
                        binding.checkinHistoryMetricExtra.text = "${quota.extraRemaining} 次"
                        balanceLoaded = true
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (!closed && sameOwner()) binding.checkinHistoryMetricExtra.text = "暂未获取"
                }
            }
        }

        fun load() {
            if (closed || loading || !hasMore) return
            if (!sameOwner()) { sheet.dismiss(); return }
            if (offset == 0) loadBalance()
            loading = true
            failed = false
            render()
            job = scope.launch {
                try {
                    val page = repository.getExtraQuotaHistory(ownerId, generation, offset, PAGE_SIZE)
                    if (closed || !sameOwner()) return@launch
                    records.addAll(page.list.filter { it.id.isNotBlank() && ids.add(it.id) })
                    offset = page.offset + page.list.size
                    hasMore = page.hasMore && page.list.isNotEmpty()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (!closed && sameOwner()) failed = true
                } finally {
                    loading = false
                    if (!closed && sameOwner()) render()
                }
            }
        }

        adapter.onMore = { load() }
        binding.checkinHistoryRetryBtn.setOnClickListener { load() }
        binding.checkinHistoryCloseButton.setOnClickListener { sheet.dismiss() }
        binding.checkinHistoryRecycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && !failed && layout.findLastVisibleItemPosition() >= adapter.itemCount - 3) {
                    recyclerView.post { if (!failed) load() }
                }
            }
        })

        sheet.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        sheet.setOnShowListener { PmBottomSheet.configureExpanded(sheet, maxHeightFraction = .78f) }
        val accountListener: () -> Unit = {
            activity.runOnUiThread { if (!closed && !sameOwner()) sheet.dismiss() }
        }
        AccountSessionStore.onLibraryAccountChanged(accountListener)
        sheet.setOnDismissListener {
            closed = true
            job?.cancel()
            balanceJob?.cancel()
            AccountSessionStore.removeLibraryAccountChangedListener(accountListener)
            PmMessage.unregister(sheet)
            onDismiss?.invoke()
        }
        sheet.show()
        PmMessage.register(sheet)
        load()
        return sheet
    }

    private class LedgerAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val items = ArrayList<ExtraQuotaHistoryItem>()
        private var footer: String? = null
        private var footerEnabled = false
        var onMore: (() -> Unit)? = null
        private val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).apply {
            timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        }
        private val month = SimpleDateFormat("M月", Locale.CHINA).apply { timeZone = date.timeZone }
        private val day = SimpleDateFormat("dd", Locale.CHINA).apply { timeZone = date.timeZone }

        fun submit(records: List<ExtraQuotaHistoryItem>, footerText: String?, enabled: Boolean) {
            items.clear()
            items.addAll(records)
            footer = footerText
            footerEnabled = enabled
            notifyDataSetChanged()
        }

        override fun getItemCount() = items.size + if (footer == null) 0 else 1
        override fun getItemViewType(position: Int) = if (position < items.size) 0 else 1
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val ctx = parent.context
            if (viewType == 0) return Row(ItemCheckinHistoryRowBinding.inflate(LayoutInflater.from(ctx), parent, false))
            val dp = ctx.resources.displayMetrics.density
            val text = TextView(ctx).apply {
                layoutParams = RecyclerView.LayoutParams(-1, (40 * dp).roundToInt())
                gravity = Gravity.CENTER
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary))
                background = DiscoverSemanticPalette.pillBackground(
                    ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted),
                    ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline),
                    dp.roundToInt().coerceAtLeast(1),
                )
                setOnClickListener { if (footerEnabled) onMore?.invoke() }
            }
            return object : RecyclerView.ViewHolder(text) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (holder !is Row) {
                (holder.itemView as TextView).apply {
                    text = footer
                    isEnabled = footerEnabled
                }
                return
            }
            val item = items[position]
            val b = holder.binding
            val ctx = b.root.context
            val tone = DiscoverSemanticPalette.tone(ctx, if (item.delta >= 0) "emerald" else "rose")
            val time = Date(item.createdAt)
            b.historyDayMonth.text = if (item.createdAt > 0) month.format(time) else "—"
            b.historyDayNum.text = if (item.createdAt > 0) day.format(time) else "—"
            b.historyDayBadge.background = DiscoverSemanticPalette.cardBackground(ctx, "sky", 12f)
            b.historyDayNum.setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary))
            b.historyTitle.text = item.sourceLabel()
            b.historySub.text = if (item.createdAt > 0) date.format(time) else "时间未知"
            b.historyExtraPill.isVisible = true
            b.historyExtraPill.text = item.deltaLabel()
            b.historyExtraPill.setTextColor(tone.accent)
            b.historyExtraPill.background = DiscoverSemanticPalette.pillBackground(ColorUtils.setAlphaComponent(tone.accent, 26))
            b.historyVipPill.isVisible = true
            b.historyVipPill.text = "余额 ${item.balanceAfter} 次"
            b.historyVipPill.setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary))
            b.historyVipPill.background = DiscoverSemanticPalette.pillBackground(ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted))
            b.historyRowDivider.isVisible = position < items.lastIndex
        }

        private class Row(val binding: ItemCheckinHistoryRowBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
