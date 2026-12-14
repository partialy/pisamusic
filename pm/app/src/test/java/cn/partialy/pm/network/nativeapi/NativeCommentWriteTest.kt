package cn.partialy.pm.network.nativeapi

import cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile
import com.google.gson.JsonParser
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class NativeCommentWriteTest {
    private val kg = "userid=123; token=fixture; dfid=fixture-device; mid=987"
    private val target = NativeCommentTarget("1234", "4567", "测试歌曲", "88", "99")
    @Test fun kgSendSignsExactBody() {
        val profile = KgProtocolProfile.KG
        val req = NativeCommentRequests.kg(profile, kg, target, CommentWriteAction.SEND, "测试", 100L)
        val out = Buffer()
        req.body!!.writeTo(out)
        val body = out.readUtf8()
        assertEquals("gateway.kugou.com", req.url.host)
        assertEquals("commentsv3/add", req.url.queryParameter("r"))
        assertEquals("4567", req.url.queryParameter("childrenid"))
        assertEquals(NativeMusicCrypto.md5(profile.appid + profile.androidSalt + profile.clientver + "100987" + body),
            req.url.queryParameter("key"))
        assertEquals("1234", JsonParser.parseString(body).asJsonObject.getAsJsonObject("data").get("album_audio_id").asString)
    }
    @Test fun liteReplyAndDeleteUseRealRootAndTarget() {
        val cookie = kg + "; KUGOU_API_PLATFORM=lite"
        val req = NativeCommentRequests.kg(KgProtocolProfile.KL, cookie, target, CommentWriteAction.REPLY, "回复", 100L)
        assertEquals("3116", req.url.queryParameter("appid"))
        assertEquals("88", req.url.queryParameter("tid"))
        assertEquals("99", req.url.queryParameter("pid"))
        assertEquals("0", req.url.queryParameter("is_t"))
        val del = NativeCommentRequests.kg(KgProtocolProfile.KL, cookie, target, CommentWriteAction.DELETE, null, 100L)
        assertEquals("GET", del.method)
        assertEquals("88", del.url.queryParameter("tid"))
        assertEquals("99", del.url.queryParameter("cid"))
        assertTrue(runCatching { NativeCommentRequests.kg(KgProtocolProfile.KG, cookie, target, CommentWriteAction.DELETE, null, 100L) }.isFailure)
    }
    @Test fun wyAndQqUsePersonalCredentialsAndDirectHosts() {
        val wy = NativeCommentRequests.wy("MUSIC_U=fixture; __csrf=fixture",target,CommentWriteAction.DELETE,null)
        assertEquals("/weapi/resource/comments/delete",wy.url.encodedPath)
        val qq = NativeCommentRequests.qq("musicid=123; musickey=fixture",target,CommentWriteAction.REPLY,"回复")
        assertEquals("u.y.qq.com",qq.url.host)
        val buffer = Buffer(); qq.body!!.writeTo(buffer)
        val json = JsonParser.parseString(buffer.readUtf8()).asJsonObject
        assertEquals("123",json.getAsJsonObject("comm").get("uin").asString)
        val req = json.getAsJsonObject("req_0")
        assertEquals("AddComment",req.get("method").asString)
        assertEquals("99",req.getAsJsonObject("param").get("RepliedCmId").asString)
    }
    @Test fun neverTreatMissingBusinessCodeOrIdAsSuccess() {
        fun parse(source:String, action:CommentWriteAction, raw:String) =
            NativeCommentRequests.parse(source,action,JsonParser.parseString(raw).asJsonObject).status
        assertEquals("UNKNOWN_OUTCOME",parse("qq",CommentWriteAction.DELETE,"""{"code":0,"req_0":{"code":0,"data":{}}}"""))
        assertEquals("UNKNOWN_OUTCOME",parse("wy",CommentWriteAction.SEND,"""{"code":200}"""))
        assertEquals("SUCCESS",parse("kg",CommentWriteAction.DELETE,"""{"status":1,"error_code":0}"""))
        assertEquals("VERIFICATION_REQUIRED",parse("qq",CommentWriteAction.SEND,"""{"code":0,"req_0":{"code":0,"data":{"VerifyUrl":"https://y.qq.com/"}}}"""))
    }

    @Test fun allSourcesSupportOnlySendReplyDelete() {
        assertEquals(setOf("SEND", "REPLY", "DELETE"), CommentWriteAction.entries.map { it.name }.toSet())
        val root = target.copy(rootId = "88", commentId = "88")
        for (profile in listOf(KgProtocolProfile.KG, KgProtocolProfile.KL)) {
            val cookie = "userid=123; token=fixture; kg_dfid=device123; kg_mid=987" +
                if (profile.isLite) "; KUGOU_API_PLATFORM=lite" else ""
            val send = NativeCommentRequests.kg(profile, cookie, root, CommentWriteAction.SEND, "测试", 100L)
            assertEquals("987", send.url.queryParameter("mid"))
            assertEquals("device123", send.url.queryParameter("dfid"))
            val reply = NativeCommentRequests.kg(profile, cookie, root, CommentWriteAction.REPLY, "回复", 100L)
            assertEquals("0", reply.url.queryParameter("pid"))
            assertEquals("1", reply.url.queryParameter("is_t"))
            val del = NativeCommentRequests.kg(profile, cookie, root, CommentWriteAction.DELETE, null, 100L)
            assertNull(del.url.queryParameter("tid"))
            assertTrue(runCatching { NativeCommentRequests.kg(profile, cookie + "; mid=other", root, CommentWriteAction.DELETE, null, 100L) }.isFailure)
        }
        for ((action, path) in listOf(CommentWriteAction.SEND to "add", CommentWriteAction.REPLY to "reply", CommentWriteAction.DELETE to "delete")) {
            val wy = NativeCommentRequests.wy("MUSIC_U=fixture; __csrf=fixture", root, action, "测试")
            assertEquals("/weapi/resource/comments/$path", wy.url.encodedPath)
            assertEquals("POST", wy.method)
            val qq = NativeCommentRequests.qq("musicid=123; musickey=fixture", root, action, "测试")
            val buf = Buffer(); qq.body!!.writeTo(buf)
            val req = JsonParser.parseString(buf.readUtf8()).asJsonObject.getAsJsonObject("req_0")
            val param = req.getAsJsonObject("param")
            assertEquals(if (action == CommentWriteAction.DELETE) "DelComment" else "AddComment", req.get("method").asString)
            if (action == CommentWriteAction.REPLY) assertEquals("88", param.get("RepliedCmId").asString)
            if (action == CommentWriteAction.DELETE) assertEquals("88", param.get("CommentId").asString)
            if (action == CommentWriteAction.SEND) assertFalse(param.has("RepliedCmId"))
        }
    }

    @Test fun ambiguousBusinessResultsNeverBecomeFailuresSafeToRetry() {
        fun result(source:String, raw:String) = NativeCommentRequests.parse(source,CommentWriteAction.DELETE,JsonParser.parseString(raw).asJsonObject).status
        assertEquals("UNKNOWN_OUTCOME",result("kg","""{"error_code":0}"""))
        assertEquals("UNKNOWN_OUTCOME",result("qq","""{"code":null}"""))
        assertEquals("UNKNOWN_OUTCOME",result("qq","""{"code":0,"req_0":{"code":null}}"""))
    }
}
