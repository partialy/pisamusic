package cn.partialy.pm.lanlink.audio

/**
 * 流式立体声 4 点 Catmull-Rom 三次 Hermite 重采样器（纯 Kotlin，可直接在 JVM 单测）。
 * - 支持任意输入采样率到 48kHz 的上采样/下采样（如 44.1kHz -> 48kHz、96kHz -> 48kHz）；
 * - 支持 48kHz -> 48kHz 零误差直通；
 * - 支持动态微调输出速率倍率（用于千兆内网无感微调）。
 */
class LanPcmResampler(
    val inputRate: Int,
    val outputRate: Int,
) {
    init {
        require(inputRate > 0 && outputRate > 0) { "Sample rates must be positive" }
    }

    fun interface StereoEmitter {
        fun emit(l: Float, r: Float)
    }

    private var hasPrev = false
    private var h0L = 0f
    private var h1L = 0f
    private var h2L = 0f
    private var h3L = 0f
    private var h0R = 0f
    private var h1R = 0f
    private var h2R = 0f
    private var h3R = 0f
    private var phase = 0.0 // 相对于当前段起点 h1 的小数位置 [0, ∞)

    fun reset() {
        hasPrev = false
        h0L = 0f; h1L = 0f; h2L = 0f; h3L = 0f
        h0R = 0f; h1R = 0f; h2R = 0f; h3R = 0f
        phase = 0.0
    }

    fun pushStereo(
        l: Float,
        r: Float,
        rateMultiplier: Double = 1.0,
        output: StereoEmitter,
    ) {
        if (inputRate == outputRate && rateMultiplier == 1.0 && !hasPrev && phase == 0.0) {
            output.emit(l.coerceIn(-1f, 1f), r.coerceIn(-1f, 1f))
            return
        }
        val step = (inputRate.toDouble() / outputRate.toDouble()) * rateMultiplier
        if (!hasPrev) {
            h0L = l; h1L = l; h2L = l; h3L = l
            h0R = r; h1R = r; h2R = r; h3R = r
            hasPrev = true
            phase = 0.0
            output.emit(l.coerceIn(-1f, 1f), r.coerceIn(-1f, 1f))
            phase += step
            return
        }

        h0L = h1L; h1L = h2L; h2L = h3L; h3L = l
        h0R = h1R; h1R = h2R; h2R = h3R; h3R = r

        while (phase <= 1.0) {
            val t = phase.toFloat().coerceIn(0f, 1f)
            val outL = hermite(h0L, h1L, h2L, h3L, t)
            val outR = hermite(h0R, h1R, h2R, h3R, t)
            output.emit(outL.coerceIn(-1f, 1f), outR.coerceIn(-1f, 1f))
            phase += step
        }
        phase -= 1.0
    }

    companion object {
        fun hermite(y0: Float, y1: Float, y2: Float, y3: Float, t: Float): Float {
            val c0 = y1
            val c1 = 0.5f * (y2 - y0)
            val c2 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3
            val c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2)
            return ((c3 * t + c2) * t + c1) * t + c0
        }
    }
}
