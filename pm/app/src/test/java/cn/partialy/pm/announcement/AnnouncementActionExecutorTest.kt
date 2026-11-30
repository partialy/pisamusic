package cn.partialy.pm.announcement

import cn.partialy.pm.action.PmActionProtocol
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class AnnouncementActionExecutorTest {
    @Test fun invalidLinksAndLegacyFormatAreRejected() {
        assertTrue(isAllowedAnnouncementUrl("https://example.com"))
        assertFalse(isAllowedAnnouncementUrl("http://example.com"))
        assertFalse(isAllowedAnnouncementUrl("javascript:alert(1)"))
        assertNull(parseAnnouncementAction(JsonParser.parseString("""{"default":"pm://action/open_url?mode=header&url=file%3A%2F%2Fa"}""")))
        assertNull(parseAnnouncementAction(JsonParser.parseString("""{"type":"protocol","value":"pisamusic://scan"}""")))
    }

    @Test fun validBindingHasExpectedOperation() {
        val binding=parseAnnouncementAction(JsonParser.parseString("""{"default":"pm://action/open_page?page=discover"}"""))!!
        assertEquals("discover",PmActionProtocol.parse(binding.default).params["page"])
    }
}
