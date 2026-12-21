package cn.partialy.pm.ui.im

import android.content.Context
import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemImArchiveEntryBinding
import cn.partialy.pm.databinding.ItemImConversationBinding
import cn.partialy.pm.im.ImConversationDto
import coil.load
import coil.transform.CircleCropTransformation

sealed class ImConversationListItem {
    abstract val stableId: String

    data class Conversation(
        val dto: ImConversationDto,
        val isAuthorViewer: Boolean,
        val selected: Boolean = false,
    ) : ImConversationListItem() {
        override val stableId: String = "conv:${dto.stableKey}"
    }

    data class ArchiveEntry(
        val archivedUnreadCount: Int,
    ) : ImConversationListItem() {
        override val stableId: String = "archive_entry"
    }
}

class ImConversationAdapter(
    private val onConversationClick: (ImConversationDto) -> Unit,
    private val onArchiveEntryClick: () -> Unit,
) : ListAdapter<ImConversationListItem, RecyclerView.ViewHolder>(DIFF) {

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is ImConversationListItem.Conversation -> VIEW_TYPE_CONVERSATION
        is ImConversationListItem.ArchiveEntry -> VIEW_TYPE_ARCHIVE_ENTRY
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_ARCHIVE_ENTRY -> ArchiveEntryViewHolder(
                ItemImArchiveEntryBinding.inflate(inflater, parent, false),
                onArchiveEntryClick,
            )
            else -> ConversationViewHolder(
                ItemImConversationBinding.inflate(inflater, parent, false),
                onConversationClick,
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is ImConversationListItem.Conversation -> {
                val isLastConv = position == itemCount - 1 || getItem(position + 1) is ImConversationListItem.ArchiveEntry
                (holder as ConversationViewHolder).bind(
                    conv = item.dto,
                    isAuthorViewer = item.isAuthorViewer,
                    selected = item.selected,
                    showDivider = !isLastConv,
                )
            }
            is ImConversationListItem.ArchiveEntry -> {
                (holder as ArchiveEntryViewHolder).bind(item.archivedUnreadCount)
            }
        }
    }

    private class ConversationViewHolder(
        private val binding: ItemImConversationBinding,
        private val onClick: (ImConversationDto) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(conv: ImConversationDto, isAuthorViewer: Boolean, selected: Boolean, showDivider: Boolean) {
            val ctx: Context = binding.root.context
            val peer = conv.safePeerProfile
            val isPinnedOfficial = !isAuthorViewer && conv.isPinned && !conv.archived && peer.isOfficial

            binding.conversationRowRoot.setBackgroundColor(
                when {
                    selected -> ContextCompat.getColor(ctx, R.color.mine_refreshed_brand_soft)
                    isPinnedOfficial -> ContextCompat.getColor(ctx, R.color.im_pinned_row_bg)
                    else -> Color.TRANSPARENT
                },
            )

            binding.convName.text = peer.displayName.ifBlank {
                if (peer.isOfficial) ctx.getString(R.string.im_official_badge) else "用户"
            }
            binding.convOfficialTag.isVisible = peer.isOfficial && !conv.archived
            binding.convPinIcon.isVisible = isPinnedOfficial

            // 单向在线态：消息列表 48dp 头像右下绿点
            // - 作者端按普通用户真实在线态显隐；
            // - 普通用户端当前官方作者恒在线，历史归档不展示绿点。
            val showOnlineDot = !conv.archived && if (isAuthorViewer) {
                conv.safePresence.online
            } else {
                peer.isOfficial
            }
            binding.convOnlineDot.isVisible = showOnlineDot

            if (peer.avatarUrl.isNotBlank()) {
                binding.convAvatar.load(peer.avatarUrl) {
                    transformations(CircleCropTransformation())
                    placeholder(R.drawable.ic_pm_icon)
                    error(R.drawable.ic_pm_icon)
                }
            } else {
                binding.convAvatar.setImageResource(R.drawable.ic_pm_icon)
            }

            val lastMsg = conv.lastMessage
            if (lastMsg != null && lastMsg.preview.isNotBlank()) {
                binding.convPreview.text = lastMsg.preview
                binding.convTime.text = ImFormatters.formatConversationTime(ctx, lastMsg.createdAt)
            } else if (conv.isVirtual) {
                binding.convPreview.setText(R.string.im_virtual_preview)
                binding.convTime.text = ""
            } else {
                binding.convPreview.text = ""
                binding.convTime.text = if (conv.updatedAt > 0L) {
                    ImFormatters.formatConversationTime(ctx, conv.updatedAt)
                } else {
                    ""
                }
            }

            val badgeText = ImFormatters.formatBadgeCount(conv.unreadCount)
            binding.convUnreadBadge.isVisible = badgeText.isNotEmpty()
            binding.convUnreadBadge.text = badgeText
            binding.convDivider.isVisible = showDivider && !isPinnedOfficial

            binding.conversationRowRoot.setOnClickListener { onClick(conv) }
        }
    }

    private class ArchiveEntryViewHolder(
        private val binding: ItemImArchiveEntryBinding,
        private val onClick: () -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(archivedUnreadCount: Int) {
            val badgeText = ImFormatters.formatBadgeCount(archivedUnreadCount)
            binding.archiveUnreadBadge.isVisible = badgeText.isNotEmpty()
            binding.archiveUnreadBadge.text = badgeText
            binding.archiveEntryRoot.setOnClickListener { onClick() }
        }
    }

    private companion object {
        const val VIEW_TYPE_CONVERSATION = 1
        const val VIEW_TYPE_ARCHIVE_ENTRY = 2

        val DIFF = object : DiffUtil.ItemCallback<ImConversationListItem>() {
            override fun areItemsTheSame(oldItem: ImConversationListItem, newItem: ImConversationListItem): Boolean =
                oldItem.stableId == newItem.stableId

            override fun areContentsTheSame(oldItem: ImConversationListItem, newItem: ImConversationListItem): Boolean =
                oldItem == newItem
        }
    }
}
