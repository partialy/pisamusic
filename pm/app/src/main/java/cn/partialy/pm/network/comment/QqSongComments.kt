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
    val target = if (isReply) row.objects("replied_comments").firstOrNull() else null
    return SongComment(
        id = id,
        author = row.string("nick"),
        avatar = avatar(row.string("avatar")),
        content = row.string("content"),
        time = timestamp(row.number("pub_time")),
        likes = row.number("praise_num"),
        replyCount = if (isReply) 0 else row.number("reply_cnt"),
        specialId = "",
        replyTo = target?.string("Nick")?.takeIf { it.isNotBlank() },
        authorId = commentId(row.string("encrypt_uin")),
        replyToAuthorId = target?.string("EncryptUin")?.let(::commentId),
        replyToCommentId = target?.string("CmId")?.let(::commentId),
    )
}

internal fun mapQqNativeCommentPage(data: JsonObject, cursor: String?, isReply: Boolean = false, authenticated: Boolean = false): CommentPage {
    val listObj = data.obj("CommentList") ?: throw IllegalStateException("QQ 评论响应格式无效")
    check(listObj.get("Comments")?.isJsonArray == true) { "QQ 评论响应格式无效" }
    val rows = listObj.objects("Comments")
    val comments = rows.mapNotNull { mapQqNativeComment(it, isReply, authenticated) }.distinctBy { it.id }
    val nextCursor = rows.lastOrNull()?.string("SeqNo")?.takeIf(sequenceNumber::matches)
    val hasMore = comments.isNotEmpty() && listObj.string("HasMore") in setOf("1", "true") &&
        nextCursor != null && nextCursor != cursor
    val total = if (isReply) listObj.number("Total") else data.number("TotalCmNum")
    return CommentPage(comments, total, hasMore, nextCursor.takeIf { hasMore })
}

private fun mapQqNativeComment(row: JsonObject, isReply: Boolean, authenticated: Boolean): SongComment? {
    val id = commentId(row.string("CmId")) ?: return null
    val target = if (isReply) row.objects("RepliedComments").firstOrNull() else null
    return SongComment(
        id = id,
        author = row.string("Nick"),
        avatar = avatar(row.string("Avatar")),
        content = row.string("Content"),
        time = timestamp(row.number("PubTime")),
        likes = row.number("PraiseNum"),
        replyCount = if (isReply) 0 else row.number("ReplyCnt"),
        specialId = "",
        replyTo = target?.string("Nick")?.takeIf { it.isNotBlank() },
        authorId = commentId(row.string("EncryptUin")),
        ownedByMe = if (authenticated) row.bool("IsSelf") else null,
        likedByMe = if (authenticated) row.bool("IsPraised") else null,
        replyToAuthorId = target?.string("EncryptUin")?.let(::commentId),
        replyToCommentId = target?.string("CmId")?.let(::commentId),
    )
}
