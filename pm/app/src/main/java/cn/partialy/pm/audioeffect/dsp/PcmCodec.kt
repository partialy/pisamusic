package cn.partialy.pm.audioeffect.dsp

import java.nio.ByteBuffer
import kotlin.math.roundToLong

/** 显式小端编码，不依赖 ByteBuffer 的 byteOrder。 */
object PcmCodec {
    enum class Format(val bytes: Int) { PCM16(2), PCM24(3), PCM32(4), FLOAT32(4) }
    private fun readBits(b: ByteBuffer, count: Int): Int {
        var value = 0
        for (i in 0 until count) value = value or ((b.get().toInt() and 255) shl (8*i))
        return value
    }
    fun read(b: ByteBuffer, format: Format): Double {
        val bits = readBits(b,format.bytes)
        return when (format) {
            Format.PCM16 -> bits.toShort().toDouble()/32768.0
            Format.PCM24 -> ((bits shl 8) shr 8)/8388608.0
            Format.PCM32 -> bits/2147483648.0
            Format.FLOAT32 -> Float.fromBits(bits).toDouble().let { if(it.isFinite()) it else 0.0 }
        }
    }
    fun write(b: ByteBuffer, format: Format, sample: Double) {
        val s = if (sample.isFinite()) sample.coerceIn(-1.0,1.0) else 0.0
        val bits = when (format) {
            Format.PCM16 -> (s*32768).roundToLong().coerceIn(-32768,32767).toInt()
            Format.PCM24 -> (s*8388608).roundToLong().coerceIn(-8388608,8388607).toInt()
            Format.PCM32 -> (s*2147483648).roundToLong().coerceIn(Int.MIN_VALUE.toLong(),Int.MAX_VALUE.toLong()).toInt()
            Format.FLOAT32 -> s.toFloat().toBits()
        }
        for (i in 0 until format.bytes) b.put((bits ushr (8*i)).toByte())
    }
}
