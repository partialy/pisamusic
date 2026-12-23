package cn.partialy.pm.announcement

import cn.partialy.pm.pmdoc.PmDoc
import cn.partialy.pm.pmdoc.PmDocBlock
import cn.partialy.pm.pmdoc.PmDocInline
import cn.partialy.pm.pmdoc.PmDocLinkTarget
import cn.partialy.pm.pmdoc.PmDocParser
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnouncementContentParserTest {

    private val gson = Gson()

    @Test
    fun parsesPmDocV1AndSilentlySkipsUnknownFutureBlocks() {
        val raw = """
            {
              "schemaVersion": 1,
              "blocks": [
                {
                  "type": "paragraph",
                  "inlines": [
                    { "type": "text", "text": "版本更新：", "bold": true, "tone": "brand" },
                    {
                      "type": "link",
                      "text": "立即查看",
                      "tone": "emerald",
                      "target": {
                        "kind": "action",
                        "binding": { "default": "pm://action/open_page?page=discover" }
                      }
                    }
                  ]
                },
                { "type": "image", "fileId": "img-1", "alt": "预览图", "url": "https://cdn.partialy.test/a.png" },
                { "type": "future_song_card", "songId": "wy-123" }
              ]
            }
        """.trimIndent()

        val doc = gson.fromJson(raw, PmDoc::class.java)
        assertEquals(1, doc.schemaVersion)
        assertEquals(2, doc.blocks.size)
        val para = doc.blocks[0] as PmDocBlock.Paragraph
        assertEquals(2, para.inlines.size)
        val link = para.inlines[1] as PmDocInline.Link
        assertTrue(link.target is PmDocLinkTarget.Action)
        val img = doc.blocks[1] as PmDocBlock.Image
        assertEquals("img-1", img.fileId)
        assertEquals("https://cdn.partialy.test/a.png", img.url)
        assertEquals("版本更新：立即查看 预览图", announcementPreview(doc))
    }

    @Test
    fun dropsUnsafeHttpUrlsAndInvalidTones() {
        val raw = """
            {
              "schemaVersion": 1,
              "blocks": [
                {
                  "type": "paragraph",
                  "inlines": [
                    { "type": "text", "text": "正文", "tone": "#ff0000" },
                    { "type": "link", "text": "坏链", "target": { "kind": "external", "url": "http://example.com" } }
                  ]
                },
                { "type": "image", "fileId": "img-2", "alt": "", "url": "http://insecure.test/a.png" }
              ]
            }
        """.trimIndent()

        val doc = PmDocParser.parse(JsonParser.parseString(raw))
        val para = doc.blocks[0] as PmDocBlock.Paragraph
        assertEquals(1, para.inlines.size)
        assertNull((para.inlines[0] as PmDocInline.Text).tone)
        val img = doc.blocks[1] as PmDocBlock.Image
        assertNull(img.url)
    }

    @Test
    fun hidesImageFileNamesInPreviewWhileKeepingRealCaptions() {
        val raw = """
            {
              "schemaVersion": 1,
              "blocks": [
                { "type": "image", "fileId": "img-1", "alt": "pindao.webp" },
                { "type": "image", "fileId": "img-2", "alt": "兑换流程" }
              ]
            }
        """.trimIndent()
        val doc = gson.fromJson(raw, PmDoc::class.java)
        assertEquals("", (doc.blocks[0] as PmDocBlock.Image).alt)
        assertEquals("兑换流程", (doc.blocks[1] as PmDocBlock.Image).alt)
        assertEquals("兑换流程", announcementPreview(doc))

        val onlyFile = gson.fromJson(
            """{"schemaVersion":1,"blocks":[{"type":"image","fileId":"img-3","alt":"exec-322a692e_270x270.png"}]}""",
            PmDoc::class.java,
        )
        assertEquals("【图片】", announcementPreview(onlyFile))
    }

    @Test
    fun parsesValidAnnouncementActionsOnlyForAndroid() {
        val valid = parseAnnouncementAction(JsonParser.parseString("""{"default":"pm://action/open_page?page=discover"}"""))
        assertNotNull(valid)
        val desktopOnly = parseAnnouncementAction(JsonParser.parseString("""{"default":"pm://action/open_page?page=shortcut_settings"}"""))
        assertNull(desktopOnly)
    }
}
