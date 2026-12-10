package cn.partialy.pm.ui.feedback

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemFeedbackHistoryBinding
import cn.partialy.pm.databinding.ItemFeedbackHistoryRefreshedBinding
import cn.partialy.pm.databinding.ItemPlaylistDetailStatusBinding
import cn.partialy.pm.feedback.FeedbackFormatters
import cn.partialy.pm.feedback.FeedbackHistoryItemDto
import cn.partialy.pm.model.FeedbackFormTypeOptionDto
import cn.partialy.pm.ui.settings.SettingsTone
import coil.load

class FeedbackHistoryAdapter(
    private val resolveImageUrl: (String?) -> String?,
    private val typeOptions: () -> List<FeedbackFormTypeOptionDto>?,
    private val onItemClick: (FeedbackHistoryItemDto) -> Unit,
    private val refreshed: Boolean = false,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    enum class FooterState {
        HIDDEN,
        LOADING,
        NO_MORE,
    }

    private val items = mutableListOf<FeedbackHistoryItemDto>()
    private var footerState: FooterState = FooterState.HIDDEN

    fun submitItems(newItems: List<FeedbackHistoryItemDto>, newFooterState: FooterState) {
        items.clear()
        items.addAll(newItems)
        footerState = newFooterState
        notifyDataSetChanged()
    }

    fun setFooterState(newFooterState: FooterState) {
        if (footerState == newFooterState) return
        footerState = newFooterState
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int {
        if (items.isEmpty()) return 0
        return items.size + if (footerState == FooterState.HIDDEN) 0 else 1
    }

    override fun getItemViewType(position: Int): Int {
        return if (position < items.size) VIEW_TYPE_ITEM else VIEW_TYPE_FOOTER
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when {
            viewType != VIEW_TYPE_ITEM -> FooterViewHolder(ItemPlaylistDetailStatusBinding.inflate(inflater, parent, false))
            refreshed -> RefreshedItemViewHolder(
                ItemFeedbackHistoryRefreshedBinding.inflate(inflater, parent, false),
                resolveImageUrl,
                typeOptions,
                onItemClick,
            )
            else -> ItemViewHolder(
                ItemFeedbackHistoryBinding.inflate(inflater, parent, false),
                resolveImageUrl,
                typeOptions,
                onItemClick,
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is ItemViewHolder -> holder.bind(items[position])
            is RefreshedItemViewHolder -> holder.bind(items[position], isLast = position == items.lastIndex)
            is FooterViewHolder -> holder.bind(footerState)
        }
    }

    class ItemViewHolder(
        private val binding: ItemFeedbackHistoryBinding,
        private val resolveImageUrl: (String?) -> String?,
        private val typeOptions: () -> List<FeedbackFormTypeOptionDto>?,
        private val onItemClick: (FeedbackHistoryItemDto) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: FeedbackHistoryItemDto) = with(binding) {
            val context = root.context
            feedbackTypeTextView.text = FeedbackFormatters.typeLabel(context, item.feedbackType, typeOptions())
            feedbackDescTextView.text = item.description
            feedbackTimeTextView.text = FeedbackFormatters.formatListTime(item.createdAt)
            feedbackPlaceholderIcon.setImageResource(FeedbackFormatters.typeIconRes(item.feedbackType))

            val thumbUrl = resolveImageUrl(item.firstImageUrl ?: item.images.orEmpty().firstOrNull())
            if (thumbUrl != null) {
                feedbackThumbnailImageView.visibility = View.VISIBLE
                feedbackPlaceholderContainer.visibility = View.VISIBLE
                feedbackThumbnailImageView.load(thumbUrl) {
                    crossfade(true)
                    listener(
                        onError = { _, _ ->
                            feedbackThumbnailImageView.visibility = View.GONE
                        },
                    )
                }
            } else {
                feedbackThumbnailImageView.setImageDrawable(null)
                feedbackThumbnailImageView.visibility = View.GONE
                feedbackPlaceholderContainer.visibility = View.VISIBLE
            }

            feedbackStatusPillTextView.text = FeedbackFormatters.statusLabel(context, item.status)
            feedbackStatusPillTextView.setBackgroundResource(FeedbackFormatters.statusPillRes(item.status))
            feedbackStatusPillTextView.setTextColor(
                ContextCompat.getColor(context, FeedbackFormatters.statusColorRes(item.status)),
            )

            root.setOnClickListener { onItemClick(item) }
        }
    }

    class RefreshedItemViewHolder(
        private val binding: ItemFeedbackHistoryRefreshedBinding,
        private val resolveImageUrl: (String?) -> String?,
        private val typeOptions: () -> List<FeedbackFormTypeOptionDto>?,
        private val onItemClick: (FeedbackHistoryItemDto) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: FeedbackHistoryItemDto, isLast: Boolean) = with(binding) {
            val context = root.context
            val tone = typeTone(item.feedbackType)
            feedbackTypeTextView.text = FeedbackFormatters.typeLabel(context, item.feedbackType, typeOptions())
            feedbackDescTextView.text = item.description
            feedbackTimeTextView.text = FeedbackFormatters.formatListTime(item.createdAt)

            feedbackPlaceholderContainer.setBackgroundResource(tone.iconPillBgRes)
            feedbackPlaceholderIcon.setImageResource(FeedbackFormatters.typeIconRes(item.feedbackType))
            ImageViewCompat.setImageTintList(
                feedbackPlaceholderIcon,
                ColorStateList.valueOf(ContextCompat.getColor(context, tone.iconTintColorRes)),
            )

            val imageCount = maxOf(item.imageCount, item.images.orEmpty().size)
            val thumbUrl = resolveImageUrl(item.firstImageUrl ?: item.images.orEmpty().firstOrNull())
            if (thumbUrl != null) {
                feedbackThumbnailImageView.visibility = View.VISIBLE
                feedbackPlaceholderContainer.visibility = View.VISIBLE
                feedbackThumbCountBadge.isVisible = imageCount > 1
                feedbackThumbCountBadge.text = imageCount.toString()
                feedbackThumbnailImageView.load(thumbUrl) {
                    crossfade(true)
                    listener(
                        onError = { _, _ ->
                            feedbackThumbnailImageView.visibility = View.GONE
                            feedbackThumbCountBadge.visibility = View.GONE
                        },
                    )
                }
            } else {
                feedbackThumbnailImageView.setImageDrawable(null)
                feedbackThumbnailImageView.visibility = View.GONE
                feedbackThumbCountBadge.visibility = View.GONE
                feedbackPlaceholderContainer.visibility = View.VISIBLE
            }

            val hasUnreadReply = FeedbackFormatters.hasReply(item) && !item.replyRead
            feedbackUnreadDot.isVisible = hasUnreadReply

            feedbackStatusPillTextView.text = FeedbackFormatters.statusLabel(context, item.status)
            feedbackStatusPillTextView.setBackgroundResource(softStatusPillRes(item.status))
            feedbackStatusPillTextView.setTextColor(
                ContextCompat.getColor(context, softStatusColorRes(item.status)),
            )

            val replyPreview = item.replyContent?.trim().orEmpty()
            val hasReplyPreview = FeedbackFormatters.hasReply(item)
            feedbackReplyPreviewContainer.isVisible = hasReplyPreview
            if (hasReplyPreview) {
                feedbackReplyPreviewText.text = replyPreview.ifEmpty {
                    context.getString(R.string.feedback_detail_images)
                }
            }

            feedbackRowDivider.isVisible = !isLast
            root.setOnClickListener { onItemClick(item) }
        }
    }

    class FooterViewHolder(
        private val binding: ItemPlaylistDetailStatusBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(state: FooterState) = with(binding) {
            when (state) {
                FooterState.LOADING -> {
                    statusProgressBar.visibility = View.VISIBLE
                    statusTextView.setText(R.string.feedback_history_loading_more)
                }
                FooterState.NO_MORE -> {
                    statusProgressBar.visibility = View.GONE
                    statusTextView.setText(R.string.feedback_history_no_more)
                }
                FooterState.HIDDEN -> {
                    statusProgressBar.visibility = View.GONE
                    statusTextView.text = ""
                }
            }
        }
    }

    companion object {
        private const val VIEW_TYPE_ITEM = 0
        private const val VIEW_TYPE_FOOTER = 1

        internal fun typeTone(feedbackType: String?): SettingsTone = when (feedbackType?.trim()) {
            "bug" -> SettingsTone.ROSE
            "suggestion" -> SettingsTone.SKY
            "account" -> SettingsTone.VIOLET
            else -> SettingsTone.AMBER
        }

        internal fun softStatusPillRes(status: String?): Int = when (status) {
            FeedbackFormatters.STATUS_REPLIED -> R.drawable.bg_feedback_status_soft_replied
            FeedbackFormatters.STATUS_PROCESSED -> R.drawable.bg_feedback_status_soft_processed
            else -> R.drawable.bg_feedback_status_soft_pending
        }

        internal fun softStatusColorRes(status: String?): Int = when (status) {
            FeedbackFormatters.STATUS_REPLIED -> R.color.search_brand
            FeedbackFormatters.STATUS_PROCESSED -> R.color.settings_tone_emerald_fg
            else -> R.color.settings_tone_amber_fg
        }
    }
}
