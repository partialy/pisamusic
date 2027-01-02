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

    fun initialCropRect(imageAspect: Float, targetAspect: Float?): NormalizedCropRect {
        if (targetAspect == null || !targetAspect.isFinite() || targetAspect <= 0f || !imageAspect.isFinite() || imageAspect <= 0f) {
            return NormalizedCropRect()
        }
        val normRatio = targetAspect / imageAspect
        val w: Float
        val h: Float
        if (normRatio >= 1f) {
            w = 1f
            h = (1f / normRatio).coerceAtMost(1f)
        } else {
            h = 1f
            w = normRatio.coerceAtMost(1f)
        }
        val left = (1f - w) * 0.5f
        val top = (1f - h) * 0.5f
        return NormalizedCropRect(left, top, left + w, top + h)
    }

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
        imageAspect: Float = 1f,
        lockedAspect: Float? = null,
    ): NormalizedCropRect {
        if (handle == CropDragHandle.NONE || !dxNorm.isFinite() || !dyNorm.isFinite()) return start
        if (handle == CropDragHandle.MOVE) {
            val w = start.width.coerceIn(0f, 1f)
            val h = start.height.coerceIn(0f, 1f)
            val newLeft = (start.left + dxNorm).coerceIn(0f, 1f - w)
            val newTop = (start.top + dyNorm).coerceIn(0f, 1f - h)
            return NormalizedCropRect(newLeft, newTop, newLeft + w, newTop + h)
        }
        if (lockedAspect != null && lockedAspect.isFinite() && lockedAspect > 0f && imageAspect.isFinite() && imageAspect > 0f) {
            return adjustLockedCropRect(
                start = start,
                handle = handle,
                dxNorm = dxNorm,
                dyNorm = dyNorm,
                normRatio = lockedAspect / imageAspect,
            )
        }
        return when (handle) {
            CropDragHandle.NONE, CropDragHandle.MOVE -> start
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

    private fun adjustLockedCropRect(
        start: NormalizedCropRect,
        handle: CropDragHandle,
        dxNorm: Float,
        dyNorm: Float,
        normRatio: Float,
    ): NormalizedCropRect {
        val minW = MIN_CROP_FRACTION * minOf(1f, normRatio)
        val minH = minW / normRatio
        return when (handle) {
            CropDragHandle.TOP_LEFT,
            CropDragHandle.TOP_RIGHT,
            CropDragHandle.BOTTOM_LEFT,
            CropDragHandle.BOTTOM_RIGHT,
            -> {
                val leftEdge = handle == CropDragHandle.TOP_LEFT || handle == CropDragHandle.BOTTOM_LEFT
                val topEdge = handle == CropDragHandle.TOP_LEFT || handle == CropDragHandle.TOP_RIGHT
                val anchorX = if (leftEdge) start.right else start.left
                val anchorY = if (topEdge) start.bottom else start.top
                val signX = if (leftEdge) -1f else 1f
                val signY = if (topEdge) -1f else 1f
                val maxWByX = if (signX < 0f) anchorX else 1f - anchorX
                val maxHByY = if (signY < 0f) anchorY else 1f - anchorY
                val maxW = minOf(maxWByX, maxHByY * normRatio)
                val safeMinW = minOf(minW, maxW)
                val candidateW = start.width + signX * dxNorm
                val candidateWFromY = (start.height + signY * dyNorm) * normRatio
                val rawW = if (kotlin.math.abs(dxNorm) >= kotlin.math.abs(dyNorm)) candidateW else candidateWFromY
                val w = rawW.coerceIn(safeMinW, maxW)
                val h = w / normRatio
                NormalizedCropRect(
                    left = if (signX < 0f) anchorX - w else anchorX,
                    top = if (signY < 0f) anchorY - h else anchorY,
                    right = if (signX < 0f) anchorX else anchorX + w,
                    bottom = if (signY < 0f) anchorY else anchorY + h,
                )
            }
            CropDragHandle.LEFT, CropDragHandle.RIGHT -> {
                val leftEdge = handle == CropDragHandle.LEFT
                val anchorX = if (leftEdge) start.right else start.left
                val signX = if (leftEdge) -1f else 1f
                val centerY = (start.top + start.bottom) * 0.5f
                val maxH = minOf(centerY * 2f, (1f - centerY) * 2f)
                val maxWByX = if (signX < 0f) anchorX else 1f - anchorX
                val maxW = minOf(maxWByX, maxH * normRatio)
                val safeMinW = minOf(minW, maxW)
                val w = (start.width + signX * dxNorm).coerceIn(safeMinW, maxW)
                val h = w / normRatio
                NormalizedCropRect(
                    left = if (signX < 0f) anchorX - w else anchorX,
                    top = centerY - h * 0.5f,
                    right = if (signX < 0f) anchorX else anchorX + w,
                    bottom = centerY + h * 0.5f,
                )
            }
            CropDragHandle.TOP, CropDragHandle.BOTTOM -> {
                val topEdge = handle == CropDragHandle.TOP
                val anchorY = if (topEdge) start.bottom else start.top
                val signY = if (topEdge) -1f else 1f
                val centerX = (start.left + start.right) * 0.5f
                val maxW = minOf(centerX * 2f, (1f - centerX) * 2f)
                val maxHByY = if (signY < 0f) anchorY else 1f - anchorY
                val maxH = minOf(maxHByY, maxW / normRatio)
                val safeMinH = minOf(minH, maxH)
                val h = (start.height + signY * dyNorm).coerceIn(safeMinH, maxH)
                val w = h * normRatio
                NormalizedCropRect(
                    left = centerX - w * 0.5f,
                    top = if (signY < 0f) anchorY - h else anchorY,
                    right = centerX + w * 0.5f,
                    bottom = if (signY < 0f) anchorY else anchorY + h,
                )
            }
            CropDragHandle.NONE, CropDragHandle.MOVE -> start
        }
    }

    /** 将裁剪矩形映射为像素范围 [x, y, width, height]（保证至少 1×1 且不越界，不破坏窄比例锁定框）。 */
    fun toPixelCropBounds(
        rect: NormalizedCropRect,
        bitmapWidth: Int,
        bitmapHeight: Int,
        lockedAspect: Float? = null,
    ): IntArray {
        val w = bitmapWidth.coerceAtLeast(1)
        val h = bitmapHeight.coerceAtLeast(1)
        val l = rect.left.coerceIn(0f, 1f)
        val t = rect.top.coerceIn(0f, 1f)
        val r = rect.right.coerceIn(l, 1f)
        val b = rect.bottom.coerceIn(t, 1f)
        val left = (l * w).toInt().coerceIn(0, w - 1)
        val top = (t * h).toInt().coerceIn(0, h - 1)
        val right = (r * w).toInt().coerceIn(left + 1, w)
        val bottom = (b * h).toInt().coerceIn(top + 1, h)
        var cropWidth = right - left
        var cropHeight = bottom - top
        if (lockedAspect != null && lockedAspect.isFinite() && lockedAspect > 0f) {
            // 像素取整后再次约束比例，尤其是极窄图像的正方形裁剪。
            if (cropWidth.toDouble() / cropHeight > lockedAspect) {
                cropWidth = kotlin.math.round(cropHeight * lockedAspect).toInt().coerceIn(1, cropWidth)
            } else {
                cropHeight = kotlin.math.round(cropWidth / lockedAspect).toInt().coerceIn(1, cropHeight)
            }
        }
        return intArrayOf(left + (right - left - cropWidth) / 2, top + (bottom - top - cropHeight) / 2, cropWidth, cropHeight)
    }
}

/** 每张图仅保存归一化指令，切换图片后仍可撤销最近 20 步。 */
internal sealed interface PmImageEditOperation {
    data class Stroke(val value: NormalizedStroke) : PmImageEditOperation
    data object Rotate : PmImageEditOperation
    data class Crop(val rect: NormalizedCropRect, val aspect: Float?) : PmImageEditOperation
}

internal data class PmImageEditHistory(
    val fingerprint: String? = null,
    val operations: List<PmImageEditOperation> = emptyList(),
    val undoFloor: Int = 0,
) {
    val isEdited get() = operations.isNotEmpty()
    val canUndo get() = operations.size > undoFloor

    fun append(operation: PmImageEditOperation): PmImageEditHistory {
        val next = operations + operation
        return copy(operations = next, undoFloor = maxOf(undoFloor, next.size - 20))
    }

    fun undo(): PmImageEditHistory = if (canUndo) copy(operations = operations.dropLast(1)) else this

    fun reset(): PmImageEditHistory = copy(operations = emptyList(), undoFloor = 0)
}
