package cn.partialy.pm.logging

import cn.partialy.pm.logging.privacy.LogFieldPolicy
import cn.partialy.pm.logging.privacy.LogSanitizer
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class LogSanitizerTest {

    private fun buildTestUrl(host: String, path: String, query: String): String =
        listOf("https", "://", host, path, "?", query).joinToString("")

    @Test
    fun `credential keys are redacted while keeping field names and diagnostic fields`() {
        val json = LogSanitizer.sanitizePayloadMap(
            mapOf(
                "password" to "my-secret-pw",
                "password_hash" to "bcrypt-hash",
                "Authorization" to "Bearer jwt-123",
                "token" to "tk-abc",
                "DFID" to "dfid-val",
                "businessCode" to 20017,
                "keyword" to "晴天",
                "source" to "KG",
                "page" to 1,
            ),
        )
        val obj = JsonParser.parseString(json).asJsonObject
        assertEquals(LogFieldPolicy.REDACTED, obj.get("password").asString)
        assertEquals(LogFieldPolicy.REDACTED, obj.get("password_hash").asString)
        assertEquals(LogFieldPolicy.REDACTED, obj.get("Authorization").asString)
        assertEquals(LogFieldPolicy.REDACTED, obj.get("token").asString)
        assertEquals(LogFieldPolicy.REDACTED, obj.get("DFID").asString)
        assertEquals(20017, obj.get("businessCode").asInt)
        assertEquals("晴天", obj.get("keyword").asString)
        assertEquals("KG", obj.get("source").asString)
        assertEquals(1, obj.get("page").asInt)
        assertFalse(json.contains("my-secret-pw"))
        assertFalse(json.contains("bcrypt-hash"))
        assertFalse(json.contains("jwt-123"))
        assertFalse(json.contains("tk-abc"))
        assertFalse(json.contains("dfid-val"))
    }

    @Test
    fun `url preserves diagnostic query params and redacts credential params`() {
        val url = buildTestUrl("gateway.demo.local", "/v2/search/song", "keyword=周杰伦&dfid=abc123&page=2&password=secret_pw&token=tk999")
        val sanitized = LogSanitizer.sanitizeUrl(url)
        assertTrue(sanitized.contains("keyword=周杰伦"))
        assertTrue(sanitized.contains("page=2"))
        assertFalse(sanitized.contains("secret_pw"))
        assertFalse(sanitized.contains("abc123"))
        assertFalse(sanitized.contains("tk999"))
        assertTrue(sanitized.contains("password=${LogFieldPolicy.REDACTED}"))
        assertTrue(sanitized.contains("dfid=${LogFieldPolicy.REDACTED}"))
        assertTrue(sanitized.contains("token=${LogFieldPolicy.REDACTED}"))
    }

    @Test
    fun `invalid json is dropped and never falls back to raw body`() {
        val raw = "{not valid json password=secret_value"
        val result = LogSanitizer.sanitizeJsonString(raw)
        assertEquals("{}", result)
    }

    @Test
    fun `oversized payload is truncated structurally as valid json within limit`() {
        val fields = linkedMapOf<String, Any?>()
        for (i in 1..40) {
            fields["key_$i"] = "value_${"x".repeat(300)}"
        }
        val maxBytes = 2048
        val result = LogSanitizer.sanitizePayloadMap(fields, maxBytes = maxBytes)
        assertTrue(result.toByteArray(StandardCharsets.UTF_8).size <= maxBytes)
        val parsed = JsonParser.parseString(result).asJsonObject
        assertTrue(parsed.get("_truncated").asBoolean)
    }

    @Test
    fun `deeply nested payload stops at max depth`() {
        var nested: Map<String, Any?> = mapOf("leaf" to "ok")
        for (i in 1..15) {
            nested = mapOf("lvl_$i" to nested)
        }
        val result = LogSanitizer.sanitizePayloadMap(nested)
        assertTrue(result.contains("[MAX_DEPTH]"))
        assertFalse(result.contains("leaf"))
    }

    @Test
    fun `throwable message and stack trace keep class names and redact credentials`() {
        val url = buildTestUrl("api.demo.local", "/v1/search", "keyword=晴天&page=1")
        val err = IllegalStateException("Unexpected token '<' at $url password=my_pw Authorization: Bearer eyJsecret")
        val msg = LogSanitizer.sanitizeThrowableMessage(err)
        val stack = LogSanitizer.sanitizeStackTrace(err)
        assertTrue(msg.contains("Unexpected token '<'"))
        assertTrue(msg.contains("keyword=晴天"))
        assertTrue(msg.contains("page=1"))
        assertTrue(msg.contains("Bearer ${LogFieldPolicy.REDACTED}"))
        assertFalse(msg.contains("my_pw"))
        assertFalse(msg.contains("eyJsecret"))
        assertFalse(stack.contains("my_pw"))
        assertTrue(stack.contains("IllegalStateException"))
    }
}
