package cn.partialy.pm.ui.imageupload

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import coil.drawable.CrossfadeDrawable
import java.io.File
import java.io.OutputStream
import java.util.UUID

/**
 * 统一图片导出工具：提供安全的软件位图拷贝、相册写入（含失败清理与 IS_PENDING 处理）及系统分享 Intent 构建。
 */
internal object PmImageExportHelper {

    private const val SHARE_CACHE_RETENTION_MS = 24L * 3600L * 1000L

    /**
     * 将任意 [Drawable] 复制为独立的软件 [Bitmap.Config.ARGB_8888] 位图。
     * - 对 `HARDWARE` 位图安全执行像素拷贝，避免后台线程 `compress` 崩溃。
     * - 不持有 Coil 缓存原图引用；调用方须在导出结束后负责 `recycle()`。
     */
    fun captureSoftwareBitmap(drawable: Drawable): Bitmap? = runCatching {
        val target = (drawable as? CrossfadeDrawable)?.end ?: drawable
        if (target is BitmapDrawable) {
            val source = target.bitmap ?: return@runCatching null
            if (source.isRecycled) return@runCatching null
            return@runCatching source.copy(Bitmap.Config.ARGB_8888, false)
        }
        val width = target.intrinsicWidth
        val height = target.intrinsicHeight
        if (width <= 0 || height <= 0) return@runCatching null
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val oldBounds = Rect(target.bounds)
        try {
            target.setBounds(0, 0, width, height)
            target.draw(Canvas(bitmap))
            bitmap
        } catch (ex: Throwable) {
            if (!bitmap.isRecycled) bitmap.recycle()
            throw ex
        } finally {
            target.bounds = oldBounds
        }
    }.getOrNull()

    fun cleanupExpiredFiles(dir: File, retentionMs: Long = SHARE_CACHE_RETENTION_MS) {
        if (!dir.isDirectory) return
        val cutoff = System.currentTimeMillis() - retentionMs
        dir.listFiles()?.forEach { old ->
            if (old.isFile && old.lastModified() < cutoff) {
                runCatching { old.delete() }
            }
        }
    }

    private fun normalizeImageMimeType(mimeType: String, fileName: String): String {
        val cleaned = mimeType.substringBefore(';').trim().lowercase()
        if (cleaned.startsWith("image/")) return cleaned
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "heic", "heif" -> "image/heif"
            else -> "image/jpeg"
        }
    }

    fun saveToGallery(
        appContext: Context,
        fileName: String,
        mimeType: String,
        relativeSubDir: String = "PisaMusic",
        writer: (OutputStream) -> Boolean,
    ): Boolean {
        val resolver = appContext.contentResolver
        val safeMime = normalizeImageMimeType(mimeType, fileName)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, safeMime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$relativeSubDir")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        return try {
            val saved = resolver.openOutputStream(uri)?.use(writer) == true
            if (!saved) {
                resolver.delete(uri, null, null)
                false
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    resolver.update(uri, done, null, null)
                }
                true
            }
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            false
        }
    }

    fun saveBytesToGallery(
        appContext: Context,
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        relativeSubDir: String = "PisaMusic",
    ): Boolean = saveToGallery(
        appContext = appContext,
        fileName = fileName,
        mimeType = mimeType,
        relativeSubDir = relativeSubDir,
    ) { stream ->
        stream.write(bytes)
        true
    }

    fun saveBitmapToGallery(
        appContext: Context,
        bitmap: Bitmap,
        fileNamePrefix: String = "PisaMusic",
        relativeSubDir: String = "PisaMusic",
    ): Boolean {
        val hasAlpha = bitmap.hasAlpha()
        val ext = if (hasAlpha) "png" else "jpg"
        val mime = if (hasAlpha) "image/png" else "image/jpeg"
        val fileName = "${fileNamePrefix}_${System.currentTimeMillis()}.$ext"
        val format = if (hasAlpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val quality = if (hasAlpha) 100 else 92
        return saveToGallery(
            appContext = appContext,
            fileName = fileName,
            mimeType = mime,
            relativeSubDir = relativeSubDir,
        ) { stream ->
            bitmap.compress(format, quality, stream)
        }
    }

    fun buildShareImageIntent(
        context: Context,
        bitmap: Bitmap,
        cacheSubDir: String = "pm_image_share",
    ): Intent {
        val shareDir = File(context.cacheDir, cacheSubDir).apply { mkdirs() }
        cleanupExpiredFiles(shareDir)
        val hasAlpha = bitmap.hasAlpha()
        val ext = if (hasAlpha) "png" else "jpg"
        val mime = if (hasAlpha) "image/png" else "image/jpeg"
        val file = File(shareDir, "share_${UUID.randomUUID().toString().replace("-", "").take(12)}.$ext")
        file.outputStream().use { stream ->
            val format = if (hasAlpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            check(bitmap.compress(format, if (hasAlpha) 100 else 92, stream))
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("image", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
