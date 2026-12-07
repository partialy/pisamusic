package cn.partialy.pm.audioeffect.dsp

import kotlin.math.ceil
import kotlin.math.floor

class DelayLine(sampleRate: Int, maxDelayMs: Double) {
    init { require(sampleRate > 0 && maxDelayMs.isFinite() && maxDelayMs >= 0) }
    private val capacity = ceil(sampleRate * maxDelayMs / 1000).toInt() + 2
    private val samples = DoubleArray(capacity)
    private var cursor = 0
    fun push(value: Double) {
        samples[cursor] = value
        if (++cursor == capacity) cursor = 0
    }
    /** push 后读取；0 样本精确返回本次输入。 */
    fun read(delaySamples: Double): Double {
        val d = if (delaySamples.isFinite()) delaySamples.coerceIn(0.0,(capacity-2).toDouble()) else 0.0
        val whole = floor(d).toInt()
        val index = (cursor-1-whole+capacity)%capacity
        val prev = (index-1+capacity)%capacity
        val fraction = d-whole
        return samples[index]*(1-fraction)+samples[prev]*fraction
    }
    fun reset() { samples.fill(0.0); cursor = 0 }
}
