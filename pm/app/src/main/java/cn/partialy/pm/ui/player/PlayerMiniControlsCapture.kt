package cn.partialy.pm.ui.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import cn.partialy.pm.ui.widget.MiniPlayerCardView
import kotlin.math.roundToInt

/** 在转场开始时采集一组按钮，形变帧只移动和混合已缓存的位图。 */
internal class PlayerMiniControlsCapture(
    private val boundsInRoot: (View) -> PlayerJellySpringMath.RectBounds,
) {
    private var bitmap: Bitmap? = null
    private var cacheKey: String? = null

    fun capture(card: MiniPlayerCardView, ids: List<Int>, stateKey: String? = null): PlayerMiniControlsSnapshot? {
        val hosts = ids.mapNotNull { id ->
            card.findViewById<View>(id)?.takeIf { it.visibility == View.VISIBLE && it.width > 0 && it.height > 0 }
        }
        if (hosts.isEmpty()) return null

        val cardBounds = boundsInRoot(card)
        val bounds = hosts.map(boundsInRoot)
        val left = bounds.minOf { it.left }
        val top = bounds.minOf { it.top }
        val right = bounds.maxOf { it.right }
        val bottom = bounds.maxOf { it.bottom }
        val width = (right - left).roundToInt().coerceAtLeast(1)
        val height = (bottom - top).roundToInt().coerceAtLeast(1)
        val rightInset = (cardBounds.left + card.visibleWidthPx() - right).coerceAtLeast(0f)
        val key = stateKey?.let { "${System.identityHashCode(card)}:$it:$bounds" }
        val existing = bitmap?.takeIf { !it.isRecycled && it.width == width && it.height == height }
        val target = existing ?: try {
            release()
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap = it }
        } catch (_: OutOfMemoryError) {
            return null
        }

        if (existing == null || key == null || key != cacheKey) {
            try {
                target.eraseColor(Color.TRANSPARENT)
                val canvas = Canvas(target)
                hosts.forEachIndexed { index, view ->
                    val hostBounds = bounds[index]
                    val save = canvas.save()
                    canvas.translate(hostBounds.left - left, hostBounds.top - top)
                    view.draw(canvas)
                    canvas.restoreToCount(save)
                }
                cacheKey = key
            } catch (_: RuntimeException) {
                invalidate()
                return null
            }
        }
        return PlayerMiniControlsSnapshot(target, left - cardBounds.left, rightInset, top - cardBounds.top)
    }

    fun invalidate() {
        cacheKey = null
    }

    fun release() {
        bitmap?.recycle()
        bitmap = null
        invalidate()
    }
}
