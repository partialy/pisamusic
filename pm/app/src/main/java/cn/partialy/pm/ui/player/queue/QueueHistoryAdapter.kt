package cn.partialy.pm.ui.player.queue

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemQueueHistoryBinding
import cn.partialy.pm.databinding.ItemQueueSectionHeaderBinding
import cn.partialy.pm.player.history.QueueHistorySummary
import coil.load
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal class QueueHistoryAdapter(
    private val onDetail: (QueueHistorySummary) -> Unit,
    private val onRestore: (QueueHistorySummary) -> Unit,
    private val onDelete: (QueueHistorySummary) -> Unit,
) : ListAdapter<QueueHistoryAdapter.Row, RecyclerView.ViewHolder>(DIFF) {

    sealed interface Row {
        data class Header(val day: String, val label: String) : Row
        data class Entry(val summary: QueueHistorySummary, val restoreAllowed: Boolean) : Row
    }

    fun update(items: List<QueueHistorySummary>, restoreAllowed: Boolean, context: android.content.Context) {
        val today = dayKey(System.currentTimeMillis())
        val yesterday = dayKey(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis)
        submitList(buildList {
            var previous = ""
            items.forEach { item ->
                val day = dayKey(item.updatedAt)
                if (day != previous) {
                    add(Row.Header(day, when (day) {
                        today -> context.getString(R.string.queue_history_today)
                        yesterday -> context.getString(R.string.queue_history_yesterday)
                        else -> SimpleDateFormat("yyyy年M月d日", Locale.CHINA).format(Date(item.updatedAt))
                    }))
                    previous = day
                }
                add(Row.Entry(item, restoreAllowed))
            }
        })
    }

    override fun getItemViewType(position: Int) = if (getItem(position) is Row.Header) 0 else 1
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        if (viewType == 0) HeaderHolder(ItemQueueSectionHeaderBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        else EntryHolder(ItemQueueHistoryBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is Row.Header -> with((holder as HeaderHolder).binding) {
                sectionTitle.text = row.label
                sectionAction.visibility = android.view.View.GONE
                sectionToggle.visibility = android.view.View.GONE
            }
            is Row.Entry -> with((holder as EntryHolder).binding) {
                val item = row.summary
                val context = root.context
                historyName.text = item.origin.title ?: context.getString(R.string.queue_history_title_default)
                historyInfo.text = context.getString(R.string.queue_history_count_time, item.songCount,
                    SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(item.updatedAt)))
                historyLastSong.text = context.getString(R.string.queue_history_last_song,
                    item.currentSongName.orEmpty(), formatQueuePosition(item.positionMs))
                historyCover.load(item.origin.coverUrl?.replace("{size}", "200")) {
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                    fallback(R.drawable.default_music_cover)
                }
                root.setOnClickListener { onDetail(item) }
                historyPlay.isEnabled = row.restoreAllowed
                historyPlay.alpha = if (row.restoreAllowed) 1f else .36f
                historyPlay.setOnClickListener { onRestore(item) }
                historyDelete.setOnClickListener { onDelete(item) }
            }
        }
    }

    class HeaderHolder(val binding: ItemQueueSectionHeaderBinding) : RecyclerView.ViewHolder(binding.root)
    class EntryHolder(val binding: ItemQueueHistoryBinding) : RecyclerView.ViewHolder(binding.root)

    companion object {
        private fun dayKey(time: Long) = SimpleDateFormat("yyyyMMdd", Locale.CHINA).format(Date(time))
        private val DIFF = object : DiffUtil.ItemCallback<Row>() {
            override fun areItemsTheSame(oldItem: Row, newItem: Row): Boolean = when {
                oldItem is Row.Header && newItem is Row.Header -> oldItem.day == newItem.day
                oldItem is Row.Entry && newItem is Row.Entry -> oldItem.summary.id == newItem.summary.id
                else -> false
            }
            override fun areContentsTheSame(oldItem: Row, newItem: Row): Boolean = oldItem == newItem
        }
    }
}

internal fun formatQueuePosition(ms: Long): String {
    val sec = ms.coerceAtLeast(0L) / 1000L
    return String.format(Locale.ROOT, "%02d:%02d", sec / 60L, sec % 60L)
}
