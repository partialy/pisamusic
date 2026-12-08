package cn.partialy.pm.audioanalysis.sync

import cn.partialy.pm.audioanalysis.model.*
import org.junit.Assert.*
import org.junit.Test

class AudioAnalysisTimelineTest {
    private fun frame(time: Long, gen: Long = 1) =
        AudioAnalysisFrame(gen, time, time, 24000, 2048, FloatArray(0), FloatArray(0),
            FloatArray(0), .5f, -6f, .8f)

    @Test fun futureFramesNeverLeakAndOldFramesExpire() {
        val timeline = AudioAnalysisTimeline()
        timeline.offer(frame(100000))
        timeline.offer(frame(200000))
        assertFalse(timeline.at(99999).frame.isValid)
        assertEquals(100000L,timeline.at(150000).frame.presentationTimeUs)
        assertEquals(200000L,timeline.at(250000).frame.presentationTimeUs)
        assertFalse(timeline.at(600000).frame.isValid)
    }

    @Test fun eventsAreBoundedAndPauseDoesNotReplayDueEvents() {
        val timeline = AudioAnalysisTimeline()
        timeline.offer(frame(100000))
        timeline.offer(AudioBeatEvent(1, 1, 100000, AudioBeatEventType.BEAT, 1f, 1f))
        timeline.offer(AudioBeatEvent(1, 2, 200000, AudioBeatEventType.BEAT, 1f, 1f))
        assertTrue(timeline.at(99999).events.isEmpty())
        assertEquals(listOf(1L),timeline.at(100000).events.map { it.sequence })
        assertTrue(timeline.at(200000,suppressEvents = true).events.isEmpty())
        assertTrue(timeline.at(210000).events.isEmpty())
        timeline.clear()
        timeline.offer(frame(20000,2))
        assertEquals(2L,timeline.at(20000).frame.streamGeneration)
        assertTrue(timeline.at(20000).events.isEmpty())
    }
}
