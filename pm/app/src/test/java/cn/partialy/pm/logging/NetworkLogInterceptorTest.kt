package cn.partialy.pm.logging

import cn.partialy.pm.logging.network.NetworkLogInterceptor
import cn.partialy.pm.logging.trace.LogTrace
import cn.partialy.pm.logging.trace.LogTraceTag
import cn.partialy.pm.logging.writer.LogBatchSink
import cn.partialy.pm.logging.writer.LogDispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

class NetworkLogInterceptorTest {

    private fun createLogger(recorded: CopyOnWriteArrayList<LogEvent>): Pair<PmLogger, LogDispatcher> {
        val dispatcher = LogDispatcher(
            sink = object : LogBatchSink {
                override fun writeEvents(events: List<LogEvent>) {
                    recorded.addAll(events)
                }
            },
            batchSize = 1,
            flushIntervalMs = 50L,
        )
        val logger = PmLogger(
            policyStore = LogPolicyStore(),
            dispatcher = dispatcher,
            crashSpool = cn.partialy.pm.logging.crash.CrashSpool(java.io.File(System.getProperty("java.io.tmpdir"), "net_test_spool")),
            appVersion = "3.1.0",
            isDebugBuild = true,
            wallTimeProvider = { 1_700_000_000_000L },
            elapsedTimeProvider = { 123L },
        )
        return logger to dispatcher
    }

    @Test
    fun `skips internal log upload endpoints to avoid recursion`() {
        val recorded = CopyOnWriteArrayList<LogEvent>()
        val (logger, dispatcher) = createLogger(recorded)
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(NetworkLogInterceptor(clientName = "system", loggerProvider = { logger }))
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("{}".toResponseBody())
                        .build()
                }
                .build()

            client.newCall(Request.Builder().url("https://pm.example.com/api/client-logs/batches").build()).execute().close()
            client.newCall(
                Request.Builder()
                    .url("https://pm.example.com/api/other")
                    .tag(LogTraceTag::class.java, LogTraceTag(LogTrace.newTrace(), LogCategory.NETWORK, internalRequest = true))
                    .build(),
            ).execute().close()

            dispatcher.flush(2000L)
            assertTrue(recorded.isEmpty())
        } finally {
            dispatcher.shutdown()
        }
    }

    @Test
    fun `sanitizes url does not consume response body and propagates trace`() {
        val recorded = CopyOnWriteArrayList<LogEvent>()
        val (logger, dispatcher) = createLogger(recorded)
        try {
            val trace = LogTrace.newTrace("sess-1")
            val client = OkHttpClient.Builder()
                .addInterceptor(NetworkLogInterceptor(clientName = "music_gateway", loggerProvider = { logger }))
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"ok":true,"secret":"123"}""".toResponseBody())
                        .build()
                }
                .build()

            val resp = client.newCall(
                Request.Builder()
                    .url("https://api.example.com/search?page=1&keyword=周杰伦&token=secret_tok")
                    .tag(LogTraceTag::class.java, LogTraceTag(trace, LogCategory.SEARCH))
                    .build(),
            ).execute()
            val bodyText = resp.body!!.string()
            resp.close()

            assertTrue(bodyText.contains("secret")) // 未被拦截器提前消费
            dispatcher.flush(2000L)
            assertEquals(1, recorded.size)
            val event = recorded.first()
            assertEquals(LogCategory.SEARCH, event.category)
            assertEquals(trace.traceId, event.traceId)
            assertFalse(event.payloadJson.contains("周杰伦"))
            assertFalse(event.payloadJson.contains("secret_tok"))
            assertTrue(event.payloadJson.contains("page=1"))
        } finally {
            dispatcher.shutdown()
        }
    }

    @Test
    fun `distinguishes network failure from cancellation`() {
        val recorded = CopyOnWriteArrayList<LogEvent>()
        val (logger, dispatcher) = createLogger(recorded)
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(NetworkLogInterceptor(clientName = "system", loggerProvider = { logger }))
                .addInterceptor { throw IOException("timeout") }
                .build()

            try {
                client.newCall(Request.Builder().url("https://api.example.com/ping").build()).execute()
            } catch (_: IOException) {
            }

            dispatcher.flush(2000L)
            assertEquals(1, recorded.size)
            assertEquals("http_failed", recorded.first().eventName)
            assertEquals(LogLevel.ERROR, recorded.first().level)
        } finally {
            dispatcher.shutdown()
        }
    }
}
