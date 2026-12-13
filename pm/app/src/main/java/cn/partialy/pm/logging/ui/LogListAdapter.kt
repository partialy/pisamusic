package cn.partialy.pm.logging.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemLogEntryBinding
import cn.partialy.pm.databinding.ItemLogEntryRefreshedBinding
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.db.UnifiedLogItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogListAdapter(
    private val refreshed: Boolean = false,
    private val onClick: (UnifiedLogItem) -> Unit,
) : ListAdapter<UnifiedLogItem, LogListAdapter.ViewHolder>(DiffCallback) {

    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (refreshed) {
            val binding = ItemLogEntryRefreshedBinding.inflate(inflater, parent, false)
            ViewHolder(
                root = binding.root,
                levelBadge = binding.levelBadge,
                categoryText = binding.categoryText,
                timeText = binding.timeText,
                titleText = binding.titleText,
                summaryText = binding.summaryText,
                traceBadge = binding.traceBadge,
            )
        } else {
            val binding = ItemLogEntryBinding.inflate(inflater, parent, false)
            ViewHolder(
                root = binding.root,
                levelBadge = binding.levelBadge,
                categoryText = binding.categoryText,
                timeText = binding.timeText,
                titleText = binding.titleText,
                summaryText = binding.summaryText,
                traceBadge = binding.traceBadge,
            )
        }
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val root: View,
        private val levelBadge: TextView,
        private val categoryText: TextView,
        private val timeText: TextView,
        private val titleText: TextView,
        private val summaryText: TextView,
        private val traceBadge: TextView,
    ) : RecyclerView.ViewHolder(root) {

        fun bind(item: UnifiedLogItem) {
            val ctx = root.context
            levelBadge.text = item.level.wireName
            if (refreshed) {
                val (bgRes, fgRes) = refreshedLevelStyle(item.level)
                levelBadge.setBackgroundResource(bgRes)
                levelBadge.setTextColor(ContextCompat.getColor(ctx, fgRes))
            } else {
                levelBadge.setTextColor(levelColor(ctx, item.level))
            }
            categoryText.text = categoryLabel(ctx, item.category)
            timeText.text = timeFormat.format(Date(item.occurredAt))
            titleText.text = LogDisplayFormatter.formatTitle(item)
            summaryText.text = LogDisplayFormatter.formatSummary(item)
            traceBadge.isVisible = !item.traceId.isNullOrBlank()
            traceBadge.text = item.traceId?.take(12)?.let { "Trace: $it" }.orEmpty()
            root.setOnClickListener { onClick(item) }
        }
    }

    private fun refreshedLevelStyle(level: LogLevel): Pair<Int, Int> = when (level) {
        LogLevel.FATAL, LogLevel.ERROR -> R.drawable.bg_settings_pill_btn_danger_soft to R.color.settings_tone_rose_fg
        LogLevel.WARN -> R.drawable.bg_settings_icon_pill_amber to R.color.settings_tone_amber_fg
        LogLevel.INFO -> R.drawable.bg_settings_icon_pill_sky to R.color.settings_tone_sky_fg
        LogLevel.DEBUG -> R.drawable.bg_settings_icon_pill_neutral to R.color.settings_tone_neutral_fg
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