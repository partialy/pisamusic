package cn.partialy.pm.lanlink.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class LanUdpClockPing(val pingId: Long, val cSendUs: Long)

data class LanUdpClockPong(
    val pingId: Long,
    val cSendUs: Long,
    val hRecvUs: Long,
    val hSendUs: Long,
)

/**
 * 千兆内网单包 UDP 音频（5ms / 984B，零分片、零 XOR）+ 二进制高速校时编解码（0x5043）。
 */
internal object LanUdpAudio {
    const val PROBE = "PMLU1:"
    const val PROBE_ACK = "PMLU1:OK"
    const val CLOCK_MAGIC = 0x5043 // "PC"
    const val CLOCK_TYPE_PING = 1
    const val CLOCK_TYPE_PONG = 2
    const val CLOCK_PING_BYTES = 20
    const val CLOCK_PONG_BYTES = 36
    const val MAX_AUDIO_PACKET_BYTES = 1472
    val keyPattern = Regex("[0-9a-f]{32}")

    fun encodeClockPing(pingId: Long, cSendUs: Long): ByteArray {
        val out = ByteArray(CLOCK_PING_BYTES)
        ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(CLOCK_MAGIC.toShort())
            put(LanLinkProtocol.VERSION.toByte())
            put(CLOCK_TYPE_PING.toByte())
            putLong(pingId)
            putLong(cSendUs)
        }
        return out
    }

    fun decodeClockPing(bytes: ByteArray, length: Int = bytes.size): LanUdpClockPing? {
        if (length != CLOCK_PING_BYTES || bytes.size < length) return null
        val buf = ByteBuffer.wrap(bytes, 0, length).order(ByteOrder.BIG_ENDIAN)
        if ((buf.short.toInt() and 0xFFFF) != CLOCK_MAGIC) return null
        if ((buf.get().toInt() and 0xFF) != LanLinkProtocol.VERSION) return null
        if ((buf.get().toInt() and 0xFF) != CLOCK_TYPE_PING) return null
        return LanUdpClockPing(pingId = buf.long, cSendUs = buf.long)
    }

    fun encodeClockPong(pingId: Long, cSendUs: Long, hRecvUs: Long, hSendUs: Long): ByteArray {
        val out = ByteArray(CLOCK_PONG_BYTES)
        ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(CLOCK_MAGIC.toShort())
            put(LanLinkProtocol.VERSION.toByte())
            put(CLOCK_TYPE_PONG.toByte())
            putLong(pingId)
            putLong(cSendUs)
            putLong(hRecvUs)
            putLong(hSendUs)
        }
        return out
    }

    fun decodeClockPong(bytes: ByteArray, length: Int = bytes.size): LanUdpClockPong? {
        if (length != CLOCK_PONG_BYTES || bytes.size < length) return null
        val buf = ByteBuffer.wrap(bytes, 0, length).order(ByteOrder.BIG_ENDIAN)
        if ((buf.short.toInt() and 0xFFFF) != CLOCK_MAGIC) return null
        if ((buf.get().toInt() and 0xFF) != LanLinkProtocol.VERSION) return null
        if ((buf.get().toInt() and 0xFF) != CLOCK_TYPE_PONG) return null
        return LanUdpClockPong(
            pingId = buf.long,
            cSendUs = buf.long,
            hRecvUs = buf.long,
            hSendUs = buf.long,
        )
    }
}

/** 已完成的 UDP 帧最多等一帧应对乱序。WS 按序到达，发现缺口时立即标记第一帧。 */
internal class LanFrameOrder {
    private var last = -1
    private var pending: LanLinkBinaryFrame? = null
    var lostFrames: Int = 0
        private set

    fun reset() {
        last = -1
        pending = null
        lostFrames = 0
    }

    fun accept(frame: LanLinkBinaryFrame, udp: Boolean, emit: (LanLinkBinaryFrame) -> Unit) {
        val seq = frame.header.seq
        if (seq <= last) return
        val queued = pending
        if (queued != null) {
            if (queued.header.seq == seq) return
            if (queued.header.seq < seq) flush(emit)
        }
        if (udp && last >= 0 && seq == last + 2) {
            pending = frame
            return
        }
        deliver(frame, emit)
        flush(emit)
    }

    fun flush(emit: (LanLinkBinaryFrame) -> Unit) {
        val queued = pending ?: return
        pending = null
        deliver(queued, emit)
    }

    private fun deliver(frame: LanLinkBinaryFrame, emit: (LanLinkBinaryFrame) -> Unit) {
        val h = frame.header
        val gap = if (last < 0) 0 else h.seq - last - 1
        last = h.seq
        if (gap > 0) {
            lostFrames += gap
            emit(frame.copy(header = h.copy(flags = h.flags or LanLinkProtocol.FLAG_DISCONTINUITY)))
        } else {
            emit(frame)
        }
    }
}
