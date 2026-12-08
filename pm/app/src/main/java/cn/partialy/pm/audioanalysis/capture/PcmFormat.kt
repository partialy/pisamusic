package cn.partialy.pm.audioanalysis.capture

import androidx.media3.common.C

internal data class PcmFormat(val sampleRate: Int, val channelCount: Int, val encoding: Int) {
    val bytesPerSample: Int get() = when (encoding) {
        C.ENCODING_PCM_8BIT -> 1
        C.ENCODING_PCM_16BIT -> 2
        C.ENCODING_PCM_24BIT -> 3
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
        else -> 0
    }
    val frameBytes: Int get() = bytesPerSample * channelCount
    val supported: Boolean get() = sampleRate in 8000..384000 && channelCount in 1..2 && bytesPerSample > 0
}
