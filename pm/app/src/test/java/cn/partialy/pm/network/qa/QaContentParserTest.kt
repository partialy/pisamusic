package cn.partialy.pm.network.qa

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QaContentParserTest {

    @Test
    fun `normalizeBlocks sorts by sort ascending, clamps end_wrap to zero through three, and preserves inline action`() {
        val sampleImgUrl = listOf("https:", "", "img.local", "redeem.png").joinToString("/")
        val actionJson = JsonParser.parseString("""{"default":"pm://action/open_page?page=redemption"}""")
        val blocks = QaContentParser.normalizeBlocks(
            listOf(
                QaBlockRawDto(sort = 3, type = "text", content = " 即可到账。", endWrap = 9),
                QaBlockRawDto(
                    sort = 2,
                    type = "text",
                    content = "兑换码中心",
                    color = "primary",
                    bold = true,
                    action = actionJson,
                    endWrap = 0,
                ),
                QaBlockRawDto(sort = 1, type = "text", content = "前往 ", endWrap = -3),
                QaBlockRawDto(
                    sort = 4,
                    type = "image",
                    fileId = "img-1",
                    content = sampleImgUrl,
                    alt = "兑换步骤",
                    endWrap = null,
                ),
            ),
        )

        assertEquals(4, blocks.size)
        assertEquals(listOf(1, 2, 3, 4), blocks.map { it.sort })

        val first = blocks[0] as QaRenderedBlock.Text
        assertEquals(0, first.endWrap)
        assertNull(first.action)

        val second = blocks[1] as QaRenderedBlock.Text
        assertEquals(0, second.endWrap)
        assertNotNull(second.action)
        assertTrue(QaContentParser.shouldUnderlineAction(second.action))
        assertTrue(QaContentParser.isSheetOverlayAction(second.action))

        val third = blocks[2] as QaRenderedBlock.Text
        assertEquals(3, third.endWrap)

        val fourth = blocks[3] as QaRenderedBlock.Image
        assertEquals(1, fourth.endWrap)
        assertEquals(sampleImgUrl, fourth.url)
    }

    @Test
    fun `normalizeBlocks degrades unsupported android action to plain highlighted text`() {
        val desktopOnly = JsonParser.parseString("""{"default":"pm://action/open_setting?section=lyric&item=desktop_lyric"}""")
        val copyAction = JsonParser.parseString("""{"default":"pm://action/copy_text?text=PM-HELP"}""")

        val blocks = QaContentParser.normalizeBlocks(
            listOf(
                QaBlockRawDto(sort = 1, type = "text", content = "桌面库", color = "warning", action = desktopOnly),
                QaBlockRawDto(sort = 2, type = "text", content = "PM-HELP", color = "warning", action = copyAction),
            ),
        )

        val b0 = blocks[0] as QaRenderedBlock.Text
        assertNull(b0.action)
        assertTrue(b0.unsupportedAction)

        val b1 = blocks[1] as QaRenderedBlock.Text
        assertNotNull(b1.action)
        assertFalse(b1.unsupportedAction)
        assertTrue(QaContentParser.isCopyAction(b1.action))
        assertFalse(QaContentParser.shouldUnderlineAction(b1.action))
    }

    @Test
    fun `normalizeBlocks falls back to plain answer when content is empty`() {
        val blocks = QaContentParser.normalizeBlocks(emptyList(), "  纯文本兜底  ")
        assertEquals(1, blocks.size)
        val text = blocks[0] as QaRenderedBlock.Text
        assertEquals("纯文本兜底", text.content)
        assertEquals(0, text.endWrap)
    }

    @Test
    fun `normalizePostCommentResponse handles flat top-level and reply payloads`() {
        val topJson = JsonParser.parseString(
            """{"id":"c1","faqId":"qa-1","rootCommentId":null,"authorNickname":"海风","content":"主楼","createdAt":1000}""",
        )
        val topOutcome = QaContentParser.normalizePostCommentResponse(topJson)
        assertTrue(topOutcome is QaPostCommentOutcome.TopLevel)
        assertEquals("海风", (topOutcome as QaPostCommentOutcome.TopLevel).comment.displayAuthorName)

        val replyJson = JsonParser.parseString(
            """{"id":"r1","faqId":"qa-1","rootCommentId":"c1","replyToCommentId":"c1","replyToNickname":"海风","authorNickname":"官方","isOfficial":true,"content":"收到","createdAt":2000}""",
        )
        val replyOutcome = QaContentParser.normalizePostCommentResponse(replyJson)
        assertTrue(replyOutcome is QaPostCommentOutcome.Reply)
        val reply = (replyOutcome as QaPostCommentOutcome.Reply).reply
        assertEquals("官方", reply.authorName)
        assertEquals("海风", reply.replyToName)
        assertTrue(reply.isOfficial)

        val emptyObj = JsonObject()
        assertTrue(QaContentParser.normalizePostCommentResponse(emptyObj) is QaPostCommentOutcome.TopLevel)
    }

    @Test
    fun `requestId tracker reuses id for identical payload and resets on change or clear`() {
        var seq = 0
        val tracker = QaRequestIdTracker("cmt") { "req-${++seq}" }

        val first = tracker.acquire("qa-1||hello")
        val retry = tracker.acquire("qa-1||hello")
        assertEquals("req-1", first)
        assertEquals(first, retry)

        val edited = tracker.acquire("qa-1||hello!")
        assertEquals("req-2", edited)

        tracker.clear()
        val afterClear = tracker.acquire("qa-1||hello!")
        assertEquals("req-3", afterClear)
    }
}
