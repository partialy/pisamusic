package cn.partialy.pm.ui.im

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemImMessagePeerBinding
import cn.partialy.pm.databinding.ItemImMessageSelfBinding
import cn.partialy.pm.databinding.ItemImMessageTimeBinding
import cn.partialy.pm.im.ImMessageDto
import cn.partialy.pm.im.ImMessageSendStatus
import coil.load
import coil.transform.CircleCropTransformation
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ImMessageAdapter(
    private val onRetryClick: (ImMessageDto) -> Unit,
    private val onBubbleLongClick: (ImMessageDto) -> Unit,
) : ListAdapter<ImChatRow, RecyclerView.ViewHolder>(DIFF) {

    private var peerAvatarUrl: String = ""
    private var selfAvatarUrl: String = ""

    fun updatePeerAvatar(url: String) {
        if (peerAvatarUrl == url) return
        peerAvatarUrl = url
        notifyItemRangeChanged(0, itemCount, PAYLOAD_PEER_AVATAR)
    }

    fun updateSelfAvatar(url: String) {
        if (selfAvatarUrl == url) return
        selfAvatarUrl = url
        notifyItemRangeChanged(0, itemCount, PAYLOAD_SELF_AVATAR)
    }

    override fun getItemViewType(position: Int): Int = when (val row = getItem(position)) {
        is ImChatRow.TimeDivider -> VIEW_TYPE_TIME
        is ImChatRow.MessageItem -> if (row.isSelf) VIEW_TYPE_SELF else VIEW_TYPE_PEER
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_TIME -> TimeViewHolder(ItemImMessageTimeBinding.inflate(inflater, parent, false))
            VIEW_TYPE_SELF -> SelfViewHolder(
                ItemImMessageSelfBinding.inflate(inflater, parent, false),
                onRetryClick,
                onBubbleLongClick,
            )
            else -> PeerViewHolder(
                ItemImMessagePeerBinding.inflate(inflater, parent, false),
                onBubbleLongClick,
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is ImChatRow.TimeDivider -> (holder as TimeViewHolder).bind(row)
            is ImChatRow.MessageItem -> {
                if (row.isSelf) {
                    (holder as SelfViewHolder).bind(row, selfAvatarUrl)
                } else {
                    (holder as PeerViewHolder).bind(row, peerAvatarUrl)
                }
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty()) {
            var handled = false
            if (payloads.contains(PAYLOAD_PEER_AVATAR) && holder is PeerViewHolder) {
                holder.bindAvatar(peerAvatarUrl)
                handled = true
            }
            if (payloads.contains(PAYLOAD_SELF_AVATAR) && holder is SelfViewHolder) {
                holder.bindAvatar(selfAvatarUrl)
                handled = true
            }
            if (handled) return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    private class TimeViewHolder(
        private val binding: ItemImMessageTimeBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(row: ImChatRow.TimeDivider) {
            binding.timeDividerText.text = ImFormatters.formatChatDividerTime(
                binding.root.context,
                row.timestampMs,
            )
        }
    }

    private class PeerViewHolder(
        private val binding: ItemImMessagePeerBinding,
        private val onBubbleLongClick: (ImMessageDto) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(row: ImChatRow.MessageItem, avatarUrl: String) {
            val msg = row.message
            binding.peerMsgBubble.text = msg.content
            binding.peerMsgTime.text = formatHm(msg.createdAt)
            bindAvatar(avatarUrl)
            binding.peerMsgBubble.setOnLongClickListener {
                onBubbleLongClick(msg)
                true
            }
        }

        fun bindAvatar(avatarUrl: String) {
            if (avatarUrl.isNotBlank()) {
                binding.peerMsgAvatar.load(avatarUrl) {
                    transformations(CircleCropTransformation())
                    placeholder(R.drawable.ic_pm_icon)
                    error(R.drawable.ic_pm_icon)
                }
            } else {
                binding.peerMsgAvatar.setImageResource(R.drawable.ic_pm_icon)
            }
        }
    }

    private class SelfViewHolder(
        private val binding: ItemImMessageSelfBinding,
        private val onRetryClick: (ImMessageDto) -> Unit,
        private val onBubbleLongClick: (ImMessageDto) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(row: ImChatRow.MessageItem, avatarUrl: String) {
            val ctx = binding.root.context
            val msg = row.message
            binding.selfMsgBubble.text = msg.content
            binding.selfMsgTime.text = formatHm(msg.createdAt)
            bindAvatar(avatarUrl)

            when (row.resolvedStatus) {
                ImMessageSendStatus.SENDING -> {
                    binding.selfMsgSendingAnim.isVisible = true
                    binding.selfMsgRetryBtn.isVisible = false
                    binding.selfMsgStatusIcon.isVisible = false
                    binding.selfMsgStatusText.isVisible = true
                    binding.selfMsgStatusText.setText(R.string.im_chat_sending)
                    binding.selfMsgStatusText.setTextColor(ContextCompat.getColor(ctx, R.color.im_text_tertiary))
                }
                ImMessageSendStatus.SENT -> {
                    binding.selfMsgSendingAnim.isVisible = false
                    binding.selfMsgRetryBtn.isVisible = false
                    binding.selfMsgStatusIcon.isVisible = true
                    binding.selfMsgStatusIcon.setImageResource(R.drawable.ic_im_tick_single_14)
                    binding.selfMsgStatusText.isVisible = false
                }
                ImMessageSendStatus.READ -> {
                    binding.selfMsgSendingAnim.isVisible = false
                    binding.selfMsgRetryBtn.isVisible = false
                    binding.selfMsgStatusIcon.isVisible = true
                    binding.selfMsgStatusIcon.setImageResource(R.drawable.ic_im_tick_double_14)
                    binding.selfMsgStatusText.isVisible = false
                }
                ImMessageSendStatus.FAILED -> {
                    binding.selfMsgSendingAnim.isVisible = false
                    binding.selfMsgRetryBtn.isVisible = true
                    binding.selfMsgStatusIcon.isVisible = true
                    binding.selfMsgStatusIcon.setImageResource(R.drawable.ic_im_failed_14)
                    binding.selfMsgStatusText.isVisible = true
                    binding.selfMsgStatusText.setText(R.string.im_chat_send_failed)
                    binding.selfMsgStatusText.setTextColor(ContextCompat.getColor(ctx, R.color.im_status_failed))
                }
            }

            binding.selfMsgRetryBtn.setOnClickListener { onRetryClick(msg) }
            binding.selfMsgBubble.setOnLongClickListener {
                onBubbleLongClick(msg)
                true
            }
        }

        fun bindAvatar(avatarUrl: String) {
            if (avatarUrl.isNotBlank()) {
                binding.selfMsgAvatar.load(avatarUrl) {
                    transformations(CircleCropTransformation())
                    placeholder(R.drawable.ic_pm_icon)
                    error(R.drawable.ic_pm_icon)
                }
            } else {
                binding.selfMsgAvatar.setImageResource(R.drawable.ic_pm_icon)
            }
        }
    }

    private companion object {
        const val VIEW_TYPE_TIME = 1
        const val VIEW_TYPE_PEER = 2
        const val VIEW_TYPE_SELF = 3
        const val PAYLOAD_PEER_AVATAR = "peer_avatar"
        const val PAYLOAD_SELF_AVATAR = "self_avatar"

        val HM_FORMAT = SimpleDateFormat("HH:mm", Locale.getDefault())

        fun formatHm(ts: Long): String {
            if (ts <= 0L) return ""
            return synchronized(HM_FORMAT) { HM_FORMAT.format(Date(ts)) }
        }

        val DIFF = object : DiffUtil.ItemCallback<ImChatRow>() {
            override fun areItemsTheSame(oldItem: ImChatRow, newItem: ImChatRow): Boolean =
                oldItem.stableId == newItem.stableId

            override fun areContentsTheSame(oldItem: ImChatRow, newItem: ImChatRow): Boolean =
                oldItem == newItem
        }
    }
}
