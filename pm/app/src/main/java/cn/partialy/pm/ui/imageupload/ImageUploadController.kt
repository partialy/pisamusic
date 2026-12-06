package cn.partialy.pm.ui.imageupload

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.annotation.MainThread
import cn.partialy.pm.R
import cn.partialy.pm.ui.dialog.PmLoadingDialog
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

internal object ImageUploadController {
    private const val WEBP_QUALITY = 90

    class PreparedImage(val fileName: String, val bytes: ByteArray) {
        val mimeType: String get() = "image/webp"
    }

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
            useBrandAnimation = true,
        )
        try {
            val prepared = withContext(Dispatchers.IO) { prepare() }
            loading.updateMessage(activity.getText(R.string.image_upload_uploading))
            return withContext(Dispatchers.IO) { uploadPrepared(prepared) }
        } finally {
            loading.dismiss()
        }
    }

    suspend fun prepare(
        context: Context,
        fileBaseName: String,
        maxLongEdge: Int,
        source: ImageDecoder.Source,
    ): PreparedImage {
        require(maxLongEdge > 0)
        val bytes = try {
            runInterruptible(Dispatchers.IO) { encodeWebp(source, maxLongEdge) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw ProcessingException(context.getString(R.string.image_upload_processing_failed), error)
        }
        return PreparedImage("$fileBaseName.webp", bytes)
    }

    @Suppress("DEPRECATION")
    private fun encodeWebp(source: ImageDecoder.Source, maxLongEdge: Int): ByteArray {
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            val width = info.size.width
            val height = info.size.height
            val longEdge = maxOf(width, height)
            if (longEdge > maxLongEdge) {
                decoder.setTargetSize(
                    (width.toLong() * maxLongEdge / longEdge).toInt().coerceAtLeast(1),
                    (height.toLong() * maxLongEdge / longEdge).toInt().coerceAtLeast(1),
                )
            }
        }
        return try {
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                Bitmap.CompressFormat.WEBP
            }
            val output = ByteArrayOutputStream()
            check(bitmap.compress(format, WEBP_QUALITY, output) && output.size() > 0)
            output.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }
}
