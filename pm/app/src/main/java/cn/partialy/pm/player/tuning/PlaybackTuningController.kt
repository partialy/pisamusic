package cn.partialy.pm.player.tuning

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 仅在播放引擎线程调用；房间限制不写入用户配置。 */
internal class PlaybackTuningController(
    initial: PlaybackTuningConfig,
    private val persist: (PlaybackTuningConfig) -> Unit,
    private val apply: (TuningParameters) -> TuningApplyResult,
) {
    private val _state = MutableStateFlow(PlaybackTuningState(initial.normalized()))
    val state = _state.asStateFlow()

    fun setEnabled(value: Boolean) = update { copy(enabled = value) }
    fun setSpeedStep(value: Int) = update { copy(speedStep = value) }
    fun setPitchSemitones(value: Int) = update { copy(pitchSemitones = value) }

    private fun update(transform: PlaybackTuningConfig.() -> PlaybackTuningConfig) {
        val old = _state.value
        if (old.roomActive) return
        val config = old.config.transform().normalized()
        if (config == old.config) return
        persist(config)
        reconcile(config, old.roomActive)
    }

    fun setRoomActive(active: Boolean) {
        val old = _state.value
        if (active != old.roomActive) reconcile(old.config, active)
    }

    fun reapply() = reconcile(_state.value.config, _state.value.roomActive)

    fun observeActual(actual: TuningParameters) {
        val old = _state.value
        val reason = when {
            old.reason == TuningBlockReason.APPLY_FAILED -> old.reason
            actual != old.target -> TuningBlockReason.UNSUPPORTED
            old.roomActive -> TuningBlockReason.LISTEN_TOGETHER
            else -> TuningBlockReason.NONE
        }
        _state.value = old.copy(applied = actual, reason = reason)
    }

    fun detach() {
        val old = _state.value
        _state.value = old.copy(applied = null, reason = TuningBlockReason.PLAYER_UNAVAILABLE)
    }

    private fun reconcile(config: PlaybackTuningConfig, roomActive: Boolean) {
        val target = config.target(roomActive)
        val result = apply(target)
        val reason = if (roomActive && result.reason == TuningBlockReason.NONE)
            TuningBlockReason.LISTEN_TOGETHER else result.reason
        _state.value = PlaybackTuningState(config, roomActive, target, result.applied, reason)
    }
}
