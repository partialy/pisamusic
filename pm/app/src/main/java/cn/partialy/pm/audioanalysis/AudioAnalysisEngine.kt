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
    private val songKey: String? = null,
) {
    private val resampler = PcmResampler(format.sampleRate, quality.sampleRate)
    private val rate = resampler.outputRate
    private val window = AnalysisWindow(quality.fftSize, quality.hopSize)
    private val spectrumNeeded = capabilities.any { it != AudioAnalysisCapability.WAVEFORM }
    private val waveformNeeded = AudioAnalysisCapability.WAVEFORM in capabilities
    private val requestedMask = capabilities.fold(0) { mask, c -> mask or (1 shl c.ordinal) }
    private val waveformMask = 1 shl AudioAnalysisCapability.WAVEFORM.ordinal
    private val rhythmMask = (1 shl AudioAnalysisCapability.ONSET.ordinal) or
        (1 shl AudioAnalysisCapability.TEMPO.ordinal) or (1 shl AudioAnalysisCapability.BEAT.ordinal)
    private val fft = FftAnalyzer(rate, quality.fftSize, quality.spectrumBands, quality.waveformPoints,
        format.channelCount == 1, resampler.maxFrequencyHz)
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
    private val fftTimings = LongArray(128)
    private var timingCount = 0L
    private var fftTimingCount = 0L
    private var fftFailed = false
    private var rhythmFailed = false
    var failure: String? = null
        private set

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
        val f = if (spectrumNeeded && !fftFailed) {
            try { fft.analyze(l,r,spectrum = true,waveform = waveformNeeded) }
            catch (e: Exception) {
                fftFailed = true
                failure = "FFT: " + e.javaClass.simpleName
                fft.analyze(l,r,spectrum = false,waveform = waveformNeeded)
            } catch (e: LinkageError) {
                fftFailed = true
                failure = "FFT: " + e.javaClass.simpleName
                fft.analyze(l,r,spectrum = false,waveform = waveformNeeded)
            }
        } else fft.analyze(l,r,spectrum = false,waveform = waveformNeeded)
        if (spectrumNeeded && !fftFailed) {
            fftTimings[(fftTimingCount % fftTimings.size).toInt()] = f.fftTimeUs
            fftTimingCount++
        }
        val dt = quality.hopSize.toDouble() / rate
        val energies = energyEnvelope.update(f.energy,dt)
        val spectrum = spectrumEnvelope.update(f.spectrum,dt)
        val result = if (!fftFailed && !rhythmFailed) try {
            rhythm?.push(pts, f.flux, f.rms, maxOf(f.energy.getOrElse(0){0f}, f.energy.getOrElse(1){0f}))
        } catch (e: Exception) {
            rhythmFailed = true
            failure = "Rhythm: " + e.javaClass.simpleName
            null
        } else null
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
            val available = if (fftFailed) requestedMask and waveformMask
                else if (rhythmFailed) requestedMask and rhythmMask.inv() else requestedMask
            emit(AudioAnalysisFrame(streamGeneration, ++frameSequence, pts, rate, quality.fftSize,
                f.waveform, if (AudioAnalysisCapability.SPECTRUM in capabilities) spectrum else FloatArray(0),
                energies, f.rms, (20f * log10(f.rms.coerceAtLeast(1e-6f))).coerceAtLeast(-120f),
                f.peak, result?.onsetStrength ?: 0f, result?.beatStrength ?: 0f,
                result?.bpm, result?.phase, result?.confidence ?: 0f, beatSequence,
                isValid = available != 0, songKey = songKey, maxFrequencyHz = resampler.maxFrequencyHz,
                capabilityMask = available))
        }
        timings[(timingCount % timings.size).toInt()] = (System.nanoTime() - start) / 1000
        timingCount++
    }

    fun p95Us(): Long = percentile(timings, timingCount, .95)
    fun fftP50Us(): Long = percentile(fftTimings, fftTimingCount, .50)
    fun fftP95Us(): Long = percentile(fftTimings, fftTimingCount, .95)
    private fun percentile(values: LongArray, count: Long, p: Double): Long {
        val size = minOf(count, values.size.toLong()).toInt()
        if (size == 0) return 0L
        val sorted = values.copyOf(size).apply { sort() }
        return sorted[((size - 1) * p).toInt()]
    }
}
