package cn.partialy.pm.network.qa

import cn.partialy.pm.action.PmActionBinding
import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName

data class QaApiResponse<T>(
    val code: Int = -1,
    val msg: String = "",
    val success: Boolean = false,
    val data: T? = null,
)

data class QaPaginatedList<T>(
    val list: List<T> = emptyList(),
    val total: Int = 0,
    val offset: Int = 0,
    val limit: Int = 20,
    val hasMore: Boolean = false,
)

data class QaBlockRawDto(
    val sort: Int = 0,
    val type: String = "",
    val content: String = "",
    val fileId: String = "",
    val alt: String? = null,
    val color: String? = null,
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val action: JsonElement? = null,
    @SerializedName("end_wrap")
    val endWrap: Int? = null,
)

data class QaPublicListItemDto(
    val id: String = "",
    val title: String = "",
    val isOfficial: Boolean = false,
    val askerName: String = "",
    val commentCount: Int = 0,
    val permission: String = "commentable",
    val sortOrder: Int = 0,
    val askedAt: Long? = null,
    val answeredAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    val isCommentable: Boolean get() = permission == "commentable"
}

data class QaDetailDto(
    val id: String = "",
    val title: String = "",
    val answer: String = "",
    val isOfficial: Boolean = false,
    val askerName: String = "",
    val content: List<QaBlockRawDto> = emptyList(),
    val commentCount: Int = 0,
    val permission: String = "commentable",
    val status: String = "published",
    val sortOrder: Int = 0,
    val askedAt: Long? = null,
    val answeredAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    val isCommentable: Boolean get() = permission == "commentable"
}

data class QaReplyDto(
    val id: String = "",
    val rootCommentId: String = "",
    val replyToCommentId: String? = null,
    @SerializedName(value = "replyToName", alternate = ["replyToNickname"])
    val replyToName: String = "",
    @SerializedName(value = "authorName", alternate = ["authorNickname"])
    val authorName: String = "",
    val isOfficial: Boolean = false,
    val content: String = "",
    val hidden: Boolean = false,
    val createdAt: Long = 0L,
) {
    val displayAuthorName: String get() = authorName.trim().ifEmpty { "用户" }
}

data class QaCommentDto(
    val id: String = "",
    val faqId: String = "",
    @SerializedName(value = "authorName", alternate = ["authorNickname"])
    val authorName: String = "",
    val isOfficial: Boolean = false,
    val content: String = "",
    val hidden: Boolean = false,
    val createdAt: Long = 0L,
    val replyCount: Int = 0,
    val replies: List<QaReplyDto> = emptyList(),
    val hasMoreReplies: Boolean = false,
) {
    val displayAuthorName: String get() = authorName.trim().ifEmpty { "用户" }
    val effectiveReplyCount: Int get() = maxOf(replyCount, replies.size)
    val effectiveHasMoreReplies: Boolean get() = hasMoreReplies || effectiveReplyCount > replies.size
}

data class QaMyQuestionDto(
    val id: String = "",
    val title: String = "",
    val description: String = "",
    val status: String = "pending",
    val privateReply: String = "",
    val publicFaqId: String? = null,
    val publicAvailable: Boolean = false,
    val askedAt: Long = 0L,
    val answeredAt: Long? = null,
    val updatedAt: Long = 0L,
)

data class QaSubmitQuestionRequest(
    val requestId: String,
    val title: String,
    val description: String? = null,
)

data class QaPostCommentRequest(
    val requestId: String,
    val content: String,
    val rootCommentId: String? = null,
    val replyToCommentId: String? = null,
)

sealed class QaRenderedBlock {
    abstract val sort: Int
    abstract val endWrap: Int

    data class Text(
        override val sort: Int,
        val content: String,
        val color: String? = null,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val action: PmActionBinding? = null,
        val unsupportedAction: Boolean = false,
        override val endWrap: Int = 0,
    ) : QaRenderedBlock()

    data class Image(
        override val sort: Int,
        val fileId: String,
        val url: String,
        val alt: String = "",
        override val endWrap: Int = 1,
    ) : QaRenderedBlock()
}

sealed class QaPostCommentOutcome {
    data class TopLevel(val comment: QaCommentDto) : QaPostCommentOutcome()
    data class Reply(val reply: QaReplyDto) : QaPostCommentOutcome()
}

class QaApiException(
    val code: Int,
    override val message: String,
) : Exception(message) {
    val isNotFound: Boolean get() = code == 404
    val isUnauthorized: Boolean get() = code == 401
    val isAccountChanged: Boolean get() = code == 409
}
