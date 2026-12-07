package cn.partialy.pm.ui.player.background

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.core.graphics.drawable.toBitmap
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class CoverFlowPaletteExtractor {
    suspend fun extract(drawable: Drawable): CoverFlowPalette =
        CoverFlowPaletteRules.fromCandidates(extractColors(drawable))

    /** 按占比返回封面原始色板；背景与 CD 共用采样，具体明暗由各自展示规则决定。 */
    suspend fun extractColors(drawable: Drawable): List<Int> = withContext(Dispatchers.Default) {
        val originalBitmap = (drawable as? BitmapDrawable)?.bitmap
        var swBitmap: Bitmap? = null
        val bitmap = if (originalBitmap != null && !originalBitmap.isRecycled) {
            val readableBitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                originalBitmap.config == Bitmap.Config.HARDWARE
            ) {
                originalBitmap.copy(Bitmap.Config.ARGB_8888, false)?.also { swBitmap = it }
                    ?: return@withContext emptyList()
            } else {
                originalBitmap
            }
            Bitmap.createScaledBitmap(readableBitmap, 48, 48, true)
        } else {
            runCatching {
                drawable.toBitmap(width = 48, height = 48, config = Bitmap.Config.ARGB_8888)
            }.getOrNull() ?: return@withContext emptyList()
        }

        try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val visible = pixels.filter { it ushr 24 >= 128 }
            if (visible.isEmpty()) return@withContext emptyList()
            // 先排除透明像素，避免量化丢失 alpha 后把透明黑色作为主色。
            val visibleBitmap = Bitmap.createBitmap(visible.toIntArray(), visible.size, 1, Bitmap.Config.ARGB_8888)
            try {
                val palette = Palette.from(visibleBitmap).maximumColorCount(8).generate()
                palette.swatches.sortedByDescending { it.population }.map { it.rgb }
            } finally {
                visibleBitmap.recycle()
            }
        } finally {
            if (bitmap !== originalBitmap && bitmap !== swBitmap && !bitmap.isRecycled) {
                bitmap.recycle()
            }
            val copied = swBitmap
            if (copied != null && copied !== originalBitmap && !copied.isRecycled) {
                copied.recycle()
            }
        }
    }
}
