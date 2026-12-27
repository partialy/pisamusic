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
    fun `nested credential fields are redacted while keeping keys and diagnostic fields`() {
        val url = listOf("https", "://", "api.demo.local", "/song", "?dfid=abc&page=2").joinToString("")
        val raw = """{"requestUrl":"$url","request":{"password":"secret_pw","Authorization":"Bearer fixture-jwt","dfid":"fixture-dfid","keyword":"周杰伦"}}"""
        val sanitized = LogSanitizer.sanitizeJsonString(raw)
        val obj = JsonParser.parseString(sanitized).asJsonObject
        val request = obj.getAsJsonObject("request")
        assertEquals(LogFieldPolicy.REDACTED, request.get("password").asString)
        assertEquals(LogFieldPolicy.REDACTED, request.get("Authorization").asString)
        assertEquals(LogFieldPolicy.REDACTED, request.get("dfid").asString)
        assertFalse(sanitized.contains("secret_pw"))
        assertFalse(sanitized.contains("fixture-jwt"))
        assertFalse(sanitized.contains("fixture-dfid"))
        assertTrue(sanitized.contains("周杰伦"))
        assertTrue(obj.get("requestUrl").asString.contains("dfid=${LogFieldPolicy.REDACTED}"))
        assertTrue(obj.get("requestUrl").asString.contains("page=2"))
    }
}
