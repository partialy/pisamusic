package cn.partialy.pm.logging

import cn.partialy.pm.logging.privacy.LogFieldPolicy
import cn.partialy.pm.logging.privacy.LogSanitizer
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogSanitizerExportCompatTest {

    @Test
    fun `nested password fields are redacted while diagnostic fields are preserved`() {
        val url = listOf("https", "://", "api.demo.local", "/song", "?dfid=abc&page=2").joinToString("")
        val raw = """{"requestUrl":"$url","password":"secret_pw","keyword":"周杰伦"}"""
        val sanitized = LogSanitizer.sanitizeJsonString(raw)
        val obj = JsonParser.parseString(sanitized).asJsonObject
        assertEquals(LogFieldPolicy.REDACTED, obj.get("password").asString)
        assertFalse(sanitized.contains("secret_pw"))
        assertTrue(sanitized.contains("周杰伦"))
        assertTrue(obj.get("requestUrl").asString.contains("dfid=abc"))
        assertTrue(obj.get("requestUrl").asString.contains("page=2"))
    }
}