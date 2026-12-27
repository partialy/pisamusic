package cn.partialy.pm.logging

import cn.partialy.pm.logging.network.NetworkLogInterceptor
import cn.partialy.pm.logging.trace.LogTrace
import cn.partialy.pm.logging.trace.LogTraceTag
import cn.partialy.pm.logging.trace.diagnosticScope
import cn.partialy.pm.logging.trace.traced
import cn.partialy.pm.logging.writer.LogBatchSink
import cn.partialy.pm.logging.writer.LogDispatcher
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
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

    private fun buildUrl(host: String, path: String, query: String? = null): String =
        if (query.isNullOrEmpty()) listOf("https", "://", host, path).joinToString("")
        else listOf("https", "://", host, path, "?", query).joinToString("")

    private fun networkResponse(
        request: Request,
        code: Int,
        body: String = "{}",
        message: String = if (code == 200) "OK" else "Error",
    ): Response {
        val rawNetwork = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(message)
            .build()
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(message)
            .networkResponse(rawNetwork)
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    private fun createLogger(
        recorded: CopyOnWriteArrayList<LogEvent>,
        captureMinLevel: LogLevel = LogLevel.INFO,
    ): Pair<PmLogger, LogDispatcher> {
        val dispatcher = LogDispatcher(
            sink = object : LogBatchSink {
                override fun writeEvents(events: List<LogEvent>) {
                    recorded.addAll(events)
                }
            },
            batchSize = 1,
            flushIntervalMs = 50L,
        )
        val policy = LogPolicySnapshot(
            modules = LogCategory.entries.associateWith { cat ->
                LogPolicySnapshot.defaultModuleFor(cat).copy(captureMinLevel = captureMinLevel)
            },
        )
        val logger = PmLogger(
            policyStore = LogPolicyStore(policy),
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
    fun `default policy drops info responses and records transport and http errors`() {
        val recorded = CopyOnWriteArrayList<LogEvent>()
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
        )
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(NetworkLogInterceptor(clientName = "native_music", loggerProvider = { logger }))
                .addInterceptor { chain ->
                    when (chain.request().url.queryParameter("mode")) {
                        "io" -> throw IOException("boom")
                        "http502" -> networkResponse(chain.request(), 502, """{"msg":"bad gateway"}""")
                        else -> networkResponse(chain.request(), 200, """{"status":1,"error_code":0}""")
                    }
                }
                .build()

            client.newCall(Request.Builder().url(buildUrl("gateway.kugou.local", "/v2/search/song", "mode=ok")).build()).execute().close()
            runCatching {
                client.newCall(Request.Builder().url(buildUrl("gateway.kugou.local", "/v2/search/song", "mode=io")).build()).execute()
            }
            client.newCall(Request.Builder().url(buildUrl("gateway.kugou.local", "/v2/search/song", "mode=http502")).build()).execute().close()

            dispatcher.flush(2000L)
            assertEquals(2, recorded.size)
            assertEquals(LogLevel.ERROR, recorded[0].level)
            assertEquals("http_request", recorded[0].eventName)
            assertEquals("transport_failed", recorded[0].outcome)
            assertEquals("IOException", recorded[0].errorCode)

            assertEquals(LogLevel.ERROR, recorded[1].level)
            assertEquals("http_request", recorded[1].eventName)
            assertEquals("http_502", recorded[1].outcome)
            assertEquals("HTTP_502", recorded[1].errorCode)
        } finally {
            dispatcher.shutdown()
        }
    }

    @Test
    fun `skips internal log upload endpoints and cache-only responses`() {
        val recorded = CopyOnWriteArrayList<LogEvent>()
        val (logger, dispatcher) = createLogger(recorded)
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(NetworkLogInterceptor(clientName = "system", loggerProvider = { logger }))
                .addInterceptor { chain ->
                    if (chain.request().url.encodedPath == "/api/cached") {
                        // networkResponse 为 null 的纯缓存命中响应应跳过
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("{}".toResponseBody())
                            .build()
                    } else {
                        networkResponse(chain.request(), 200, "{}")
                    }
                }
                .build()

            client.newCall(Request.Builder().url(buildUrl("pm.demo.local", "/api/client-logs/batches")).build()).execute().close()
            client.newCall(
                Request.Builder()
                    .url(buildUrl("pm.demo.local", "/api/other"))
                    .tag(LogTraceTag::class.java, LogTraceTag(LogTrace.newTrace(), LogCategory.NETWORK, internalRequest = true))
                    .build(),
            ).execute().close()
            client.newCall(Request.Builder().url(buildUrl("pm.demo.local", "/api/cached")).build()).execute().close()

            dispatcher.flush(2000L)
            assertTrue(recorded.isEmpty())
        } finally {
            dispatcher.shutdown()
        }
    }

    @Test
    fun `does not consume response body and propagates trace without leaking query params`() {
        val recorded = CopyOnWriteArrayList<LogEvent>()
        val (logger, dispatcher) = createLogger(recorded)
        try {
            val trace = LogTrace.newTrace("sess-1")
            val client = OkHttpClient.Builder()
                .addInterceptor(NetworkLogInterceptor(clientName = "music_gateway", loggerProvider = { logger }))
                .addInterceptor { chain ->
                    networkResponse(chain.request(), 200, """{"ok":true,"secret":"123"}""")
                }
                .build()

            val resp = client.newCall(
                Request.Builder()
                    .url(buildUrl("api.demo.local", "/search", "page=1&keyword=周杰伦&password=pw123"))
                    .tag(LogTraceTag::class.java, LogTraceTag(trace, LogCategory.SEARCH))
                    .build(),
            ).execute()
            val bodyText = resp.body!!.string()
            resp.close()

            assertTrue(bodyText.contains("secret"))
            dispatcher.flush(2000L)
            assertEquals(1, recorded.size)
            val event = recorded.first()
            assertEquals(LogCategory.NETWORK, event.category)
            assertEquals("http_request", event.eventName)
            assertEquals(LogLevel.INFO, event.level)
            assertEquals(trace.traceId, event.traceId)
            assertTrue(event.payloadJson.contains("api.demo.local"))
            assertTrue(event.payloadJson.contains("/search"))
            assertFalse(event.payloadJson.contains("pw123"))
        } finally {
            dispatcher.shutdown()
        }
    }

    @Test
    fun `distinguishes transport failure from cancellation`() {
        val recorded = CopyOnWriteArrayList<LogEvent>()
        val (logger, dispatcher) = createLogger(recorded)
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(NetworkLogInterceptor(clientName = "music_gateway", loggerProvider = { logger }))
                .addInterceptor { chain ->
                    when (chain.request().url.queryParameter("case")) {
                        "dns" -> throw java.net.UnknownHostException("dns")
                        "timeout" -> throw java.net.SocketTimeoutException("timeout")
                        else -> {
                            chain.call().cancel()
                            throw IOException("Canceled")
                        }
                    }
                }
                .build()

            for (caseName in listOf("dns", "timeout", "cancel")) {
                runCatching {
                    client.newCall(Request.Builder().url(buildUrl("demo.local", "/qq/search", "case=$caseName")).build()).execute()
                }
            }

            dispatcher.flush(2000L)
            assertEquals(3, recorded.size)
            assertEquals(LogLevel.ERROR, recorded[0].level)
            assertEquals("transport_failed", recorded[0].outcome)
            assertEquals("UnknownHostException", recorded[0].errorCode)

            assertEquals(LogLevel.ERROR, recorded[1].level)
            assertEquals("transport_failed", recorded[1].outcome)
            assertEquals("SocketTimeoutException", recorded[1].errorCode)

            assertEquals(LogLevel.INFO, recorded[2].level)
            assertEquals("cancelled", recorded[2].outcome)
        } finally {
            dispatcher.shutdown()
        }
    }

    @Test
    fun concurrentTraceIsolation() = kotlinx.coroutines.runBlocking {
        val recorded = CopyOnWriteArrayList<LogEvent>()
        val (logger, dispatcher) = createLogger(recorded)
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(NetworkLogInterceptor(clientName = "music_gateway", loggerProvider = { logger }))
                .addInterceptor { chain ->
                    networkResponse(chain.request(), 200, """{"code":0}""")
                }
                .build()
                .traced()
            val roots = (1..8).map { LogTrace.newTrace() }
            kotlinx.coroutines.coroutineScope {
                roots.forEachIndexed { index, root ->
                    launch(kotlinx.coroutines.Dispatchers.Default + diagnosticScope(root, LogCategory.SEARCH, accountScope = "account$index")) {
                        repeat(2) {
                            kotlinx.coroutines.yield()
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                client.newCall(Request.Builder().url(buildUrl("demo.local", "/qq/search")).build()).execute().close()
                            }
                        }
                    }
                }
            }
            dispatcher.flush(2000)
            assertEquals(16, recorded.size)
            roots.forEachIndexed { index, root ->
                val events = recorded.filter { it.traceId == root.traceId }
                assertEquals(2, events.size)
                assertEquals(2, events.map { it.spanId }.distinct().size)
                assertTrue(events.all { it.parentSpanId == root.spanId && it.accountScope == "account$index" })
            }
        } finally {
            dispatcher.shutdown()
        }
    }

    @Test
    fun `records redacted response body only for http errors without consuming caller body`() {
        val recorded = CopyOnWriteArrayList<LogEvent>()
        val (logger, dispatcher) = createLogger(recorded)
        try {
            val errorBody = """{"code":50012,"msg":"invalid","password":"pw123","token":"tk456"}"""
            val client = OkHttpClient.Builder()
                .addInterceptor(NetworkLogInterceptor(clientName = "music_gateway", loggerProvider = { logger }))
                .addInterceptor { chain ->
                    val code = if (chain.request().url.pathSegments.last() == "ok") 200 else 400
                    networkResponse(chain.request(), code, errorBody)
                }
                .build()

            client.newCall(Request.Builder().url(buildUrl("api.demo.local", "/ok")).build()).execute().close()
            val failed = client.newCall(Request.Builder().url(buildUrl("api.demo.local", "/fail")).build()).execute()
            assertEquals(errorBody, failed.body!!.string())
            failed.close()

            dispatcher.flush(2000L)
            assertEquals(2, recorded.size)
            assertFalse(recorded[0].payloadJson.contains("response_body"))

            val payload = recorded[1].payloadJson
            assertEquals(LogLevel.ERROR, recorded[1].level)
            assertTrue(payload.contains("response_body"))
            assertTrue(payload.contains("invalid"))
            assertTrue(payload.contains("50012"))
            assertFalse(payload.contains("pw123"))
            assertFalse(payload.contains("tk456"))
        } finally {
            dispatcher.shutdown()
        }
    }

    @Test
    fun `captures server X-Request-Id header and forwards X-PM-Trace-Id on system client`() {
        val recorded = CopyOnWriteArrayList<LogEvent>()
        val (logger, dispatcher) = createLogger(recorded)
        var capturedTraceHeader: String? = null
        try {
            val trace = LogTrace.newTrace("sess-req-id")
            val serverReqId = "11111111-2222-4333-8444-555555555555"
            val client = OkHttpClient.Builder()
                .addInterceptor(NetworkLogInterceptor(clientName = "system", loggerProvider = { logger }))
                .addInterceptor { chain ->
                    capturedTraceHeader = chain.request().header("X-PM-Trace-Id")
                    networkResponse(chain.request(), 400, """{"code":400,"msg":"缺少专辑或音频元数据"}""")
                        .newBuilder()
                        .header("X-Request-Id", serverReqId)
                        .build()
                }
                .build()

            client.newCall(
                Request.Builder()
                    .url(buildUrl("pm.demo.local", "/api/music/v2/kg-lite/song/url"))
                    .tag(LogTraceTag::class.java, LogTraceTag(trace, LogCategory.NETWORK))
                    .build(),
            ).execute().close()

            dispatcher.flush(2000L)
            assertEquals(trace.traceId, capturedTraceHeader)
            assertEquals(1, recorded.size)
            assertTrue(recorded[0].payloadJson.contains(serverReqId))
            assertTrue(recorded[0].payloadJson.contains("server_request_id"))
        } finally {
            dispatcher.shutdown()
        }
    }
}
