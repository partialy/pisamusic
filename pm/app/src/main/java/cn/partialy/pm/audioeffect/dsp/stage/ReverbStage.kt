package cn.partialy.pm.audioeffect.dsp.stage

import cn.partialy.pm.audioeffect.dsp.DelayLine
import cn.partialy.pm.audioeffect.model.ReverbConfig
import cn.partialy.pm.audioeffect.model.ReverbMode
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

/** 独立 Schroeder 型混响：每声道并联阻尼反馈延迟 + 串联全通扩散。 */
class ReverbStage(private val rate: Int, private val channels: Int) {
    private class Line(capacity: Int) {
        private val samples = DoubleArray(capacity)
        private var index = 0
        private var length = 1
        private var low = 0.0
        fun configure(n: Int) {
            length = n.coerceIn(1, samples.size)
            samples.fill(0.0); index = 0; low = 0.0
        }
        fun comb(x: Double, feedback: Double, damping: Double): Double {
            val delayed = samples[index]
            low += (1.0-damping)*(delayed-low)
            samples[index] = x + feedback*low
            if (++index == length) index = 0
            return delayed
        }
        fun diffuse(x: Double): Double {
            val delayed = samples[index]
            val y = delayed - .5*x
            samples[index] = x + .5*y
            if (++index == length) index = 0
            return y
        }
    }

    private data class Room(val size: Double, val decaySeconds: Double)
    private val combMs = doubleArrayOf(29.7, 34.1, 40.3, 45.7)
    private val allPassMs = doubleArrayOf(5.1, 11.3)
    private fun capacity(ms: Double) = (rate*ms/1000).roundToInt().coerceAtLeast(1)+2
    private val comb = Array(channels) { Array(4) { Line(capacity(76.0)) } }
    private val allPass = Array(channels) { Array(2) { Line(capacity(21.0)) } }
    private val feedback = Array(channels) { DoubleArray(4) }
    private val preDelay = DelayLine(rate,80.0)
    private val hpAlpha = 1-exp(-2*PI*100/rate)
    private val lpAlpha = 1-exp(-2*PI*minOf(6500.0,rate*.35)/rate)
    private var low = 0.0
    private var clean = 0.0
    private var wet = 0.0
    private var damping = .35
    private var preSamples = 0.0
    fun configure(c: ReverbConfig) {
        val room = when(c.mode) {
            ReverbMode.NONE -> Room(.5,.25)
            ReverbMode.SMALL_ROOM -> Room(.55,.38)
            ReverbMode.MEDIUM_ROOM -> Room(.72,.65)
            ReverbMode.LARGE_ROOM -> Room(.9,1.0)
            ReverbMode.HALL -> Room(1.15,1.6)
            ReverbMode.AUDITORIUM -> Room(1.4,2.2)
            ReverbMode.PLATE -> Room(.82,1.4)
        }
        wet = if(c.mode == ReverbMode.NONE) 0.0 else c.wet.coerceIn(0,1000)/1000.0
        damping = c.damping.coerceIn(50,900)/1000.0
        preSamples = rate*c.preDelayMs.coerceIn(0,80)/1000.0
        preDelay.reset(); low=0.0; clean=0.0
        for(ch in 0 until channels) {
            for(i in combMs.indices) {
                val ms=combMs[i]*room.size+ch*1.7
                comb[ch][i].configure(capacity(ms)-2)
                feedback[ch][i]=10.0.pow(-3*ms/1000/room.decaySeconds).coerceIn(0.0,.88)
            }
            for(i in allPassMs.indices)
                allPass[ch][i].configure(capacity(allPassMs[i]*room.size+ch*.7)-2)
        }
    }
    fun process(frame: DoubleArray) {
        if(wet == 0.0) return
        val mono = if(channels==2) (frame[0]+frame[1])*.5 else frame[0]
        low += hpAlpha*(mono-low)
        clean += lpAlpha*(mono-low-clean)
        preDelay.push(clean)
        val input = preDelay.read(preSamples)*.32
        for(ch in 0 until channels) {
            var sum = 0.0
            for(i in combMs.indices) sum += comb[ch][i].comb(input,feedback[ch][i],damping)
            var tail = sum*.25
            for(i in allPassMs.indices) tail = allPass[ch][i].diffuse(tail)
            frame[ch] = frame[ch]*(1-wet*.32)+tail*wet
        }
    }
}
