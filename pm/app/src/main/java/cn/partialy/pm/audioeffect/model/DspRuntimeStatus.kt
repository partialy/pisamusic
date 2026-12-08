package cn.partialy.pm.audioeffect.model

enum class DspRuntimeMode { NOT_CONFIGURED, DISABLED, ACTIVE, AB_BYPASS, UNSUPPORTED_FORMAT, NATIVE_FALLBACK, ERROR }

data class DspRuntimeStatus(val mode: DspRuntimeMode = DspRuntimeMode.NOT_CONFIGURED,
    val instanceId: Long = 0, val revision: Long = 0, val sampleRate: Int = 0,
    val channels: Int = 0, val encoding: Int = 0, val reason: String? = null,
    val transitioning: Boolean = false, val frames: Long = 0, val headroomDb: Double = 0.0,
    val processingMaxUs: Long = 0, val processingP50Us: Long = 0, val processingP95Us: Long = 0,
    val effectivePeqBands: Int = 0, val limiterReductionDb: Double = 0.0, val updatedAtMs: Long = 0)
