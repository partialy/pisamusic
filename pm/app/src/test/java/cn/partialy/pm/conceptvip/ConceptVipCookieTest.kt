package cn.partialy.pm.conceptvip

import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.account.ConceptVipCookie
import org.junit.Assert.*
import org.junit.Test

class ConceptVipCookieTest {
    private val a = ConceptVipAccount("12345", "test-token", "test-dfid-123", extraCookieFields = mapOf("KUGOU_API_MID" to "test-mid", "vip_token" to "test-vip"))
    @Test fun completeCookie() {
        val value = ConceptVipCookie.build(a)
        assertTrue(value.contains("dfid=test-dfid-123"))
        assertTrue(value.contains("KUGOU_API_PLATFORM=lite"))
        assertTrue(value.contains("KUGOU_API_MID=test-mid"))
        assertTrue(value.contains("vip_token=test-vip"))
    }
    @Test fun preservesBinding() {
        assertEquals(a.dfid, ConceptVipCookie.stableDeviceField(a.dfid, null))
        assertEquals("new", ConceptVipCookie.mergeExtras(a.extraCookieFields, mapOf("vip_token" to "new"))["vip_token"])
        assertTrue(runCatching { ConceptVipCookie.stableDeviceField(a.dfid, "different-dfid") }.isFailure)
        assertTrue(runCatching { ConceptVipCookie.mergeExtras(a.extraCookieFields, mapOf("kugou_api_mid" to "changed")) }.isFailure)
    }
    @Test fun rejectsInvalidCookie() {
        assertTrue(runCatching { ConceptVipCookie.build(a.copy(token = "test;userid=3")) }.isFailure)
        assertTrue(runCatching { ConceptVipCookie.build(a.copy(extraCookieFields = mapOf("DFID" to "different-dfid"))) }.isFailure)
    }
}
