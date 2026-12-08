package cn.partialy.pm.audioeffect.dsp

import cn.partialy.pm.audioeffect.dsp.stage.*
import cn.partialy.pm.audioeffect.model.*
import java.nio.ByteBuffer

/** 独立软件链路；音频线程专用，最多两条预分配湿声路径。 */
class DspEngine(private val rate: Int, private val channels: Int) {
    init { require(rate > 0 && channels in 1..2) }

    private class Path(private val rate: Int, private val channels: Int) {
        var config = DspConfig()
            private set
        private val filters = Array(channels) { Array(32) { BiquadFilter() } }
        private var count = 0
        private var peakDb = 0.0
        var headroomDb = 0.0
            private set
        private val input = InputGainStage(rate,channels,config.output,0.0)
        private val spatial = if(channels == 2) SpatialStage(rate,config.spatial) else null
        private val reverb = ReverbStage(rate,channels)
        private val output = OutputProtectionStage(rate,channels,config.output.antiClippingEnabled)
        val limiterReductionDb: Double get() = output.reductionDb
        val effectivePeqBands: Int get() = config.peq.bands.count {
            it.enabled && it.frequencyHz < rate*.475
        }

        private fun headroom(next: DspConfig): Double =
            if(next.output.antiClippingEnabled) -(peakDb+next.output.preampDb+
                next.output.loudnessGainDb*.45).coerceIn(0.0,3.2) else 0.0

        fun configure(next: DspConfig) {
            val coefficients = ToneCoefficients.build(next,rate)
            require(coefficients.size <= filters[0].size)
            count = coefficients.size
            for(bank in filters) for(i in 0 until count) {
                bank[i].coefficients = coefficients[i]
                bank[i].reset()
            }
            peakDb = FrequencyResponse.peakDb(coefficients,rate,next.peq.bands.map { it.frequencyHz })
            config = next
            headroomDb = headroom(next)
            input.configure(next.output,headroomDb,false)
            spatial?.configure(next.spatial)
            reverb.configure(next.reverb)
            output.configure(next.output.antiClippingEnabled)
        }

        fun updateGainOnly(next: DspConfig): Boolean {
            val old = config.output
            val new = next.output
            if(config.copy(output=old.copy(preampDb=new.preampDb,loudnessGainDb=new.loudnessGainDb,
                    balance=new.balance)) != next) return false
            config = next
            headroomDb = headroom(next)
            input.configure(new,headroomDb,true)
            return true
        }

        fun process(frame: DoubleArray) {
            input.process(frame)
            for(i in 0 until channels) for(j in 0 until count) frame[i] = filters[i][j].process(frame[i])
            spatial?.process(frame)
            reverb.process(frame)
            output.process(frame)
        }
    }

    private val first = Path(rate,channels)
    private val second = Path(rate,channels)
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
    val limiterReductionDb: Double get() = current?.limiterReductionDb ?: 0.0
    val effectivePeqBands: Int get() = (if(transitioning) target else current)?.effectivePeqBands ?: 0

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
        if(next != null && current?.updateGainOnly(next) == true) return
        target = next?.let { (if(current === first) second else first).apply { configure(it) } }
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
    fun reset(snapshot: DspSnapshot? = null) {
        if(snapshot != null) desired = snapshot.config.takeIf { it.enabled && !snapshot.abBypass }
        current = desired?.let { first.apply { configure(it) } }
        target = null; pending = null; remaining = 0; hasPending = false
    }
}
