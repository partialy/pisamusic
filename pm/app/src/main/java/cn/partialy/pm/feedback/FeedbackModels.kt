package cn.partialy.pm.feedback

data class FeedbackHistoryItemDto(
    val id: String = "",
    val createdAt: String = "",
    val feedbackType: String = "other",
    val description: String = "",
    val contact: String? = null,
    val status: String = "pending",
    val processedAt: String? = null,
    val imageCount: Int = 0,
    val firstImageUrl: String? = null,
    val images: List<String>? = null,
    val remark: String? = null,
    val replyContent: String? = null,
    val replyImages: List<String>? = null,
    val repliedAt: String? = null,
    val replyRead: Boolean = false,
)

data class FeedbackHistoryPageDto(
    val list: List<FeedbackHistoryItemDto>? = null,
    val total: Int = 0,
    val offset: Int = 0,
    val limit: Int = 20,
    val hasMore: Boolean = false,
)

data class FeedbackHistoryResponse(
    val code: Int = -1,
    val msg: String = "",
    val data: FeedbackHistoryPageDto? = null,
    val success: Boolean = false,
)

data class FeedbackDetailResponse(
    val code: Int = -1,
    val msg: String = "",
    val data: FeedbackHistoryItemDto? = null,
    val success: Boolean = false,
)

/** 启动聚合下发的未读回复摘要，客户端不展示图片，只用于红点与汇总提示 */
data class UnreadFeedbackRepliesDto(
    val total: Int = 0,
    val limit: Int = 20,
    val items: List<UnreadFeedbackReplyDto>? = null,
)

data class UnreadFeedbackReplyDto(
    val id: String = "",
    val feedbackType: String = "other",
    val replyPreview: String = "",
    val repliedAt: String = "",
)

/** 仅提交实际打开的反馈记录，避免 Retrofit 泛型通配符请求体。 */
data class FeedbackMarkReadRequest(val ids: List<String>)
