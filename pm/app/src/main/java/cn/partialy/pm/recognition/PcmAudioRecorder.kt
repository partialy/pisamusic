package cn.partialy.pm.recognition

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

/**
 * 8 kHz 单声道 16-bit 小端裸 PCM 采集器（无 WAV 文件头），
 * 边录边计算实时振幅（0f..1f）驱动雷达动画，并支持任意时刻安全拷贝已录字节切片。
 */
internal class PcmAudioRecorder(
    private val onAmplitude: (Float) -> Unit,
    private val onError: (Throwable) -> Unit,
) {
    private val lock = Any()
    private val buffer = ByteArrayOutputStream(MAX_RECORD_BYTES)
    @Volatile
    private var recording = false
    private var audioRecord: AudioRecord? = null
    private var workerThread: Thread? = null

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        stop()
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            onError(IllegalStateException("设备不支持当前录音采样率"))
            return false
        }
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf * 2, READ_CHUNK_BYTES * 2),
            )
        } catch (err: Throwable) {
            onError(err)
            return false
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            onError(IllegalStateException("麦克风初始化失败"))
            return false
        }

        synchronized(lock) {
            buffer.reset()
        }
        audioRecord = record
        recording = true
        try {
            record.startRecording()
        } catch (err: Throwable) {
            recording = false
            runCatching { record.release() }
            audioRecord = null
            onError(err)
            return false
        }

        workerThread = Thread({
            val chunk = ByteArray(READ_CHUNK_BYTES)
            try {
                while (recording) {
                    val read = record.read(chunk, 0, chunk.size)
                    if (read <= 0) {
                        if (read < 0) break
                        continue
                    }
                    synchronized(lock) {
                        val remaining = MAX_RECORD_BYTES - buffer.size()
                        if (remaining > 0) {
                            buffer.write(chunk, 0, minOf(read, remaining))
                        }
                    }
                    onAmplitude(computeNormalizedRms(chunk, read))
                }
            } catch (err: Throwable) {
                if (recording) onError(err)
            }
        }, "pm-pcm-recorder").apply { start() }
        return true
    }

    fun snapshotBytes(): ByteArray = synchronized(lock) { buffer.toByteArray() }

    fun getByteLength(): Int = synchronized(lock) { buffer.size() }

    fun stop() {
        recording = false
        val record = audioRecord
        audioRecord = null
        if (record != null) {
            runCatching { record.stop() }
            runCatching { record.release() }
        }
        val thread = workerThread
        workerThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            runCatching { thread.join(300L) }
        }
    }

    private fun computeNormalizedRms(bytes: ByteArray, length: Int): Float {
        val sampleCount = length / 2
        if (sampleCount <= 0) return 0f
        var sumSq = 0.0
        var i = 0
        while (i + 1 < length) {
            val lo = bytes[i].toInt() and 0xFF
            val hi = bytes[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample / 32768.0
            sumSq += norm * norm
            i += 2
        }
        val rms = sqrt(sumSq / sampleCount).toFloat()
        return (rms * 4.5f).coerceIn(0f, 1f)
    }

    companion object {
        const val SAMPLE_RATE = 8000
        const val BYTES_PER_SEC = SAMPLE_RATE * 2
        const val MAX_RECORD_BYTES = BYTES_PER_SEC * 15
        private const val READ_CHUNK_BYTES = 1600 // 100ms per read
    }
}
