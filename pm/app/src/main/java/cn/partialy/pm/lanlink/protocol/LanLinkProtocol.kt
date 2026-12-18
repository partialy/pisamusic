package cn.partialy.pm.lanlink.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Pisa Music LAN Link Protocol v1 (pm-lan-link/1)
 * Android (pm) 端协议常量、数据模型、时钟/纠偏纯函数与 24B 二进制音频帧编解码器。
 */
object LanLinkProtocol {
    const val VERSION: Int = 1
    const val UDP_MAGIC: String = "PMLK"
    const val UDP_DISCOVERY_PORT: Int = 41234
    const val DEFAULT_WS_PORT: Int = 41235
    const val MDNS_SERVICE_TYPE: String = "_pisamusic-lan._tcp."
    const val WS_PATH: String = "/lan-link/v1"
    const val COVER_PATH_PREFIX: String = "/lan-link/v1/cover/"
    const val QR_SCHEME: String = "pisamusic://lan-link"

    const val AUDIO_CODEC_NAME: String = "pcm_s16le"
    const val AUDIO_SAMPLE_RATE: Int = 48_000
    const val AUDIO_CHANNELS: Int = 2
    const val AUDIO_BITS_PER_SAMPLE: Int = 16
    const val AUDIO_FRAME_DURATION_MS: Int = 5
    const val AUDIO_SAMPLES_PER_CH_PER_FRAME: Int = 240
    const val AUDIO_PCM_BYTES_PER_FRAME: Int = 960
    const val AUDIO_MAX_SAMPLES_PER_CH_PER_FRAME: Int = 960

    const val BINARY_MAGIC: Int = 0x504D
    const val BINARY_HEADER_BYTES: Int = 24

    const val FRAME_TYPE_AUDIO: Int = 0x01
    const val FRAME_TYPE_SILENCE_KEEPALIVE: Int = 0x02
    const val FRAME_TYPE_CALIBRATION_PULSE: Int = 0x03
    const val FRAME_TYPE_END_OF_STREAM: Int = 0x04

    const val CODEC_PCM_S16LE_48K_2CH: Int = 0x01
    const val CODEC_OPUS_V2_RESERVED: Int = 0x02

    const val FLAG_EPOCH_START: Int = 0x01
    const val FLAG_DISCONTINUITY: Int = 0x02

    const val DRIFT_TOLERANCE_MIN_MS: Int = 5
    const val DRIFT_TOLERANCE_MAX_MS: Int = 50
    const val DRIFT_TOLERANCE_DEFAULT_MS: Int = 15

    const val SYNC_BUFFER_MIN_MS: Int = 40
    const val SYNC_BUFFER_MAX_MS: Int = 400
    const val SYNC_BUFFER_DEFAULT_MS: Int = 80

    const val DEVICE_OFFSET_MIN_MS: Int = -300
    const val DEVICE_OFFSET_MAX_MS: Int = 300

    const val DEADBAND_MAX_MS: Double = 0.5
    const val DEADBAND_TOLERANCE_RATIO: Double = 0.05
    const val SOFT_RESAMPLE_MAX_DELTA_RATIO: Double = 0.001
    const val HOST_CLIENT_SEND_QUEUE_MAX_FRAMES: Int = 64
}

enum class LanLinkRole { IDLE, HOST, CLIENT }

enum class LanLinkSyncState { CALIBRATING, BUFFERING, SYNCED, RESYNCING }

enum class LanLinkDriftZone { DEADBAND, SOFT_RESAMPLE, HARD_RESYNC }

data class LanLinkNowPlayingBrief(
    val title: String = "",
    val artist: String = "",
    val playing: Boolean = false,
)

data class UdpHostAnnounce(
    val magic: String = LanLinkProtocol.UDP_MAGIC,
    val v: Int = LanLinkProtocol.VERSION,
    val type: String = "host_announce",
    val hostId: String = "",
    val deviceName: String = "",
    val platform: String = "android",
    val appVersion: String = "",
    val wsPort: Int = LanLinkProtocol.DEFAULT_WS_PORT,
    val pinRequired: Boolean = false,
    val clientCount: Int = 0,
    val maxClients: Int = 8,
    val nowPlaying: LanLinkNowPlayingBrief? = null,
    val sentAtUs: Long = 0L,
)

data class UdpClientProbe(
    val magic: String = LanLinkProtocol.UDP_MAGIC,
    val v: Int = LanLinkProtocol.VERSION,
    val type: String = "client_probe",
    val clientId: String = "",
    val platform: String = "android",
    val minVersion: Int = LanLinkProtocol.VERSION,
    val maxVersion: Int = LanLinkProtocol.VERSION,
)

data class UdpHostBye(
    val magic: String = LanLinkProtocol.UDP_MAGIC,
    val v: Int = LanLinkProtocol.VERSION,
    val type: String = "host_bye",
    val hostId: String = "",
)

data class LanLinkSyncConfig(
    val driftToleranceMs: Int = LanLinkProtocol.DRIFT_TOLERANCE_DEFAULT_MS,
    val syncBufferMs: Int = LanLinkProtocol.SYNC_BUFFER_DEFAULT_MS,
) {
    fun clamped(): LanLinkSyncConfig = copy(
        driftToleranceMs = driftToleranceMs.coerceIn(
            LanLinkProtocol.DRIFT_TOLERANCE_MIN_MS,
            LanLinkProtocol.DRIFT_TOLERANCE_MAX_MS,
        ),
        syncBufferMs = syncBufferMs.coerceIn(
            LanLinkProtocol.SYNC_BUFFER_MIN_MS,
            LanLinkProtocol.SYNC_BUFFER_MAX_MS,
        ),
    )
}

data class LanLinkAudioFormat(
    val codec: String = LanLinkProtocol.AUDIO_CODEC_NAME,
    val sampleRate: Int = LanLinkProtocol.AUDIO_SAMPLE_RATE,
    val channels: Int = LanLinkProtocol.AUDIO_CHANNELS,
    val bitsPerSample: Int = LanLinkProtocol.AUDIO_BITS_PER_SAMPLE,
    val frameDurationMs: Int = LanLinkProtocol.AUDIO_FRAME_DURATION_MS,
)

data class LanLinkPlaybackSnapshot(
    val status: String = "STOPPED",
    val positionMs: Long = 0L,
    val hostTimeUs: Long = 0L,
    val playbackRate: Float = 1.0f,
)

data class LanLinkTrackSnapshot(
    val trackId: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val sourceBadge: String? = null,
    val coverPath: String? = null,
)

data class LanLinkMemberSummary(
    val clientId: String = "",
    val deviceName: String = "",
    val platform: String = "android",
    val ip: String = "",
    val state: String = LanLinkSyncState.CALIBRATING.name,
    val rttMs: Double = 0.0,
    val driftMs: Double = 0.0,
    val deviceOffsetMs: Int = 0,
    val muted: Boolean = false,
    val transport: String = "WS",
)

data class LanLinkClockSample(
    val rttUs: Long,
    val offsetUs: Long,
)

data class LanLinkBinaryHeader(
    val version: Int = LanLinkProtocol.VERSION,
    val frameType: Int,
    val codec: Int = LanLinkProtocol.CODEC_PCM_S16LE_48K_2CH,
    val flags: Int = 0,
    val sampleCount: Int,
    val epoch: Int,
    val seq: Int,
    val playAtHostUs: Long,
)

data class LanLinkBinaryFrame(
    val header: LanLinkBinaryHeader,
    val payload: ByteArray,
)

object LanLinkSyncMath {
    fun computeClockSample(
        cSendUs: Long,
        hRecvUs: Long,
        hSendUs: Long,
        cRecvUs: Long,
    ): LanLinkClockSample {
        val rttUs = ((cRecvUs - cSendUs) - (hSendUs - hRecvUs)).coerceAtLeast(0L)
        val offsetUs = (((hRecvUs - cSendUs) + (hSendUs - cRecvUs)) / 2.0).roundToLong()
        return LanLinkClockSample(rttUs = rttUs, offsetUs = offsetUs)
    }

    fun classifyDriftZone(driftMs: Double, driftToleranceMs: Int): LanLinkDriftZone {
        val absDrift = abs(driftMs)
        val deadband = min(
            LanLinkProtocol.DEADBAND_MAX_MS,
            driftToleranceMs * LanLinkProtocol.DEADBAND_TOLERANCE_RATIO,
        )
        return when {
            absDrift <= deadband -> LanLinkDriftZone.DEADBAND
            absDrift <= driftToleranceMs -> LanLinkDriftZone.SOFT_RESAMPLE
            else -> LanLinkDriftZone.HARD_RESYNC
        }
    }
}

object LanLinkBinaryCodec {
    fun encode(header: LanLinkBinaryHeader, payload: ByteArray): ByteArray {
        val out = ByteArray(LanLinkProtocol.BINARY_HEADER_BYTES + payload.size)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        buf.putShort(LanLinkProtocol.BINARY_MAGIC.toShort())
        buf.put(header.version.toByte())
        buf.put(header.frameType.toByte())
        buf.put(header.codec.toByte())
        buf.put(header.flags.toByte())
        buf.putShort(header.sampleCount.toShort())
        buf.putInt(header.epoch)
        buf.putInt(header.seq)
        buf.putLong(header.playAtHostUs)
        if (payload.isNotEmpty()) {
            buf.put(payload)
        }
        return out
    }

    fun decode(bytes: ByteArray): LanLinkBinaryFrame? {
        if (bytes.size < LanLinkProtocol.BINARY_HEADER_BYTES) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val magic = buf.short.toInt() and 0xFFFF
        if (magic != LanLinkProtocol.BINARY_MAGIC) return null
        val version = buf.get().toInt() and 0xFF
        if (version != LanLinkProtocol.VERSION) return null
        val frameType = buf.get().toInt() and 0xFF
        val codec = buf.get().toInt() and 0xFF
        val flags = buf.get().toInt() and 0xFF
        val sampleCount = buf.short.toInt() and 0xFFFF
        val epoch = buf.int
        val seq = buf.int
        val playAtHostUs = buf.long

        val payloadSize = bytes.size - LanLinkProtocol.BINARY_HEADER_BYTES
        if (codec != LanLinkProtocol.CODEC_PCM_S16LE_48K_2CH || epoch < 0 || seq < 0 || playAtHostUs < 0) return null
        when (frameType) {
            LanLinkProtocol.FRAME_TYPE_AUDIO, LanLinkProtocol.FRAME_TYPE_CALIBRATION_PULSE -> {
                if (sampleCount !in 1..LanLinkProtocol.AUDIO_MAX_SAMPLES_PER_CH_PER_FRAME ||
                    payloadSize != sampleCount * LanLinkProtocol.AUDIO_CHANNELS * 2
                ) return null
            }
            LanLinkProtocol.FRAME_TYPE_SILENCE_KEEPALIVE, LanLinkProtocol.FRAME_TYPE_END_OF_STREAM -> {
                if (payloadSize != 0 || sampleCount != 0) return null
            }
            else -> return null
        }
        val payload = bytes.copyOfRange(LanLinkProtocol.BINARY_HEADER_BYTES, bytes.size)
        return LanLinkBinaryFrame(
            header = LanLinkBinaryHeader(
                version = version,
                frameType = frameType,
                codec = codec,
                flags = flags,
                sampleCount = sampleCount,
                epoch = epoch,
                seq = seq,
                playAtHostUs = playAtHostUs,
            ),
            payload = payload,
        )
    }
}
