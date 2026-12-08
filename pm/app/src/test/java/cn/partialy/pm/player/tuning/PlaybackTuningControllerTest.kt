package cn.partialy.pm.player.tuning

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.pow

class PlaybackTuningControllerTest {
    private val saved = mutableListOf<PlaybackTuningConfig>()
    private val applied = mutableListOf<TuningParameters>()
    private var failure = false
    private val controller = PlaybackTuningController(
        PlaybackTuningConfig(true, 13, 2),
        { saved.add(it) },
        { target ->
            applied.add(target)
            if (failure) TuningApplyResult(TuningParameters.NORMAL, TuningBlockReason.APPLY_FAILED)
            else TuningApplyResult(target, TuningBlockReason.NONE)
        },
    )

    @Test fun allCombinationsAndBounds() {
        for (speed in 5..15) for (pitch in -5..5) {
            val result = PlaybackTuningConfig(true, speed, pitch).target(false)
            assertEquals(speed / 10f, result.speed, .00001f)
            assertEquals(2.0.pow(pitch / 12.0).toFloat(), result.pitch, .00001f)
        }
        assertEquals(PlaybackTuningConfig(true, 5, 5), PlaybackTuningConfig(true, -1, 99).normalized())
    }

    @Test fun disableAndRestore() {
        controller.reapply()
        val original = controller.state.value.target
        controller.setEnabled(false)
        assertEquals(TuningParameters.NORMAL, controller.state.value.applied)
        assertEquals(13, saved.last().speedStep)
        assertEquals(2, saved.last().pitchSemitones)
        controller.setEnabled(true)
        assertEquals(original, controller.state.value.applied)
        controller.setEnabled(true)
        assertEquals(2, saved.size)
    }

    @Test fun roomBypassAndRebuildNeverOverwriteConfig() {
        controller.reapply()
        val original = controller.state.value.config
        controller.setRoomActive(true)
        controller.setSpeedStep(5)
        controller.setPitchSemitones(-5)
        controller.setEnabled(false)
        controller.setRoomActive(true)
        assertEquals(TuningBlockReason.LISTEN_TOGETHER, controller.state.value.reason)
        assertEquals(TuningParameters.NORMAL, controller.state.value.applied)
        assertEquals(2, applied.size)
        controller.detach()
        controller.reapply()
        assertEquals(TuningParameters.NORMAL, controller.state.value.applied)
        controller.setRoomActive(false)
        assertEquals(original.target(false), controller.state.value.applied)
        assertEquals(original, controller.state.value.config)
        assertTrue(saved.isEmpty())
    }

    @Test fun activeLabelUsesAppliedParametersOnly() {
        val config = PlaybackTuningConfig(true, 11, 1)
        val state = PlaybackTuningState(config, applied = config.target(false))
        assertEquals(11 to 1, state.activeAdjustment())
        assertEquals(11 to 0, state.copy(applied = TuningParameters(1.1f, 1f)).activeAdjustment())
        assertEquals(10 to -3, state.copy(applied = PlaybackTuningConfig(true, 10, -3).target(false)).activeAdjustment())
        assertNull(state.copy(applied = TuningParameters.NORMAL).activeAdjustment())
        assertNull(state.copy(applied = null).activeAdjustment())
        assertNull(state.copy(roomActive = true).activeAdjustment())
        assertNull(state.copy(config = config.copy(enabled = false)).activeAdjustment())
    }

    @Test fun failureKeepsRequestedConfig() {
        failure = true
        controller.setPitchSemitones(5)
        assertEquals(TuningBlockReason.APPLY_FAILED, controller.state.value.reason)
        assertEquals(5, saved.last().pitchSemitones)
        assertEquals(TuningParameters.NORMAL, controller.state.value.applied)
        failure = false
        controller.reapply()
        assertEquals(controller.state.value.target, controller.state.value.applied)
    }
}
