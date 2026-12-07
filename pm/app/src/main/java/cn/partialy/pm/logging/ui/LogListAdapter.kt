package cn.partialy.pm.logging.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemLogEntryBinding
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.db.UnifiedLogItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogListAdapter(
    private val onClick: (UnifiedLogItem) -> Unit,
) : ListAdapter<UnifiedLogItem, LogListAdapter.ViewHolder>(DiffCallback) {

    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemLogEntryBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemLogEntryBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: UnifiedLogItem) {
            val ctx = binding.root.context
            binding.levelBadge.text = item.level.wireName
            binding.levelBadge.setTextColor(levelColor(ctx, item.level))
            binding.categoryText.text = categoryLabel(ctx, item.category)
            binding.timeText.text = timeFormat.format(Date(item.occurredAt))
            binding.titleText.text = item.title
            binding.summaryText.text = item.summary.ifBlank { "-" }
            binding.traceBadge.isVisible = !item.traceId.isNullOrBlank()
            binding.traceBadge.text = item.traceId?.take(12)?.let { "Trace: $it" }.orEmpty()
            binding.root.setOnClickListener { onClick(item) }
        }
    }

    private fun levelColor(ctx: Context, level: LogLevel): Int = when (level) {
        LogLevel.FATAL, LogLevel.ERROR -> ContextCompat.getColor(ctx, android.R.color.holo_red_dark)
        LogLevel.WARN -> ContextCompat.getColor(ctx, android.R.color.holo_orange_dark)
        LogLevel.INFO -> ContextCompat.getColor(ctx, R.color.primary)
        LogLevel.DEBUG -> ContextCompat.getColor(ctx, R.color.text_secondary)
    }

    companion object {
        fun categoryLabel(ctx: Context, category: LogCategory): String = when (category) {
            LogCategory.PLAYBACK -> ctx.getString(R.string.log_center_category_playback)
            LogCategory.DOWNLOAD -> ctx.getString(R.string.log_center_category_download)
            LogCategory.SEARCH -> ctx.getString(R.string.log_center_category_search)
            LogCategory.NETWORK -> ctx.getString(R.string.log_center_category_network)
            LogCategory.SOURCE_MATCH -> ctx.getString(R.string.log_center_category_source_match)
            LogCategory.SYSTEM -> ctx.getString(R.string.log_center_category_system)
            LogCategory.WEBVIEW -> ctx.getString(R.string.log_center_category_webview)
            LogCategory.CRASH -> ctx.getString(R.string.log_center_category_crash)
        }

        private object DiffCallback : DiffUtil.ItemCallback<UnifiedLogItem>() {
            override fun areItemsTheSame(oldItem: UnifiedLogItem, newItem: UnifiedLogItem): Boolean =
                oldItem.stableKey == newItem.stableKey

            override fun areContentsTheSame(oldItem: UnifiedLogItem, newItem: UnifiedLogItem): Boolean =
                oldItem == newItem
        }
    }
}
