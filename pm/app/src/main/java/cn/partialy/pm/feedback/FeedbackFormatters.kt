package cn.partialy.pm.feedback

import android.content.Context
import cn.partialy.pm.R
import cn.partialy.pm.model.FeedbackFormTypeOptionDto
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object FeedbackFormatters {
    private val todayTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val dateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val detailDateTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    const val STATUS_PENDING = "pending"
    const val STATUS_REPLIED = "replied"
    const val STATUS_PROCESSED = "processed"

    /** 类型文案优先取后端配置，未知类型回落原始值与内置文案 */
    fun typeLabel(
        context: Context,
        feedbackType: String?,
        options: List<FeedbackFormTypeOptionDto>? = null,
    ): String {
        val value = feedbackType?.trim().orEmpty()
        if (value.isEmpty()) return context.getString(R.string.feedback_type_other)
        options?.firstOrNull { it.value == value }?.label?.takeIf { it.isNotBlank() }?.let { return it }
        return when (value) {
            "bug" -> context.getString(R.string.feedback_type_bug)
            "suggestion" -> context.getString(R.string.feedback_type_suggestion)
            "account" -> context.getString(R.string.feedback_type_account)
            "other" -> context.getString(R.string.feedback_type_other)
            else -> value
        }
    }

    fun typeHint(options: List<FeedbackFormTypeOptionDto>?, feedbackType: String?): String =
        options?.firstOrNull { it.value == feedbackType }?.hint?.trim().orEmpty()

    fun typeIconRes(feedbackType: String?): Int = when (feedbackType) {
        "bug" -> R.drawable.ic_feedback_type_bug
        "suggestion" -> R.drawable.ic_feedback_type_suggestion
        "account" -> R.drawable.ic_feedback_type_account
        else -> R.drawable.ic_feedback_type_other
    }

    fun isProcessed(status: String?): Boolean = status == STATUS_PROCESSED

    fun isReplied(status: String?): Boolean = status == STATUS_REPLIED

    fun statusLabel(context: Context, status: String?): String = when (status) {
        STATUS_REPLIED -> context.getString(R.string.feedback_status_replied)
        STATUS_PROCESSED -> context.getString(R.string.feedback_status_processed)
        else -> context.getString(R.string.feedback_status_pending)
    }

    fun statusColorRes(status: String?): Int = when (status) {
        STATUS_REPLIED -> R.color.feedback_status_replied
        STATUS_PROCESSED -> R.color.feedback_status_processed
        else -> R.color.feedback_status_pending
    }

    fun statusPillRes(status: String?): Int = when (status) {
        STATUS_REPLIED -> R.drawable.bg_feedback_status_pill_replied
        STATUS_PROCESSED -> R.drawable.bg_feedback_status_pill_processed
        else -> R.drawable.bg_feedback_status_pill_pending
    }

    fun hasReply(item: FeedbackHistoryItemDto): Boolean =
        item.replyContent?.isNotBlank() == true || !item.replyImages.isNullOrEmpty()

    fun formatListTime(
        isoString: String?,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val instant = parseInstant(isoString) ?: return ""
        val target = instant.atZone(zoneId)
        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        return if (target.toLocalDate() == today) {
            target.format(todayTimeFormatter)
        } else {
            target.format(dateFormatter)
        }
    }

    fun formatDetailTime(
        isoString: String?,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val instant = parseInstant(isoString) ?: return ""
        return instant.atZone(zoneId).format(detailDateTimeFormatter)
    }

    private fun parseInstant(raw: String?): Instant? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        return runCatching { Instant.parse(value) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull()
    }
}
