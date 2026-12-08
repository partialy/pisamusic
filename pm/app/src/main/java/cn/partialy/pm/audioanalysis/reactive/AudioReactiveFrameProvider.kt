package cn.partialy.pm.audioanalysis.reactive

import cn.partialy.pm.audioanalysis.AudioAnalysisManager
import cn.partialy.pm.audioanalysis.model.AudioAnalysisFrame
import cn.partialy.pm.audioanalysis.model.AudioBeatEvent
import cn.partialy.pm.audioanalysis.model.AudioBeatEventType

/** A visible render host owns one session and closes it when hidden. V1 does not bind any theme. */
class AudioReactiveFrameProvider(private val manager: AudioAnalysisManager) {
    fun subscribe(sources: Set<AudioReactiveSource>): Session {
        val requested = sources.toSet()
        val handle = if (requested.isEmpty()) null else manager.subscribe(requested.map { it.capability }.toSet())
        return Session(manager,requested,handle)
    }

    class Session internal constructor(
        private val manager: AudioAnalysisManager,
        private val sources: Set<AudioReactiveSource>,
        private var handle: AutoCloseable?,
    ) : AutoCloseable {
        private var generation = 0L
        private var cursor = 0L

        fun frame(): AudioAnalysisFrame = if (handle == null) AudioAnalysisFrame.EMPTY else manager.currentFrame()

        /** UI-thread cursor, each event delivered at most once, no catch-up after visibility/seek. */
        fun pollEvents(frame: AudioAnalysisFrame = frame()): List<AudioBeatEvent> {
            if (handle == null || !frame.isValid) {
                generation=0L
                cursor=0L
                return emptyList()
            }
            val newGeneration = generation != frame.streamGeneration
            if (newGeneration) {
                generation=frame.streamGeneration
                cursor=0L
            }
            val events=manager.eventsSince(generation,cursor)
            cursor=events.maxOfOrNull { it.sequence } ?: cursor
            if (newGeneration) return emptyList()
            return events.filter {
                when(it.type) {
                    AudioBeatEventType.BEAT -> AudioReactiveSource.BEAT in sources
                    AudioBeatEventType.ONSET,AudioBeatEventType.KICK_CANDIDATE -> AudioReactiveSource.ONSET in sources
                }
            }
        }

        override fun close() {
            handle?.close()
            handle=null
            generation=0L
            cursor=0L
        }
    }
}
