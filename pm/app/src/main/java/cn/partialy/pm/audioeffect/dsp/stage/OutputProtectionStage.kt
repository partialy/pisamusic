package cn.partialy.pm.audioeffect.dsp.stage

import kotlin.math.*

class OutputProtectionStage(rate: Int, private val channels: Int, private var enabled: Boolean) {
    private val attack = exp(-1.0/(rate*.0008))
    private val release = exp(-1.0/(rate*.11))
    private var gain = 1.0
    private var appliedGain = 1.0
    val reductionDb: Double get() = 20*log10(appliedGain.coerceAtLeast(1e-30))
    fun process(frame: DoubleArray) {
        for (i in 0 until channels) if (!frame[i].isFinite()) frame[i] = 0.0
        val peak = if (channels == 2) max(abs(frame[0]),abs(frame[1])) else abs(frame[0])
        if (enabled) {
            val target = if(peak <= .955) 1.0 else .955/peak
            val k = if(target < gain) attack else release
            gain = k*gain+(1-k)*target
            val post = peak*gain
            val knee = if(post > .94) (.94+.056*(post-.94)/(.056+post-.94))/post else 1.0
            val g = min(gain*knee, if(peak > .996) .996/peak else 1.0)
            for(i in 0 until channels) frame[i] *= g
            appliedGain = g
        }
        for(i in 0 until channels) frame[i] = frame[i].coerceIn(-1.0,1.0)
    }
    fun configure(next: Boolean) { enabled = next; reset() }
    fun reset() { gain = 1.0; appliedGain = 1.0 }
}
