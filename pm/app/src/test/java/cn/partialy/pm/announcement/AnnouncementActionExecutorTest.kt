package cn.partialy.pm.announcement

import cn.partialy.pm.action.PmActionProtocol
import cn.partialy.pm.pmdoc.PmDocParser
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class AnnouncementActionExecutorTest {
    @Test fun invalidLinksAndLegacyFormatAreRejected() {
        assertTrue(PmDocParser.isSafeHttpsUrl("https://example.com"))
        assertFalse(PmDocParser.isSafeHttpsUrl("http://example.com"))
        assertFalse(PmDocParser.isSafeHttpsUrl("javascript:alert(1)"))
        assertNull(parseAnnouncementAction(JsonParser().parse("""{"default":"pm://action/open_url?mode=header&url=file%3A%2F%2Fa"}""")))
        assertNull(parseAnnouncementAction(JsonParser().parse("""{"type":"protocol","value":"pisamusic://scan"}""")))
    }

    @Test fun validBindingHasExpectedOperation() {
        val binding=parseAnnouncementAction(JsonParser().parse("""{"default":"pm://action/open_page?page=discover"}"""))!!
        assertEquals("discover",PmActionProtocol.parse(binding.default).params["page"])
    }
}
