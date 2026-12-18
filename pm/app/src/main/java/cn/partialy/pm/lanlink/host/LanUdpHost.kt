package cn.partialy.pm.lanlink.host

import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import cn.partialy.pm.lanlink.protocol.LanUdpAudio
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingDeque

/** 一个房间共享一个 UDP 端口和一条发送线程，同时承载单包音频直发与二进制时钟 PING/PONG。 */
internal class LanUdpHost(
    bindHost: String,
    private val clockUs: () -> Long,
    private val onProbe: (String, InetSocketAddress) -> Boolean,
    private val isAllowedClockPeer: (String) -> Boolean,
    private val onFailure: (Target?) -> Unit,
) {
    class Target(val address: InetSocketAddress) {
        @Volatile var active = true
        @Volatile var lastSeq = -1
        var heartbeatSeq = -1
    }

    private class Send(
        val bytes: ByteArray,
        val epoch: Int,
        val seq: Int,
        val expiresUs: Long,
        val targets: List<Target>,
    )

    private val socket = DatagramSocket(InetSocketAddress(bindHost, 0)).apply {
        runCatching { sendBufferSize = 256 * 1024 }
    }
    val port: Int get() = socket.localPort
    private val queue = LinkedBlockingDeque<Send>(LanLinkProtocol.HOST_CLIENT_SEND_QUEUE_MAX_FRAMES)
    private val sender = Thread({ sendLoop() }, "LanLinkUdpSend").apply { isDaemon = true }
    private val receiver = Thread({ receiveLoop() }, "LanLinkUdpProbe").apply { isDaemon = true }
    @Volatile private var minEpoch = 0

    fun start() {
        sender.start()
        receiver.start()
    }

    fun reset(epoch: Int) {
        minEpoch = epoch
        queue.clear()
    }

    fun close() {
        socket.close()
        sender.interrupt()
        queue.clear()
    }

    fun enqueue(bytes: ByteArray, epoch: Int, seq: Int, expiresUs: Long, targets: List<Target>): Int {
        val message = Send(bytes, epoch, seq, expiresUs, targets)
        var dropped = 0
        while (!queue.offerLast(message)) {
            dropped += queue.pollFirst()?.targets?.size ?: 0
        }
        return dropped
    }

    private fun sendLoop() {
        val packet = DatagramPacket(ByteArray(0), 0)
        while (!socket.isClosed) {
            val message = try {
                queue.takeFirst()
            } catch (_: InterruptedException) {
                break
            }
            if (message.epoch < minEpoch || message.expiresUs <= clockUs()) continue
            packet.setData(message.bytes, 0, message.bytes.size)
            for (target in message.targets) {
                if (!target.active || message.epoch < minEpoch) continue
                try {
                    packet.socketAddress = target.address
                    socket.send(packet)
                    target.lastSeq = message.seq
                } catch (_: Exception) {
                    if (!socket.isClosed) onFailure(target)
                }
            }
        }
    }

    private fun receiveLoop() {
        val bytes = ByteArray(128)
        val packet = DatagramPacket(bytes, bytes.size)
        val ackBytes = LanUdpAudio.PROBE_ACK.toByteArray(Charsets.US_ASCII)
        while (!socket.isClosed) {
            try {
                packet.length = bytes.size
                socket.receive(packet)
            } catch (_: Exception) {
                if (!socket.isClosed) onFailure(null)
                break
            }
            val hRecvUs = clockUs()
            val len = packet.length
            if (len == LanUdpAudio.CLOCK_PING_BYTES &&
                bytes[0] == 0x50.toByte() && bytes[1] == 0x43.toByte()
            ) {
                val peerIp = packet.address?.hostAddress ?: continue
                if (!isAllowedClockPeer(peerIp)) continue
                val ping = LanUdpAudio.decodeClockPing(bytes, len) ?: continue
                val pong = LanUdpAudio.encodeClockPong(ping.pingId, ping.cSendUs, hRecvUs, clockUs())
                runCatching { socket.send(DatagramPacket(pong, pong.size, packet.address, packet.port)) }
                continue
            }
            if (len != LanUdpAudio.PROBE.length + 32) continue
            val probe = String(bytes, 0, len, Charsets.US_ASCII)
            if (!probe.startsWith(LanUdpAudio.PROBE)) continue
            if (onProbe(probe.removePrefix(LanUdpAudio.PROBE), InetSocketAddress(packet.address, packet.port))) {
                runCatching { socket.send(DatagramPacket(ackBytes, ackBytes.size, packet.address, packet.port)) }
            }
        }
    }
}
