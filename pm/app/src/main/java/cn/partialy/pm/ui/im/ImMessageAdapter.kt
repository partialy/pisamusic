package cn.partialy.pm.ui.im

import android.content.Context
import android.net.Uri
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemImMessagePeerBinding
import cn.partialy.pm.databinding.ItemImMessageSelfBinding
import cn.partialy.pm.databinding.ItemImMessageTimeBinding
import cn.partialy.pm.im.ImAttachmentHelper
import cn.partialy.pm.im.ImMessageDto
import cn.partialy.pm.im.ImMessageSendStatus
import cn.partialy.pm.im.ImMessageType
import cn.partialy.pm.utils.imagecache.disableSharedImageCache
import coil.load
import coil.transform.CircleCropTransformation
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class ImMessageAdapter(
    private val onRetryClick: (ImMessageDto) -> Unit,
    private val onImageClick: (ImMessageDto) -> Unit,
    private val onFileClick: (ImMessageDto) -> Unit,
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
                onImageClick,
                onFileClick,
                onBubbleLongClick,
            )
            else -> PeerViewHolder(
                ItemImMessagePeerBinding.inflate(inflater, parent, false),
                onImageClick,
                onFileClick,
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
        private val onImageClick: (ImMessageDto) -> Unit,
        private val onFileClick: (ImMessageDto) -> Unit,
        private val onBubbleLongClick: (ImMessageDto) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(row: ImChatRow.MessageItem, avatarUrl: String) {
            val ctx = binding.root.context
            val msg = row.message
            val contentAlpha = if (msg.isHidden) 0.56f else 1f
            binding.peerMsgTime.text = formatHm(msg.createdAt)
            binding.peerMsgHiddenBadge.isVisible = msg.isHidden
            bindAvatar(avatarUrl)

            when (msg.messageType) {
                ImMessageType.IMAGE -> {
                    binding.peerMsgBubble.isVisible = false
                    binding.peerMsgFileCard.isVisible = false
                    binding.peerMsgImageCard.isVisible = true
                    binding.peerMsgImageCard.alpha = contentAlpha
                    val payload = msg.payload
                    val (wPx, hPx) = computeImageBoxPx(ctx, payload?.width, payload?.height)
                    binding.peerMsgImageView.updateLayoutParams {
                        width = wPx
                        height = hPx
                    }
                    val imageData: Any? = payload?.url?.takeIf { it.isNotBlank() }
                        ?: msg.localPreviewUri?.takeIf { it.isNotBlank() }?.let(Uri::parse)
                    binding.peerMsgImageView.load(imageData) {
                        disableSharedImageCache()
                        crossfade(true)
                        placeholder(R.drawable.bg_im_image_card)
                        error(R.drawable.bg_im_image_card)
                    }
                    binding.peerMsgImageOriginalBadge.isVisible = payload?.isOriginal == true
                    binding.peerMsgImageCard.setOnClickListener { onImageClick(msg) }
                    binding.peerMsgImageCard.setOnLongClickListener {
                        onBubbleLongClick(msg)
                        true
                    }
                }
                ImMessageType.FILE -> {
                    binding.peerMsgBubble.isVisible = false
                    binding.peerMsgImageCard.isVisible = false
                    binding.peerMsgFileCard.isVisible = true
                    binding.peerMsgFileCard.alpha = contentAlpha
                    val payload = msg.payload
                    binding.peerMsgFileName.text = payload?.fileName?.ifBlank { msg.content } ?: msg.content
                    binding.peerMsgFileMeta.text = formatFileMeta(payload?.ext, payload?.fileSize ?: 0L)
                    binding.peerMsgFileCard.setOnClickListener { onFileClick(msg) }
                    binding.peerMsgFileCard.setOnLongClickListener {
                        onBubbleLongClick(msg)
                        true
                    }
                }
                else -> {
                    binding.peerMsgImageCard.isVisible = false
                    binding.peerMsgFileCard.isVisible = false
                    binding.peerMsgBubble.isVisible = true
                    binding.peerMsgBubble.alpha = contentAlpha
                    binding.peerMsgBubble.text = msg.content
                    binding.peerMsgBubble.setOnLongClickListener {
                        onBubbleLongClick(msg)
                        true
                    }
                }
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
        private val onImageClick: (ImMessageDto) -> Unit,
        private val onFileClick: (ImMessageDto) -> Unit,
        private val onBubbleLongClick: (ImMessageDto) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(row: ImChatRow.MessageItem, avatarUrl: String) {
            val ctx = binding.root.context
            val msg = row.message
            val contentAlpha = if (msg.isHidden) 0.56f else 1f
            binding.selfMsgTime.text = formatHm(msg.createdAt)
            binding.selfMsgHiddenBadge.isVisible = msg.isHidden
            bindAvatar(avatarUrl)

            val uploadPct = msg.localUploadPercent
            val isUploading = row.resolvedStatus == ImMessageSendStatus.SENDING && uploadPct != null && uploadPct in 0..99

            when (msg.messageType) {
                ImMessageType.IMAGE -> {
                    binding.selfMsgBubble.isVisible = false
                    binding.selfMsgFileCard.isVisible = false
                    binding.selfMsgImageCard.isVisible = true
                    binding.selfMsgImageCard.alpha = contentAlpha
                    val payload = msg.payload
                    val (wPx, hPx) = computeImageBoxPx(ctx, payload?.width, payload?.height)
                    binding.selfMsgImageView.updateLayoutParams {
                        width = wPx
                        height = hPx
                    }
                    val imageData: Any? = payload?.url?.takeIf { it.isNotBlank() }
                        ?: msg.localPreviewUri?.takeIf { it.isNotBlank() }?.let(Uri::parse)
                    binding.selfMsgImageView.load(imageData) {
                        disableSharedImageCache()
                        crossfade(true)
                        placeholder(R.drawable.bg_im_image_card)
                        error(R.drawable.bg_im_image_card)
                    }
                    binding.selfMsgImageOriginalBadge.isVisible = !isUploading && payload?.isOriginal == true
                    binding.selfMsgImageProgressScrim.isVisible = isUploading
                    if (isUploading) {
                        binding.selfMsgImageProgressText.text = "${uploadPct}%"
                    }
                    binding.selfMsgImageCard.setOnClickListener {
                        if (row.resolvedStatus != ImMessageSendStatus.SENDING) onImageClick(msg)
                    }
                    binding.selfMsgImageCard.setOnLongClickListener {
                        onBubbleLongClick(msg)
                        true
                    }
                }
                ImMessageType.FILE -> {
                    binding.selfMsgBubble.isVisible = false
                    binding.selfMsgImageCard.isVisible = false
                    binding.selfMsgFileCard.isVisible = true
                    binding.selfMsgFileCard.alpha = contentAlpha
                    val payload = msg.payload
                    binding.selfMsgFileName.text = payload?.fileName?.ifBlank { msg.content } ?: msg.content
                    binding.selfMsgFileMeta.text = formatFileMeta(payload?.ext, payload?.fileSize ?: 0L)
                    binding.selfMsgFileProgress.isVisible = isUploading
                    if (isUploading) {
                        binding.selfMsgFileProgress.progress = uploadPct ?: 0
                    }
                    binding.selfMsgFileCard.setOnClickListener {
                        if (row.resolvedStatus != ImMessageSendStatus.SENDING) onFileClick(msg)
                    }
                    binding.selfMsgFileCard.setOnLongClickListener {
                        onBubbleLongClick(msg)
                        true
                    }
                }
                else -> {
                    binding.selfMsgImageCard.isVisible = false
                    binding.selfMsgFileCard.isVisible = false
                    binding.selfMsgBubble.isVisible = true
                    binding.selfMsgBubble.alpha = contentAlpha
                    binding.selfMsgBubble.text = msg.content
                    binding.selfMsgBubble.setOnLongClickListener {
                        onBubbleLongClick(msg)
                        true
                    }
                }
            }

            when (row.resolvedStatus) {
                ImMessageSendStatus.SENDING -> {
                    binding.selfMsgSendingAnim.isVisible = true
                    binding.selfMsgRetryBtn.isVisible = false
                    binding.selfMsgStatusIcon.isVisible = false
                    binding.selfMsgStatusText.isVisible = true
                    binding.selfMsgStatusText.text = if (isUploading) {
                        ctx.getString(R.string.im_chat_uploading_pct, uploadPct ?: 0)
                    } else {
                        ctx.getString(R.string.im_chat_sending)
                    }
                    binding.selfMsgStatusText.setTextColor(ContextCompat.getColor(ctx, R.color.im_text_tertiary))
                }
                ImMessageSendStatus.SENT -> {
                    binding.selfMsgSendingAnim.isVisible = false
                    binding.selfMsgRetryBtn.isVisible = false
                    binding.selfMsgStatusIcon.isVisible = true
                    binding.selfMsgStatusIcon.setImageResource(R.drawable.ic_check_24)
                    binding.selfMsgStatusIcon.imageTintList = ContextCompat.getColorStateList(ctx, R.color.im_status_sent)
                    binding.selfMsgStatusText.isVisible = false
                }
                ImMessageSendStatus.READ -> {
                    binding.selfMsgSendingAnim.isVisible = false
                    binding.selfMsgRetryBtn.isVisible = false
                    binding.selfMsgStatusIcon.isVisible = true
                    binding.selfMsgStatusIcon.setImageResource(R.drawable.ic_im_tick_double_14)
                    binding.selfMsgStatusIcon.imageTintList = ContextCompat.getColorStateList(ctx, R.color.im_status_read)
                    binding.selfMsgStatusText.isVisible = false
                }
                ImMessageSendStatus.FAILED -> {
                    binding.selfMsgSendingAnim.isVisible = false
                    binding.selfMsgRetryBtn.isVisible = true
                    binding.selfMsgStatusIcon.isVisible = true
                    binding.selfMsgStatusIcon.setImageResource(R.drawable.ic_close_24dp)
                    binding.selfMsgStatusIcon.imageTintList = ContextCompat.getColorStateList(ctx, R.color.im_status_failed)
                    binding.selfMsgStatusText.isVisible = true
                    binding.selfMsgStatusText.setText(R.string.im_chat_send_failed)
                    binding.selfMsgStatusText.setTextColor(ContextCompat.getColor(ctx, R.color.im_status_failed))
                }
            }

            binding.selfMsgRetryBtn.setOnClickListener { onRetryClick(msg) }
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

        fun formatFileMeta(ext: String?, sizeBytes: Long): String {
            val extText = ext.orEmpty().trim().uppercase(Locale.ROOT)
            val sizeText = ImAttachmentHelper.formatFileSize(sizeBytes)
            return if (extText.isNotEmpty()) "$extText · $sizeText" else sizeText
        }

        fun computeImageBoxPx(ctx: Context, rawW: Int?, rawH: Int?): Pair<Int, Int> {
            val density = ctx.resources.displayMetrics.density
            fun dp(v: Float): Int = (v * density + 0.5f).roundToInt()
            val maxW = dp(216f)
            val maxH = dp(248f)
            val minSide = dp(96f)
            if (rawW == null || rawH == null || rawW <= 0 || rawH <= 0) {
                return dp(176f) to dp(176f)
            }
            val aspect = (rawW.toFloat() / rawH.toFloat()).coerceIn(0.45f, 2.2f)
            val w: Int
            val h: Int
            if (aspect >= 1f) {
                w = maxW
                h = (w / aspect).roundToInt().coerceIn(minSide, maxH)
            } else {
                h = maxH
                w = (h * aspect).roundToInt().coerceIn(minSide, maxW)
            }
            return w to h
        }

        val DIFF = object : DiffUtil.ItemCallback<ImChatRow>() {
            override fun areItemsTheSame(oldItem: ImChatRow, newItem: ImChatRow): Boolean =
                oldItem.stableId == newItem.stableId

            override fun areContentsTheSame(oldItem: ImChatRow, newItem: ImChatRow): Boolean =
                oldItem == newItem
        }
    }
}
