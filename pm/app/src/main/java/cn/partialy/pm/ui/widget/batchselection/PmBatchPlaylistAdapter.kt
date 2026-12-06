package cn.partialy.pm.ui.widget.batchselection

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemPmBatchPlaylistBinding
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import coil.load

/**
 * 统一歌单多选行 Adapter：
 * - 圆角复选框 + 48dp 封面 + 歌单名 + 第二行 [可选音源标] + 曲数/简介 + 可选「已导入」标/右侧曲数
 * - 通过 DiffUtil + PAYLOAD_SELECTION 局部刷新勾选态，杜绝勾选闪屏。
 */
internal class PmBatchPlaylistAdapter(
    private val onToggle: (PmBatchPlaylistItem) -> Unit,
) : ListAdapter<PmBatchPlaylistItem, PmBatchPlaylistAdapter.ViewHolder>(Diff) {

    init {
        stateRestorationPolicy = StateRestorationPolicy.PREVENT_WHEN_EMPTY
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(
            ItemPmBatchPlaylistBinding.inflate(LayoutInflater.from(parent.context), parent, false),
        )

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bindFull(getItem(position))
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_SELECTION }) {
            holder.bindSelectionOnly(getItem(position))
        } else {
            holder.bindFull(getItem(position))
        }
    }

    inner class ViewHolder(
        private val binding: ItemPmBatchPlaylistBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private var boundCoverKey: Any? = null

        fun bindFull(item: PmBatchPlaylistItem) = with(binding) {
            titleTextView.text = item.title
            metaTextView.text = item.metaText
            if (item.sourceType != null) {
                SongSourceTagBinder.bind(sourceTagView, item.sourceType)
            } else {
                SongSourceTagBinder.hide(sourceTagView)
            }

            val hasBadge = !item.trailingBadgeText.isNullOrBlank()
            trailingBadgeView.isVisible = hasBadge
            trailingBadgeView.text = item.trailingBadgeText.orEmpty()

            val showCount = !hasBadge && !item.trailingCountText.isNullOrBlank()
            trailingCountView.isVisible = showCount
            trailingCountView.text = item.trailingCountText.orEmpty()

            bindCover(item)
            bindSelectionOnly(item)
        }

        fun bindSelectionOnly(item: PmBatchPlaylistItem) = with(binding) {
            val disabled = !item.enabled
            val checked = item.selected && !disabled
            val showDisabledCheck = disabled && (item.selected || !item.trailingBadgeText.isNullOrBlank())
            PmBatchSelectionController.bindCheckboxVisual(
                box = checkboxBox,
                tick = checkboxTick,
                selected = checked || showDisabledCheck,
                enabled = !disabled,
            )
            batchRowRoot.setBackgroundResource(
                if (checked) R.drawable.bg_pm_batch_row_selected else R.drawable.bg_pm_batch_row_normal,
            )
            batchRowRoot.alpha = if (disabled) DISABLED_ROW_ALPHA else 1f
            batchRowRoot.isClickable = !disabled
            batchRowRoot.isFocusable = !disabled
            batchRowRoot.setOnClickListener(
                if (disabled) null else {
                    { onToggle(item) }
                },
            )
        }

        private fun bindCover(item: PmBatchPlaylistItem) {
            val key: Any = item.coverLocalRes ?: item.coverFile?.absolutePath ?: item.coverUrl ?: item.fallbackCoverRes
            if (boundCoverKey == key) return
            boundCoverKey = key
            val imageView = binding.coverImageView
            item.coverLocalRes?.let { res ->
                imageView.setImageResource(res)
                return
            }
            item.coverFile?.let { file ->
                imageView.load(file) {
                    crossfade(true)
                    placeholder(item.fallbackCoverRes)
                    error(item.fallbackCoverRes)
                    fallback(item.fallbackCoverRes)
                }
                return
            }
            val url = item.coverUrl?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
            if (url != null) {
                imageView.load(url) {
                    placeholder(item.fallbackCoverRes)
                    error(item.fallbackCoverRes)
                    fallback(item.fallbackCoverRes)
                }
            } else {
                imageView.setImageResource(item.fallbackCoverRes)
            }
        }
    }

    private object Diff : DiffUtil.ItemCallback<PmBatchPlaylistItem>() {
        override fun areItemsTheSame(oldItem: PmBatchPlaylistItem, newItem: PmBatchPlaylistItem): Boolean =
            oldItem.stableKey == newItem.stableKey

        override fun areContentsTheSame(oldItem: PmBatchPlaylistItem, newItem: PmBatchPlaylistItem): Boolean =
            oldItem == newItem

        override fun getChangePayload(oldItem: PmBatchPlaylistItem, newItem: PmBatchPlaylistItem): Any? {
            return if (oldItem.copy(selected = newItem.selected, enabled = newItem.enabled) == newItem) {
                PAYLOAD_SELECTION
            } else {
                null
            }
        }
    }

    private companion object {
        const val PAYLOAD_SELECTION = "selection"
        const val DISABLED_ROW_ALPHA = 0.56f
    }
}
