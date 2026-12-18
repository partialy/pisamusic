package cn.partialy.pm.lanlink

import cn.partialy.pm.lanlink.client.LanLinkClientSession
import cn.partialy.pm.lanlink.client.LanLinkClientSnapshot
import cn.partialy.pm.lanlink.client.LanLinkConnectParams
import cn.partialy.pm.lanlink.discovery.HostAnnounceInfo
import cn.partialy.pm.lanlink.discovery.LanDiscoveryManager
import cn.partialy.pm.lanlink.host.LanLinkHostService
import cn.partialy.pm.lanlink.protocol.LanFrameOrder
import cn.partialy.pm.lanlink.protocol.LanLinkBinaryFrame
import cn.partialy.pm.lanlink.protocol.LanLinkBinaryHeader
import cn.partialy.pm.lanlink.protocol.LanLinkDriftZone
import cn.partialy.pm.lanlink.protocol.LanLinkNowPlayingBrief
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import cn.partialy.pm.lanlink.protocol.LanLinkSyncConfig
import cn.partialy.pm.lanlink.sync.ClockFilterSnapshot
import cn.partialy.pm.lanlink.sync.MonotonicClockFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

class LanLinkCoreTest {
    private val loopbackIp = listOf("127", "0", "0", "1").joinToString(".")

    @Test
    fun clockFilterIgnoresRttSpikeAndComputesDriftActions() {
        val filter = MonotonicClockFilter(windowSize = 10, bestCount = 3, minCalibratedSamples = 3)
        // 真实偏差 +5,000,000 us
        filter.addTimestampExchange(1_000_000L, 6_001_500L, 6_001_700L, 1_003_200L) // rtt 3000
        filter.addTimestampExchange(2_000_000L, 7_001_200L, 7_001_400L, 2_002_600L) // rtt 2400
        // 模拟上行突刺 80ms
        filter.addTimestampExchange(3_000_000L, 8_081_000L, 8_081_200L, 3_082_400L) // rtt 82200
        val snap = filter.addTimestampExchange(4_000_000L, 9_001_000L, 9_001_100L, 4_002_100L) // rtt 2000

        assertTrue(snap.calibrated)
        assertTrue(abs(snap.offsetUs - 5_000_000L) < 500L)

        val deadband = MonotonicClockFilter.computeDriftControl(0.3, 15)
        assertEquals(LanLinkDriftZone.DEADBAND, deadband.zone)
        assertEquals(1.0, deadband.playbackRate, 0.0)
        assertFalse(deadband.hardResync)

        val lag = MonotonicClockFilter.computeDriftControl(4.0, 15)
        assertEquals(LanLinkDriftZone.SOFT_RESAMPLE, lag.zone)
        assertTrue(lag.playbackRate in 1.00001..1.001)

        val lead = MonotonicClockFilter.computeDriftControl(-4.0, 15)
        assertEquals(LanLinkDriftZone.SOFT_RESAMPLE, lead.zone)
        assertTrue(lead.playbackRate in 0.999..0.99999)

        val over = MonotonicClockFilter.computeDriftControl(20.0, 15)
        assertEquals(LanLinkDriftZone.HARD_RESYNC, over.zone)
        assertTrue(over.hardResync)
    }

    @Test
    fun clockFilterEstimatesCrystalSkewInPpm() {
        val filter = MonotonicClockFilter(windowSize = 20, bestCount = 6, minCalibratedSamples = 3)
        for (sec in 0..6) {
            val cSend = 1_000_000L + sec * 1_000_000L
            val trueOffset = 5_000_000L + sec * 50L
            filter.addTimestampExchange(cSend, cSend + trueOffset + 500L, cSend + trueOffset + 600L, cSend + 1_100L)
        }
        val snap = filter.snapshot()
        assertTrue(snap.calibrated)
        assertTrue("Expected positive skewPpm, got ${snap.skewPpm}", snap.skewPpm in 5.0..60.0)
    }

    @Test
    fun discoveryAnnouncesAndCleansUpOnBye() {
        val port = 43334
        val host = LanDiscoveryManager(
            context = null,
            udpPort = port,
            bindPort = port,
            hostOfflineTtlMs = 2_000L,
            overrideTargets = listOf(loopbackIp),
        )
        val client = LanDiscoveryManager(
            context = null,
            udpPort = port,
            bindPort = 0,
            hostOfflineTtlMs = 2_000L,
            overrideTargets = listOf(loopbackIp),
        )
        try {
            host.startHostAnnounce {
                HostAnnounceInfo(
                    hostId = "pm-host-01",
                    deviceName = "Xiaomi 15",
                    platform = "android",
                    appVersion = "3.4.0",
                    wsPort = 41235,
                    pinRequired = true,
                    clientCount = 0,
                    maxClients = 8,
                    nowPlaying = LanLinkNowPlayingBrief("晴天", "周杰伦", true),
                )
            }
            client.startScanning("pm-client-01")
            val found = waitUntil(3_000L) { client.discoveredHosts.value.any { it.hostId == "pm-host-01" } }
            assertTrue("Expected to discover host via UDP", found)
            assertEquals("Xiaomi 15", client.discoveredHosts.value.first().deviceName)

            host.stopHostAnnounce("pm-host-01")
            val cleared = waitUntil(3_000L) { client.discoveredHosts.value.isEmpty() }
            assertTrue("Expected host list cleared after host_bye", cleared)
        } finally {
            client.dispose()
            host.dispose()
        }
    }

    @Test
    fun udpHostAndClientEndToEndAuthClockAudioAndKick() = verifySession(udp = true)

    @Test
    fun wsHostAndClientEndToEndAuthClockAudioAndKick() = verifySession(udp = false)

    private fun verifySession(udp: Boolean) {
        val host = LanLinkHostService(
            hostId = "pm-e2e-host",
            deviceName = "Phone Host",
            preferredPort = 0,
            bindHost = loopbackIp,
            pinRequired = true,
            pinCode = "4821",
        )
        val boundPort = host.start()

        val badRejectLatch = CountDownLatch(1)
        val rejectCodeRef = AtomicReference("")
        val badClient = LanLinkClientSession(
            clientId = "bad-pm",
            deviceName = "Bad Phone",
            autoReconnect = false,
        ).apply {
            listener = object : LanLinkClientSession.Listener {
                override fun onRejected(code: String, message: String) {
                    rejectCodeRef.set(code)
                    badRejectLatch.countDown()
                }
            }
        }

        val welcomeLatch = CountDownLatch(1)
        val calibratedLatch = CountDownLatch(1)
        val configLatch = CountDownLatch(1)
        val configRef = AtomicReference<LanLinkSyncConfig?>()
        val frames = CopyOnWriteArrayList<LanLinkBinaryFrame>()
        val framesLatch = CountDownLatch(2)
        val kickedLatch = CountDownLatch(1)
        val kickedTypeRef = AtomicReference("")

        val goodClient = LanLinkClientSession(
            clientId = "good-pm",
            deviceName = "Xiaomi 15",
            allowUdpAudio = udp,
            autoReconnect = false,
            calibrationIntervalMs = 30L,
            metricsIntervalMs = 200L,
        ).apply {
            listener = object : LanLinkClientSession.Listener {
                override fun onWelcome(snapshot: LanLinkClientSnapshot) {
                    welcomeLatch.countDown()
                }

                override fun onClockUpdated(clock: ClockFilterSnapshot) {
                    if (clock.calibrated) calibratedLatch.countDown()
                }

                override fun onSyncConfigChanged(config: LanLinkSyncConfig) {
                    configRef.set(config)
                    configLatch.countDown()
                }

                override fun onAudioFrame(frame: LanLinkBinaryFrame, playAtClientUs: Long) {
                    frames.add(frame)
                    framesLatch.countDown()
                }

                override fun onTerminated(type: String, reason: String) {
                    kickedTypeRef.set(type)
                    kickedLatch.countDown()
                }
            }
        }

        try {
            badClient.connect(LanLinkConnectParams(loopbackIp, boundPort, pin = "0000"))
            assertTrue(badRejectLatch.await(3, TimeUnit.SECONDS))
            assertEquals("INVALID_PIN", rejectCodeRef.get())

            goodClient.connect(LanLinkConnectParams(loopbackIp, boundPort, pin = "4821", deviceOffsetMs = -15))
            assertTrue(welcomeLatch.await(3, TimeUnit.SECONDS))
            assertTrue(calibratedLatch.await(3, TimeUnit.SECONDS))
            assertEquals(1, host.members.size)
            assertEquals(-15, host.members.first().deviceOffsetMs)
            val transport = if (udp) "UDP" else "WS"
            assertTrue(waitUntil(1_500L) {
                host.members.singleOrNull()?.transport == transport && goodClient.stateFlow.value.transport == transport
            })

            val prevEpoch = host.currentEpoch
            host.updateSyncConfig(LanLinkSyncConfig(driftToleranceMs = 25, syncBufferMs = 120))
            assertTrue(configLatch.await(3, TimeUnit.SECONDS))
            assertEquals(LanLinkSyncConfig(25, 120), configRef.get())
            assertEquals(prevEpoch + 1, host.currentEpoch)

            val pcm = ByteArray(LanLinkProtocol.AUDIO_PCM_BYTES_PER_FRAME).also {
                it[0] = 0x12
                it[1] = 0x34
            }
            assertEquals(-1, host.broadcastPcmFrame(pcm, expectedEpoch = prevEpoch).seq)
            host.broadcastPcmFrame(pcm)
            host.broadcastPcmFrame(pcm)
            assertTrue(framesLatch.await(3, TimeUnit.SECONDS))
            assertEquals(host.currentEpoch, frames[0].header.epoch)
            assertEquals(0, frames[0].header.seq)
            assertTrue((frames[0].header.flags and LanLinkProtocol.FLAG_EPOCH_START) != 0)
            assertEquals(1, frames[1].header.seq)
            assertEquals(0x12.toByte(), frames[0].payload[0])
            assertEquals(0x34.toByte(), frames[0].payload[1])

            assertTrue(host.kickClient("good-pm"))
            assertTrue(kickedLatch.await(3, TimeUnit.SECONDS))
            assertEquals("session.kick", kickedTypeRef.get())
            assertTrue(host.members.isEmpty())
        } finally {
            badClient.dispose()
            goodClient.dispose()
            host.stop()
        }
    }

    @Test
    fun missingSeqMarksFirstDeliveredFrameAndReorderingPreventsFalseGaps() {
        val order = LanFrameOrder()
        val result = mutableListOf<LanLinkBinaryFrame>()
        fun push(seq: Int, udp: Boolean = true) {
            val header = LanLinkBinaryHeader(frameType = 1, sampleCount = 240, epoch = 1, seq = seq, playAtHostUs = 0)
            order.accept(LanLinkBinaryFrame(header, ByteArray(960)), udp) { result.add(it) }
        }
        for (seq in listOf(0, 2, 1, 2, 4, 5, 6)) push(seq)
        push(8, udp = false)
        assertEquals(listOf(0, 1, 2, 4, 5, 6, 8), result.map { it.header.seq })
        assertEquals(listOf(4, 8), result.filter { it.header.flags == LanLinkProtocol.FLAG_DISCONTINUITY }.map { it.header.seq })
        assertEquals(2, order.lostFrames)
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(25L)
        }
        return condition()
    }
}
