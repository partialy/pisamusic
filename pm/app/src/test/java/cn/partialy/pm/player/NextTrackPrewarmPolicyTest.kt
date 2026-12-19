package cn.partialy.pm.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NextTrackPrewarmPolicyTest {

    @Test
    fun triggersOnlyWithinTailThresholdWhenActivelyPlayingOutsideListenTogether() {
        assertTrue(
            NextTrackPrewarmPolicy.shouldTriggerPrewarm(
                isPlaying = true,
                playWhenReady = true,
                listenTogetherActive = false,
                positionMs = 185_000L,
                durationMs = 200_000L,
            ),
        )
        assertFalse(
            NextTrackPrewarmPolicy.shouldTriggerPrewarm(
                isPlaying = true,
                playWhenReady = true,
                listenTogetherActive = false,
                positionMs = 180_000L,
                durationMs = 200_000L,
            ),
        )
        assertFalse(
            NextTrackPrewarmPolicy.shouldTriggerPrewarm(
                isPlaying = false,
                playWhenReady = true,
                listenTogetherActive = false,
                positionMs = 190_000L,
                durationMs = 200_000L,
            ),
        )
        assertFalse(
            NextTrackPrewarmPolicy.shouldTriggerPrewarm(
                isPlaying = true,
                playWhenReady = true,
                listenTogetherActive = true,
                positionMs = 190_000L,
                durationMs = 200_000L,
            ),
        )
        assertFalse(
            NextTrackPrewarmPolicy.shouldTriggerPrewarm(
                isPlaying = true,
                playWhenReady = true,
                listenTogetherActive = false,
                positionMs = 200_000L,
                durationMs = 200_000L,
            ),
        )
    }

    @Test
    fun playNextQueueTakesPriorityEvenInSingleRepeatMode() {
        val keys = listOf("KG_a", "KG_b", "KG_c")

        val target = NextTrackPrewarmPolicy.selectPrewarmTargetIndex(
            currentIndex = 0,
            repeatModeOne = true,
            playNextHeadKey = "KG_c",
            nextTimelineIndex = 0,
            size = keys.size,
            keyAt = keys::get,
        )

        assertEquals(2, target)
    }

    @Test
    fun singleRepeatWithoutPlayNextDoesNotPrewarmAnotherTrack() {
        val keys = listOf("KG_a", "KG_b")

        val target = NextTrackPrewarmPolicy.selectPrewarmTargetIndex(
            currentIndex = 0,
            repeatModeOne = true,
            playNextHeadKey = null,
            nextTimelineIndex = 1,
            size = keys.size,
            keyAt = keys::get,
        )

        assertNull(target)
    }

    @Test
    fun normalPlaybackUsesTimelineNextIndexAndSkipsCurrentTrack() {
        val keys = listOf("KG_a", "KG_b", "KG_c")

        assertEquals(
            1,
            NextTrackPrewarmPolicy.selectPrewarmTargetIndex(
                currentIndex = 0,
                repeatModeOne = false,
                playNextHeadKey = null,
                nextTimelineIndex = 1,
                size = keys.size,
                keyAt = keys::get,
            ),
        )
        assertNull(
            NextTrackPrewarmPolicy.selectPrewarmTargetIndex(
                currentIndex = 0,
                repeatModeOne = false,
                playNextHeadKey = "KG_a",
                nextTimelineIndex = 1,
                size = keys.size,
                keyAt = keys::get,
            ),
        )
    }
}
