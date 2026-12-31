package cn.partialy.pm.network.comment

import cn.partialy.pm.network.nativeapi.wyCommentListParams
import cn.partialy.pm.ui.comment.CommentTextFormatter
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongCommentMappingTest {
    @Test fun wyRootCommentsUseDifferentCursorsForEachSort() {
        val recommended = wyCommentListParams("100", CommentSort.RECOMMEND.upstream, 2, 20, null)
        assertEquals(99, recommended.getValue("sortType"))
        assertEquals(20L, recommended.getValue("cursor"))

        val hot = wyCommentListParams("100", CommentSort.HOT.upstream, 3, 20, null)
        assertEquals(2, hot.getValue("sortType"))
        assertEquals("normalHot#40", hot.getValue("cursor"))

        val latest = wyCommentListParams("100", CommentSort.LATEST.upstream, 2, 20, "1704087653000")
        assertEquals(3, latest.getValue("sortType"))
        assertEquals("1704087653000", latest.getValue("cursor"))
        assertEquals("0", wyCommentListParams("100", CommentSort.LATEST.upstream, 1, 20, null).getValue("cursor"))
    }

    @Test fun wyLatestFallsBackToLastCommentTimeAndStopsOnRepeatedCursor() {
        val data = JsonParser.parseString("""{"hasMore":true,"totalCount":40,"comments":[
            {"commentId":101,"time":1704087654000},{"commentId":102,"time":1704087653000}
        ]}""").asJsonObject
        val page = mapWyCommentPage(data, CommentSort.LATEST, null, isReply = false)
        assertTrue(page.hasMore)
        assertEquals("1704087653000", page.cursor)
        assertFalse(mapWyCommentPage(data, CommentSort.LATEST, page.cursor, isReply = false).hasMore)

        data.addProperty("cursor", "1704087652000")
        assertEquals("1704087652000", mapWyCommentPage(data, CommentSort.LATEST, page.cursor, isReply = false).cursor)
        val hot = mapWyCommentPage(data, CommentSort.HOT, null, isReply = false)
        assertTrue(hot.hasMore)
        assertNull(hot.cursor)
    }

    @Test fun replyRankingIncludesLaterPagesAndKeepsTiesInLoadingOrder() {
        val first = comment("""{"commentId":100,"likedCount":8}""", kg = false)
        val second = comment("""{"commentId":101,"likedCount":2}""", kg = false)
        val tied = comment("""{"commentId":102,"likedCount":8}""", kg = false)
        val highest = comment("""{"commentId":103,"likedCount":15}""", kg = false)

        val sorted = CommentTextFormatter.sortRepliesByLikes(listOf(first, second, tied, highest))
        assertEquals(listOf("103", "100", "102", "101"), sorted.map { it.id })
    }

    @Test fun wyUsesIdsForRepliesAndOwnerBadgeAfterRename() {
        val parent = comment("""{"commentId":100,"user":{"userId":101,"nickname":"新昵称"}}""", kg = false, main = true)
        val reply = comment("""{"commentId":102,"user":{"userId":103,"nickname":"新昵称"},"content":"同意",
            "beReplied":[{"beRepliedCommentId":100,"user":{"userId":101,"nickname":"旧昵称"}}]}""", kg = false)
        assertFalse(reply.isByThreadOwner(parent))
        assertTrue(reply.isReplyToThreadOwner(parent))
        assertNull(CommentTextFormatter.parseReplyContent(reply.content, reply.isReplyToThreadOwner(parent), reply.replyTo).replyTo)
        assertTrue(reply.copy(authorId = "101", author = "旧昵称").isByThreadOwner(parent))
        assertTrue(reply.copy(replyToAuthorId = null).isReplyToThreadOwner(parent))
        val other = reply.copy(id = "104", authorId = "106", replyToCommentId = "999", replyToAuthorId = "103", replyTo = "旧昵称")
        assertFalse(other.isReplyToThreadOwner(parent))
        assertEquals("新昵称", CommentTextFormatter.resolveReplyNames(listOf(reply, other))[other.id])
        assertEquals("旧昵称", CommentTextFormatter.resolveReplyNames(listOf(other))[other.id])
    }

    @Test fun kgUsesRootThreadAndImmediateReplyTargetRatherThanText() {
        val parent = comment("""{"id":100,"user_id":101,"user_name":"新昵称"}""", kg = true, main = true)
        val direct = comment("""{"id":102,"tid":100,"pid":0,"puser_id":"101","user_id":103,"user_name":"新昵称","content":"同意//@旧楼主:原评论"}""", kg = true)
        val nested = comment("""{"id":104,"tid":100,"pid":102,"puser_id":"103","user_id":101,"content":"谢谢//@旧昵称:另一条回复"}""", kg = true)
        assertTrue(direct.copy(replyToAuthorId = null).isReplyToThreadOwner(parent))
        assertNull(CommentTextFormatter.parseReplyContent(direct.content, direct.isReplyToThreadOwner(parent), null).replyTo)
        assertEquals("同意", CommentTextFormatter.parseReplyContent(direct.content, true, null).body)
        assertTrue(nested.isByThreadOwner(parent))
        assertFalse(nested.isReplyToThreadOwner(parent))
        val names = CommentTextFormatter.resolveReplyNames(listOf(nested, direct))
        val parsed = CommentTextFormatter.parseReplyContent(nested.content, false, names[nested.id])
        assertEquals("新昵称", parsed.replyTo)
        assertEquals("谢谢", parsed.body)
        assertEquals("该用户", CommentTextFormatter.parseReplyContent(nested.content, false, null).replyTo)
        assertEquals("该用户", CommentTextFormatter.parseReplyContent("谢谢", false, null, hasReplyTarget = true).replyTo)
        val byComment = nested.copy(replyToAuthorId = null)
        assertEquals("新昵称", CommentTextFormatter.resolveReplyNames(listOf(direct, byComment))[nested.id])
        val conflicting = nested.copy(replyToAuthorId = "105")
        assertNull(CommentTextFormatter.resolveReplyNames(listOf(direct, conflicting))[nested.id])
    }

    @Test fun qqUsesTotalCommentCountAndExactSequence() {
        val raw = JsonParser.parseString("""{"has_more":1,"total":5,"total_cm_num":40,"comments":[
            {"cmid":"1!root*","encrypt_uin":"owner-key","seq_no":"1704087653449784065","pub_time":1704087653,"reply_cnt":23,
             "sub_comments":[{"CmId":"1!reply*","EncryptUin":"reply-key","Content":"回复正文","PubTime":0,
              "ParentComment":{"CmId":"1!root*","Nick":"旧昵称"}},{"CmId":"1!extra*"}]}]}""").asJsonObject
        val page = mapQqCommentPage(raw, null)
        assertEquals(40L, page.total)
        assertEquals("1704087653449784065", page.cursor)
        assertTrue(page.hasMore)
        assertFalse(mapQqCommentPage(raw, page.cursor).hasMore)
        val parent = page.items.single()
        assertEquals("1704087653000", parent.time)
        assertEquals(23L, parent.replyCount)
    }

    @Test fun qqThreadUsesReturnedHasMoreAndReplyTargetEvenWhenCountsDiffer() {
        val raw = JsonParser.parseString("""{"has_more":1,"total":96,"total_cm_num":0,"comments":[
            {"cmid":"1!reply*","seq_no":"1704087653449784065","encrypt_uin":"owner-key",
             "replied_comments":[{"CmId":"1!other*","Nick":"他人","EncryptUin":"other-key"}]}]}""").asJsonObject
        val page = mapQqCommentPage(raw, null, isReply = true)
        assertEquals(96L, page.total)
        assertTrue(page.hasMore)
        assertEquals("1704087653449784065", page.cursor)
        val reply = page.items.single()
        assertEquals("1!other*", reply.replyToCommentId)
        assertEquals("other-key", reply.replyToAuthorId)
        assertEquals("他人", reply.replyTo)
        raw.addProperty("has_more", 0)
        val last = mapQqCommentPage(raw, "1704087653449784064", isReply = true)
        assertFalse(last.hasMore)
        assertNull(last.cursor)
    }

    @Test fun qqUsesParentCommentIdentityWhenRepliedCommentsIsMissing() {
        val raw = JsonParser.parseString("""{"CommentList":{"Comments":[
            {"CmId":"1!target*","EncryptUin":"target-key","Nick":"新昵称"},
            {"CmId":"1!reply*","Content":"收到","ParentComment":{"CmId":"1!target*","EncryptUin":"target-key","Nick":"旧昵称"}}
        ]}}""").asJsonObject
        val replies = mapQqNativeCommentPage(raw, null, isReply = true).items
        val reply = replies.last()
        assertEquals("target-key", reply.replyToAuthorId)
        assertEquals("1!target*", reply.replyToCommentId)
        assertEquals("新昵称", CommentTextFormatter.resolveReplyNames(replies)[reply.id])
    }

    private fun comment(raw: String, kg: Boolean, main: Boolean = false): SongComment =
        requireNotNull(mapKgWyComment(JsonParser.parseString(raw).asJsonObject, kg, main))
}
