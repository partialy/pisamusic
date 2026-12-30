package cn.partialy.pm.ui.search.adapter

import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemSearchHotRankBinding
import cn.partialy.pm.ui.search.SearchHotItem

/**
 * 发现态「大家都在搜」无框排行列表（15 条）：前三序位色高亮，仅在 reason 非空时显示第二行描述，不显示热度值。
 */
class SearchHotRankAdapter(
    private val compactGrid: Boolean = false,
    private val onKeywordClick: (String) -> Unit,
) : ListAdapter<SearchHotItem, SearchHotRankAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemSearchHotRankBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position), position)
    }

    inner class ViewHolder(
        private val binding: ItemSearchHotRankBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: SearchHotItem, position: Int) {
            val ctx = binding.root.context
            binding.rankNumberTextView.text = (position + 1).toString()
            val rankColorRes = when (position) {
                0 -> R.color.search_rank_top1
                1 -> R.color.search_rank_top2
                2 -> R.color.search_rank_top3
                else -> R.color.search_text_tertiary
            }
            binding.rankNumberTextView.setTextColor(ContextCompat.getColor(ctx, rankColorRes))

            binding.keywordTextView.text = item.keyword
            binding.keywordTextView.setTypeface(null, if (position < 3) Typeface.BOLD else Typeface.NORMAL)

            val hasReason = !compactGrid && item.reason.isNotBlank()
            binding.reasonTextView.isVisible = hasReason
            if (hasReason) {
                binding.reasonTextView.text = item.reason
            }

            binding.root.setOnClickListener { onKeywordClick(item.keyword) }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<SearchHotItem>() {
        override fun areItemsTheSame(oldItem: SearchHotItem, newItem: SearchHotItem): Boolean =
            oldItem.keyword == newItem.keyword

        override fun areContentsTheSame(oldItem: SearchHotItem, newItem: SearchHotItem): Boolean =
            oldItem == newItem
    }
}
