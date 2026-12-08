package cn.partialy.pm.audioanalysis.model

/** Arrays have single ownership and are never exposed for modification by a consumer. */
class AudioAnalysisFrame internal constructor(
    val streamGeneration: Long,
    val sequence: Long,
    val presentationTimeUs: Long,
    val sampleRate: Int,
    val fftSize: Int,
    private val wave: FloatArray,
    private val bands: FloatArray,
    private val energies: FloatArray,
    val rms: Float,
    val rmsDb: Float,
    val peak: Float,
    val onsetStrength: Float = 0f,
    val beatStrength: Float = 0f,
    val bpm: Float? = null,
    val beatPhase: Float? = null,
    val beatConfidence: Float = 0f,
    val beatSequence: Long = 0L,
    val isValid: Boolean = true,
    val songKey: String? = null,
    val maxFrequencyHz: Int = sampleRate / 2,
    private val capabilityMask: Int = 0,
) {
    fun hasCapability(capability: AudioAnalysisCapability): Boolean =
        isValid && capabilityMask and (1 shl capability.ordinal) != 0
    val schemaVersion: Int get() = 1
    val waveformSize: Int get() = wave.size
    val spectrumSize: Int get() = bands.size
    fun waveformAt(index: Int): Float = wave[index]
    fun spectrumAt(index: Int): Float = bands[index]
    val subBass: Float get() = energies.getOrElse(0) { 0f }
    val bass: Float get() = energies.getOrElse(1) { 0f }
    val lowMid: Float get() = energies.getOrElse(2) { 0f }
    val mid: Float get() = energies.getOrElse(3) { 0f }
    val highMid: Float get() = energies.getOrElse(4) { 0f }
    val treble: Float get() = energies.getOrElse(5) { 0f }
    val low: Float get() = maxOf(subBass, bass)
    val middle: Float get() = maxOf(lowMid, mid)
    val high: Float get() = maxOf(highMid, treble)

    companion object {
        val EMPTY = AudioAnalysisFrame(0L, 0L, 0L, 0, 0, FloatArray(0), FloatArray(0),
            FloatArray(0), 0f, -120f, 0f, isValid = false)
    }
}
