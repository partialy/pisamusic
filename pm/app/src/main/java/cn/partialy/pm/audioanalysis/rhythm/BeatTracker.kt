package cn.partialy.pm.audioanalysis.rhythm

import cn.partialy.pm.audioanalysis.model.AudioBeatEventType
import cn.partialy.pm.audioanalysis.rhythm.upstream.BeatSenseTempoCore
import kotlin.math.abs
import kotlin.math.roundToLong

/** All input and output times are PCM PTS, never wall clock. */
internal class BeatTracker(
    framesPerSecond: Double,
    historySeconds: Double,
    tempoIntervalMs: Long,
    private val trackTempo: Boolean = true,
) {
    data class Pulse(val type: AudioBeatEventType, val ptsUs: Long, val strength: Float, val confidence: Float)
    data class Result(val bpm: Float?, val phase: Float?, val confidence: Float,
        val onsetStrength: Float, val beatStrength: Float, val pulses: List<Pulse>)

    private val core = BeatSenseTempoCore(framesPerSecond, historySeconds)
    private val detector = OnsetDetector()
    private val estimateIntervalUs = tempoIntervalMs * 1000L
    private var lastEstimateUs = Long.MIN_VALUE
    private var lastActivityUs = Long.MIN_VALUE
    private var anchorUs = 0L
    private var periodUs = 0.0
    private var confidence = 0f
    private var lastBeatUs = Long.MIN_VALUE
    private var previousPtsUs = Long.MIN_VALUE

    fun push(ptsUs: Long, flux: Double, rms: Float, bass: Float): Result {
        val onset = detector.push(ptsUs, flux, rms, bass)
        val events = ArrayList<Pulse>(3)
        if (onset.triggered) {
            events += Pulse(AudioBeatEventType.ONSET, ptsUs, onset.strength, 1f)
            if (onset.kickCandidate) events += Pulse(AudioBeatEventType.KICK_CANDIDATE, ptsUs, onset.strength, 1f)
        }
        if (rms >= 0.001f && flux > 0.25) lastActivityUs = ptsUs
        if (!trackTempo) return Result(null, null, 0f, onset.strength, 0f, events)
        core.push(if (rms >= 0.001f) flux else 0.0)
        val active = lastActivityUs != Long.MIN_VALUE && ptsUs - lastActivityUs <= 1_500_000L
        if (lastEstimateUs == Long.MIN_VALUE || ptsUs - lastEstimateUs >= estimateIntervalUs) {
            lastEstimateUs = ptsUs
            val estimate = core.estimate()
            if (estimate != null && estimate.confidence >= 0.2 && active) {
                val newPeriod = estimate.periodSec * 1e6
                val newAnchor = ptsUs - (estimate.lastBeatAgoSec * 1e6).roundToLong()
                // Maintain phase continuity when the tempo estimate remains close.
                if (periodUs > 0 && abs(newPeriod / periodUs - 1) < 0.08) {
                    val near = anchorUs + ((newAnchor - anchorUs) / periodUs).roundToLong() * periodUs
                    anchorUs = (near + (newAnchor - near) * 0.35).roundToLong()
                    periodUs += (newPeriod - periodUs) * 0.35
                } else {
                    anchorUs = newAnchor
                    periodUs = newPeriod
                }
                confidence = estimate.confidence.toFloat()
            } else { confidence = 0f }
        }
        if (!active) confidence = 0f
        val locked = confidence >= 0.25f && periodUs > 0 && rms >= 0.001f
        var beatStrength = 0f
        val phase = if (locked) {
            val pos = (ptsUs - anchorUs) / periodUs
            val index = kotlin.math.floor(pos)
            val beatUs = anchorUs + (index * periodUs).roundToLong()
            if (previousPtsUs != Long.MIN_VALUE && beatUs > previousPtsUs && beatUs <= ptsUs &&
                (lastBeatUs == Long.MIN_VALUE || beatUs - lastBeatUs >= periodUs * 0.65)) {
                lastBeatUs = beatUs
                beatStrength = confidence
                events += Pulse(AudioBeatEventType.BEAT, beatUs, confidence, confidence)
            }
            (pos - index).toFloat().coerceIn(0f, 0.999999f)
        } else null
        previousPtsUs = ptsUs
        return Result(if (locked) (60e6 / periodUs).toFloat() else null, phase,
            if (locked) confidence else 0f, onset.strength, beatStrength, events)
    }
}
