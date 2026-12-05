package cn.partialy.pm.ui.mine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.annotation.StringRes
import cn.partialy.pm.R
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okio.buffer
import okio.source

/** 在图像解码和写入完成后才替换头图。 */
internal class MineHeaderBackgroundStore(private val context: Context) {
    private val image = File(context.noBackupFilesDir, "mine-header-background.png")

    fun customImage(): File? = image.takeIf { it.isFile }

    suspend fun importImage(uri: Uri): Bitmap = withContext(Dispatchers.IO) {
        val bytes = runInterruptible {
            context.contentResolver.openInputStream(uri)?.source()?.buffer()?.use { source ->
                if (source.request(MAX_IMAGE_BYTES + 1)) throw MineBackgroundException(R.string.mine_background_size_limit)
                source.readByteArray()
            } ?: throw MineBackgroundException(R.string.mine_background_failed)
        }
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val width = info.size.width
            val height = info.size.height
            val longestEdge = maxOf(width, height)
            if (longestEdge > MAX_EDGE) {
                decoder.setTargetSize(
                    (width.toLong() * MAX_EDGE / longestEdge).toInt().coerceAtLeast(1),
                    (height.toLong() * MAX_EDGE / longestEdge).toInt().coerceAtLeast(1),
                )
            }
        }
        val staged = File.createTempFile("mine-header-", ".png", context.noBackupFilesDir)
        try {
            staged.outputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            }
            ensureActive()
            Files.move(staged.toPath(), image.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (error: Exception) {
            bitmap.recycle()
            throw error
        } finally {
            staged.delete()
        }
        bitmap
    }

    fun useWyBackground() {
        Files.deleteIfExists(image.toPath())
    }

    private companion object {
        const val MAX_IMAGE_BYTES = 20L * 1024 * 1024
        const val MAX_EDGE = 1920
    }
}

internal class MineBackgroundException(@StringRes val messageRes: Int) : Exception()
