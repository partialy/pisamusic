package cn.partialy.pm.audioeffect.dsp.stage

import cn.partialy.pm.audioeffect.model.OutputConfig
import kotlin.math.*

class InputGainStage(rate: Int, private val channels: Int, private val config: OutputConfig,
    val headroomDb: Double) {
    private val gain = 10.0.pow((config.preampDb + config.loudnessGainDb*.45 + headroomDb)/20)
    private val leftGain = if (channels == 2) 1-config.balance.coerceAtLeast(0.0) else 1.0
    private val rightGain = 1+config.balance.coerceAtMost(0.0)
    private val attack = exp(-1.0/(rate*.05))
    private val release = exp(-1.0/(rate*.5))
    private var envelope = 0.0
    private var norm = 1.0
    fun process(frame: DoubleArray) {
        if (config.normalizationEnabled) {
            val peak = if(channels == 2) max(abs(frame[0]),abs(frame[1])) else abs(frame[0])
            val k = if (peak > envelope) attack else release
            envelope = k*envelope+(1-k)*peak
            val target = if(envelope < .01) 1.0 else (.22/envelope).coerceIn(.354813,1.995262)
            val ng = if(target < norm) attack else release
            norm = ng*norm+(1-ng)*target
        }
        frame[0] *= gain*norm*leftGain
        if(channels == 2) frame[1] *= gain*norm*rightGain
    }
    fun reset() { envelope = 0.0; norm = 1.0 }
}
