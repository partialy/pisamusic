package cn.partialy.pm.logging

import cn.partialy.pm.logging.db.UnifiedLogItem
import cn.partialy.pm.logging.db.UnifiedLogKind
import cn.partialy.pm.logging.ui.LogDisplayFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogDisplayFormatterTest {
    private val sampleHost = "api.demo.example"
    private val samplePath = "/music-service/qq/song/url"
    private val sampleUrl = listOf("https", "://", sampleHost, samplePath).joinToString("")

    @Test
    fun hidesHostPathUrlAndRawJsonInDisplay() {
        val detail = """
            {
              "kind": "log_event",
              "eventName": "http_failed",
              "outcome": "http_502",
              "source": "qq",
              "durationMs": 420,
              "errorCode": "HTTP_502",
              "message": "GET $sampleHost$samplePath -> http_502 (420ms)",
              "payload": {
                "host": "$sampleHost",
                "path": "$samplePath",
                "url": "$sampleUrl",
                "status": 502,
                "failure_stage": "http",
                "error_message": "connect failed $sampleUrl"
              }
            }
        """.trimIndent()
        val item = UnifiedLogItem(
            kind = UnifiedLogKind.LOG_EVENT,
            stableKey = "1:evt-1",
            id = "evt-1",
            occurredAt = 1700000000000L,
            category = LogCategory.NETWORK,
            level = LogLevel.ERROR,
            title = "http_failed",
            summary = "GET $sampleHost$samplePath -> http_502 (420ms)",
            source = "qq",
            traceId = "trace-abc-123",
            uploaded = false,
            detailJson = detail,
        )
        val title = LogDisplayFormatter.formatTitle(item)
        val summary = LogDisplayFormatter.formatSummary(item)
        val fields = LogDisplayFormatter.formatDetailFields(item, "2026-12-13 12:00:00")
        val combined = (listOf(title, summary) + fields.map { "${it.first}:${it.second}" }).joinToString("\n")
        assertEquals("网络请求失败", title)
        assertTrue(summary.contains("HTTP 502"))
        assertTrue(summary.contains("QQ"))
        assertTrue(summary.contains("420 ms"))
        assertFalse(combined.contains(sampleHost))
        assertFalse(combined.contains("/music-service"))
        assertFalse(combined.contains("https:"))
    }

    @Test
    fun hidesHostAndPathInHttpRequestSummaryAndExport() {
        val detail = """
            {
              "kind": "log_event",
              "eventName": "http_request",
              "outcome": "http_502",
              "source": "wy",
              "durationMs": 280,
              "errorCode": "HTTP_502",
              "message": "GET $sampleHost$samplePath · http_502",
              "payload": {
                "method": "GET",
                "host": "$sampleHost",
                "path": "$samplePath",
                "status": 502
              }
            }
        """.trimIndent()
        val item = UnifiedLogItem(
            kind = UnifiedLogKind.LOG_EVENT,
            stableKey = "1:evt-http-1",
            id = "evt-http-1",
            occurredAt = 1700000000000L,
            category = LogCategory.NETWORK,
            level = LogLevel.ERROR,
            title = "http_request",
            summary = "GET $sampleHost$samplePath · http_502",
            source = "wy",
            traceId = "trace-http-1",
            uploaded = false,
            detailJson = detail,
        )
        val summary = LogDisplayFormatter.formatSummary(item)
        assertTrue(summary.contains("HTTP 502"))
        assertTrue(summary.contains("WY"))
        assertFalse(summary.contains(sampleHost))
        assertFalse(summary.contains(samplePath))
        assertFalse(summary.contains("GET"))

        val exported = cn.partialy.pm.logging.export.LogExporter.serializeSafeItem(item)
        assertTrue(exported.contains("HTTP 502"))
        assertFalse(exported.contains(sampleHost))
        assertFalse(exported.contains(samplePath))
        assertFalse(exported.contains("detailJson"))
    }

    @Test
    fun formatsSourceTraceClearlyWithoutTechnicalPaths() {
        val detail = """{"kind":"playback_source_trace","originSource":"kg","actualSource":"wy","finalOutcome":"switched_success","totalDurationMs":310}"""
        val item = UnifiedLogItem(
            kind = UnifiedLogKind.PLAYBACK_SOURCE_TRACE,
            stableKey = "4:trace-1",
            id = "trace-1",
            occurredAt = 1700000000000L,
            category = LogCategory.SOURCE_MATCH,
            level = LogLevel.INFO,
            title = "source_match:switched_success",
            summary = "kg -> wy (310ms)",
            source = "wy",
            traceId = "trace-1",
            uploaded = true,
            detailJson = detail,
        )
        assertEquals("自动换源 · 换源成功", LogDisplayFormatter.formatTitle(item))
        assertTrue(LogDisplayFormatter.formatSummary(item).contains("KG → WY"))
        assertTrue(LogDisplayFormatter.formatSummary(item).contains("310 ms"))
    }

    @Test
    fun extractsCrashStackTraceAndPreservesJavaClassNamesWhileStrippingUrls() {
        val detail = """
            {
              "kind": "log_event",
              "eventName": "uncaught_main_crash",
              "outcome": "crashed",
              "errorCode": "NullPointerException",
              "message": "Null object ref at $sampleUrl",
              "payload": {
                "thread": "main",
                "is_main_thread": true,
                "method_name": "PlayerActivity.render:88",
                "error_type": "java.lang.NullPointerException",
                "stack_trace": "java.lang.NullPointerException: boom\n    at cn.partialy.pm.activity.PlayerActivity.render(PlayerActivity.kt:88)"
              }
            }
        """.trimIndent()
        val item = UnifiedLogItem(
            kind = UnifiedLogKind.LOG_EVENT,
            stableKey = "1:crash-1",
            id = "crash-1",
            occurredAt = 1700000000000L,
            category = LogCategory.CRASH,
            level = LogLevel.FATAL,
            title = "uncaught_main_crash",
            summary = "Null object ref",
            source = null,
            traceId = "crash-1",
            uploaded = true,
            detailJson = detail,
        )
        assertEquals("主线程异常", LogDisplayFormatter.formatTitle(item))
        val summary = LogDisplayFormatter.formatSummary(item)
        assertTrue(summary.contains("NullPointerException"))
        assertTrue(summary.contains("PlayerActivity.render:88"))
        assertFalse(summary.contains(sampleHost))

        val fields = LogDisplayFormatter.formatDetailFields(item, "2026-12-27 12:00:00").toMap()
        assertEquals("java.lang.NullPointerException", fields["异常类型"])
        assertEquals("PlayerActivity.render:88", fields["触发位置"])
        assertEquals("main（主线程）", fields["线程"])
        assertEquals("已上报", fields["上报状态"])
        assertFalse((fields["错误信息"] ?: "").contains(sampleHost))

        val stack = LogDisplayFormatter.extractStackTrace(item)
        assertTrue(stack?.contains("PlayerActivity.kt:88") == true)
    }
}