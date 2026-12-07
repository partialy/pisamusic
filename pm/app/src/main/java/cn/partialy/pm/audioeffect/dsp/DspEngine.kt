package cn.partialy.pm.audioeffect.dsp

import cn.partialy.pm.audioeffect.dsp.stage.*
import cn.partialy.pm.audioeffect.model.*
import java.nio.ByteBuffer

/**
 * 独立软件链路。每实例只允许一个音频线程访问；参数切换最多保留两条湿声路径。
 * 当前仅供独立测试，尚未注册到 PlayerEngine。
 */
class DspEngine(private val rate: Int, private val channels: Int) {
    init { require(rate > 0 && channels in 1..2) }

    private class Path(rate: Int, private val channels: Int, val config: DspConfig) {
        private val coefficients = ToneCoefficients.build(config,rate)
        private val filters = Array(channels) { Array(coefficients.size) { BiquadFilter(coefficients[it]) } }
        val headroomDb = if(config.output.antiClippingEnabled) -(FrequencyResponse.peakDb(
            coefficients,rate,config.peq.bands.map { it.frequencyHz })+
            config.output.preampDb+config.output.loudnessGainDb*.45).coerceIn(0.0,3.2) else 0.0
        private val input = InputGainStage(rate,channels,config.output,headroomDb)
        private val spatial = if(channels == 2) SpatialStage(rate,config.spatial) else null
        private val output = OutputProtectionStage(rate,channels,config.output.antiClippingEnabled)
        fun process(frame: DoubleArray) {
            input.process(frame)
            for(i in 0 until channels) for(filter in filters[i]) frame[i] = filter.process(frame[i])
            spatial?.process(frame)
            output.process(frame)
        }
        fun reset() {
            filters.forEach { bank -> bank.forEach { it.reset() } }
            input.reset(); spatial?.reset(); output.reset()
        }
    }

    private val dry = DoubleArray(channels)
    private val leftPath = DoubleArray(channels)
    private val rightPath = DoubleArray(channels)
    private val transitionFrames = (rate*.03).toInt().coerceAtLeast(1)
    private var current: Path? = null
    private var target: Path? = null
    private var remaining = 0
    private var pending: DspConfig? = null
    private var desired: DspConfig? = null
    private var hasPending = false
    val isBypassed: Boolean get() = current == null && remaining == 0 && desired == null
    val transitioning: Boolean get() = remaining > 0
    val headroomDb: Double get() = (if(transitioning) target else current)?.headroomDb ?: 0.0

    /** 在缓冲区边界调用；拖动期间只保留最后一个目标。 */
    fun update(snapshot: DspSnapshot) {
        val next = snapshot.config.takeIf { it.enabled && !snapshot.abBypass }
        if(next == desired) return
        desired = next
        if(remaining > 0) { pending = next; hasPending = true }
        else { pending = null; hasPending = false; start(next) }
    }

    private fun start(next: DspConfig?) {
        if(current?.config == next) return
        target = next?.let { Path(rate,channels,it) }
        remaining = transitionFrames
    }

    /** 不改变帧数；输入与输出缓冲区须互相独立。 */
    fun process(input: ByteBuffer, output: ByteBuffer) {
        require(input.remaining() % (channels*2) == 0) { "Unaligned PCM16 frame" }
        require(output.remaining() >= input.remaining())
        if(remaining == 0 && hasPending) {
            val next = pending; pending = null; hasPending = false
            start(next)
        }
        while(input.hasRemaining()) {
            if(isBypassed) { output.put(input); break }
            for(i in 0 until channels) dry[i] = PcmCodec.read(input,PcmCodec.Format.PCM16)
            dry.copyInto(leftPath)
            current?.process(leftPath)
            if(remaining > 0) {
                dry.copyInto(rightPath); target?.process(rightPath)
                val mix = (transitionFrames-remaining+1).toDouble()/transitionFrames
                for(i in 0 until channels) leftPath[i] += (rightPath[i]-leftPath[i])*mix
                if(--remaining == 0) { current = target; target = null }
            }
            for(i in 0 until channels) PcmCodec.write(output,PcmCodec.Format.PCM16,leftPath[i])
        }
    }

    /** seek/flush: 清除滤波器、延迟与包络历史，不保留旧曲湿声。 */
    fun reset() {
        current = desired?.let { Path(rate,channels,it) }
        target = null; pending = null; remaining = 0; hasPending = false
    }
}
