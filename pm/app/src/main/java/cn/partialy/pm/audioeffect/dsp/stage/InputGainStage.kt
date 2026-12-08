package cn.partialy.pm.audioeffect.dsp.stage

import cn.partialy.pm.audioeffect.dsp.ParameterSmoother
import cn.partialy.pm.audioeffect.model.OutputConfig
import kotlin.math.*

class InputGainStage(private val rate: Int, private val channels: Int, config: OutputConfig,
    headroomDb: Double) {
    private var config = config
    private val gain = ParameterSmoother(1.0)
    private val leftGain = ParameterSmoother(1.0)
    private val rightGain = ParameterSmoother(1.0)
    private val attack = exp(-1.0/(rate*.05))
    private val release = exp(-1.0/(rate*.5))
    private var envelope = 0.0
    private var norm = 1.0
    init { configure(config,headroomDb,false) }
    fun configure(next: OutputConfig, headroomDb: Double, smooth: Boolean) {
        config = next
        val frames = (rate*.02).toInt().coerceAtLeast(1)
        fun set(s: ParameterSmoother, v: Double) {
            if(smooth) s.setTarget(v,frames) else s.reset(v)
        }
        set(gain,10.0.pow((next.preampDb+next.loudnessGainDb*.45+headroomDb)/20))
        set(leftGain,if(channels == 2) 1-next.balance.coerceAtLeast(0.0) else 1.0)
        set(rightGain,1+next.balance.coerceAtMost(0.0))
        if(!smooth) reset()
    }
    fun process(frame: DoubleArray) {
        if(config.normalizationEnabled) {
            val peak = if(channels == 2) max(abs(frame[0]),abs(frame[1])) else abs(frame[0])
            val k = if(peak > envelope) attack else release
            envelope = k*envelope+(1-k)*peak
            val target = if(envelope < .01) 1.0 else (.22/envelope).coerceIn(.354813,1.995262)
            val ng = if(target < norm) attack else release
            norm = ng*norm+(1-ng)*target
        }
        val g = gain.next()*norm
        frame[0] *= g*leftGain.next()
        if(channels == 2) frame[1] *= g*rightGain.next()
    }
    fun reset() { envelope = 0.0; norm = 1.0 }
}
