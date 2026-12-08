package cn.partialy.pm.ui.player.theme.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.ColorInt
import cn.partialy.pm.R
import cn.partialy.pm.ui.player.theme.model.ButtonShellStyle
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 主题中心公共 UI 绘制与用户相册背景图私有目录管理工具。
 */
internal object ThemeSettingsUiKit {

    const val USER_BG_DIR_REL = "player-themes/user-bg"
    private const val MAX_BG_EDGE_PX = 2048

    fun roundedDrawable(
        @ColorInt fillColor: Int,
        radiusDp: Float,
        density: Float,
        @ColorInt strokeColor: Int = 0,
        strokeWidthDp: Float = 0f,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp * density
        setColor(fillColor)
        if (strokeWidthDp > 0f && strokeColor != 0) {
            setStroke((strokeWidthDp * density).roundToInt().coerceAtLeast(1), strokeColor)
        }
    }

    fun dashedRoundedDrawable(
        @ColorInt fillColor: Int,
        radiusDp: Float,
        density: Float,
        @ColorInt strokeColor: Int,
        strokeWidthDp: Float = 1.6f,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp * density
        setColor(fillColor)
        setStroke(
            (strokeWidthDp * density).roundToInt().coerceAtLeast(1),
            strokeColor,
            6f * density,
            4f * density,
        )
    }

    fun circleDrawable(
        @ColorInt fillColor: Int,
        @ColorInt strokeColor: Int = 0,
        strokeWidthDp: Float = 0f,
        density: Float = 1f,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fillColor)
        if (strokeWidthDp > 0f && strokeColor != 0) {
            setStroke((strokeWidthDp * density).roundToInt().coerceAtLeast(1), strokeColor)
        }
    }

    fun shellDisplayName(context: Context, style: ButtonShellStyle): String = when (style) {
        ButtonShellStyle.NONE -> context.getString(R.string.player_theme_shell_none)
        ButtonShellStyle.LIQUID -> context.getString(R.string.player_theme_shell_liquid)
        ButtonShellStyle.FROSTED -> context.getString(R.string.player_theme_shell_frosted)
        ButtonShellStyle.FROZEN -> context.getString(R.string.player_theme_shell_frozen)
    }

    /**
     * 将相册所选图片安全解码并等比缩至最长边 <= 2048px，压缩为 WebP 写入应用私有目录，
     * 返回相对 filesDir 路径（`player-themes/user-bg/<uuid>.webp`），规避外部 URI 权限失效。
     */
    fun importUserBackgroundImage(context: Context, uri: Uri): String? {
        val decoded = decodeScaledBitmap(context, uri) ?: return null
        val targetDir = File(context.filesDir, USER_BG_DIR_REL).apply { mkdirs() }
        val fileName = "${UUID.randomUUID().toString().replace("-", "")}.webp"
        val tempFile = File(targetDir, "$fileName.tmp")
        val finalFile = File(targetDir, fileName)
        return try {
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            FileOutputStream(tempFile).use { out ->
                val ok = decoded.compress(format, 88, out)
                if (!ok) error("compress_failed")
            }
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }
            "$USER_BG_DIR_REL/$fileName"
        } catch (_: Throwable) {
            tempFile.delete()
            finalFile.delete()
            null
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    /**
     * 清理不再被任何已保存自定义搭配引用的私有背景图文件。
     */
    fun cleanupUnreferencedBackgroundImages(
        filesDir: File,
        profile: PlayerThemeProfile,
        extraKeepRelativePath: String? = null,
    ): Int {
        val dir = File(filesDir, USER_BG_DIR_REL)
        if (!dir.isDirectory) return 0
        val referencedNames = hashSetOf<String>()
        profile.customThemes.forEach { entry ->
            extractUserBgFileName(entry.config.background.imageUri)?.let { referencedNames += it }
        }
        extractUserBgFileName(extraKeepRelativePath)?.let { referencedNames += it }

        var deleted = 0
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name !in referencedNames) {
                if (file.delete()) deleted++
            }
        }
        return deleted
    }

    internal fun extractUserBgFileName(imageUri: String?): String? {
        val raw = imageUri?.trim()?.replace('\\', '/') ?: return null
        if (!raw.startsWith("$USER_BG_DIR_REL/")) return null
        val name = raw.removePrefix("$USER_BG_DIR_REL/")
        return name.takeIf { it.isNotEmpty() && !it.contains('/') && !it.contains("..") }
    }

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "${safe} B"
            safe < 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f KB", safe / 1024.0)
            else -> String.format(java.util.Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
        }
    }

    private fun decodeScaledBitmap(context: Context, uri: Uri): Bitmap? {
        return runCatching {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val maxEdge = max(w, h)
                if (maxEdge > MAX_BG_EDGE_PX) {
                    val scale = MAX_BG_EDGE_PX.toFloat() / maxEdge.toFloat()
                    decoder.setTargetSize(
                        (w * scale).roundToInt().coerceAtLeast(1),
                        (h * scale).roundToInt().coerceAtLeast(1),
                    )
                }
            }
        }.getOrElse {
            @Suppress("DEPRECATION")
            runCatching {
                val raw = MediaStore.Images.Media.getBitmap(context.contentResolver, uri) ?: return@runCatching null
                val maxEdge = max(raw.width, raw.height)
                if (maxEdge <= MAX_BG_EDGE_PX) {
                    raw
                } else {
                    val scale = MAX_BG_EDGE_PX.toFloat() / maxEdge.toFloat()
                    val scaled = Bitmap.createScaledBitmap(
                        raw,
                        (raw.width * scale).roundToInt().coerceAtLeast(1),
                        (raw.height * scale).roundToInt().coerceAtLeast(1),
                        true,
                    )
                    if (scaled !== raw) raw.recycle()
                    scaled
                }
            }.getOrNull()
        }
    }
}
