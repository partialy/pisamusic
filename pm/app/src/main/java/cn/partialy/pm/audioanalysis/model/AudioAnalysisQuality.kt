package cn.partialy.pm.audioanalysis.model

enum class AudioAnalysisQuality(
    val sampleRate: Int,
    val fftSize: Int,
    val hopSize: Int,
    val spectrumBands: Int,
    val publishHz: Int,
    val waveformPoints: Int,
    val tempoIntervalMs: Long,
    val historySeconds: Double,
) {
    ECO(16000, 1024, 256, 32, 20, 128, 2000L, 12.0),
    BALANCED(24000, 2048, 512, 64, 30, 256, 1000L, 12.0),
    HIGH(48000, 4096, 512, 128, 60, 512, 500L, 16.0),
}
