package cn.partialy.pm.lanlink

import cn.partialy.pm.lanlink.protocol.LanLinkBinaryCodec
import cn.partialy.pm.lanlink.protocol.LanLinkBinaryHeader
import cn.partialy.pm.lanlink.protocol.LanLinkDriftZone
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import cn.partialy.pm.lanlink.protocol.LanLinkSyncConfig
import cn.partialy.pm.lanlink.protocol.LanLinkSyncMath
import cn.partialy.pm.lanlink.protocol.LanUdpAudio
import com.google.gson.JsonParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LanLinkProtocolTest {
    private fun loadTestVectorsFile(): File {
        val candidates = listOf(
            File("../shared/lan-link/test-vectors.json"),
            File("../../shared/lan-link/test-vectors.json"),
            File("shared/lan-link/test-vectors.json"),
        )
        return candidates.first { it.isFile }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    @Test
    fun udpClockPacketsMatchSharedContract() {
        val vector = JsonParser.parseString(loadTestVectorsFile().readText()).asJsonObject.getAsJsonObject("udpClockV1")
        val pingObj = vector.getAsJsonObject("ping")
        val pingBytes = LanUdpAudio.encodeClockPing(pingObj.get("pingId").asLong, pingObj.get("cSendUs").asLong)
        assertEquals(LanUdpAudio.CLOCK_PING_BYTES, pingBytes.size)
        assertEquals(pingObj.get("expectedHex").asString, pingBytes.toHex())
        val decodedPing = LanUdpAudio.decodeClockPing(pingBytes)
        assertNotNull(decodedPing)
        assertEquals(pingObj.get("pingId").asLong, decodedPing!!.pingId)
        assertEquals(pingObj.get("cSendUs").asLong, decodedPing.cSendUs)

        val pongObj = vector.getAsJsonObject("pong")
        val pongBytes = LanUdpAudio.encodeClockPong(
            pongObj.get("pingId").asLong,
            pongObj.get("cSendUs").asLong,
            pongObj.get("hRecvUs").asLong,
            pongObj.get("hSendUs").asLong,
        )
        assertEquals(LanUdpAudio.CLOCK_PONG_BYTES, pongBytes.size)
        assertEquals(pongObj.get("expectedHex").asString, pongBytes.toHex())
        val decodedPong = LanUdpAudio.decodeClockPong(pongBytes)
        assertNotNull(decodedPong)
        assertEquals(pongObj.get("hRecvUs").asLong, decodedPong!!.hRecvUs)
        assertEquals(pongObj.get("hSendUs").asLong, decodedPong.hSendUs)
    }

    @Test
    fun binaryFrameVectorsMatchSharedContract() {
        val root = JsonParser.parseString(loadTestVectorsFile().readText()).asJsonObject
        val frames = root.getAsJsonArray("binaryFrames")
        for (el in frames) {
            val item = el.asJsonObject
            val h = item.getAsJsonObject("header")
            val samples = item.getAsJsonArray("pcmS16LeSamples")
            val pcmBuf = ByteBuffer.allocate(samples.size() * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (s in samples) pcmBuf.putShort(s.asShort)
            val payload = pcmBuf.array()

            val header = LanLinkBinaryHeader(
                version = h.get("version").asInt,
                frameType = h.get("frameType").asInt,
                codec = h.get("codec").asInt,
                flags = h.get("flags").asInt,
                sampleCount = h.get("sampleCount").asInt,
                epoch = h.get("epoch").asInt,
                seq = h.get("seq").asInt,
                playAtHostUs = h.get("playAtHostUs").asLong,
            )
            val encoded = LanLinkBinaryCodec.encode(header, payload)
            assertEquals(item.get("expectedHex").asString, encoded.toHex())

            val decoded = LanLinkBinaryCodec.decode(encoded)
            assertNotNull(decoded)
            assertEquals(header, decoded!!.header)
            assertArrayEquals(payload, decoded.payload)
        }
    }

    @Test
    fun decodeRejectsInvalidMagicOrTruncatedPayload() {
        val bad = ByteArray(LanLinkProtocol.BINARY_HEADER_BYTES)
        assertNull(LanLinkBinaryCodec.decode(bad))

        val truncated = LanLinkBinaryCodec.encode(
            LanLinkBinaryHeader(
                frameType = LanLinkProtocol.FRAME_TYPE_AUDIO,
                sampleCount = 4,
                epoch = 1,
                seq = 0,
                playAtHostUs = 1000L,
            ),
            ByteArray(4), // 需要 4 * 2 * 2 = 16 字节
        )
        assertNull(LanLinkBinaryCodec.decode(truncated))
    }

    @Test
    fun clockAndDriftMathMatchSharedContract() {
        val root = JsonParser.parseString(loadTestVectorsFile().readText()).asJsonObject
        for (el in root.getAsJsonArray("clockSyncCases")) {
            val c = el.asJsonObject
            val sample = LanLinkSyncMath.computeClockSample(
                cSendUs = c.get("cSendUs").asLong,
                hRecvUs = c.get("hRecvUs").asLong,
                hSendUs = c.get("hSendUs").asLong,
                cRecvUs = c.get("cRecvUs").asLong,
            )
            assertEquals(c.get("expectedRttUs").asLong, sample.rttUs)
            assertEquals(c.get("expectedOffsetUs").asLong, sample.offsetUs)
        }

        for (el in root.getAsJsonArray("driftDecisionCases")) {
            val d = el.asJsonObject
            val zone = LanLinkSyncMath.classifyDriftZone(
                driftMs = d.get("driftMs").asDouble,
                driftToleranceMs = d.get("driftToleranceMs").asInt,
            )
            assertEquals(LanLinkDriftZone.valueOf(d.get("expectedZone").asString), zone)
        }
    }

    @Test
    fun syncConfigClampsToProtocolBounds() {
        val low = LanLinkSyncConfig(driftToleranceMs = 1, syncBufferMs = 10).clamped()
        assertEquals(LanLinkProtocol.DRIFT_TOLERANCE_MIN_MS, low.driftToleranceMs)
        assertEquals(LanLinkProtocol.SYNC_BUFFER_MIN_MS, low.syncBufferMs)

        val high = LanLinkSyncConfig(driftToleranceMs = 999, syncBufferMs = 5000).clamped()
        assertEquals(LanLinkProtocol.DRIFT_TOLERANCE_MAX_MS, high.driftToleranceMs)
        assertEquals(LanLinkProtocol.SYNC_BUFFER_MAX_MS, high.syncBufferMs)
    }
}
