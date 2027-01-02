package cn.partialy.pm.ui.imageeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.util.Xml
import cn.partialy.pm.ui.imageupload.ImageUploadController
import cn.partialy.pm.utils.imagecache.disableSharedImageCache
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import java.io.InterruptedIOException
import org.xmlpull.v1.XmlPullParser
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.min
import kotlin.math.roundToInt

internal data class PmImageEditSnapshot(
    val initialBitmap: Bitmap,
    val workingBitmap: Bitmap,
    val strokes: List<NormalizedStroke>,
    val history: PmImageEditHistory,
    val sourceWidth: Int,
    val sourceHeight: Int,
)

/** 编辑、缩略图和导出共用解码及归一化指令渲染。仅当前画布持有工作图。 */
@OptIn(ExperimentalCoroutinesApi::class)
internal object PmImageEditorRenderer {
    val dispatcher = Dispatchers.IO.limitedParallelism(1)
    val previewDispatcher = Dispatchers.Default.limitedParallelism(1)
    private const val WORKING_EDGE = 2048

    fun load(
        context: Context,
        uri: Uri,
        history: PmImageEditHistory,
        maxEdge: Int = WORKING_EDGE,
        allowSvg: Boolean = false,
    ): PmImageEditSnapshot {
        val bytes = ImageUploadController.readSourceBytes(context, uri)
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
            "%02x".format(it.toInt() and 0xff)
        }
        require(history.fingerprint == null || history.fingerprint == fingerprint) { "原图已发生变化，请重新选择" }
        checkCancelled()
        var width = 0
        var height = 0
        val bitmap = if (allowSvg && context.contentResolver.getType(uri) == "image/svg+xml" && isSvg(bytes)) {
            // IM 原图策略允许 SVG，复用现有 Coil SVG 解码器，输入使用已经限量读取的副本。
            val request = ImageRequest.Builder(context.applicationContext)
                .data(ByteBuffer.wrap(bytes))
                .size(maxEdge)
                .allowHardware(false)
                .disableSharedImageCache()
                .build()
            val result = runBlocking { Coil.imageLoader(context).execute(request) } as? SuccessResult
            val rendered = (result?.drawable as? BitmapDrawable)?.bitmap ?: error("无法读取图片")
            width = rendered.width
            height = rendered.height
            ImageUploadController.validateSourceDimensions(width, height)
            rendered
        } else {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                width = info.size.width
                height = info.size.height
                ImageUploadController.validateSourceDimensions(width, height)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                val edge = maxOf(width, height)
                if (edge > maxEdge) {
                    val scale = maxEdge.toDouble() / edge
                    decoder.setTargetSize(
                        (width * scale).roundToInt().coerceAtLeast(1),
                        (height * scale).roundToInt().coerceAtLeast(1),
                    )
                }
            }
        }
        val initial = PmImageEditSnapshot(bitmap, bitmap, emptyList(), history.copy(fingerprint = fingerprint), width, height)
        return replay(initial, initial.history)
    }

    private fun isSvg(bytes: ByteArray): Boolean = runCatching {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        bytes.inputStream().use { input ->
            parser.setInput(input, null)
            while (parser.eventType != XmlPullParser.START_TAG && parser.eventType != XmlPullParser.END_DOCUMENT) {
                checkCancelled()
                parser.next()
            }
            parser.eventType == XmlPullParser.START_TAG && parser.name == "svg"
        }
    }.getOrDefault(false)

    fun thumbnail(value: PmImageEditSnapshot, maxEdge: Int): Bitmap {
        val base = value.workingBitmap
        val scale = minOf(1f, maxEdge.toFloat() / maxOf(base.width, base.height))
        val small = Bitmap.createScaledBitmap(
            base, (base.width * scale).roundToInt().coerceAtLeast(1),
            (base.height * scale).roundToInt().coerceAtLeast(1), true,
        )
        if (value.strokes.isEmpty()) return small
        try {
            return composite(small, value.strokes)
        } finally {
            if (small !== base) small.recycle()
        }
    }

    fun replay(snapshot: PmImageEditSnapshot, history: PmImageEditHistory): PmImageEditSnapshot {
        var base = snapshot.initialBitmap
        val strokes = mutableListOf<NormalizedStroke>()
        try {
            for (operation in history.operations) {
                checkCancelled()
                if (operation is PmImageEditOperation.Stroke) {
                    strokes.add(operation.value)
                } else {
                    val next = transform(base, strokes, operation)
                    if (base !== snapshot.initialBitmap && base !== next) base.recycle()
                    base = next
                    strokes.clear()
                }
            }
            checkCancelled()
            return snapshot.copy(workingBitmap = base, strokes = strokes.toList(), history = history)
        } catch (error: Throwable) {
            if (base !== snapshot.initialBitmap) base.recycle()
            throw error
        }
    }

    fun apply(snapshot: PmImageEditSnapshot, operation: PmImageEditOperation): PmImageEditSnapshot {
        checkCancelled()
        if (operation is PmImageEditOperation.Stroke) {
            return snapshot.copy(strokes = snapshot.strokes + operation.value, history = snapshot.history.append(operation))
        }
        val base = transform(snapshot.workingBitmap, snapshot.strokes, operation)
        return snapshot.copy(workingBitmap = base, strokes = emptyList(), history = snapshot.history.append(operation))
    }

    private fun transform(base: Bitmap, strokes: List<NormalizedStroke>, operation: PmImageEditOperation): Bitmap {
        val baked = if (strokes.isEmpty()) base else composite(base, strokes)
        var result: Bitmap? = null
        try {
            result = when (operation) {
                PmImageEditOperation.Rotate -> Bitmap.createBitmap(
                    baked, 0, 0, baked.width, baked.height, Matrix().apply { postRotate(90f) }, true,
                )
                is PmImageEditOperation.Crop -> {
                    val bounds = PmImageEditorMath.toPixelCropBounds(operation.rect, baked.width, baked.height, operation.aspect)
                    Bitmap.createBitmap(baked, bounds[0], bounds[1], bounds[2], bounds[3])
                }
                is PmImageEditOperation.Stroke -> error("笔画无需变换底图")
            }
            return result
        } finally {
            if (baked !== base && baked !== result) baked.recycle()
        }
    }

    fun pixelated(base: Bitmap): Bitmap {
        val factor = maxOf(6f, min(base.width, base.height) / 26f)
        return Bitmap.createScaledBitmap(
            base, (base.width / factor).toInt().coerceAtLeast(1),
            (base.height / factor).toInt().coerceAtLeast(1), false,
        )
    }

    /** 马赛克与涂鸦分层，保证预览和输出的遮盖顺序一致。 */
    fun drawStrokes(
        canvas: Canvas,
        rect: RectF,
        strokes: List<NormalizedStroke>,
        mosaic: Bitmap?,
        mosaicOnly: Boolean,
    ) {
        if (strokes.isEmpty()) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val path = Path()
        val save = if (mosaicOnly && mosaic != null) canvas.saveLayer(rect, null) else -1
        try {
            for (stroke in strokes) {
                checkCancelled()
                if (stroke.isMosaic != mosaicOnly || stroke.points.isEmpty()) continue
                paint.color = if (mosaicOnly) Color.WHITE else stroke.colorInt
                paint.strokeWidth = (stroke.widthFraction * min(rect.width(), rect.height())).coerceAtLeast(2f)
                val first = stroke.points.first()
                var x = rect.left + first.x * rect.width()
                var y = rect.top + first.y * rect.height()
                if (stroke.points.size == 1) {
                    canvas.drawPoint(x, y, paint)
                    continue
                }
                path.reset()
                path.moveTo(x, y)
                for (index in 1 until stroke.points.size) {
                    val point = stroke.points[index]
                    val nextX = rect.left + point.x * rect.width()
                    val nextY = rect.top + point.y * rect.height()
                    path.quadTo(x, y, (x + nextX) * 0.5f, (y + nextY) * 0.5f)
                    x = nextX
                    y = nextY
                }
                path.lineTo(x, y)
                canvas.drawPath(path, paint)
            }
            if (save >= 0) {
                canvas.drawBitmap(mosaic!!, null, rect, Paint().apply {
                    isFilterBitmap = false
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
                })
            }
        } finally {
            if (save >= 0) canvas.restoreToCount(save)
        }
    }

    fun composite(base: Bitmap, strokes: List<NormalizedStroke>): Bitmap {
        val output = checkNotNull(base.copy(Bitmap.Config.ARGB_8888, true)) { "无法生成图片" }
        if (strokes.isEmpty()) return output
        val mosaic = if (strokes.any { it.isMosaic }) pixelated(base) else null
        try {
            val rect = RectF(0f, 0f, output.width.toFloat(), output.height.toFloat())
            val canvas = Canvas(output)
            if (mosaic != null) drawStrokes(canvas, rect, strokes, mosaic, true)
            drawStrokes(canvas, rect, strokes, null, false)
            return output
        } catch (error: Throwable) {
            output.recycle()
            throw error
        } finally {
            if (mosaic != null && mosaic !== base) mosaic.recycle()
        }
    }

    data class PreviewLayers(val count: Int, val mosaic: Bitmap?, val doodle: Bitmap?)

    fun previewLayers(base: Bitmap, strokes: List<NormalizedStroke>): PreviewLayers {
        val scale = minOf(1f, 1024f / maxOf(base.width, base.height))
        val width = (base.width * scale).roundToInt().coerceAtLeast(1)
        val height = (base.height * scale).roundToInt().coerceAtLeast(1)
        val rect = RectF(0f, 0f, width.toFloat(), height.toFloat())
        val tile = if (strokes.any { it.isMosaic }) pixelated(base) else null
        try {
            fun layer(mosaicOnly: Boolean): Bitmap? {
                if (strokes.none { it.isMosaic == mosaicOnly }) return null
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                drawStrokes(Canvas(bitmap), rect, strokes, tile, mosaicOnly)
                return bitmap
            }
            return PreviewLayers(strokes.size, layer(true), layer(false))
        } finally {
            if (tile != null && tile !== base) tile.recycle()
        }
    }

    private fun checkCancelled() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("图片处理已取消")
    }
}
