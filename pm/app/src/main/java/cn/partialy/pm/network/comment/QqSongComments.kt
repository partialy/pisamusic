package cn.partialy.pm.network.comment

import com.google.gson.JsonObject

private val sequenceNumber = Regex("[0-9]{1,32}")

internal fun mapQqCommentPage(data: JsonObject, cursor: String?, isReply: Boolean = false): CommentPage {
    check(data.get("comments")?.isJsonArray == true) { "QQ 评论响应格式无效" }
    val rows = data.objects("comments")
    val comments = rows.mapNotNull { mapQqComment(it, isReply) }.distinctBy { it.id }
    val nextCursor = rows.lastOrNull()?.string("seq_no")?.takeIf(sequenceNumber::matches)
    val hasMore = comments.isNotEmpty() && data.string("has_more") in setOf("1", "true") &&
        nextCursor != null && nextCursor != cursor
    val total = data.number(if (isReply) "total" else "total_cm_num")
    return CommentPage(comments, total, hasMore, nextCursor.takeIf { hasMore })
}

private fun commentId(value: String): String? = value.takeIf {
    it.length in 1..256 && it.none { char -> char.isWhitespace() || char.isISOControl() }
}
private fun timestamp(seconds: Long): String = seconds.takeIf { it in 1..9_999_999_999L }?.let { (it * 1000).toString() }.orEmpty()
private fun avatar(value: String): String = when {
    value.startsWith("//") -> "https:$value"
    value.startsWith("https://", true) || value.startsWith("http://", true) -> value
    else -> ""
}

private fun mapQqComment(row: JsonObject, isReply: Boolean): SongComment? {
    val id = commentId(row.string("cmid")) ?: return null
    val replies = if (isReply) null else listOfNotNull(row.objects("sub_comments").firstNotNullOfOrNull(::mapQqPreview))
    val target = if (isReply) row.objects("replied_comments").firstOrNull() else null
    return SongComment(
        id = id,
        author = row.string("nick"),
        avatar = avatar(row.string("avatar")),
        content = row.string("content"),
        time = timestamp(row.number("pub_time")),
        likes = row.number("praise_num"),
        replyCount = maxOf(row.number("reply_cnt"), replies.orEmpty().size.toLong()),
        specialId = "",
        replyTo = target?.string("Nick")?.takeIf { it.isNotBlank() },
        authorId = commentId(row.string("encrypt_uin")),
        replyToAuthorId = target?.string("EncryptUin")?.let(::commentId),
        replyToCommentId = target?.string("CmId")?.let(::commentId),
        inlineReplies = replies,
    )
}

private fun mapQqPreview(row: JsonObject): SongComment? {
    val id = commentId(row.string("CmId")) ?: return null
    val target = row.obj("ParentComment")
    return SongComment(
        id = id,
        author = row.string("Nick"),
        avatar = avatar(row.string("Avatar")),
        content = row.string("Content"),
        time = timestamp(row.number("PubTime")),
        likes = row.number("PraiseNum"),
        replyCount = 0,
        specialId = "",
        replyTo = target?.string("Nick")?.takeIf { it.isNotBlank() },
        authorId = commentId(row.string("EncryptUin")),
        replyToAuthorId = target?.string("EncryptUin")?.let(::commentId),
        replyToCommentId = target?.string("CmId")?.let(::commentId),
    )
}
