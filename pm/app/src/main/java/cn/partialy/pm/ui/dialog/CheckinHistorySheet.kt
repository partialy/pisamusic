package cn.partialy.pm.ui.dialog

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetCheckinHistoryBinding
import cn.partialy.pm.network.checkin.CheckinLogItemDto
import cn.partialy.pm.network.checkin.CheckinRepository
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 发现页每日签到记录 Sheet，统一复用 [PmBottomSheet] 视觉容器与关闭交互。
 */
object CheckinHistorySheet {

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

        binding.checkinHistorySummary.text =
            "连续签到 $streak 天 · 累计 $totalDays 天 · 额外配额 $extraRemaining 次"

        val historyAdapter = HistoryAdapter()
        binding.checkinHistoryRecycler.layoutManager = LinearLayoutManager(activity)
        binding.checkinHistoryRecycler.adapter = historyAdapter
        binding.checkinHistoryCloseButton.setOnClickListener { sheet.dismiss() }

        val loadJob = scope.launch {
            binding.checkinHistoryProgress.isVisible = true
            binding.checkinHistoryEmpty.isVisible = false
            runCatching { checkinRepository.getHistory(offset = 0, limit = 30) }
                .fold(
                    onSuccess = { page ->
                        if (!sheet.isShowing) return@fold
                        binding.checkinHistoryProgress.isVisible = false
                        historyAdapter.submit(page.list)
                        binding.checkinHistoryEmpty.isVisible = page.list.isEmpty()
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        if (!sheet.isShowing) return@fold
                        binding.checkinHistoryProgress.isVisible = false
                        binding.checkinHistoryEmpty.text = err.message ?: "加载签到记录失败"
                        binding.checkinHistoryEmpty.isVisible = true
                    },
                )
        }

        sheet.setOnDismissListener {
            loadJob.cancel()
        }
        sheet.show()
        PmMessage.register(sheet)
        return sheet
    }

    private class HistoryAdapter : RecyclerView.Adapter<HistoryAdapter.Holder>() {
        private val items = ArrayList<CheckinLogItemDto>()

        fun submit(list: List<CheckinLogItemDto>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            val dp = ctx.resources.displayMetrics.density
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt())
            }
            val left = TextView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                textSize = 13.5f
                setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary))
            }
            val right = TextView(ctx).apply {
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(ctx, R.color.discover_emerald_accent))
            }
            row.addView(left)
            row.addView(right)
            return Holder(row, left, right)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.left.text = "${item.checkinDay} · 第 ${item.cycleDay} 天（连签 ${item.streakDays} 天）"
            holder.right.text = item.rewardLabel.ifBlank { "+${item.extraQuota} 次" }
        }

        override fun getItemCount(): Int = items.size

        class Holder(
            view: View,
            val left: TextView,
            val right: TextView,
        ) : RecyclerView.ViewHolder(view)
    }
}
