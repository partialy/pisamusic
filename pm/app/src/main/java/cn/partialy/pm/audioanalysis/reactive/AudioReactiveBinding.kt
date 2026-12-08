package cn.partialy.pm.audioanalysis.reactive

enum class AudioReactiveMode { CONTINUOUS, TRIGGER }

/** Schema V1 whitelist. Actual application to render parameters belongs to a later theme task. */
enum class AudioReactiveTarget(
    val key: String,
    val mode: AudioReactiveMode,
    val minimum: Float,
    val maximum: Float,
) {
    COVER_SCALE("cover.scale",AudioReactiveMode.CONTINUOUS,0.85f,1.15f),
    BACKGROUND_FLOW_SPEED("background.flowSpeed",AudioReactiveMode.CONTINUOUS,0f,2f),
    BACKGROUND_BRIGHTNESS("background.brightness",AudioReactiveMode.CONTINUOUS,0.5f,1.5f),
    PARTICLES_BURST("particles.burst",AudioReactiveMode.TRIGGER,0f,1f),
    COVER_PULSE("cover.pulse",AudioReactiveMode.TRIGGER,0f,1f);

    companion object { fun fromKey(key: String) = entries.firstOrNull { it.key == key } }
}

data class AudioReactiveBinding(
    val source: AudioReactiveSource,
    val target: AudioReactiveTarget,
    val mode: AudioReactiveMode = target.mode,
    val min: Float = target.minimum,
    val max: Float = target.maximum,
    val attackMs: Int = 30,
    val releaseMs: Int = 220,
    val minConfidence: Float = .6f,
    val cooldownMs: Int = 120,
) {
    /** Validate untrusted package data before enabling; unknown keys are rejected by enum lookup. */
    fun isValid(): Boolean =
        mode == target.mode && min.isFinite() && max.isFinite() &&
            min >= target.minimum && max <= target.maximum && min <= max &&
            attackMs in 0..2000 && releaseMs in 0..5000 &&
            minConfidence.isFinite() && minConfidence in 0f..1f && cooldownMs in 0..5000 &&
            source != AudioReactiveSource.SPECTRUM &&
            (mode != AudioReactiveMode.TRIGGER || source in setOf(AudioReactiveSource.BEAT,AudioReactiveSource.ONSET))
}

data class AudioReactiveConfig(
    val schemaVersion: Int = 1,
    val enabled: Boolean = false,
    val sensitivity: Float = .75f,
    val bindings: List<AudioReactiveBinding> = emptyList(),
) {
    fun isValid() = schemaVersion == 1 && sensitivity.isFinite() && sensitivity in 0f..1f &&
        bindings.size <= 24 && bindings.all { it.isValid() }
    fun sources(): Set<AudioReactiveSource> =
        if (enabled && isValid()) bindings.map { it.source }.toSet() else emptySet()
}
