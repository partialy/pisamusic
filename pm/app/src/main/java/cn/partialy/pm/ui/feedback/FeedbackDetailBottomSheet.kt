package cn.partialy.pm.ui.feedback

import android.app.Activity
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.ImageViewCompat
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetFeedbackDetailBinding
import cn.partialy.pm.feedback.FeedbackFormatters
import cn.partialy.pm.feedback.FeedbackHistoryItemDto
import cn.partialy.pm.model.FeedbackFormTypeOptionDto
import cn.partialy.pm.ui.dialog.ImagePreviewDialog
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PreviewImageItem
import cn.partialy.pm.ui.message.PmMessage
import coil.load
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel

object FeedbackDetailBottomSheet {

    fun show(
        activity: Activity,
        item: FeedbackHistoryItemDto,
        resolveImageUrl: (String?) -> String?,
        typeOptions: List<FeedbackFormTypeOptionDto>? = null,
    ): BottomSheetDialog {
        val inflater = LayoutInflater.from(activity)
        val binding = BottomSheetFeedbackDetailBinding.inflate(inflater)
        val sheet = PmBottomSheet.createDialog(activity)
        sheet.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)

        val status = item.status
        val statusLabel = FeedbackFormatters.statusLabel(activity, status)
        val statusColor = ContextCompat.getColor(activity, FeedbackHistoryAdapter.softStatusColorRes(status))

        binding.detailStatusPill.text = statusLabel
        binding.detailStatusPill.setTextColor(statusColor)
        binding.detailStatusPill.setBackgroundResource(FeedbackHistoryAdapter.softStatusPillRes(status))

        val tone = FeedbackHistoryAdapter.typeTone(item.feedbackType)
        binding.detailTypeIconContainer.setBackgroundResource(tone.iconPillBgRes)
        binding.detailTypeIcon.setImageResource(FeedbackFormatters.typeIconRes(item.feedbackType))
        ImageViewCompat.setImageTintList(
            binding.detailTypeIcon,
            ColorStateList.valueOf(ContextCompat.getColor(activity, tone.iconTintColorRes)),
        )
        binding.detailTypeText.text = FeedbackFormatters.typeLabel(activity, item.feedbackType, typeOptions)

        binding.detailCreatedAtText.text = FeedbackFormatters.formatDetailTime(item.createdAt)
            .ifBlank { item.createdAt }

        val repliedTime = if (FeedbackFormatters.hasReply(item)) {
            FeedbackFormatters.formatDetailTime(item.repliedAt)
        } else {
            ""
        }
        val processedTime = if (FeedbackFormatters.isProcessed(status)) {
            FeedbackFormatters.formatDetailTime(item.processedAt)
        } else {
            ""
        }
        when {
            repliedTime.isNotBlank() -> {
                binding.detailProcessedAtRow.isVisible = true
                binding.detailProcessedAtLabel.setText(R.string.feedback_detail_replied_at)
                binding.detailProcessedAtText.text = repliedTime
            }
            processedTime.isNotBlank() -> {
                binding.detailProcessedAtRow.isVisible = true
                binding.detailProcessedAtLabel.setText(R.string.feedback_detail_processed_at)
                binding.detailProcessedAtText.text = processedTime
            }
            else -> binding.detailProcessedAtRow.isVisible = false
        }

        val remark = item.remark?.trim().orEmpty()
        binding.detailRemarkRow.isVisible = remark.isNotEmpty()
        binding.detailRemarkText.text = remark

        binding.detailDescText.text = item.description

        val attachmentUrls = item.images.orEmpty().mapNotNull { resolveImageUrl(it) }
        binding.detailImagesLabel.isVisible = attachmentUrls.isNotEmpty()
        renderImages(
            activity = activity,
            container = binding.detailImagesContainer,
            emptyView = null,
            imageUrls = attachmentUrls,
        )
        binding.detailImagesEmptyText.isVisible = false

        val hasReply = FeedbackFormatters.hasReply(item)
        binding.detailReplyContainer.isVisible = hasReply
        if (hasReply) {
            binding.detailReplyUnreadTag.isVisible = !item.replyRead
            val content = item.replyContent?.trim().orEmpty()
            binding.detailReplyContentText.isVisible = content.isNotEmpty()
            binding.detailReplyContentText.text = content
            renderImages(
                activity = activity,
                container = binding.detailReplyImagesContainer,
                emptyView = null,
                imageUrls = item.replyImages.orEmpty().mapNotNull { resolveImageUrl(it) },
            )
        }

        binding.detailCloseButton.setOnClickListener {
            if (sheet.isShowing) sheet.dismiss()
        }

        sheet.setOnShowListener { PmBottomSheet.configureExpanded(sheet, maxHeightFraction = 0.85f) }
        sheet.show()
        PmMessage.register(sheet)
        return sheet
    }

    private fun renderImages(
        activity: Activity,
        container: LinearLayout,
        emptyView: View?,
        imageUrls: List<String>,
    ) {
        container.removeAllViews()
        if (imageUrls.isEmpty()) {
            emptyView?.isVisible = true
            container.isVisible = false
            return
        }
        emptyView?.isVisible = false
        container.isVisible = true

        val density = activity.resources.displayMetrics.density
        val size = (74 * density + 0.5f).toInt()
        val gap = (10 * density + 0.5f).toInt()

        imageUrls.forEachIndexed { index, url ->
            val imageView = ShapeableImageView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    if (index > 0) marginStart = gap
                }
                background = ContextCompat.getDrawable(activity, R.drawable.bg_feedback_history_placeholder)
                shapeAppearanceModel = ShapeAppearanceModel.builder()
                    .setAllCornerSizes(12 * density)
                    .build()
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = activity.getString(R.string.feedback_image_preview_title)
                isClickable = true
                isFocusable = true
                load(url) {
                    crossfade(true)
                }
                setOnClickListener {
                    ImagePreviewDialog.show(
                        context = activity,
                        items = imageUrls.map { PreviewImageItem(it) },
                        initialIndex = index,
                        title = activity.getString(R.string.feedback_image_preview_title),
                    )
                }
            }
            container.addView(imageView)
        }
    }
}
