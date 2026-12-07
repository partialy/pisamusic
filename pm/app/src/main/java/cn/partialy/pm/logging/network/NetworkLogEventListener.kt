package cn.partialy.pm.logging.network

import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.Protocol
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap

data class NetworkTimingSnapshot(
    val dnsMs: Long? = null,
    val connectMs: Long? = null,
    val tlsMs: Long? = null,
    val ttfbMs: Long? = null,
    val protocol: String? = null,
)

/**
 * 轻量网络阶段耗时采集器：只记录 DNS / connect / TLS / TTFB，绝不读取响应体。
 */
class NetworkLogEventListenerFactory : EventListener.Factory {
    private val timings = ConcurrentHashMap<Call, MutableTiming>()

    fun takeSnapshot(call: Call): NetworkTimingSnapshot? =
        timings.remove(call)?.toSnapshot()

    override fun create(call: Call): EventListener {
        val state = MutableTiming(System.nanoTime())
        timings[call] = state
        return object : EventListener() {
            override fun dnsStart(call: Call, domainName: String) {
                state.dnsStartNs = System.nanoTime()
            }

            override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
                val start = state.dnsStartNs
                if (start > 0L) state.dnsMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(0L)
            }

            override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
                state.connectStartNs = System.nanoTime()
            }

            override fun secureConnectStart(call: Call) {
                state.tlsStartNs = System.nanoTime()
            }

            override fun secureConnectEnd(call: Call, handshake: Handshake?) {
                val start = state.tlsStartNs
                if (start > 0L) state.tlsMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(0L)
            }

            override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?) {
                val start = state.connectStartNs
                if (start > 0L) state.connectMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(0L)
                state.protocol = protocol?.toString()
            }

            override fun responseHeadersStart(call: Call) {
                state.ttfbMs = ((System.nanoTime() - state.callStartNs) / 1_000_000L).coerceAtLeast(0L)
            }

            override fun callEnd(call: Call) {
                // 若拦截器未及时取走，兜底延后在下次覆盖或容量超限时清理，避免并发竞争提前抹除。
                if (timings.size > 256) timings.clear()
            }

            override fun callFailed(call: Call, ioe: IOException) {
                if (timings.size > 256) timings.clear()
            }
        }
    }

    private class MutableTiming(val callStartNs: Long) {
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
        )
    }
}
