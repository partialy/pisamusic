package cn.partialy.pm.ui.settings

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.announcement.announcementPreview
import cn.partialy.pm.databinding.ItemAnnouncementFlatRowBinding
import cn.partialy.pm.databinding.ItemAnnouncementPinnedBinding
import cn.partialy.pm.databinding.ItemAnnouncementSectionHeaderBinding
import cn.partialy.pm.model.AnnouncementItem

/**
 * 原生系统公告列表适配器（方案 A 无框直铺）：
 * - 首条公告展示为顶部单层晴空蓝置顶焦点卡；
 * - 其余公告按分组头 + 无框直铺缩进分隔线列表展示，支持未读红点与点击打开原生详情 Sheet。
 */
internal class AnnouncementsNativeAdapter(
    private val onItemClick: (AnnouncementItem) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private sealed interface Row {
        data class Pinned(val item: AnnouncementItem, val unread: Boolean) : Row
        data class SectionHeader(val unreadCount: Int) : Row
        data class FlatItem(
            val item: AnnouncementItem,
            val unread: Boolean,
            val indexInRest: Int,
        ) : Row
    }

    private var rows: List<Row> = emptyList()

    fun submit(items: List<AnnouncementItem>, readIds: Set<String>) {
        if (items.isEmpty()) {
            rows = emptyList()
            notifyDataSetChanged()
            return
        }
        val unreadTotal = items.count { it.id !in readIds }
        val built = ArrayList<Row>(items.size + 1)
        val first = items.first()
        built += Row.Pinned(first, unread = first.id !in readIds)
        val rest = items.drop(1)
        if (rest.isNotEmpty()) {
            built += Row.SectionHeader(unreadTotal)
            rest.forEachIndexed { idx, item ->
                built += Row.FlatItem(item = item, unread = item.id !in readIds, indexInRest = idx)
            }
        }
        rows = built
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = rows.size

    override fun getItemViewType(position: Int): Int = when (rows[position]) {
        is Row.Pinned -> VIEW_TYPE_PINNED
        is Row.SectionHeader -> VIEW_TYPE_HEADER
        is Row.FlatItem -> VIEW_TYPE_FLAT
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_PINNED -> PinnedViewHolder(ItemAnnouncementPinnedBinding.inflate(inflater, parent, false))
            VIEW_TYPE_HEADER -> HeaderViewHolder(ItemAnnouncementSectionHeaderBinding.inflate(inflater, parent, false))
            else -> FlatViewHolder(ItemAnnouncementFlatRowBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is Row.Pinned -> (holder as PinnedViewHolder).bind(row)
            is Row.SectionHeader -> (holder as HeaderViewHolder).bind(row)
            is Row.FlatItem -> (holder as FlatViewHolder).bind(row)
        }
    }

    private inner class PinnedViewHolder(
        private val binding: ItemAnnouncementPinnedBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(row: Row.Pinned) {
            val ctx = binding.root.context
            val item = row.item
            val (title, excerpt) = extractTitleAndExcerpt(announcementPreview(item.content))
            binding.pinnedPublisher.text = item.publisher.ifBlank { ctx.getString(R.string.announcement_system_title) }
            binding.pinnedTime.text = item.time
            binding.pinnedBadge.setText(
                if (row.unread) R.string.settings_announcements_pin_new else R.string.settings_announcements_pin_top,
            )
            binding.pinnedTitle.text = title
            binding.pinnedExcerpt.text = excerpt
            binding.pinnedExcerpt.isVisible = excerpt.isNotBlank()
            binding.pinnedFootHint.setText(
                if (item.showGotoButton && item.gotoAction != null) {
                    R.string.settings_announcements_has_action
                } else {
                    R.string.settings_announcements_official_notice
                },
            )
            binding.pinnedAnnouncementCard.setOnClickListener { onItemClick(item) }
        }
    }

    private class HeaderViewHolder(
        private val binding: ItemAnnouncementSectionHeaderBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(row: Row.SectionHeader) {
            val ctx = binding.root.context
            binding.announcementUnreadSummary.text = if (row.unreadCount > 0) {
                ctx.getString(R.string.settings_announcements_unread_count, row.unreadCount)
            } else {
                ctx.getString(R.string.settings_announcements_all_read)
            }
        }
    }

    private inner class FlatViewHolder(
        private val binding: ItemAnnouncementFlatRowBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(row: Row.FlatItem) {
            val ctx = binding.root.context
            val item = row.item
            val tone = if (row.indexInRest % 2 == 0) SettingsTone.AMBER else SettingsTone.VIOLET
            binding.announcementRowDivider.visibility = if (row.indexInRest == 0) View.GONE else View.VISIBLE
            binding.announcementIconContainer.setBackgroundResource(tone.iconPillBgRes)
            ImageViewCompat.setImageTintList(
                binding.announcementIconView,
                ColorStateList.valueOf(ContextCompat.getColor(ctx, tone.iconTintColorRes)),
            )

            val (title, excerpt) = extractTitleAndExcerpt(announcementPreview(item.content))
            binding.announcementUnreadDot.isVisible = row.unread
            binding.announcementTitle.text = title
            binding.announcementTitle.setTypeface(null, if (row.unread) Typeface.BOLD else Typeface.NORMAL)
            binding.announcementExcerpt.text = excerpt
            binding.announcementExcerpt.isVisible = excerpt.isNotBlank()

            val meta = listOfNotNull(
                item.publisher.takeIf { it.isNotBlank() },
                item.time.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            binding.announcementMeta.text = meta
            binding.announcementRowRoot.setOnClickListener { onItemClick(item) }
        }
    }

    private fun extractTitleAndExcerpt(preview: String): Pair<String, String> {
        val lines = preview
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.isEmpty()) return "系统公告" to ""
        if (lines.size == 1) return lines.first() to ""
        return lines.first() to lines.drop(1).joinToString(" ")
    }

    private companion object {
        const val VIEW_TYPE_PINNED = 1
        const val VIEW_TYPE_HEADER = 2
        const val VIEW_TYPE_FLAT = 3
    }
}
