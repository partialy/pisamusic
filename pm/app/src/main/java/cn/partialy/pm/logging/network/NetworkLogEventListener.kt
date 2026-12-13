package cn.partialy.pm.logging.network

import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.Protocol
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import cn.partialy.pm.logging.trace.LogTraceTag
import cn.partialy.pm.logging.trace.withDiagnosticTrace
import cn.partialy.pm.logging.trace.RequestTraceContext

data class NetworkTimingSnapshot(
    val dnsMs: Long? = null,
    val connectMs: Long? = null,
    val tlsMs: Long? = null,
    val ttfbMs: Long? = null,
    val protocol: String? = null,
    val stage: String? = null,
)

/**
 * 轻量网络阶段耗时采集器：只记录 DNS / connect / TLS / TTFB，绝不读取响应体。
 */
class NetworkLogEventListenerFactory : EventListener.Factory {
    private val timings = java.util.Collections.synchronizedMap(java.util.WeakHashMap<Call, MutableTiming>())

    fun takeSnapshot(call: Call): NetworkTimingSnapshot? =
        timings[call]?.toSnapshot()

    fun traceFor(call: Call): LogTraceTag? = timings[call]?.tag

    fun markHeadersLogged(call: Call, clientName: String) { timings[call]?.loggedClient = clientName }

    override fun create(call: Call): EventListener {
        val state = MutableTiming(System.nanoTime(), call.request().withDiagnosticTrace().tag(LogTraceTag::class.java))
        timings[call] = state
        return object : EventListener() {
            override fun dnsStart(call: Call, domainName: String) {
                state.stage = "dns"
                state.dnsStartNs = System.nanoTime()
            }

            override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
                val start = state.dnsStartNs
                if (start > 0L) state.dnsMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(0L)
            }

            override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
                state.stage = "connect"
                state.connectStartNs = System.nanoTime()
            }

            override fun secureConnectStart(call: Call) {
                state.stage = "tls"
                state.tlsStartNs = System.nanoTime()
            }

            override fun secureConnectEnd(call: Call, handshake: Handshake?) {
                val start = state.tlsStartNs
                if (start > 0L) state.tlsMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(0L)
            }

            override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?) {
                val start = state.connectStartNs
                if (start > 0L) state.connectMs = (((if (state.tlsStartNs > start) state.tlsStartNs else System.nanoTime()) - start) / 1_000_000L).coerceAtLeast(0L)
                state.protocol = protocol?.toString()
            }

            override fun requestHeadersStart(call: Call) { state.stage = "request_headers" }
            override fun requestBodyStart(call: Call) { state.stage = "request_body" }
            override fun requestHeadersEnd(call: Call, request: okhttp3.Request) { state.stage = "response_headers" }
            override fun requestBodyEnd(call: Call, byteCount: Long) { state.stage = "response_headers" }
            override fun responseHeadersStart(call: Call) {
                state.stage = "response_headers"
                }

            override fun responseHeadersEnd(call: Call, response: okhttp3.Response) {
                state.ttfbMs = ((System.nanoTime() - state.callStartNs) / 1_000_000L).coerceAtLeast(0L)
            }

            override fun responseBodyStart(call: Call) { state.stage = "response_body" }

            override fun callEnd(call: Call) { /* weak keys retain timing until interceptor observes it */ }

            override fun callFailed(call: Call, ioe: IOException) {
                val client = state.loggedClient ?: return
                val tag = state.tag ?: return
                if (NetworkLogPolicy.shouldSkipRequest(call.request())) return
                runCatching {
                    val timeout = ioe is java.net.SocketTimeoutException || ioe is java.io.InterruptedIOException && ioe.message?.contains("timeout", true) == true
                    val cancelled = !timeout && call.isCanceled()
                    val duration = (System.nanoTime() - state.callStartNs) / 1_000_000L
                    cn.partialy.pm.logging.PmLoggerRuntime.getOrNull()?.log(
                        category = tag.category,
                        level = if (cancelled) cn.partialy.pm.logging.LogLevel.INFO else cn.partialy.pm.logging.LogLevel.ERROR,
                        eventName = if (cancelled) "http_cancelled" else "http_body_failed",
                        trace = tag.context, source = tag.source ?: HttpFailureDetails.source(call.request()),
                        outcome = if (cancelled) "cancelled" else if (timeout) "timeout" else "failed",
                        accountScope = tag.accountScope ?: cn.partialy.pm.logging.LogEvent.ACCOUNT_SCOPE_GUEST,
                        durationMs = duration, errorCode = if (timeout) "TIMEOUT" else ioe.javaClass.simpleName,
                        fields = mapOf("client" to client, "host" to call.request().url.host, "method" to call.request().method,
                            "path" to HttpFailureDetails.safePath(call.request()), "failure_stage" to "response_body", "error_type" to ioe.javaClass.simpleName,
                            "error_message" to HttpFailureDetails.message(ioe.message)),
                    )
                }
            }
        }
    }

    private class MutableTiming(val callStartNs: Long, val tag: LogTraceTag?) {
        @Volatile var loggedClient: String? = null
        @Volatile var stage: String = "queued"
        @Volatile var dnsStartNs: Long = 0L
        @Volatile var connectStartNs: Long = 0L
        @Volatile var tlsStartNs: Long = 0L
        @Volatile var dnsMs: Long? = null
        @Volatile var connectMs: Long? = null
        @Volatile var tlsMs: Long? = null
        @Volatile var ttfbMs: Long? = null
        @Volatile var protocol: String? = null

        fun toSnapshot() = NetworkTimingSnapshot(
            dnsMs = dnsMs,
            connectMs = connectMs,
            tlsMs = tlsMs,
            ttfbMs = ttfbMs,
            protocol = protocol,
            stage = stage,
        )
    }
}
