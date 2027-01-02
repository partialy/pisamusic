package cn.partialy.pm.ui.imageupload

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.annotation.MainThread
import cn.partialy.pm.R
import cn.partialy.pm.ui.dialog.PmLoadingDialog
import java.io.ByteArrayOutputStream
import java.io.InterruptedIOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

internal object ImageUploadController {
    const val MAX_SOURCE_BYTES = 32 * 1024 * 1024
    private const val MAX_SOURCE_EDGE = 16384
    private const val MAX_SOURCE_PIXELS = 32_000_000L
    private val qualities = intArrayOf(90, 82, 74, 65, 55)

    /** JPEG 保留歌单封面既有协议；其余按业务输出 WebP。 */
    enum class Policy(val maxLongEdge: Int, val maxBytes: Long, val jpeg: Boolean = false) {
        AVATAR(1024, 300 * 1024L),
        FEEDBACK(1920, 1024 * 1024L),
        PLAYLIST_COVER(1024, 500 * 1024L, jpeg = true),
        SUBMISSION_COVER(1024, 500 * 1024L),
        MINE_BACKGROUND(1920, 1024 * 1024L),
        PLAYER_BACKGROUND(2048, 1536 * 1024L),
    }

    class PreparedImage(
        val fileName: String,
        val bytes: ByteArray,
        val mimeType: String,
        val width: Int = 0,
        val height: Int = 0,
    )

    data class EncodedImage(
        val bytes: ByteArray,
        val width: Int,
        val height: Int,
    )

    class ProcessingException(override val message: String, cause: Exception) : Exception(message, cause)

    @MainThread
    suspend fun <P, T> upload(
        activity: ComponentActivity,
        prepare: suspend () -> P,
        uploadPrepared: suspend (P) -> T,
    ): T {
        val loading = PmLoadingDialog.show(
            activity = activity,
            message = activity.getText(R.string.image_upload_processing),
            timeoutMs = null,
        )
        try {
            val prepared = withContext(Dispatchers.IO) { prepare() }
            loading.updateMessage(activity.getText(R.string.image_upload_uploading))
            return withContext(Dispatchers.IO) { uploadPrepared(prepared) }
        } finally {
            loading.dismiss()
        }
    }

    /** 不信任外部 ContentProvider 报告的文件大小；只读入有界原图副本。须在 IO 线程调用。 */
    fun sourceFromUri(context: Context, uri: Uri): ImageDecoder.Source {
        return ImageDecoder.createSource(ByteBuffer.wrap(readSourceBytes(context, uri)))
    }

    suspend fun sourceFromUriAsync(context: Context, uri: Uri): ImageDecoder.Source =
        runInterruptible(Dispatchers.IO) { sourceFromUri(context, uri) }

    fun readSourceBytes(context: Context, uri: Uri): ByteArray =
        context.contentResolver.openInputStream(uri)?.use { readBoundedBytes(it) } ?: error("无法读取图片")

    fun readBoundedBytes(input: InputStream, maxBytes: Int = MAX_SOURCE_BYTES): ByteArray {
        val output = ByteArrayOutputStream()
        copyBounded(input, output, maxBytes.toLong())
        return output.toByteArray()
    }

    fun copyBounded(
        input: InputStream,
        output: OutputStream,
        maxBytes: Long,
        isCancelled: () -> Boolean = { Thread.currentThread().isInterrupted },
    ): Long {
        require(maxBytes > 0)
        val buffer = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            if (isCancelled()) throw InterruptedIOException("图片处理已取消")
            val count = input.read(buffer)
            if (count < 0) break
            require(count <= maxBytes - total) { "图片原图超过大小限制" }
            output.write(buffer, 0, count)
            total += count
        }
        if (isCancelled()) throw InterruptedIOException("图片处理已取消")
        require(total > 0) { "图片为空" }
        return total
    }

    suspend fun prepare(
        context: Context,
        fileBaseName: String,
        policy: Policy,
        maxBytes: Long = policy.maxBytes,
        source: suspend () -> ImageDecoder.Source,
    ): PreparedImage {
        val encoded = try {
            val imageSource = withContext(Dispatchers.IO) { source() }
            runInterruptible(Dispatchers.IO) { encodeWithSize(imageSource, policy, maxBytes) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw ProcessingException(context.getString(R.string.image_upload_processing_failed), error)
        }
        return if (policy.jpeg) PreparedImage("$fileBaseName.jpg", encoded.bytes, "image/jpeg", encoded.width, encoded.height)
        else PreparedImage("$fileBaseName.webp", encoded.bytes, "image/webp", encoded.width, encoded.height)
    }

    /** 完整处理整批图片；任一项失败或取消即整体抛错，不原图兜底或静默跳过。 */
    suspend fun prepareBatch(
        context: Context,
        items: List<Pair<String, suspend () -> ImageDecoder.Source>>,
        policy: Policy,
        maxBytes: Long = policy.maxBytes,
    ): List<PreparedImage> {
        val results = ArrayList<PreparedImage>(items.size)
        for ((fileBaseName, source) in items) {
            currentCoroutineContext().ensureActive()
            results.add(prepare(context, fileBaseName, policy, maxBytes, source))
        }
        currentCoroutineContext().ensureActive()
        return results
    }

    private fun checkInterrupted() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("图片处理已取消")
    }

    fun validateSourceDimensions(width: Int, height: Int) {
        require(width > 0 && height > 0 && width <= MAX_SOURCE_EDGE && height <= MAX_SOURCE_EDGE &&
            width.toLong() * height <= MAX_SOURCE_PIXELS) { "图片尺寸过大" }
    }

    /** 供受管本地导入同步复用；调用方必须在 IO 线程执行。 */
    fun encode(source: ImageDecoder.Source, policy: Policy, maxBytes: Long = policy.maxBytes): ByteArray =
        encodeWithSize(source, policy, maxBytes).bytes

    /** 返回压缩字节及实际输出宽高；调用方必须在 IO 线程执行。 */
    @Suppress("DEPRECATION")
    fun encodeWithSize(source: ImageDecoder.Source, policy: Policy, maxBytes: Long = policy.maxBytes): EncodedImage {
        checkInterrupted()
        val budget = minOf(policy.maxBytes, maxBytes)
        require(budget > 0)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            if (policy == Policy.PLAYLIST_COVER) {
                require(info.mimeType in setOf("image/jpeg", "image/png", "image/webp")) { "仅支持 JPG/PNG/WebP" }
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            val width = info.size.width
            val height = info.size.height
            validateSourceDimensions(width, height)
            val longEdge = maxOf(width, height)
            if (longEdge > policy.maxLongEdge) {
                decoder.setTargetSize(
                    (width.toLong() * policy.maxLongEdge / longEdge).toInt().coerceAtLeast(1),
                    (height.toLong() * policy.maxLongEdge / longEdge).toInt().coerceAtLeast(1),
                )
            }
        }
        var current = bitmap
        try {
            val format = when {
                policy.jpeg -> Bitmap.CompressFormat.JPEG
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> Bitmap.CompressFormat.WEBP_LOSSY
                else -> Bitmap.CompressFormat.WEBP
            }
            if (policy.jpeg && current.hasAlpha()) {
                current = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                Canvas(current).apply {
                    drawColor(Color.WHITE)
                    drawBitmap(bitmap, 0f, 0f, null)
                }
            }
            while (true) {
                for (quality in qualities) {
                    checkInterrupted()
                    val output = ByteArrayOutputStream()
                    check(current.compress(format, quality, output) && output.size() > 0) { "图片压缩失败" }
                    checkInterrupted()
                    if (output.size() <= budget) return EncodedImage(output.toByteArray(), current.width, current.height)
                }
                check(maxOf(current.width, current.height) > 256) { "图片无法压缩到目标大小" }
                val next = Bitmap.createScaledBitmap(
                    current,
                    (current.width * 0.75).toInt().coerceAtLeast(1),
                    (current.height * 0.75).toInt().coerceAtLeast(1),
                    true,
                )
                if (current !== bitmap) current.recycle()
                current = next
            }
        } finally {
            if (current !== bitmap) current.recycle()
            bitmap.recycle()
        }
    }
}
