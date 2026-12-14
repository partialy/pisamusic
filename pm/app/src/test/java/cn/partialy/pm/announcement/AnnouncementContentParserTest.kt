package cn.partialy.pm.announcement

import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.action.PmActionProtocol
import cn.partialy.pm.model.AnnouncementItem
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class AnnouncementContentParserTest {
    private val gson = Gson()

    @Test fun structuredContentAndRoundTrip() {
        val json = """
          {"schemaVersion":2,"blocks":[
            {"type":"text","text":"欢迎","bold":true,"italic":true,"color":"#12345680"},
            {"type":"highlight","text":"网页","color":"primary","actionLabel":"打开","action":{"default":"pm://action/open_url?mode=header&url=https%3A%2F%2Fexample.com"}},
            {"type":"image","fileId":"img_1","alt":"Logo","url":"https://example.com/logo.png"},
            {"type":"highlight","text":"复制","color":"info","action":{"default":"pm://action/copy_text?text=987654321"}}
          ]}
        """
        val content=gson.fromJson(json,AnnouncementContent::class.java)
        assertEquals(2,content.schemaVersion)
        assertEquals(4,content.blocks.size)
        assertEquals(AnnouncementBlock.Text("欢迎",true,"#12345680",true),content.blocks[0])
        val web=content.blocks[1] as AnnouncementBlock.Highlight
        assertEquals("打开",web.actionLabel)
        assertEquals("open_url",announcementOperation(web.action))
        assertEquals("https://example.com",PmActionProtocol.parse(web.action!!.default).params["url"])
        assertEquals("img_1",(content.blocks[2] as AnnouncementBlock.Image).fileId)
        assertEquals("copy_text",announcementOperation((content.blocks[3] as AnnouncementBlock.Highlight).action))
        assertEquals(content,gson.fromJson(gson.toJson(content),AnnouncementContent::class.java))
    }

    @Test fun legacySchemaAndActionsAreNotExecuted() {
        val old=gson.fromJson("""{"schemaVersion":1,"blocks":[{"type":"text","text":"old"}]}""",AnnouncementContent::class.java)
        assertEquals("暂无公告",(old.blocks[0] as AnnouncementBlock.Text).text)
        val content=gson.fromJson("""{"schemaVersion":2,"blocks":[{"type":"highlight","text":"old","color":"primary","action":{"type":"page","page":"discover"}}]}""",AnnouncementContent::class.java)
        assertNull((content.blocks[0] as AnnouncementBlock.Highlight).action)
    }

    @Test fun gotoBindingSelectsAndroidOverride() {
        val item=gson.fromJson("""{"id":"a","waitSeconds":10,"showGotoButton":true,"gotoAction":{"default":"pm://action/open_page?page=settings","overrides":{"android":"pm://action/open_page?page=discover"}}}""",AnnouncementItem::class.java)
        assertEquals(10,item.waitSeconds)
        assertEquals("pm://action/open_page?page=discover",item.gotoAction?.select("android"))
    }

    @Test fun underlineAndPlatformSelection() {
        assertTrue(shouldUnderlineAnnouncementAction(PmActionBinding("pm://action/open_page?page=settings")))
        assertTrue(shouldUnderlineAnnouncementAction(PmActionBinding("pm://action/join_room?room_id=123456")))
        assertFalse(shouldUnderlineAnnouncementAction(PmActionBinding("pm://action/copy_text?text=test")))
        assertFalse(shouldUnderlineAnnouncementAction(null))
        assertNull(announcementOperation(PmActionBinding("pm://action/open_setting?section=lyric&item=desktop_lyric")))
    }

    @Test fun previewAndColors() {
        val content=AnnouncementContent(blocks=listOf(AnnouncementBlock.Text("版本更新：\n"),AnnouncementBlock.Image("f1"),AnnouncementBlock.Highlight("primary"," 点击此处 "),AnnouncementBlock.Text("了解更多")))
        assertEquals("版本更新：\n【图片】 点击此处 了解更多",announcementPreview(content))
        assertEquals(0x80123456.toInt(),resolveAnnouncementColor("#12345680",0))
        assertEquals(0xFF4F46E5.toInt(),resolveAnnouncementColor("primary",0))
        assertEquals(0,resolveAnnouncementColor("invalid",0))
    }
}
