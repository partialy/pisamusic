package cn.partialy.pm.logging

import cn.partialy.pm.logging.privacy.LogSanitizer
import com.google.gson.JsonParser
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogSanitizerExportCompatTest {

    @Test
    fun `nested sensitive fields in exported detail json are redacted`() {
        val raw = """{"requestUrl":"https://api.example.com/song?token=abc&page=2","cookie":"sid=xyz","keyword":"周杰伦"}"""
        val sanitized = LogSanitizer.sanitizeJsonString(raw)
        val obj = JsonParser.parseString(sanitized).asJsonObject
        assertFalse(sanitized.contains("sid=xyz"))
        assertFalse(sanitized.contains("周杰伦"))
        assertFalse(obj.get("requestUrl").asString.contains("token=abc"))
        assertTrue(obj.get("requestUrl").asString.contains("page=2"))
    }
}
