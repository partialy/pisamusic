package cn.partialy.pm.audioanalysis.model

enum class AudioBeatEventType { ONSET, KICK_CANDIDATE, BEAT }

data class AudioBeatEvent(
    val streamGeneration: Long,
    val sequence: Long,
    val presentationTimeUs: Long,
    val type: AudioBeatEventType,
    val strength: Float,
    val confidence: Float,
)
