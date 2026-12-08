package cn.partialy.pm.audioanalysis.capture

import androidx.media3.common.C

/** PCM is little endian at the Media3 raw sink boundary. */
internal object PcmConverter {
    fun decode(block: PcmRingBuffer.Block, sample: (Float, Float) -> Unit) {
        val format = block.format
        require(format.supported && format.channelCount in 1..2)
        val width = format.bytesPerSample
        val bytes = block.bytes
        var pos = 0
        fun value(index: Int): Float = when (format.encoding) {
            C.ENCODING_PCM_8BIT -> ((bytes[index].toInt() and 255) - 128) / 128f
            C.ENCODING_PCM_24BIT -> ((bytes[index].toInt() and 255) or
                ((bytes[index + 1].toInt() and 255) shl 8) or
                (bytes[index + 2].toInt() shl 16)) / 8388608f
            C.ENCODING_PCM_32BIT -> ((bytes[index].toInt() and 255) or
                ((bytes[index + 1].toInt() and 255) shl 8) or
                ((bytes[index + 2].toInt() and 255) shl 16) or
                (bytes[index + 3].toInt() shl 24)) / 2147483648f
            C.ENCODING_PCM_16BIT -> (((bytes[index].toInt() and 255) or
                (bytes[index + 1].toInt() shl 8)).toShort().toFloat() / 32768f)
            C.ENCODING_PCM_FLOAT -> Float.fromBits(
                (bytes[index].toInt() and 255) or
                ((bytes[index + 1].toInt() and 255) shl 8) or
                ((bytes[index + 2].toInt() and 255) shl 16) or
                (bytes[index + 3].toInt() shl 24)
            ).let { if (it.isFinite()) it.coerceIn(-1f, 1f) else 0f }
            else -> 0f
        }
        while (pos + format.frameBytes <= block.length) {
            val left = value(pos)
            val right = if (format.channelCount == 2) value(pos + width) else left
            sample(left, right)
            pos += format.frameBytes
        }
    }
}
