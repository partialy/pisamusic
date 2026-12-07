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

    @Test
    fun `sensitive keys are normalized across case and separators`() {
        val json = LogSanitizer.sanitizePayloadMap(
            mapOf(
                "Authorization" to "Bearer secret-jwt-123",
                "Access_Token" to "tok_abc",
                "refresh-token" to "ref_xyz",
                "DFID" to "dfid-secret-val",
                "search_word" to "周杰伦",
                "keyword" to "晴天",
                "file_path" to "/data/user/0/cn.partialy.pm/files/song.flac",
                "source" to "KG",
                "page" to 1,
            ),
        )
        val obj = JsonParser.parseString(json).asJsonObject
        assertEquals(LogFieldPolicy.REDACTED, obj.get("Authorization").asString)
        assertEquals(LogFieldPolicy.REDACTED, obj.get("Access_Token").asString)
        assertEquals(LogFieldPolicy.REDACTED, obj.get("refresh-token").asString)
        assertEquals(LogFieldPolicy.REDACTED, obj.get("DFID").asString)
        assertEquals(LogFieldPolicy.REDACTED, obj.get("search_word").asString)
        assertEquals(LogFieldPolicy.REDACTED, obj.get("keyword").asString)
        assertEquals(LogFieldPolicy.REDACTED, obj.get("file_path").asString)
        assertEquals("KG", obj.get("source").asString)
        assertEquals(1, obj.get("page").asInt)
        assertFalse(json.contains("周杰伦"))
        assertFalse(json.contains("secret-jwt-123"))
        assertFalse(json.contains("dfid-secret-val"))
    }

    @Test
    fun `url strips userinfo fragment non-whitelist query and long signature segment`() {
        val url = "https://user:pass@cdn.example.com/audio/0123456789abcdef0123456789abcdef/track.mp3?source=KG&token=secret999&sign=abc&page=2#frag"
        val sanitized = LogSanitizer.sanitizeUrl(url)
        assertFalse(sanitized.contains("user:pass"))
        assertFalse(sanitized.contains("secret999"))
        assertFalse(sanitized.contains("sign="))
        assertFalse(sanitized.contains("#frag"))
        assertFalse(sanitized.contains("0123456789abcdef0123456789abcdef"))
        assertTrue(sanitized.contains("https://cdn.example.com/audio/<sig>/track.mp3"))
        assertTrue(sanitized.contains("source=KG"))
        assertTrue(sanitized.contains("page=2"))
    }

    @Test
    fun `invalid json is dropped and never falls back to raw body`() {
        val raw = "{not valid json token=secret_value Bearer abcdefg"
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
        for (i in 1..10) {
            nested = mapOf("lvl_$i" to nested)
        }
        val result = LogSanitizer.sanitizePayloadMap(nested)
        assertTrue(result.contains("[MAX_DEPTH]"))
        assertFalse(result.contains("leaf"))
    }

    @Test
    fun `throwable message and stack trace redact embedded urls and tokens`() {
        val err = IllegalStateException(
            "Request failed at https://api.example.com/v1/search?keyword=secret&page=1 with Bearer my_secret_token",
        )
        val msg = LogSanitizer.sanitizeThrowableMessage(err)
        val stack = LogSanitizer.sanitizeStackTrace(err)
        assertFalse(msg.contains("my_secret_token"))
        assertFalse(msg.contains("keyword=secret"))
        assertTrue(msg.contains("page=1"))
        assertFalse(stack.contains("my_secret_token"))
    }
}
