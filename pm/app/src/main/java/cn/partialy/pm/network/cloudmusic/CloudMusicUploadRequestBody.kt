package cn.partialy.pm.network.cloudmusic

import android.content.ContentResolver
import android.net.Uri
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import okhttp3.MediaType
import okhttp3.RequestBody
import okio.BufferedSink

/** 每次写入都重新打开 Content URI，避免把音频整体读入内存。 */
class CloudMusicUploadRequestBody(
    private val contentResolver: ContentResolver,
    private val uri: Uri,
    private val size: Long,
    private val mediaType: MediaType?,
    private val isCallCanceled: () -> Boolean = { false },
    private val onProgress: (Int) -> Unit = {},
    private val offset: Long = 0,
    private val checkEndOfFile: Boolean = true,
    private val preparedBytes: ByteArray? = null,
) : RequestBody() {
    private val cancellationRequested = AtomicBoolean(false)
    private val activeInput = AtomicReference<InputStream?>()

    override fun contentType(): MediaType? = mediaType

    override fun contentLength(): Long = size

    override fun writeTo(sink: BufferedSink) {
        ensureActive()
        onProgress(0)

        val input = preparedBytes?.inputStream() ?: contentResolver.openInputStream(uri)
            ?: throw IOException("无法打开所选文件")
        if (!activeInput.compareAndSet(null, input)) {
            input.close()
            throw IOException("所选文件正在上传")
        }

        try {
            var remainingOffset = offset
            while (remainingOffset > 0) {
                ensureActive()
                val skipped = input.skip(remainingOffset)
                if (skipped > 0) remainingOffset -= skipped
                else if (input.read() < 0) throw IOException("所选文件大小已变化，请重新选择")
                else remainingOffset--
            }
            val buffer = ByteArray(BUFFER_SIZE)
            var written = 0L
            var lastProgress = 0
            while (written < size) {
                ensureActive()
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), size - written).toInt())
                if (read < 0) break
                if (read == 0) continue
                ensureActive()
                sink.write(buffer, 0, read)
                written += read

                val progress = ((written.toDouble() / size.toDouble()) * 100.0)
                    .toInt()
                    .coerceIn(0, 100)
                if (progress != lastProgress) {
                    lastProgress = progress
                    onProgress(progress)
                }
            }
            ensureActive()
            if (written != size || (checkEndOfFile && input.read() != -1)) {
                throw IOException("所选文件大小已变化，请重新选择")
            }
            if (lastProgress < 100) onProgress(100)
        } finally {
            activeInput.compareAndSet(input, null)
            input.close()
        }
    }

    /** 协程取消时关闭正在读取的 Content URI，使阻塞中的 read 尽快退出。 */
    fun cancel() {
        cancellationRequested.set(true)
        runCatching { activeInput.getAndSet(null)?.close() }
    }

    private fun ensureActive() {
        if (cancellationRequested.get() || isCallCanceled()) {
            throw IOException("对象上传已取消")
        }
    }

    private companion object {
        const val BUFFER_SIZE = 32 * 1024
    }
}
