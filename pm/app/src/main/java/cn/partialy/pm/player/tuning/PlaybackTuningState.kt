package cn.partialy.pm.player.tuning

import kotlin.math.ln
import kotlin.math.roundToInt

enum class TuningBlockReason { NONE, LISTEN_TOGETHER, PLAYER_UNAVAILABLE, UNSUPPORTED, APPLY_FAILED }

data class PlaybackTuningState(
    val config: PlaybackTuningConfig,
    val roomActive: Boolean = false,
    val target: TuningParameters = config.target(roomActive),
    val applied: TuningParameters? = null,
    val reason: TuningBlockReason = TuningBlockReason.PLAYER_UNAVAILABLE,
) {
    /** 展示实际生效的非默认档位，而不是拖动草稿或房间旁路前的保存值。 */
    fun activeAdjustment(): Pair<Int, Int>? {
        if (!config.enabled || roomActive) return null
        val actual = applied ?: return null
        if (!actual.speed.isFinite() || !actual.pitch.isFinite() || actual.speed <= 0f || actual.pitch <= 0f) return null
        val speedStep = (actual.speed * 10f).roundToInt()
        val semitones = (12.0 * ln(actual.pitch.toDouble()) / ln(2.0)).roundToInt()
        return if (speedStep == 10 && semitones == 0) null else speedStep to semitones
    }
}

internal data class TuningApplyResult(val applied: TuningParameters?, val reason: TuningBlockReason)
