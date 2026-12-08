package cn.partialy.pm.audioanalysis.sync

import cn.partialy.pm.audioanalysis.model.AudioAnalysisFrame
import cn.partialy.pm.audioanalysis.model.AudioBeatEvent

/** Single worker owns this bounded PTS timeline. Never return a future frame or replay an old event. */
internal class AudioAnalysisTimeline(
    private val frameCapacity: Int = 256,
    private val eventCapacity: Int = 256,
    private val staleUs: Long = 300_000L,
) {
    private val frames = ArrayDeque<AudioAnalysisFrame>()
    private val pending = ArrayDeque<AudioBeatEvent>()
    private val recent = ArrayDeque<AudioBeatEvent>()
    private var lastFrame: AudioAnalysisFrame? = null
    val size: Int get() = frames.size
    val generation: Long? get() = lastFrame?.streamGeneration ?: frames.firstOrNull()?.streamGeneration

    fun clear() {
        frames.clear()
        pending.clear()
        recent.clear()
        lastFrame = null
    }

    fun offer(frame: AudioAnalysisFrame) {
        if (generation != null && generation != frame.streamGeneration) clear()
        if (frame.presentationTimeUs < ((frames.lastOrNull() ?: lastFrame)?.presentationTimeUs ?: Long.MIN_VALUE)) return
        if (frames.size >= frameCapacity) frames.removeFirst()
        frames.addLast(frame)
    }

    fun offer(event: AudioBeatEvent) {
        if (pending.size >= eventCapacity) pending.removeFirst()
        pending.addLast(event)
    }

    data class Result(val frame: AudioAnalysisFrame, val events: List<AudioBeatEvent>)

    fun at(positionUs: Long, suppressEvents: Boolean = false): Result {
        while (frames.firstOrNull()?.let { it.presentationTimeUs <= positionUs } == true) {
            lastFrame = frames.removeFirst()
        }
        while (pending.firstOrNull()?.let { it.presentationTimeUs <= positionUs } == true) {
            val e = pending.removeFirst()
            if (!suppressEvents && positionUs - e.presentationTimeUs <= staleUs) {
                if (recent.size >= eventCapacity) recent.removeFirst()
                recent.addLast(e)
            }
        }
        if (suppressEvents) recent.clear()
        while (recent.firstOrNull()?.let { positionUs - it.presentationTimeUs > 1_000_000L } == true) recent.removeFirst()
        val frame = lastFrame?.takeIf { positionUs - it.presentationTimeUs in 0..staleUs } ?: AudioAnalysisFrame.EMPTY
        return Result(frame, recent.toList())
    }
}
