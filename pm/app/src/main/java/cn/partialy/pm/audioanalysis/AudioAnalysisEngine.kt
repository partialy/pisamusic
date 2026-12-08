package cn.partialy.pm.audioanalysis

import cn.partialy.pm.audioanalysis.capture.*
import cn.partialy.pm.audioanalysis.dsp.*
import cn.partialy.pm.audioanalysis.model.*
import cn.partialy.pm.audioanalysis.rhythm.BeatTracker
import kotlin.math.abs
import kotlin.math.log10

/** One streaming pipeline per contiguous PCM epoch, owned exclusively by the analysis worker. */
internal class AudioAnalysisEngine(
    private val format: PcmFormat,
    val quality: AudioAnalysisQuality,
    private val capabilities: Set<AudioAnalysisCapability>,
    private val streamGeneration: Long,
    firstPtsUs: Long,
    private val emit: (AudioAnalysisFrame) -> Unit,
    private val emitEvent: (AudioBeatEvent) -> Unit,
) {
    private val resampler = PcmResampler(format.sampleRate, quality.sampleRate)
    private val rate = resampler.outputRate
    private val window = AnalysisWindow(quality.fftSize, quality.hopSize)
    private val spectrumNeeded = capabilities.any { it != AudioAnalysisCapability.WAVEFORM }
    private val waveformNeeded = AudioAnalysisCapability.WAVEFORM in capabilities
    private val fft = FftAnalyzer(rate, quality.fftSize, quality.spectrumBands, quality.waveformPoints, format.channelCount == 1)
    private val rhythm = if (capabilities.any { it == AudioAnalysisCapability.ONSET || it == AudioAnalysisCapability.TEMPO || it == AudioAnalysisCapability.BEAT })
        BeatTracker(rate.toDouble() / quality.hopSize, quality.historySeconds, quality.tempoIntervalMs,
            trackTempo = capabilities.any { it == AudioAnalysisCapability.TEMPO || it == AudioAnalysisCapability.BEAT }) else null
    private val spectrumEnvelope = EnvelopeFollower(quality.spectrumBands)
    private val energyEnvelope = EnvelopeFollower(6)
    private val origin = firstPtsUs
    private var inputFrames = 0L
    private var previousSequence: Long? = null
    private var lastPublishedPts = Long.MIN_VALUE
    private var frameSequence = 0L
    private var eventSequence = 0L
    private var beatSequence = 0L
    var analysisFrames = 0L
        private set
    var publishedFrames = 0L
        private set
    private val timings = LongArray(128)
    private var timingCount = 0L

    fun matches(block: PcmRingBuffer.Block): Boolean {
        val expected = origin + inputFrames * 1_000_000L / format.sampleRate
        return block.format == format && abs(block.ptsUs - expected) <= 5_000L &&
            (previousSequence == null || block.sequence == previousSequence!! + 1)
    }

    fun process(block: PcmRingBuffer.Block) {
        require(matches(block))
        PcmConverter.decode(block) { l, r ->
            resampler.push(l,r) { a,b,time -> window.push(a,b,origin + time, ::analyze) }
            inputFrames++
        }
        previousSequence = block.sequence
    }

    private fun analyze(l: FloatArray, r: FloatArray, pts: Long) {
        val start = System.nanoTime()
        val f = fft.analyze(l,r,spectrum = spectrumNeeded,waveform = waveformNeeded)
        val dt = quality.hopSize.toDouble() / rate
        val energies = energyEnvelope.update(f.energy,dt)
        val spectrum = spectrumEnvelope.update(f.spectrum,dt)
        val result = rhythm?.push(pts, f.flux, f.rms, maxOf(f.energy.getOrElse(0){0f}, f.energy.getOrElse(1){0f}))
        result?.pulses?.sortedBy { it.ptsUs }?.forEach { pulse ->
            if (pulse.type == AudioBeatEventType.BEAT) {
                if (AudioAnalysisCapability.BEAT !in capabilities) return@forEach
                beatSequence++
            }
            emitEvent(AudioBeatEvent(streamGeneration, ++eventSequence, pulse.ptsUs, pulse.type, pulse.strength, pulse.confidence))
        }
        analysisFrames++
        if (lastPublishedPts == Long.MIN_VALUE || pts - lastPublishedPts >= 1_000_000L / quality.publishHz - 2_000L) {
            lastPublishedPts = pts
            publishedFrames++
            emit(AudioAnalysisFrame(streamGeneration, ++frameSequence, pts, rate, quality.fftSize,
                f.waveform, if (AudioAnalysisCapability.SPECTRUM in capabilities) spectrum else FloatArray(0),
                energies, f.rms, (20f * log10(f.rms.coerceAtLeast(1e-6f))).coerceAtLeast(-120f),
                f.peak, result?.onsetStrength ?: 0f, result?.beatStrength ?: 0f,
                result?.bpm, result?.phase, result?.confidence ?: 0f, beatSequence))
        }
        timings[(timingCount % timings.size).toInt()] = (System.nanoTime() - start) / 1000
        timingCount++
    }

    fun p95Us(): Long {
        val size = minOf(timingCount, timings.size.toLong()).toInt()
        if (size == 0) return 0L
        val sorted = timings.copyOf(size).apply { sort() }
        return sorted[((size - 1) * .95).toInt()]
    }
}
