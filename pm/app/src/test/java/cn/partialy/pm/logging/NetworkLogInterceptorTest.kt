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
    fun `default policy drops info responses and only records errors`() {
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
                    if (chain.request().url.queryParameter("fail") == "1") {
                        throw IOException("boom")
                    }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"status":1,"error_code":0}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()

            client.newCall(Request.Builder().url(buildUrl("gateway.kugou.local", "/v2/search/song", "keyword=稻香&page=1")).build()).execute().close()
            runCatching {
                client.newCall(Request.Builder().url(buildUrl("gateway.kugou.local", "/v2/search/song", "keyword=稻香&page=2&fail=1")).build()).execute()
            }

            dispatcher.flush(2000L)
            assertEquals(1, recorded.size)
            assertEquals(LogLevel.ERROR, recorded.first().level)
            assertEquals("http_failed", recorded.first().eventName)
        } finally {
            dispatcher.shutdown()
        }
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

            client.newCall(Request.Builder().url(buildUrl("pm.demo.local", "/api/client-logs/batches")).build()).execute().close()
            client.newCall(
                Request.Builder()
                    .url(buildUrl("pm.demo.local", "/api/other"))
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
    fun `preserves diagnostic query params does not consume response body and propagates trace`() {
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
                    .url(buildUrl("api.demo.local", "/search", "page=1&keyword=周杰伦&dfid=dfid_abc&password=pw123"))
                    .tag(LogTraceTag::class.java, LogTraceTag(trace, LogCategory.SEARCH))
                    .build(),
            ).execute()
            val bodyText = resp.body!!.string()
            resp.close()

            assertTrue(bodyText.contains("secret"))
            dispatcher.flush(2000L)
            assertEquals(1, recorded.size)
            val event = recorded.first()
            assertEquals(LogCategory.SEARCH, event.category)
            assertEquals(trace.traceId, event.traceId)
            assertTrue(event.payloadJson.contains("page=1"))
            assertTrue(event.payloadJson.contains("dfid=dfid_abc"))
            assertFalse(event.payloadJson.contains("pw123"))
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
                client.newCall(Request.Builder().url(buildUrl("api.demo.local", "/ping")).build()).execute()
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

    @Test
    fun failureDetailsKeepDiagnosticFieldsAndOnlyRedactPassword() {
        val recorded = CopyOnWriteArrayList<LogEvent>()
        val (logger, dispatcher) = createLogger(recorded)
        try {
            val json = """{"code":500,"message":"upstream unavailable","data":{"dfid":"dfid123","password":"secretPassword"}}"""
            val client = OkHttpClient.Builder()
                .addInterceptor(NetworkLogInterceptor(clientName = "native_music", loggerProvider = { logger }))
                .addInterceptor { chain ->
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(chain.request().url.queryParameter("page")!!.toInt()).message("test")
                        .header("x-router", "complexsearch.kugou.local")
                        .body(json.toResponseBody("application/json".toMediaType())).build()
                }.build()
            for (code in listOf(200, 429, 500)) {
                val request = Request.Builder()
                    .url(buildUrl("gateway.kugou.local", "/v2/search/song", "page=$code&keyword=稻香&dfid=testDfid&password=reqPassword"))
                    .header("kg-rc", "1")
                    .header("x-router", "complexsearch.kugou.local")
                    .build()
                client.newCall(request).execute().use { assertEquals(json, it.body!!.string()) }
            }
            dispatcher.flush(2000)
            assertEquals(3, recorded.size)
            assertEquals("http_business_failed", recorded[0].eventName)
            for (event in recorded) {
                val payload = event.payloadJson
                assertTrue(payload.contains("request_headers"))
                assertTrue(payload.contains("complexsearch.kugou.local"))
                assertTrue(payload.contains("稻香"))
                assertTrue(payload.contains("testDfid"))
                assertTrue(payload.contains("dfid123"))
                assertTrue(payload.contains("response_body"))
                assertTrue(payload.contains("business_code"))
                assertFalse(payload.contains("secretPassword"))
                assertFalse(payload.contains("reqPassword"))
            }
        } finally {
            dispatcher.shutdown()
        }
    }

    @Test
    fun sourceSpecificSuccessAndBusinessFailure() {
        val recorded = CopyOnWriteArrayList<LogEvent>()
        val (logger, dispatcher) = createLogger(recorded)
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(NetworkLogInterceptor(clientName = "music_gateway", loggerProvider = { logger }))
                .addInterceptor { chain ->
                    val path = chain.request().url.encodedPath
                    val json = when {
                        path.contains("wy-service") -> """{"code":200}"""
                        path.contains("kg-service") -> """{"status":1,"error_code":0}"""
                        path.contains("qq") -> """{"code":0}"""
                        else -> """{"success":false,"message":"realFailureMsg","data":"detailBody"}"""
                    }
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(200).message("OK").body(json.toResponseBody("application/json".toMediaType())).build()
                }.build()
            for (path in listOf("/wy-service/search", "/kg-service/search", "/qq/search", "/auth/login")) {
                client.newCall(Request.Builder().url(buildUrl("demo.local", path)).build()).execute().close()
            }
            dispatcher.flush(2000)
            assertEquals(4, recorded.size)
            recorded.take(3).forEach {
                assertEquals("http_ok", it.outcome)
                assertFalse(it.payloadJson.contains("request_headers"))
                assertFalse(it.payloadJson.contains("response_body"))
            }
            assertEquals("http_business_failed", recorded.last().eventName)
            assertTrue(recorded.last().payloadJson.contains("realFailureMsg"))
            assertTrue(recorded.last().payloadJson.contains("detailBody"))
        } finally {
            dispatcher.shutdown()
        }
    }

    @Test
    fun timeoutDnsCancellationAreDistinct() {
        val recorded = CopyOnWriteArrayList<LogEvent>()
        val (logger, dispatcher) = createLogger(recorded)
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(NetworkLogInterceptor(clientName = "music_gateway", loggerProvider = { logger }))
                .addInterceptor { chain ->
                    when (chain.request().url.queryParameter("page")) {
                        "1" -> throw java.net.UnknownHostException("dns")
                        "2" -> throw java.net.SocketTimeoutException("timeout")
                        else -> { chain.call().cancel(); throw IOException("Canceled") }
                    }
                }.build()
            for (i in 1..3) {
                runCatching { client.newCall(Request.Builder().url(buildUrl("demo.local", "/qq/search", "page=$i")).build()).execute() }
            }
            dispatcher.flush(2000)
            assertEquals(3, recorded.size)
            assertTrue(recorded[0].payloadJson.contains("dns"))
            assertEquals("timeout", recorded[1].outcome)
            assertEquals("http_cancelled", recorded[2].eventName)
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
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(200).message("OK").body("""{"code":0}""".toResponseBody("application/json".toMediaType())).build()
                }.build().traced()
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
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message(if (code == 200) "OK" else "Bad Request")
                        .body(errorBody.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()

            client.newCall(Request.Builder().url(buildUrl("api.demo.local", "/ok")).build()).execute().close()
            val failed = client.newCall(Request.Builder().url(buildUrl("api.demo.local", "/fail")).build()).execute()
            assertEquals(errorBody, failed.body!!.string())
            failed.close()

            dispatcher.flush(2000L)
            assertEquals(1, recorded.size)
            val payload = recorded.first().payloadJson
            assertTrue(payload.contains("response_body"))
            assertTrue(payload.contains("invalid"))
            assertTrue(payload.contains("50012"))
            assertFalse(payload.contains("pw123"))
            assertFalse(payload.contains("tk456"))
        } finally {
            dispatcher.shutdown()
        }
    }
}