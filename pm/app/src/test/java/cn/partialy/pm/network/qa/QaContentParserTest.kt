package cn.partialy.pm.network.qa

import cn.partialy.pm.pmdoc.PmDoc
import cn.partialy.pm.pmdoc.PmDocBlock
import cn.partialy.pm.pmdoc.PmDocInline
import cn.partialy.pm.pmdoc.PmDocLinkTarget
import cn.partialy.pm.pmdoc.PmDocParser
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QaContentParserTest {

    private val gson = Gson()

    @Test
    fun resolvesPmDocContentAndFallsBackToAnswerPlainText() {
        val raw = """
            {
              "schemaVersion": 1,
              "blocks": [
                {
                  "type": "paragraph",
                  "inlines": [
                    { "type": "text", "text": "前往 " },
                    {
                      "type": "link",
                      "text": "兑换码中心",
                      "tone": "brand",
                      "bold": true,
                      "target": { "kind": "action", "binding": { "default": "pm://action/open_page?page=redemption" } }
                    }
                  ]
                },
                { "type": "image", "fileId": "img-1", "alt": "截图", "url": "https://img.partialy.test/1.png" }
              ]
            }
        """.trimIndent()
        val parsed = gson.fromJson(raw, PmDoc::class.java)
        val resolved = QaContentParser.resolveContentDoc(parsed, "兜底")
        assertEquals(2, resolved.blocks.size)
        val para = resolved.blocks[0] as PmDocBlock.Paragraph
        val link = para.inlines[1] as PmDocInline.Link
        val binding = (link.target as PmDocLinkTarget.Action).binding
        assertTrue(PmDocParser.shouldUnderlineAction(binding))
        assertFalse(PmDocParser.isCopyAction(binding))

        val fallback = QaContentParser.resolveContentDoc(null, "  纯文本兜底  ")
        assertEquals("纯文本兜底", PmDocParser.extractPlainText(fallback))
    }

    @Test
    fun normalizesTopLevelAndReplyCommentResponses() {
        val topJson = JsonParser.parseString(
            """{"id":"c1","faqId":"f1","authorNickname":"测试者","content":"主楼","createdAt":100}""",
        )
        val top = QaContentParser.normalizePostCommentResponse(topJson)
        assertTrue(top is QaPostCommentOutcome.TopLevel)
        assertEquals("测试者", (top as QaPostCommentOutcome.TopLevel).comment.displayAuthorName)

        val replyJson = JsonParser.parseString(
            """{"id":"r1","rootCommentId":"c1","replyToCommentId":"c1","replyToNickname":"测试者","authorNickname":"回复者","content":"楼中楼","createdAt":200}""",
        )
        val reply = QaContentParser.normalizePostCommentResponse(replyJson)
        assertTrue(reply is QaPostCommentOutcome.Reply)
        assertEquals("回复者", (reply as QaPostCommentOutcome.Reply).reply.displayAuthorName)
    }
}
