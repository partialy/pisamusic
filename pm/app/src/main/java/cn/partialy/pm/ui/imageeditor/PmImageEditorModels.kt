package cn.partialy.pm.ui.imageeditor

/**
 * 纯 Kotlin 图片编辑几何与裁剪约束工具（便于 JVM 单测）。
 */
enum class PmEditorToolMode {
    NONE,
    DOODLE,
    MOSAIC,
    CROP,
}

data class NormalizedPoint(
    val x: Float,
    val y: Float,
)

data class NormalizedStroke(
    val isMosaic: Boolean,
    val colorInt: Int,
    /** 相对于图像短边的线宽比例 */
    val widthFraction: Float,
    val points: List<NormalizedPoint>,
)

data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val isFull: Boolean get() = left <= 0.002f && top <= 0.002f && right >= 0.998f && bottom >= 0.998f
}

enum class CropDragHandle {
    NONE,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    LEFT,
    TOP,
    RIGHT,
    BOTTOM,
    MOVE,
}

object PmImageEditorMath {
    const val MIN_CROP_FRACTION = 0.12f

    fun clampCropRect(rect: NormalizedCropRect): NormalizedCropRect {
        val l = rect.left.coerceIn(0f, 1f - MIN_CROP_FRACTION)
        val t = rect.top.coerceIn(0f, 1f - MIN_CROP_FRACTION)
        val r = rect.right.coerceIn(l + MIN_CROP_FRACTION, 1f)
        val b = rect.bottom.coerceIn(t + MIN_CROP_FRACTION, 1f)
        return NormalizedCropRect(l, t, r, b)
    }

    fun adjustCropRect(
        start: NormalizedCropRect,
        handle: CropDragHandle,
        dxNorm: Float,
        dyNorm: Float,
    ): NormalizedCropRect {
        return when (handle) {
            CropDragHandle.NONE -> start
            CropDragHandle.MOVE -> {
                val w = start.width.coerceAtLeast(MIN_CROP_FRACTION)
                val h = start.height.coerceAtLeast(MIN_CROP_FRACTION)
                val newLeft = (start.left + dxNorm).coerceIn(0f, 1f - w)
                val newTop = (start.top + dyNorm).coerceIn(0f, 1f - h)
                NormalizedCropRect(newLeft, newTop, newLeft + w, newTop + h)
            }
            CropDragHandle.LEFT -> {
                val newLeft = (start.left + dxNorm).coerceIn(0f, start.right - MIN_CROP_FRACTION)
                start.copy(left = newLeft)
            }
            CropDragHandle.RIGHT -> {
                val newRight = (start.right + dxNorm).coerceIn(start.left + MIN_CROP_FRACTION, 1f)
                start.copy(right = newRight)
            }
            CropDragHandle.TOP -> {
                val newTop = (start.top + dyNorm).coerceIn(0f, start.bottom - MIN_CROP_FRACTION)
                start.copy(top = newTop)
            }
            CropDragHandle.BOTTOM -> {
                val newBottom = (start.bottom + dyNorm).coerceIn(start.top + MIN_CROP_FRACTION, 1f)
                start.copy(bottom = newBottom)
            }
            CropDragHandle.TOP_LEFT -> {
                val newLeft = (start.left + dxNorm).coerceIn(0f, start.right - MIN_CROP_FRACTION)
                val newTop = (start.top + dyNorm).coerceIn(0f, start.bottom - MIN_CROP_FRACTION)
                start.copy(left = newLeft, top = newTop)
            }
            CropDragHandle.TOP_RIGHT -> {
                val newRight = (start.right + dxNorm).coerceIn(start.left + MIN_CROP_FRACTION, 1f)
                val newTop = (start.top + dyNorm).coerceIn(0f, start.bottom - MIN_CROP_FRACTION)
                start.copy(right = newRight, top = newTop)
            }
            CropDragHandle.BOTTOM_LEFT -> {
                val newLeft = (start.left + dxNorm).coerceIn(0f, start.right - MIN_CROP_FRACTION)
                val newBottom = (start.bottom + dyNorm).coerceIn(start.top + MIN_CROP_FRACTION, 1f)
                start.copy(left = newLeft, bottom = newBottom)
            }
            CropDragHandle.BOTTOM_RIGHT -> {
                val newRight = (start.right + dxNorm).coerceIn(start.left + MIN_CROP_FRACTION, 1f)
                val newBottom = (start.bottom + dyNorm).coerceIn(start.top + MIN_CROP_FRACTION, 1f)
                start.copy(right = newRight, bottom = newBottom)
            }
        }
    }

    /** 将裁剪矩形映射为像素范围 [x, y, width, height]（保证至少 1×1 且不越界）。 */
    fun toPixelCropBounds(
        rect: NormalizedCropRect,
        bitmapWidth: Int,
        bitmapHeight: Int,
    ): IntArray {
        val w = bitmapWidth.coerceAtLeast(1)
        val h = bitmapHeight.coerceAtLeast(1)
        val c = clampCropRect(rect)
        val left = (c.left * w).toInt().coerceIn(0, w - 1)
        val top = (c.top * h).toInt().coerceIn(0, h - 1)
        val right = (c.right * w).toInt().coerceIn(left + 1, w)
        val bottom = (c.bottom * h).toInt().coerceIn(top + 1, h)
        return intArrayOf(left, top, right - left, bottom - top)
    }
}
