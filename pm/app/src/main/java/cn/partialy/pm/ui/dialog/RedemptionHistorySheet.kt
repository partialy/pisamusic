package cn.partialy.pm.ui.dialog

import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetRedemptionHistoryBinding
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.redemption.RedemptionHistoryItem
import cn.partialy.pm.network.redemption.RedemptionRepository
import cn.partialy.pm.ui.message.PmMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** 当前账号的成功兑换流水，按需分页，不缓存到本地。 */
internal object RedemptionHistorySheet {
    fun show(activity: ComponentActivity, repository: RedemptionRepository, owner: RedemptionRepository.Owner,
             onClosed: () -> Unit): com.google.android.material.bottomsheet.BottomSheetDialog {
        val sheet = PmBottomSheet.createDialog(activity)
        val b = BottomSheetRedemptionHistoryBinding.inflate(activity.layoutInflater)
        val adapter = HistoryAdapter()
        val layout = LinearLayoutManager(activity)
        b.redemptionHistoryRecycler.layoutManager = layout
        b.redemptionHistoryRecycler.adapter = adapter
        var offset = 0
        var more = true
        var busy = false
        var failed = false
        var closed = false
        var job: Job? = null

        fun load() {
            if (closed || busy || !more) return
            if (repository.owner() != owner) { sheet.dismiss(); return }
            busy = true
            failed = false
            b.redemptionHistoryEmpty.isVisible = false
            b.redemptionHistoryProgress.isVisible = adapter.rowCount == 0
            adapter.footer = if (adapter.rowCount > 0) "正在加载…" else null
            job = activity.lifecycleScope.launch {
                try {
                    val page = repository.getHistory(owner, offset)
                    if (closed || repository.owner() != owner) return@launch
                    adapter.append(page.list)
                    offset = page.offset + page.list.size
                    more = page.hasMore && page.list.isNotEmpty()
                    b.redemptionHistorySummary.text = activity.getString(R.string.redemption_history_total, page.total)
                    b.redemptionHistoryEmpty.setText(R.string.redemption_history_empty)
                    b.redemptionHistoryEmpty.isVisible = adapter.rowCount == 0
                    adapter.footer = if (adapter.rowCount > 0) activity.getString(
                        if (more) R.string.redemption_history_more else R.string.redemption_history_end
                    ) else null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (closed || repository.owner() != owner) return@launch
                    failed = true
                    if (adapter.rowCount == 0) {
                        b.redemptionHistoryEmpty.setText(R.string.redemption_history_error)
                        b.redemptionHistoryEmpty.isVisible = true
                    } else adapter.footer = activity.getString(R.string.redemption_history_error)
                } finally {
                    busy = false
                    if (!closed) b.redemptionHistoryProgress.isVisible = false
                }
            }
        }
        adapter.onMore = { load() }
        b.redemptionHistoryEmpty.setOnClickListener { if (failed) load() }
        b.redemptionHistoryRecycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && !failed && layout.findLastVisibleItemPosition() >= adapter.itemCount - 3) recyclerView.post { if (!failed) load() }
            }
        })
        b.redemptionHistoryCloseButton.setOnClickListener { sheet.dismiss() }
        sheet.setContentView(b.root)
        PmBottomSheet.applyNavigationBarInsetPadding(b.root)
        sheet.setOnShowListener { PmBottomSheet.configureExpanded(sheet, maxHeightFraction = .8f) }
        val accountListener: () -> Unit = {
            activity.runOnUiThread { if (!closed && repository.owner() != owner) sheet.dismiss() }
        }
        AccountSessionStore.onLibraryAccountChanged(accountListener)
        sheet.setOnDismissListener {
            closed = true
            job?.cancel()
            AccountSessionStore.removeLibraryAccountChangedListener(accountListener)
            PmMessage.unregister(sheet)
            onClosed()
        }
        sheet.show()
        PmMessage.register(sheet)
        load()
        return sheet
    }

    private class HistoryAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val items = mutableListOf<RedemptionHistoryItem>()
        private val seen = mutableSetOf<String>()
        var onMore: (() -> Unit)? = null
        var footer: String? = null
            set(value) { field = value; notifyDataSetChanged() }
        private val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).apply {
            timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        }
        fun append(incoming: List<RedemptionHistoryItem>) {
            items.addAll(incoming.filter { seen.add(it.id) })
            notifyDataSetChanged()
        }
        val rowCount get() = items.size
        override fun getItemCount() = items.size + if (footer == null) 0 else 1
        override fun getItemViewType(position: Int) = if (position == items.size) 1 else 0
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val ctx = parent.context
            fun dp(value: Int) = (value * ctx.resources.displayMetrics.density + .5f).toInt()
            fun label(size: Float, color: Int) = TextView(ctx).apply {
                textSize = size
                setTextColor(ContextCompat.getColor(ctx, color))
            }
            if (viewType == 1) {
                val view = label(12f, R.color.home_mini_player_subtitle).apply {
                    layoutParams = RecyclerView.LayoutParams(-1, -2)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(12), 0, dp(12))
                    setOnClickListener { onMore?.invoke() }
                }
                return object : RecyclerView.ViewHolder(view) {}
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = RecyclerView.LayoutParams(-1, -2)
                setPadding(0, dp(12), 0, dp(12))
            }
            val left = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            val right = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) }
            }
            val title = label(14f, R.color.mine_refreshed_text_primary)
            val code = label(12f, R.color.home_mini_player_subtitle)
            val reward = label(14f, R.color.discover_emerald_accent)
            val time = label(11f, R.color.home_mini_player_subtitle)
            code.setPadding(0, dp(4), 0, 0)
            time.setPadding(0, dp(4), 0, 0)
            time.gravity = Gravity.END
            reward.gravity = Gravity.END
            left.addView(title); left.addView(code)
            right.addView(reward); right.addView(time)
            row.addView(left); row.addView(right)
            return Holder(row, title, code, reward, time)
        }
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (holder !is Holder) {
                (holder.itemView as TextView).text = footer
                return
            }
            val item = items[position]
            val ctx = holder.itemView.context
            val vip = item.rewardType == "vip"
            holder.title.setText(if (vip) R.string.redemption_history_vip else R.string.redemption_history_quota)
            holder.code.text = item.code
            holder.reward.text = ctx.getString(if (vip) R.string.redemption_history_days else R.string.redemption_history_times, item.rewardAmount)
            holder.time.text = formatter.format(Date(item.createdAt))
        }
        class Holder(view: LinearLayout, val title: TextView, val code: TextView,
                     val reward: TextView, val time: TextView) : RecyclerView.ViewHolder(view)
    }
}
