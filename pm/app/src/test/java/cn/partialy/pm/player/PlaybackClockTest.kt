package cn.partialy.pm.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackClockTest {
    @Test
    fun consumersCanReadHighRefreshFramesFromTheSameImmutableSnapshot() {
        val clock = PlaybackClock()
        clock.sample(10_000L, at = 1_000L)
        val snapshot = clock.snapshot.value

        for (elapsed in 0L..160L step 8) {
            assertEquals(10_000L + elapsed, snapshot.positionAt(1_000L + elapsed))
        }
        assertTrue(snapshot.isAdvancingAt(1_160L))
        assertEquals(10_016L, snapshot.positionAt(1_016L))
        assertSame(snapshot, clock.snapshot.value)
    }

    @Test
    fun duplicateAndLateSamplesNeitherRewindNorExtendExtrapolation() {
        val clock = PlaybackClock()
        clock.sample(10_000L, at = 1_000L)
        val initial = clock.snapshot.value

        clock.sample(10_000L, at = 1_160L)
        clock.sample(9_500L, at = 1_320L)
        assertSame(initial, clock.snapshot.value)
        assertEquals(10_320L, clock.snapshot.value.positionAt(5_000L))
        assertFalse(clock.snapshot.value.isAdvancingAt(5_000L))

        clock.sample(14_160L, at = 5_160L)
        assertEquals(14_160L, clock.snapshot.value.positionAt(5_160L))
        val recovered = clock.snapshot.value
        clock.sample(25_000L, at = 5_100L)
        assertSame(recovered, clock.snapshot.value)
    }

    @Test
    fun aNewButLaggingPositionSlowsDownWithoutMovingTheAnchorBack() {
        val clock = PlaybackClock()
        clock.sample(10_000L, at = 1_000L)
        val previous = clock.snapshot.value
        clock.sample(10_070L, at = 1_160L)
        val corrected = clock.snapshot.value

        assertEquals(previous.positionAt(1_160L), corrected.positionAt(1_160L))
        assertTrue(corrected.positionAt(1_320L) in 10_161L..10_319L)
    }

    @Test
    fun explicitSeekAndMediaChangeReplaceTheAnchorImmediately() {
        val clock = PlaybackClock()
        clock.sample(4_000L, at = 1_000L)
        val generation = clock.snapshot.value.mediaGeneration

        clock.sample(3_950L, at = 1_010L, reset = true)
        assertEquals(3_950L, clock.snapshot.value.positionAt(1_010L))
        assertEquals(generation, clock.snapshot.value.mediaGeneration)

        clock.sample(0L, at = 1_020L, newMedia = true)
        assertEquals(0L, clock.snapshot.value.positionAt(1_020L))
        assertEquals(generation + 1, clock.snapshot.value.mediaGeneration)
    }

    @Test
    fun bufferingAndPauseFreezeWhileResumeAndSpeedChangesReanchor() {
        val clock = PlaybackClock()
        clock.sample(4_000L, at = 1_000L)
        clock.sample(4_080L, at = 1_100L, playing = false)
        assertEquals(4_080L, clock.snapshot.value.positionAt(2_000L))

        clock.sample(6_000L, at = 2_000L, playing = false, reset = true)
        assertEquals(6_000L, clock.snapshot.value.positionAt(2_100L))
        clock.sample(6_000L, at = 2_100L)
        assertEquals(6_100L, clock.snapshot.value.positionAt(2_200L))

        clock.sample(6_100L, at = 2_200L, speed = 2f)
        assertEquals(6_300L, clock.snapshot.value.positionAt(2_300L))
    }

    @Test
    fun tuningExtremesUseOriginalMediaTimeAndReanchor() {
        val clock = PlaybackClock()
        clock.sample(10_000L, at = 1_000L, speed = .5f)
        assertEquals(10_100L, clock.snapshot.value.positionAt(1_200L))
        clock.sample(10_100L, at = 1_200L, speed = 1.5f)
        assertEquals(10_400L, clock.snapshot.value.positionAt(1_400L))
        clock.sample(10_400L, at = 1_400L, speed = 1f)
        assertEquals(10_600L, clock.snapshot.value.positionAt(1_600L))
    }

    @Test
    fun durationAndSeekabilityAreUpdatedEvenAtAnUnchangedPosition() {
        val clock = PlaybackClock()
        clock.sample(900L, at = 1_000L, duration = Long.MIN_VALUE, seekable = false)
        assertEquals(0L, clock.snapshot.value.durationMs)
        assertEquals(1_060L, clock.snapshot.value.positionAt(1_160L))

        clock.sample(900L, at = 1_160L, duration = 1_000L)
        assertTrue(clock.snapshot.value.isSeekable)
        assertEquals(1_000L, clock.snapshot.value.positionAt(2_000L))
    }

    private fun PlaybackClock.sample(
        position: Long,
        at: Long,
        duration: Long = 60_000L,
        playing: Boolean = true,
        speed: Float = 1f,
        seekable: Boolean = true,
        reset: Boolean = false,
        newMedia: Boolean = false,
    ) = update(position, at, duration, playing, speed, seekable, reset, newMedia)
}
