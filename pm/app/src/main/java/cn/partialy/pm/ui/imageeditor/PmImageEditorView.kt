package cn.partialy.pm.ui.imageeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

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

    var onStateChanged: (() -> Unit)? = null

    private var snapshot: PmImageEditSnapshot? = null
    private val workingBitmap get() = snapshot?.workingBitmap
    private var mosaicBitmap: Bitmap? = null
    private var preview: PmImageEditorRenderer.PreviewLayers? = null
    private var previewJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Main.immediate)

    var lockedCropAspect: Float? = null
        set(value) {
            field = value?.takeIf { it.isFinite() && it > 0f }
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
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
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

    val canUndo: Boolean get() = snapshot?.history?.canUndo == true
    val isEdited: Boolean get() = snapshot?.history?.isEdited == true

    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    internal fun bindSnapshot(value: PmImageEditSnapshot) {
        snapshot = value
        mosaicBitmap = PmImageEditorRenderer.pixelated(value.workingBitmap)
        cropRect = PmImageEditorMath.initialCropRect(currentImageAspect, lockedCropAspect)
        activePoints.clear()
        activeCropHandle = CropDragHandle.NONE
        preview = null
        schedulePreview()
        computeImageRect()
        invalidate()
        onStateChanged?.invoke()
    }

    internal fun exportSnapshot(): PmImageEditSnapshot? = snapshot

    internal fun cropOperation(): PmImageEditOperation.Crop? =
        if (cropRect.isFull && lockedCropAspect == null) null
        else PmImageEditOperation.Crop(cropRect, lockedCropAspect)

    fun resetCropBox() {
        cropRect = PmImageEditorMath.initialCropRect(currentImageAspect, lockedCropAspect)
        invalidate()
    }

    internal fun clear() {
        previewJob?.cancel()
        previewJob = null
        preview = null
        snapshot = null
        mosaicBitmap = null
        activePoints.clear()
        activeCropHandle = CropDragHandle.NONE
        invalidate()
    }

    private fun schedulePreview() {
        previewJob?.cancel()
        val value = snapshot ?: return
        if (value.strokes.isEmpty()) return
        previewJob = scope.launch {
            val layers = try {
                runInterruptible(PmImageEditorRenderer.previewDispatcher) {
                    PmImageEditorRenderer.previewLayers(value.workingBitmap, value.strokes)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch
            }
            if (snapshot === value) {
                preview = layers
                invalidate()
            }
        }
    }

    override fun onDetachedFromWindow() {
        previewJob?.cancel()
        super.onDetachedFromWindow()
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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val value = snapshot ?: return
        if (imageRect.isEmpty) computeImageRect()
        if (imageRect.isEmpty) return
        canvas.drawBitmap(value.workingBitmap, null, imageRect, bitmapPaint)

        val layers = preview
        val pending = value.strokes.subList(layers?.count ?: 0, value.strokes.size)
        val active = if (activePoints.isNotEmpty() &&
            (toolMode == PmEditorToolMode.DOODLE || toolMode == PmEditorToolMode.MOSAIC)
        ) {
            val mosaic = toolMode == PmEditorToolMode.MOSAIC
            NormalizedStroke(mosaic, doodleColor, if (mosaic) mosaicWidthFraction else doodleWidthFraction, activePoints)
        } else null
        val strokes = if (active == null) pending else pending + active
        layers?.mosaic?.let { canvas.drawBitmap(it, null, imageRect, bitmapPaint) }
        if (strokes.any { it.isMosaic }) {
            PmImageEditorRenderer.drawStrokes(canvas, imageRect, strokes, mosaicBitmap, true)
        }
        layers?.doodle?.let { canvas.drawBitmap(it, null, imageRect, bitmapPaint) }
        if (strokes.any { !it.isMosaic }) {
            PmImageEditorRenderer.drawStrokes(canvas, imageRect, strokes, null, false)
        }
        if (toolMode == PmEditorToolMode.CROP) drawCropOverlay(canvas)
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
        if (!isEnabled || workingBitmap == null || imageRect.isEmpty) return false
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
                    val stroke = NormalizedStroke(
                        isMosaic = isMosaic,
                        colorInt = if (isMosaic) Color.WHITE else doodleColor,
                        widthFraction = if (isMosaic) mosaicWidthFraction else doodleWidthFraction,
                        points = activePoints.toList(),
                    )
                    snapshot = snapshot?.let { PmImageEditorRenderer.apply(it, PmImageEditOperation.Stroke(stroke)) }
                    activePoints.clear()
                    schedulePreview()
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

}
