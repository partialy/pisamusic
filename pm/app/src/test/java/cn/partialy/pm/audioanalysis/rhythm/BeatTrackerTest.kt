package cn.partialy.pm.audioanalysis.rhythm

import cn.partialy.pm.audioanalysis.model.AudioBeatEventType
import cn.partialy.pm.audioanalysis.rhythm.upstream.BeatSenseTempoCore
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.exp
import kotlin.math.roundToLong
import kotlin.random.Random

class BeatTrackerTest {
    @Test fun tempoAtActualHopRates() {
        for (rate in listOf(46.875, 62.5, 93.75)) {
            for (bpm in listOf(60,90,120,128,174)) {
                val core = BeatSenseTempoCore(rate, 12.0)
                val period = rate * 60 / bpm
                repeat((rate*14).toInt()) { i ->
                    val distance = i - (i/period).roundToLong()*period
                    core.push(50 * exp(-distance*distance/1.4))
                }
                val e = core.estimate()
                assertNotNull("$rate / $bpm", e)
                val expected = if (bpm == 60 && e!!.bpm > 100) 120 else bpm
                assertEquals("$rate / $bpm", expected.toDouble(), e!!.bpm, 1.5)
                assertTrue(e.confidence >= .25)
            }
        }
    }

    @Test fun silenceAndNoiseAreNotStableBeats() {
        val core = BeatSenseTempoCore(50.0,12.0)
        repeat(600) { core.push(0.0) }
        assertNull(core.estimate())
        val random = Random(37)
        repeat(600) { core.push(random.nextDouble(0.0,50.0)) }
        assertTrue((core.estimate()?.confidence ?: 0.0) < .25)
    }

    @Test fun beatEventsAreDistinctAndSilenceUnlocks() {
        val tracker = BeatTracker(50.0,12.0,1000)
        val beats = mutableListOf<Long>()
        var last: BeatTracker.Result? = null
        repeat(750) { i ->
            val flux = if (i % 25 == 0) 50.0 else 0.0
            last = tracker.push(i * 20_000L,flux,0.5f,0.5f)
            beats += last!!.pulses.filter { it.type == AudioBeatEventType.BEAT }.map { it.ptsUs }
        }
        assertEquals(120f,last!!.bpm!!,1f)
        assertTrue(beats.size > 10)
        assertTrue(beats.zipWithNext().all { (a,b) -> b-a in 400_000L..600_000L })
        repeat(100) { i -> last = tracker.push((750+i)*20_000L,0.0,0f,0f) }
        assertNull(last!!.bpm)
        assertNull(last!!.phase)
    }
}
