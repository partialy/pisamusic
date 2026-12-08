package cn.partialy.pm.audioanalysis.rhythm

import kotlin.math.exp
import kotlin.math.sqrt

/** Causal adaptive flux threshold with independent refractory period. */
internal class OnsetDetector {
    data class Result(val strength: Float, val triggered: Boolean, val kickCandidate: Boolean)
    private var mean = 0.0
    private var variance = 0.0
    private var lastTime = Long.MIN_VALUE
    private var lastOnset = Long.MIN_VALUE
    private var count = 0
    private var bassFloor = 0f

    fun push(ptsUs: Long, flux: Double, rms: Float, bass: Float): Result {
        val dt = if (lastTime == Long.MIN_VALUE) 0.02 else ((ptsUs - lastTime) / 1e6).coerceIn(0.001, 0.2)
        lastTime = ptsUs
        val v = flux.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
        val sigma = sqrt(variance.coerceAtLeast(0.0))
        val threshold = mean + 2.0 * sigma + 0.25
        val strength = if (rms < 0.001f) 0f else ((v - threshold) / (threshold + 1.0)).coerceIn(0.0, 1.0).toFloat()
        val trigger = count >= 6 && strength > 0.15f &&
            (lastOnset == Long.MIN_VALUE || ptsUs - lastOnset >= 100_000L)
        val kick = trigger && bass > bassFloor + 0.08f
        if (trigger) lastOnset = ptsUs
        val alpha = 1.0 - exp(-dt / 0.7)
        val delta = v - mean
        mean += alpha * delta
        variance = (1.0 - alpha) * (variance + alpha * delta * delta)
        bassFloor += alpha.toFloat() * (bass - bassFloor)
        count++
        return Result(strength, trigger, kick)
    }
}
