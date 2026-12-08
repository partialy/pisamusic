package cn.partialy.pm.audioanalysis.model

enum class AudioAnalysisCapability { WAVEFORM, SPECTRUM, ENERGY, ONSET, TEMPO, BEAT }
enum class AudioAnalysisState { IDLE, WARMING, RUNNING, PAUSED, UNSUPPORTED, FALLBACK, ERROR }

data class AudioAnalysisStatus(
    val state: AudioAnalysisState = AudioAnalysisState.IDLE,
    val selectedQuality: AudioAnalysisQuality = AudioAnalysisQuality.BALANCED,
    val effectiveQuality: AudioAnalysisQuality = selectedQuality,
    val activeConsumers: Int = 0,
    val sourceRate: Int = 0,
    val channels: Int = 0,
    val droppedPcmFrames: Long = 0,
    val analysisFrames: Long = 0,
    val publishedFrames: Long = 0,
    val bufferUsage: Int = 0,
    val timelineSize: Int = 0,
    val analysisP95Us: Long = 0,
    val syncOffsetMs: Int = 0,
    val degraded: Boolean = false,
    val error: String? = null,
    val sourceEncoding: Int = 0,
    val capturedPcmFrames: Long = 0,
    val captureP95Us: Long = 0,
    val fftP50Us: Long = 0,
    val fftP95Us: Long = 0,
    val displayHz: Float = 0f,
)
