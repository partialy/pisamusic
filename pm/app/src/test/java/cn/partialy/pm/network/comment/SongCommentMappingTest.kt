package cn.partialy.pm.network.comment

import cn.partialy.pm.ui.comment.CommentTextFormatter
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongCommentMappingTest {
    @Test fun wyUsesIdsForRepliesAndOwnerBadgeAfterRename() {
        val parent = comment("""{"commentId":100,"user":{"userId":101,"nickname":"新昵称"}}""", kg = false, main = true)
        val reply = comment("""{"commentId":102,"user":{"userId":103,"nickname":"新昵称"},"content":"同意",
            "beReplied":[{"beRepliedCommentId":100,"user":{"userId":101,"nickname":"旧昵称"}}]}""", kg = false)
        assertFalse(reply.isByThreadOwner(parent))
        assertTrue(reply.isReplyToThreadOwner(parent))
        assertNull(CommentTextFormatter.parseReplyContent(reply.content, reply.isReplyToThreadOwner(parent), reply.replyTo).replyTo)
        assertTrue(reply.copy(authorId = "101", author = "旧昵称").isByThreadOwner(parent))
        assertTrue(reply.copy(replyToAuthorId = null).isReplyToThreadOwner(parent))
        val other = reply.copy(replyToCommentId = "999", replyToAuthorId = "103", replyTo = "新昵称")
        assertFalse(other.isReplyToThreadOwner(parent))
        assertEquals("新昵称", CommentTextFormatter.parseReplyContent(other.content, other.isReplyToThreadOwner(parent), other.replyTo).replyTo)
    }

    @Test fun kgUsesRootThreadAndImmediateReplyTargetRatherThanText() {
        val parent = comment("""{"id":100,"user_id":101,"user_name":"新昵称"}""", kg = true, main = true)
        val direct = comment("""{"id":102,"tid":100,"pid":0,"puser_id":"101","user_id":103,"content":"同意//@旧昵称:原评论"}""", kg = true)
        val nested = comment("""{"id":104,"tid":100,"pid":102,"puser_id":"103","user_id":101,"content":"谢谢//@新昵称:另一条回复"}""", kg = true)
        assertTrue(direct.copy(replyToAuthorId = null).isReplyToThreadOwner(parent))
        assertNull(CommentTextFormatter.parseReplyContent(direct.content, direct.isReplyToThreadOwner(parent), null).replyTo)
        assertEquals("同意", CommentTextFormatter.parseReplyContent(direct.content, true, null).body)
        assertTrue(nested.isByThreadOwner(parent))
        assertFalse(nested.isReplyToThreadOwner(parent))
        assertEquals("新昵称", CommentTextFormatter.parseReplyContent(nested.content, false, null).replyTo)
    }

    @Test fun qqUsesTotalCommentCountAndExactSequenceWithEmbeddedReplies() {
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
        val reply = parent.inlineReplies!!.single()
        assertEquals("", reply.time)
        assertTrue(reply.isReplyToThreadOwner(parent))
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

    private fun comment(raw: String, kg: Boolean, main: Boolean = false): SongComment =
        requireNotNull(mapKgWyComment(JsonParser.parseString(raw).asJsonObject, kg, main))
}
