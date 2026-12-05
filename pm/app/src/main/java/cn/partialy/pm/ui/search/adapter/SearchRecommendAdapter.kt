package cn.partialy.pm.ui.search.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemSearchRecommendBinding
import cn.partialy.pm.ui.search.SearchHotItem

/**
 * 发现态「猜你喜欢」2 列单层卡片（6 条：前 4 条 4 色左浅右极浅渐变 + 后 2 条中性浅灰渐变）。
 */
class SearchRecommendAdapter(
    private val onKeywordClick: (String) -> Unit,
) : ListAdapter<SearchHotItem, SearchRecommendAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemSearchRecommendBinding.inflate(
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
        private val binding: ItemSearchRecommendBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: SearchHotItem, position: Int) {
            binding.keywordTextView.text = item.keyword
            binding.keywordTextView.setBackgroundResource(backgroundForSlot(position))
            binding.root.setOnClickListener { onKeywordClick(item.keyword) }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<SearchHotItem>() {
        override fun areItemsTheSame(oldItem: SearchHotItem, newItem: SearchHotItem): Boolean =
            oldItem.keyword == newItem.keyword

        override fun areContentsTheSame(oldItem: SearchHotItem, newItem: SearchHotItem): Boolean =
            oldItem == newItem
    }

    companion object {
        private val SLOT_BACKGROUNDS = intArrayOf(
            R.drawable.bg_search_guess_rose,
            R.drawable.bg_search_guess_sky,
            R.drawable.bg_search_guess_violet,
            R.drawable.bg_search_guess_emerald,
            R.drawable.bg_search_guess_neutral,
            R.drawable.bg_search_guess_neutral,
        )

        fun backgroundForSlot(position: Int): Int =
            SLOT_BACKGROUNDS.getOrElse(position) { R.drawable.bg_search_guess_neutral }
    }
}
