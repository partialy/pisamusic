package cn.partialy.pm.ui.imageeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * 通用零依赖图片编辑画布：
 * - 涂鸦：归一化平滑贝塞尔路径 + 7 色画笔 + 逐步撤销；
 * - 马赛克打码：低分辨率方块底图 + 离屏 SRC_IN 遮罩，支持笔触大小切换与逐步撤销；
 * - 自由裁剪 + 90° 旋转：九宫格辅助线 + 四角/四边/拖动平移 + 应用烘焙入历史栈，可与涂鸦/打码任意顺序组合并撤销。
 */
class PmImageEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    data class EditSnapshot(
        val initialBitmap: Bitmap,
        val workingBitmap: Bitmap,
        val strokes: List<NormalizedStroke>,
        val hasBaseChanges: Boolean,
    ) {
        val isEdited: Boolean
            get() = hasBaseChanges || strokes.isNotEmpty()
    }

    private sealed class UndoStep {
        data object StrokeAdded : UndoStep()
        data class BaseReplaced(
            val previousBitmap: Bitmap,
            val previousStrokes: List<NormalizedStroke>,
            val previousHasBaseChanges: Boolean,
        ) : UndoStep()
    }

    var onStateChanged: (() -> Unit)? = null

    private var initialBitmap: Bitmap? = null
    private var workingBitmap: Bitmap? = null
    private var mosaicBitmap: Bitmap? = null
    private var hasBaseChanges: Boolean = false

    private val strokes = mutableListOf<NormalizedStroke>()
    private val undoStack = ArrayDeque<UndoStep>()

    var lockedCropAspect: Float? = null
        set(value) {
            field = value?.takeIf { it > 0f }
            if (toolMode == PmEditorToolMode.CROP) {
                cropRect = PmImageEditorMath.initialCropRect(currentImageAspect, field)
                invalidate()
            }
        }

    var toolMode: PmEditorToolMode = PmEditorToolMode.NONE
        set(value) {
            if (field == value) return
            field = value
            if (value == PmEditorToolMode.CROP) {
                cropRect = PmImageEditorMath.initialCropRect(currentImageAspect, lockedCropAspect)
            }
            activePoints.clear()
            activeCropHandle = CropDragHandle.NONE
            invalidate()
        }

    private val currentImageAspect: Float
        get() {
            val bmp = workingBitmap ?: return 1f
            return if (bmp.height > 0) bmp.width.toFloat() / bmp.height.toFloat() else 1f
        }

    var doodleColor: Int = Color.parseColor("#FF3B30")
    var doodleWidthFraction: Float = 0.014f
    var mosaicWidthFraction: Float = 0.055f

    private var cropRect: NormalizedCropRect = NormalizedCropRect()
    private var activeCropHandle: CropDragHandle = CropDragHandle.NONE
    private var cropDragStartRect: NormalizedCropRect = NormalizedCropRect()
    private var dragStartX: Float = 0f
    private var dragStartY: Float = 0f

    private val activePoints = mutableListOf<NormalizedPoint>()
    private val imageRect = RectF()
    private val tempRect = Rect()
    private val tempPath = Path()

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val mosaicBitmapPaint = Paint().apply {
        isFilterBitmap = false
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val maskPaint = Paint().apply {
        color = Color.argb(165, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val cropBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }
    private val cropGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(115, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = dp(0.8f)
    }
    private val cropCornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = dp(3.5f)
        strokeCap = Paint.Cap.SQUARE
    }

    val canUndo: Boolean
        get() = undoStack.isNotEmpty()

    val isEdited: Boolean
        get() = hasBaseChanges || strokes.isNotEmpty()

    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    fun bindSnapshot(snapshot: EditSnapshot) {
        releaseOwnedResources(keepBitmaps = setOf(snapshot.initialBitmap, snapshot.workingBitmap))
        initialBitmap = snapshot.initialBitmap
        workingBitmap = snapshot.workingBitmap
        hasBaseChanges = snapshot.hasBaseChanges
        strokes.clear()
        strokes.addAll(snapshot.strokes)
        undoStack.clear()
        repeat(min(snapshot.strokes.size, MAX_UNDO_STEPS)) {
            undoStack.addLast(UndoStep.StrokeAdded)
        }
        cropRect = PmImageEditorMath.initialCropRect(currentImageAspect, lockedCropAspect)
        activePoints.clear()
        activeCropHandle = CropDragHandle.NONE
        rebuildMosaicBitmap()
        computeImageRect()
        invalidate()
        onStateChanged?.invoke()
    }

    fun exportSnapshot(): EditSnapshot? {
        val init = initialBitmap ?: return null
        val work = workingBitmap ?: return null
        return EditSnapshot(
            initialBitmap = init,
            workingBitmap = work,
            strokes = strokes.toList(),
            hasBaseChanges = hasBaseChanges,
        )
    }

    fun undo(): Boolean {
        val step = undoStack.removeLastOrNull() ?: return false
        when (step) {
            UndoStep.StrokeAdded -> {
                if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex)
            }
            is UndoStep.BaseReplaced -> {
                val oldWork = workingBitmap
                workingBitmap = step.previousBitmap
                if (oldWork != null && oldWork !== initialBitmap && oldWork !== step.previousBitmap && !oldWork.isRecycled) {
                    oldWork.recycle()
                }
                strokes.clear()
                strokes.addAll(step.previousStrokes)
                hasBaseChanges = step.previousHasBaseChanges
                rebuildMosaicBitmap()
                computeImageRect()
            }
        }
        cropRect = PmImageEditorMath.initialCropRect(currentImageAspect, lockedCropAspect)
        invalidate()
        onStateChanged?.invoke()
        return true
    }

    fun resetToOriginal(): Boolean {
        val init = initialBitmap ?: return false
        if (!isEdited && undoStack.isEmpty()) return false
        releaseUndoBitmaps(keep = init)
        val oldWork = workingBitmap
        if (oldWork != null && oldWork !== init && !oldWork.isRecycled) {
            oldWork.recycle()
        }
        workingBitmap = init
        hasBaseChanges = false
        strokes.clear()
        undoStack.clear()
        cropRect = PmImageEditorMath.initialCropRect(currentImageAspect, lockedCropAspect)
        rebuildMosaicBitmap()
        computeImageRect()
        invalidate()
        onStateChanged?.invoke()
        return true
    }

    fun resetCropBox() {
        cropRect = PmImageEditorMath.initialCropRect(currentImageAspect, lockedCropAspect)
        invalidate()
    }

    /** 顺时针旋转 90° 并自动烘焙当前画面入历史栈（支持撤销）。 */
    fun rotateClockwise90(): Boolean {
        val baked = renderCurrentCompositeBitmap() ?: return false
        val matrix = Matrix().apply { postRotate(90f) }
        val rotated = Bitmap.createBitmap(baked, 0, 0, baked.width, baked.height, matrix, true)
        if (rotated !== baked && baked !== workingBitmap && baked !== initialBitmap) {
            baked.recycle()
        }
        pushBaseReplacement(rotated)
        return true
    }

    /** 应用当前自由裁剪框，将涂鸦/马赛克一同烘焙至新底图并压栈（支持撤销）。 */
    fun applyCurrentCrop(): Boolean {
        val work = workingBitmap ?: return false
        if (cropRect.isFull) return false
        val baked = renderCurrentCompositeBitmap() ?: return false
        val bounds = PmImageEditorMath.toPixelCropBounds(cropRect, baked.width, baked.height)
        val cropped = Bitmap.createBitmap(baked, bounds[0], bounds[1], bounds[2], bounds[3])
        if (cropped !== baked && baked !== work && baked !== initialBitmap) {
            baked.recycle()
        }
        pushBaseReplacement(cropped)
        return true
    }

    private fun pushUndoStep(step: UndoStep) {
        undoStack.addLast(step)
        if (undoStack.size > MAX_UNDO_STEPS) {
            val dropped = undoStack.removeFirst()
            if (dropped is UndoStep.BaseReplaced) {
                val bmp = dropped.previousBitmap
                val stillReferenced = bmp === initialBitmap || bmp === workingBitmap ||
                    undoStack.any { it is UndoStep.BaseReplaced && it.previousBitmap === bmp }
                if (!stillReferenced && !bmp.isRecycled) {
                    bmp.recycle()
                }
            }
        }
    }

    private fun pushBaseReplacement(newBase: Bitmap) {
        val prevWork = workingBitmap ?: return
        pushUndoStep(
            UndoStep.BaseReplaced(
                previousBitmap = prevWork,
                previousStrokes = strokes.toList(),
                previousHasBaseChanges = hasBaseChanges,
            ),
        )
        workingBitmap = newBase
        strokes.clear()
        hasBaseChanges = true
        cropRect = PmImageEditorMath.initialCropRect(currentImageAspect, lockedCropAspect)
        rebuildMosaicBitmap()
        computeImageRect()
        invalidate()
        onStateChanged?.invoke()
    }

    /** 合成当前画布最终成图（供保存或裁剪烘焙使用）。 */
    fun renderCurrentCompositeBitmap(): Bitmap? {
        val base = workingBitmap ?: return null
        return renderCompositeBitmap(base, strokes)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeImageRect()
    }

    private fun computeImageRect() {
        val bmp = workingBitmap
        if (bmp == null || width <= 0 || height <= 0 || bmp.width <= 0 || bmp.height <= 0) {
            imageRect.setEmpty()
            return
        }
        val pad = dp(16f)
        val availW = (width - pad * 2f).coerceAtLeast(1f)
        val availH = (height - pad * 2f).coerceAtLeast(1f)
        val scale = min(availW / bmp.width.toFloat(), availH / bmp.height.toFloat())
        val drawW = bmp.width * scale
        val drawH = bmp.height * scale
        val left = (width - drawW) * 0.5f
        val top = (height - drawH) * 0.5f
        imageRect.set(left, top, left + drawW, top + drawH)
    }

    private fun rebuildMosaicBitmap() {
        mosaicBitmap?.let { if (!it.isRecycled) it.recycle() }
        mosaicBitmap = workingBitmap?.let(::createPixelatedBitmap)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val base = workingBitmap ?: return
        if (imageRect.isEmpty) computeImageRect()
        if (imageRect.isEmpty) return

        // 1. 底层工作图
        canvas.drawBitmap(base, null, imageRect, bitmapPaint)

        // 2. 马赛克层（仅在涂抹路径区域透出像素方块图）
        val activeMosaic = toolMode == PmEditorToolMode.MOSAIC && activePoints.isNotEmpty()
        val hasMosaic = activeMosaic || strokes.any { it.isMosaic }
        val mosaic = mosaicBitmap
        if (hasMosaic && mosaic != null && !mosaic.isRecycled) {
            val saveCount = canvas.saveLayer(imageRect, null)
            strokePaint.color = Color.WHITE
            val shortSide = min(imageRect.width(), imageRect.height())
            for (s in strokes) {
                if (s.isMosaic) {
                    drawNormalizedStroke(canvas, s.points, s.widthFraction * shortSide)
                }
            }
            if (activeMosaic) {
                drawNormalizedStroke(canvas, activePoints, mosaicWidthFraction * shortSide)
            }
            tempRect.set(0, 0, mosaic.width, mosaic.height)
            canvas.drawBitmap(mosaic, tempRect, imageRect, mosaicBitmapPaint)
            canvas.restoreToCount(saveCount)
        }

        // 3. 涂鸦层
        val shortSide = min(imageRect.width(), imageRect.height())
        for (s in strokes) {
            if (!s.isMosaic) {
                strokePaint.color = s.colorInt
                drawNormalizedStroke(canvas, s.points, s.widthFraction * shortSide)
            }
        }
        if (toolMode == PmEditorToolMode.DOODLE && activePoints.isNotEmpty()) {
            strokePaint.color = doodleColor
            drawNormalizedStroke(canvas, activePoints, doodleWidthFraction * shortSide)
        }

        // 4. 裁剪框与暗色遮罩
        if (toolMode == PmEditorToolMode.CROP) {
            drawCropOverlay(canvas)
        }
    }

    private fun drawNormalizedStroke(canvas: Canvas, pts: List<NormalizedPoint>, strokeWidthPx: Float) {
        if (pts.isEmpty()) return
        strokePaint.strokeWidth = strokeWidthPx.coerceAtLeast(2f)
        if (pts.size == 1) {
            val sx = imageRect.left + pts[0].x * imageRect.width()
            val sy = imageRect.top + pts[0].y * imageRect.height()
            canvas.drawPoint(sx, sy, strokePaint)
            return
        }
        tempPath.reset()
        var prevX = imageRect.left + pts[0].x * imageRect.width()
        var prevY = imageRect.top + pts[0].y * imageRect.height()
        tempPath.moveTo(prevX, prevY)
        for (i in 1 until pts.size) {
            val currX = imageRect.left + pts[i].x * imageRect.width()
            val currY = imageRect.top + pts[i].y * imageRect.height()
            val midX = (prevX + currX) * 0.5f
            val midY = (prevY + currY) * 0.5f
            tempPath.quadTo(prevX, prevY, midX, midY)
            prevX = currX
            prevY = currY
        }
        tempPath.lineTo(prevX, prevY)
        canvas.drawPath(tempPath, strokePaint)
    }

    private fun drawCropOverlay(canvas: Canvas) {
        val l = imageRect.left + cropRect.left * imageRect.width()
        val t = imageRect.top + cropRect.top * imageRect.height()
        val r = imageRect.left + cropRect.right * imageRect.width()
        val b = imageRect.top + cropRect.bottom * imageRect.height()

        // 四周暗色遮罩
        canvas.drawRect(imageRect.left, imageRect.top, imageRect.right, t, maskPaint)
        canvas.drawRect(imageRect.left, b, imageRect.right, imageRect.bottom, maskPaint)
        canvas.drawRect(imageRect.left, t, l, b, maskPaint)
        canvas.drawRect(r, t, imageRect.right, b, maskPaint)

        // 九宫格辅助线
        val w = r - l
        val h = b - t
        canvas.drawLine(l + w / 3f, t, l + w / 3f, b, cropGridPaint)
        canvas.drawLine(l + w * 2f / 3f, t, l + w * 2f / 3f, b, cropGridPaint)
        canvas.drawLine(l, t + h / 3f, r, t + h / 3f, cropGridPaint)
        canvas.drawLine(l, t + h * 2f / 3f, r, t + h * 2f / 3f, cropGridPaint)

        // 裁剪主边框
        canvas.drawRect(l, t, r, b, cropBorderPaint)

        // 四角加粗 L 型手柄
        val cornerLen = min(dp(20f), min(w, h) * 0.35f)
        // 左上
        canvas.drawLine(l, t, l + cornerLen, t, cropCornerPaint)
        canvas.drawLine(l, t, l, t + cornerLen, cropCornerPaint)
        // 右上
        canvas.drawLine(r - cornerLen, t, r, t, cropCornerPaint)
        canvas.drawLine(r, t, r, t + cornerLen, cropCornerPaint)
        // 左下
        canvas.drawLine(l, b - cornerLen, l, b, cropCornerPaint)
        canvas.drawLine(l, b, l + cornerLen, b, cropCornerPaint)
        // 右下
        canvas.drawLine(r - cornerLen, b, r, b, cropCornerPaint)
        canvas.drawLine(r, b - cornerLen, r, b, cropCornerPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (workingBitmap == null || imageRect.isEmpty) return false
        return when (toolMode) {
            PmEditorToolMode.DOODLE, PmEditorToolMode.MOSAIC -> handleStrokeTouch(event)
            PmEditorToolMode.CROP -> handleCropTouch(event)
            PmEditorToolMode.NONE -> false
        }
    }

    private fun handleStrokeTouch(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!imageRect.contains(x, y)) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                activePoints.clear()
                activePoints.add(toNormalizedPoint(x, y))
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (activePoints.isEmpty()) return false
                val next = toNormalizedPoint(x, y)
                val last = activePoints.last()
                if (hypot((next.x - last.x).toDouble(), (next.y - last.y).toDouble()) >= 0.002) {
                    activePoints.add(next)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (activePoints.isNotEmpty()) {
                    val isMosaic = toolMode == PmEditorToolMode.MOSAIC
                    strokes.add(
                        NormalizedStroke(
                            isMosaic = isMosaic,
                            colorInt = if (isMosaic) Color.WHITE else doodleColor,
                            widthFraction = if (isMosaic) mosaicWidthFraction else doodleWidthFraction,
                            points = activePoints.toList(),
                        ),
                    )
                    pushUndoStep(UndoStep.StrokeAdded)
                    activePoints.clear()
                    invalidate()
                    onStateChanged?.invoke()
                }
                return true
            }
        }
        return false
    }

    private fun handleCropTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeCropHandle = hitTestCropHandle(event.x, event.y)
                if (activeCropHandle == CropDragHandle.NONE) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                dragStartX = event.x
                dragStartY = event.y
                cropDragStartRect = cropRect
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (activeCropHandle == CropDragHandle.NONE) return false
                val dxNorm = (event.x - dragStartX) / imageRect.width().coerceAtLeast(1f)
                val dyNorm = (event.y - dragStartY) / imageRect.height().coerceAtLeast(1f)
                cropRect = PmImageEditorMath.adjustCropRect(
                    start = cropDragStartRect,
                    handle = activeCropHandle,
                    dxNorm = dxNorm,
                    dyNorm = dyNorm,
                    imageAspect = currentImageAspect,
                    lockedAspect = lockedCropAspect,
                )
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                activeCropHandle = CropDragHandle.NONE
                return true
            }
        }
        return false
    }

    private fun hitTestCropHandle(x: Float, y: Float): CropDragHandle {
        val l = imageRect.left + cropRect.left * imageRect.width()
        val t = imageRect.top + cropRect.top * imageRect.height()
        val r = imageRect.left + cropRect.right * imageRect.width()
        val b = imageRect.top + cropRect.bottom * imageRect.height()
        val touchSlop = dp(26f)

        fun near(px: Float, py: Float): Boolean = abs(x - px) <= touchSlop && abs(y - py) <= touchSlop

        return when {
            near(l, t) -> CropDragHandle.TOP_LEFT
            near(r, t) -> CropDragHandle.TOP_RIGHT
            near(l, b) -> CropDragHandle.BOTTOM_LEFT
            near(r, b) -> CropDragHandle.BOTTOM_RIGHT
            abs(x - l) <= touchSlop && y in t..b -> CropDragHandle.LEFT
            abs(x - r) <= touchSlop && y in t..b -> CropDragHandle.RIGHT
            abs(y - t) <= touchSlop && x in l..r -> CropDragHandle.TOP
            abs(y - b) <= touchSlop && x in l..r -> CropDragHandle.BOTTOM
            x in l..r && y in t..b -> CropDragHandle.MOVE
            else -> CropDragHandle.NONE
        }
    }

    private fun toNormalizedPoint(x: Float, y: Float): NormalizedPoint {
        val nx = ((x - imageRect.left) / imageRect.width().coerceAtLeast(1f)).coerceIn(0f, 1f)
        val ny = ((y - imageRect.top) / imageRect.height().coerceAtLeast(1f)).coerceIn(0f, 1f)
        return NormalizedPoint(nx, ny)
    }

    private fun releaseUndoBitmaps(keep: Bitmap?) {
        for (step in undoStack) {
            if (step is UndoStep.BaseReplaced) {
                val bmp = step.previousBitmap
                if (bmp !== keep && bmp !== initialBitmap && !bmp.isRecycled) {
                    bmp.recycle()
                }
            }
        }
    }

    fun releaseOwnedResources(keepBitmaps: Set<Bitmap> = emptySet()) {
        for (step in undoStack) {
            if (step is UndoStep.BaseReplaced) {
                val bmp = step.previousBitmap
                if (bmp !in keepBitmaps && !bmp.isRecycled) bmp.recycle()
            }
        }
        undoStack.clear()
        mosaicBitmap?.let { if (!it.isRecycled) it.recycle() }
        mosaicBitmap = null
    }

    companion object {
        private const val MAX_UNDO_STEPS = 20

        fun createPixelatedBitmap(source: Bitmap): Bitmap {
            val shortSide = min(source.width, source.height).coerceAtLeast(1)
            val blocksOnShortSide = 26f
            val factor = max(6f, shortSide / blocksOnShortSide)
            val smallW = max(1, (source.width / factor).toInt())
            val smallH = max(1, (source.height / factor).toInt())
            return Bitmap.createScaledBitmap(source, smallW, smallH, false)
        }

        /** 将底图与归一化笔画合成为最终输出 Bitmap（可安全运行在 IO 线程）。 */
        fun renderCompositeBitmap(base: Bitmap, strokes: List<NormalizedStroke>): Bitmap {
            val out = base.copy(Bitmap.Config.ARGB_8888, true)
            if (strokes.isEmpty()) return out
            val canvas = Canvas(out)
            val w = out.width.toFloat()
            val h = out.height.toFloat()
            val shortSide = min(w, h)
            val fullRect = RectF(0f, 0f, w, h)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val path = Path()

            fun drawPath(pts: List<NormalizedPoint>, strokeW: Float) {
                if (pts.isEmpty()) return
                paint.strokeWidth = strokeW.coerceAtLeast(2f)
                if (pts.size == 1) {
                    canvas.drawPoint(pts[0].x * w, pts[0].y * h, paint)
                    return
                }
                path.reset()
                var px = pts[0].x * w
                var py = pts[0].y * h
                path.moveTo(px, py)
                for (i in 1 until pts.size) {
                    val cx = pts[i].x * w
                    val cy = pts[i].y * h
                    path.quadTo(px, py, (px + cx) * 0.5f, (py + cy) * 0.5f)
                    px = cx
                    py = cy
                }
                path.lineTo(px, py)
                canvas.drawPath(path, paint)
            }

            if (strokes.any { it.isMosaic }) {
                val mosaic = createPixelatedBitmap(base)
                try {
                    val save = canvas.saveLayer(fullRect, null)
                    paint.color = Color.WHITE
                    for (s in strokes) {
                        if (s.isMosaic) drawPath(s.points, s.widthFraction * shortSide)
                    }
                    val xfer = Paint().apply {
                        isFilterBitmap = false
                        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
                    }
                    canvas.drawBitmap(mosaic, Rect(0, 0, mosaic.width, mosaic.height), fullRect, xfer)
                    canvas.restoreToCount(save)
                } finally {
                    if (!mosaic.isRecycled) mosaic.recycle()
                }
            }

            for (s in strokes) {
                if (!s.isMosaic) {
                    paint.color = s.colorInt
                    drawPath(s.points, s.widthFraction * shortSide)
                }
            }
            return out
        }
    }
}
