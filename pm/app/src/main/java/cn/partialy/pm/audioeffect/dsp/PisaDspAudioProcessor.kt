package cn.partialy.pm.audioeffect.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.audioeffect.model.*
import java.nio.ByteBuffer

@UnstableApi
class PisaDspAudioProcessor(private val source: DspConfigSource, private val instanceId: Long,
    private val reporter: (DspRuntimeStatus) -> Unit) : BaseAudioProcessor() {
    private var engine: DspEngine? = null
    private var engineFormat = AudioProcessor.AudioFormat.NOT_SET
    private val timings = LongArray(128)
    private var timingCount = 0L
    private var frames = 0L
    private var maximumUs = 0L
    private var lastReportNs = 0L
    private var lastRevision = Long.MIN_VALUE
    private var lastMode = DspRuntimeMode.NOT_CONFIGURED
    private var lastTransition = false

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if(inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && inputAudioFormat.channelCount in 1..2 &&
            inputAudioFormat.sampleRate > 0) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val format = inputAudioFormat
        if(format != engineFormat) {
            engine = if(format.encoding == C.ENCODING_PCM_16BIT && format.channelCount in 1..2 && format.sampleRate > 0)
                DspEngine(format.sampleRate,format.channelCount) else null
            engineFormat = format
        }
        val snap = source.snapshot()
        engine?.reset(snap)
        lastRevision = Long.MIN_VALUE
        lastReportNs = 0L
        lastMode = DspRuntimeMode.NOT_CONFIGURED
        publish(if(engine == null) DspRuntimeMode.UNSUPPORTED_FORMAT else DspRuntimeMode.NOT_CONFIGURED,snap)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if(!inputBuffer.hasRemaining()) return
        val snap = source.snapshot()
        val e = engine
        val bytes = inputBuffer.remaining()
        val start = System.nanoTime()
        val out = replaceOutputBuffer(bytes)
        val mode = if(e == null || bytes % (inputAudioFormat.channelCount*2) != 0) {
            out.put(inputBuffer)
            DspRuntimeMode.UNSUPPORTED_FORMAT
        } else {
            e.update(snap)
            e.process(inputBuffer,out)
            frames += bytes/(inputAudioFormat.channelCount*2)
            when {
                !e.isBypassed -> DspRuntimeMode.ACTIVE
                snap.abBypass && snap.config.enabled -> DspRuntimeMode.AB_BYPASS
                else -> DspRuntimeMode.DISABLED
            }
        }
        out.flip()
        val elapsed = (System.nanoTime()-start)/1000
        maximumUs = maxOf(maximumUs,elapsed)
        timings[(timingCount % timings.size).toInt()] = elapsed
        timingCount++
        val now = System.nanoTime()
        if(mode != lastMode || snap.revision != lastRevision || lastTransition != (e?.transitioning == true) ||
            now-lastReportNs >= 1_000_000_000L) publish(mode,snap)
    }

    private fun publish(mode: DspRuntimeMode, snap: DspSnapshot) {
        lastMode=mode; lastRevision=snap.revision; lastTransition=engine?.transitioning==true
        lastReportNs=System.nanoTime()
        val samples = timings.copyOf(minOf(timingCount,timings.size.toLong()).toInt()).apply { sort() }
        fun percentile(p: Double): Long = if(samples.isEmpty()) 0 else samples[((samples.size-1)*p).toInt()]
        reporter(DspRuntimeStatus(mode,instanceId,snap.revision,inputAudioFormat.sampleRate,
            inputAudioFormat.channelCount,inputAudioFormat.encoding,transitioning=lastTransition,
            frames=frames,headroomDb=engine?.headroomDb ?: 0.0,processingMaxUs=maximumUs,
            processingP50Us=percentile(.5),processingP95Us=percentile(.95),
            effectivePeqBands=engine?.effectivePeqBands ?: 0,limiterReductionDb=engine?.limiterReductionDb ?: 0.0,
            updatedAtMs=System.currentTimeMillis()))
    }

    override fun onReset() {
        engine=null; engineFormat=AudioProcessor.AudioFormat.NOT_SET; frames=0; maximumUs=0; timingCount=0
        reporter(DspRuntimeStatus(instanceId=instanceId))
    }
}
