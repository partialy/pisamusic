package cn.partialy.pm.ui.search

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemSearchLoadMoreBinding

internal class SearchLoadMoreAdapter(
    private val onLoadMore: () -> Unit,
) : RecyclerView.Adapter<SearchLoadMoreAdapter.Holder>() {
    private var state = SearchPageFooterState.HIDDEN

    fun submitState(newState: SearchPageFooterState) {
        if (state == newState) return
        val wasVisible = state != SearchPageFooterState.HIDDEN
        state = newState
        when {
            !wasVisible -> notifyItemInserted(0)
            state == SearchPageFooterState.HIDDEN -> notifyItemRemoved(0)
            else -> notifyItemChanged(0)
        }
    }

    override fun getItemCount(): Int = if (state == SearchPageFooterState.HIDDEN) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemSearchLoadMoreBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.button.setText(when (state) {
            SearchPageFooterState.LOADING -> R.string.search_loading_more
            SearchPageFooterState.RETRY -> R.string.search_load_more_retry
            SearchPageFooterState.READY, SearchPageFooterState.HIDDEN -> R.string.search_load_more
        })
        holder.button.isEnabled = state != SearchPageFooterState.LOADING
        holder.button.setOnClickListener {
            if (state == SearchPageFooterState.READY || state == SearchPageFooterState.RETRY) onLoadMore()
        }
    }

    class Holder(binding: ItemSearchLoadMoreBinding) : RecyclerView.ViewHolder(binding.root) {
        val button = binding.searchLoadMoreButton
    }
}
