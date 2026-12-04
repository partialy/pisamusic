package cn.partialy.pm.ui.search.adapter

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemSearchSuggestionBinding
import cn.partialy.pm.databinding.ItemSearchSuggestionDirectBinding
import cn.partialy.pm.model.SearchSongInfo

sealed class SearchSuggestionRow {
    data class Direct(val keyword: String) : SearchSuggestionRow()
    data class Suggestion(
        val stableId: String,
        val label: String,
        val queryKeyword: String,
    ) : SearchSuggestionRow()
}

class SuggestionsAdapter(
    private val onItemClick: (String) -> Unit,
    private val onFillClick: (String) -> Unit = {},
) : ListAdapter<SearchSuggestionRow, RecyclerView.ViewHolder>(SuggestionRowDiffCallback) {

    fun submitSuggestions(keyword: String, items: List<SearchSongInfo>) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) {
            submitList(emptyList())
            return
        }
        val rows = ArrayList<SearchSuggestionRow>(items.size + 1)
        rows += SearchSuggestionRow.Direct(trimmed)
        val seenLabels = HashSet<String>()
        items.forEach { song ->
            val label = song.displayTitle().ifBlank { song.songName }.trim()
            if (label.isNotEmpty() && seenLabels.add(label)) {
                val id = song.playHash().ifEmpty { label }
                rows += SearchSuggestionRow.Suggestion(
                    stableId = id,
                    label = label,
                    queryKeyword = trimmed,
                )
            }
        }
        submitList(rows)
    }

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is SearchSuggestionRow.Direct -> VIEW_TYPE_DIRECT
        is SearchSuggestionRow.Suggestion -> VIEW_TYPE_SUGGESTION
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_DIRECT -> DirectViewHolder(
                ItemSearchSuggestionDirectBinding.inflate(inflater, parent, false),
            )
            else -> SuggestionViewHolder(
                ItemSearchSuggestionBinding.inflate(inflater, parent, false),
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is SearchSuggestionRow.Direct -> (holder as DirectViewHolder).bind(row)
            is SearchSuggestionRow.Suggestion -> (holder as SuggestionViewHolder).bind(row)
        }
    }

    inner class DirectViewHolder(
        private val binding: ItemSearchSuggestionDirectBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(row: SearchSuggestionRow.Direct) {
            binding.directSearchTextView.text = binding.root.context.getString(
                R.string.search_direct_query,
                row.keyword,
            )
            binding.root.setOnClickListener { onItemClick(row.keyword) }
        }
    }

    inner class SuggestionViewHolder(
        private val binding: ItemSearchSuggestionBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(row: SearchSuggestionRow.Suggestion) {
            val brandColor = ContextCompat.getColor(binding.root.context, R.color.search_brand)
            binding.suggestionTextView.text = buildHighlightedText(row.label, row.queryKeyword, brandColor)
            binding.root.setOnClickListener { onItemClick(row.label) }
            binding.fillSuggestionButton.setOnClickListener { onFillClick(row.label) }
        }
    }

    private object SuggestionRowDiffCallback : DiffUtil.ItemCallback<SearchSuggestionRow>() {
        override fun areItemsTheSame(oldItem: SearchSuggestionRow, newItem: SearchSuggestionRow): Boolean =
            when {
                oldItem is SearchSuggestionRow.Direct && newItem is SearchSuggestionRow.Direct -> true
                oldItem is SearchSuggestionRow.Suggestion && newItem is SearchSuggestionRow.Suggestion ->
                    oldItem.stableId == newItem.stableId
                else -> false
            }

        override fun areContentsTheSame(oldItem: SearchSuggestionRow, newItem: SearchSuggestionRow): Boolean =
            oldItem == newItem
    }

    companion object {
        private const val VIEW_TYPE_DIRECT = 0
        private const val VIEW_TYPE_SUGGESTION = 1

        /** 查找不区分大小写的关键词匹配区间（不重叠）。 */
        internal fun findHighlightRanges(text: String, keyword: String): List<IntRange> {
            val kw = keyword.trim()
            if (text.isEmpty() || kw.isEmpty()) return emptyList()
            val ranges = ArrayList<IntRange>()
            var startIndex = 0
            while (startIndex <= text.length - kw.length) {
                val found = text.indexOf(kw, startIndex = startIndex, ignoreCase = true)
                if (found < 0) break
                ranges += found until (found + kw.length)
                startIndex = found + kw.length
            }
            return ranges
        }

        private fun buildHighlightedText(text: String, keyword: String, highlightColor: Int): CharSequence {
            val ranges = findHighlightRanges(text, keyword)
            if (ranges.isEmpty()) return text
            val ssb = SpannableStringBuilder(text)
            for (range in ranges) {
                ssb.setSpan(
                    ForegroundColorSpan(highlightColor),
                    range.first,
                    range.last + 1,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                ssb.setSpan(
                    StyleSpan(Typeface.BOLD),
                    range.first,
                    range.last + 1,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            return ssb
        }
    }
}
