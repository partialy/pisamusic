package cn.partialy.pm.ui.mine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.annotation.StringRes
import cn.partialy.pm.R
import cn.partialy.pm.ui.imageupload.ImageUploadController
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 在图像解码和写入完成后才替换头图，并支持焕新版「默认淡蓝白无图模式」。 */
internal class MineHeaderBackgroundStore(private val context: Context) {
    private val image = File(context.noBackupFilesDir, "mine-header-background.webp")
    private val legacyImage = File(context.noBackupFilesDir, "mine-header-background.png")
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isAmbientDefault(): Boolean = prefs.getBoolean(KEY_USE_AMBIENT_DEFAULT, false)

    fun customImage(): File? = image.takeIf { it.isFile } ?: legacyImage.takeIf { it.isFile }

    suspend fun importImage(uri: Uri): Bitmap = withContext(Dispatchers.IO) {
        val prepared = ImageUploadController.prepare(
            context = context,
            fileBaseName = "mine-header-background",
            maxLongEdge = MAX_EDGE,
            source = ImageDecoder.createSource(context.contentResolver, uri),
        )
        val staged = File.createTempFile("mine-header-", ".webp", context.noBackupFilesDir)
        try {
            staged.writeBytes(prepared.bytes)
            val bitmap = BitmapFactory.decodeFile(staged.absolutePath)
                ?: throw MineBackgroundException(R.string.mine_background_failed)
            try {
                ensureActive()
                Files.move(staged.toPath(), image.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (error: Exception) {
                bitmap.recycle()
                throw error
            }
            legacyImage.delete()
            prefs.edit().putBoolean(KEY_USE_AMBIENT_DEFAULT, false).apply()
            bitmap
        } finally {
            staged.delete()
        }
    }

    fun useWyBackground() {
        Files.deleteIfExists(legacyImage.toPath())
        Files.deleteIfExists(image.toPath())
        prefs.edit().putBoolean(KEY_USE_AMBIENT_DEFAULT, false).apply()
    }

    fun useAmbientDefault() {
        Files.deleteIfExists(legacyImage.toPath())
        Files.deleteIfExists(image.toPath())
        prefs.edit().putBoolean(KEY_USE_AMBIENT_DEFAULT, true).apply()
    }

    private companion object {
        const val MAX_EDGE = 1920
        const val PREFS_NAME = "pm_mine_header_background"
        const val KEY_USE_AMBIENT_DEFAULT = "use_ambient_default"
    }
}

internal class MineBackgroundException(@StringRes val messageRes: Int) : Exception()
