package cn.partialy.pm.lanlink.audio

/**
 * 轻量流式立体声线性重采样器（纯 Kotlin，可直接在 JVM 单测）。
 * - 支持任意输入采样率到 48kHz 的上采样/下采样（如 44.1kHz -> 48kHz、96kHz -> 48kHz）；
 * - 支持 48kHz -> 48kHz 零误差直通；
 * - 支持动态微调输出速率倍率（用于子设备三段式无感纠偏，如 0.992..1.008）。
 */
class LanPcmResampler(
    val inputRate: Int,
    val outputRate: Int,
) {
    init {
        require(inputRate > 0 && outputRate > 0) { "Sample rates must be positive" }
    }

    private var hasPrev = false
    private var prevL = 0f
    private var prevR = 0f
    private var phase = 0.0 // 相对于上一个样本 prev 的小数位置 [0, ∞)

    fun reset() {
        hasPrev = false
        prevL = 0f
        prevR = 0f
        phase = 0.0
    }

    /**
     * 输入一帧立体声浮点样本（范围 [-1f, 1f]），按给定 rateMultiplier 输出重采样后的样本。
     * rateMultiplier == 1.0 表示标准比例 inputRate / outputRate；
     * rateMultiplier > 1.0 表示消费输入更快（用于子设备追赶滞后）。
     */
    fun pushStereo(
        l: Float,
        r: Float,
        rateMultiplier: Double = 1.0,
        emit: (outL: Float, outR: Float) -> Unit,
    ) {
        if (inputRate == outputRate && rateMultiplier == 1.0 && !hasPrev && phase == 0.0) {
            emit(l.coerceIn(-1f, 1f), r.coerceIn(-1f, 1f))
            return
        }
        val step = (inputRate.toDouble() / outputRate.toDouble()) * rateMultiplier
        if (!hasPrev) {
            prevL = l
            prevR = r
            hasPrev = true
            phase = 0.0
            emit(l.coerceIn(-1f, 1f), r.coerceIn(-1f, 1f))
            phase += step
            return
        }

        // 当前样本位于位置 1.0，prev 位于位置 0.0
        while (phase <= 1.0) {
            val t = phase.toFloat().coerceIn(0f, 1f)
            val outL = prevL + (l - prevL) * t
            val outR = prevR + (r - prevR) * t
            emit(outL.coerceIn(-1f, 1f), outR.coerceIn(-1f, 1f))
            phase += step
        }
        phase -= 1.0
        prevL = l
        prevR = r
    }
}

/**
 * 1kHz / 15ms 短促校准脉冲发生器（每秒触发一次），用于辅助用户听觉对齐多设备偏移。
 */
class LanCalibrationPulseGenerator(
    private val sampleRate: Int = 48_000,
    private val intervalMs: Int = 1_000,
    private val pulseDurationMs: Int = 15,
    private val frequencyHz: Double = 1_000.0,
    private val amplitude: Float = 0.28f,
) {
    private val intervalSamples = (sampleRate * intervalMs) / 1000
    private val pulseSamples = (sampleRate * pulseDurationMs) / 1000
    private var cursor = 0

    fun reset() {
        cursor = 0
    }

    fun nextSample(): Float {
        val pos = cursor
        cursor = if (pos + 1 >= intervalSamples) 0 else pos + 1
        if (pos >= pulseSamples) return 0f
        val env = when {
            pos < 64 -> pos / 64f
            pos > pulseSamples - 128 -> ((pulseSamples - pos).coerceAtLeast(0)) / 128f
            else -> 1f
        }
        val phase = 2.0 * kotlin.math.PI * frequencyHz * pos / sampleRate
        return (kotlin.math.sin(phase) * amplitude * env).toFloat()
    }
}
