package cn.partialy.pm.lanlink.client

import cn.partialy.pm.lanlink.protocol.LanLinkBinaryCodec
import cn.partialy.pm.lanlink.protocol.LanLinkBinaryFrame
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import cn.partialy.pm.lanlink.protocol.LanUdpAudio
import cn.partialy.pm.lanlink.protocol.LanUdpClockPong
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** 仅接收当前 WS 已配对主机 IP 与协商端口的 5ms 单包 UDP 音频与二进制 PONG 校时包。 */
internal class LanUdpReceiver(
    private val clockUs: () -> Long,
    private val onConfirmed: (LanUdpReceiver) -> Unit,
    private val onClockPong: (LanUdpReceiver, LanUdpClockPong, Long) -> Unit,
    private val onFrame: (LanUdpReceiver, LanLinkBinaryFrame) -> Unit,
    private val onIdle: (LanUdpReceiver) -> Unit,
    private val onFallback: (LanUdpReceiver) -> Unit,
) {
    private val closed = AtomicBoolean(false)
    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var hostAddress: InetAddress? = null
    @Volatile private var hostPort: Int = 0
    @Volatile private var confirmed = false
    @Volatile private var noDataSinceUs = 0L
    private var lossWindowUs = 0L
    private var lossCount = 0

    fun start(host: String, port: Int, key: String) {
        if (port !in 1..65535 || !LanUdpAudio.keyPattern.matches(key) ||
            host.split('.').let { it.size != 4 || it.any { part -> part.toIntOrNull() !in 0..255 } }
        ) {
            fail()
            return
        }
        Thread({
            try {
                DatagramSocket().use { sock ->
                    socket = sock
                    runCatching { sock.receiveBufferSize = 256 * 1024 }
                    if (closed.get()) return@use
                    val addr = InetAddress.getByName(host)
                    hostAddress = addr
                    hostPort = port
                    sock.connect(addr, port)
                    sock.soTimeout = 6
                    val probe = (LanUdpAudio.PROBE + key).toByteArray(Charsets.US_ASCII)
                    val ackBytes = LanUdpAudio.PROBE_ACK.toByteArray(Charsets.US_ASCII)
                    val packet = DatagramPacket(
                        ByteArray(LanUdpAudio.MAX_AUDIO_PACKET_BYTES + 1),
                        LanUdpAudio.MAX_AUDIO_PACKET_BYTES + 1,
                    )
                    var attempts = 0
                    var nextProbe = 0L
                    while (!closed.get()) {
                        val now = clockUs()
                        if (!confirmed && now >= nextProbe) {
                            if (++attempts > 6) {
                                fail()
                                break
                            }
                            sock.send(DatagramPacket(probe, probe.size, addr, port))
                            nextProbe = now + 250_000L
                        }
                        try {
                            packet.length = packet.data.size
                            sock.receive(packet)
                        } catch (_: SocketTimeoutException) {
                            onIdle(this)
                            continue
                        }
                        val cRecvUs = clockUs()
                        val len = packet.length
                        val data = packet.data
                        if (len == ackBytes.size &&
                            data.sliceArray(0 until len).contentEquals(ackBytes)
                        ) {
                            confirm()
                            continue
                        }
                        if (len == LanUdpAudio.CLOCK_PONG_BYTES &&
                            data[0] == 0x50.toByte() && data[1] == 0x43.toByte()
                        ) {
                            val pong = LanUdpAudio.decodeClockPong(data, len)
                            if (pong != null) onClockPong(this, pong, cRecvUs)
                            continue
                        }
                        if (len in LanLinkProtocol.BINARY_HEADER_BYTES..LanUdpAudio.MAX_AUDIO_PACKET_BYTES &&
                            data[0] == 0x50.toByte() && data[1] == 0x4d.toByte()
                        ) {
                            val frame = LanLinkBinaryCodec.decode(data.copyOf(len)) ?: continue
                            noDataSinceUs = 0L
                            onFrame(this, frame)
                        }
                    }
                }
            } catch (_: Exception) {
                fail()
            }
        }, "LanLinkUdpReceive").apply { isDaemon = true }.start()
    }

    fun sendClockPing(pingId: Long, cSendUs: Long): Boolean {
        val sock = socket ?: return false
        val addr = hostAddress ?: return false
        if (!confirmed || closed.get() || hostPort <= 0) return false
        return runCatching {
            val payload = LanUdpAudio.encodeClockPing(pingId, cSendUs)
            sock.send(DatagramPacket(payload, payload.size, addr, hostPort))
            true
        }.getOrDefault(false)
    }

    fun heartbeat(hasAudio: Boolean) {
        confirm()
        // 暂停期间没有携带序号的心跳，不因长时间静音而回退。
        if (!hasAudio) return
        val now = clockUs()
        if (noDataSinceUs == 0L) noDataSinceUs = now
        if (now - noDataSinceUs >= 1_500_000L) fail()
    }

    fun lost(count: Int) {
        if (count <= 0) return
        val now = clockUs()
        if (now - lossWindowUs >= 2_000_000L) {
            lossWindowUs = now
            lossCount = 0
        }
        lossCount += count
        if (lossCount >= 40) fail()
    }

    fun reset(epoch: Int) {
        noDataSinceUs = 0L
        lossWindowUs = 0L
        lossCount = 0
    }

    fun close() {
        closed.set(true)
        socket?.close()
    }

    private fun confirm() {
        if (!confirmed) {
            confirmed = true
            onConfirmed(this)
        }
    }

    private fun fail() {
        if (closed.compareAndSet(false, true)) {
            socket?.close()
            onFallback(this)
        }
    }
}
