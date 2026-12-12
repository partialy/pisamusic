package cn.partialy.pm.network.nativeapi

import org.junit.Assert.*
import org.junit.Test

class KgHotSearchParserTest {
    @Test fun parsesOfficialErrcodeAndGroupedKeywords() {
        val result = KgHotSearchParser.parse("""{"status":1,"errcode":0,"data":{"timestamp":1796541635,"list":[{"name":"热搜榜","keywords":[{"keyword":" 白日梦醒 ","reason":" 推荐 "},{"keyword":"一眼万年"},{"keyword":"  "}]}]}}""")
        assertEquals(1796541635L, result.timestamp)
        assertEquals("热搜榜", result.list.single().name)
        assertEquals(listOf("白日梦醒","一眼万年"), result.list.single().keywords.map { it.keyword })
        assertEquals("推荐", result.list.single().keywords.first().reason)
        assertEquals("", result.list.single().keywords.last().reason)
    }

    @Test fun acceptsCompatibleEnvelopeAndEmptyList() {
        assertEquals("晴天", KgHotSearchParser.parse("""{"status":1,"error_code":0,"data":{"info":[{"keyword":"晴天"}]}}""").list.single().keywords.single().keyword)
        assertTrue(KgHotSearchParser.parse("""{"status":1,"errcode":0,"data":{"list":[]}}""").list.isEmpty())
    }

    @Test fun rejectsFailedOrMalformedResponses() {
        for (raw in listOf("""{"status":0,"errcode":403,"data":{"list":[]}}""",
            """{"status":1,"data":{"list":[]}}""",
            """{"status":1,"errcode":0,"data":{}}""",
            """{"status":1,"errcode":0,"data":{"list":[null]}}""")) {
            assertTrue(runCatching { KgHotSearchParser.parse(raw) }.exceptionOrNull() is NativeSourceException)
        }
    }
}
