package cn.partialy.pm.ui.player.theme.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderState
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import java.io.File
import kotlin.math.max
import kotlin.math.sin

/**
 * 静态 / 相册 / 轻微视差底图背景渲染器：
 * - 优先从私有目录（imageUri）或主题包资产（imageAsset）加载已缓存位图（受 RenderResourceCache 预算约束）
 * - 未指定外部图片时，绘制内置落日山峦插画底图（与原型 `bg="image"` 视觉一致）
 * - 支持微幅视差缓动，reduceMotion 时静帧
 */
class ImageBackgroundRenderer : BackgroundRenderer {
    override val rendererId: String = ThemeIds.BG_IMAGE

    private var width: Int = 0
    private var height: Int = 0
    private var density: Float = 1f
    private var phase: Float = 0f

    private var loadedBitmap: Bitmap? = null
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val drawMatrix = Matrix()

    // 内置落日插画兜底画笔与路径
    private val fallbackSkyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackSunPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val backHillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(158, 30, 22, 48)
        style = Paint.Style.FILL
    }
    private val frontHillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 13, 16, 30)
        style = Paint.Style.FILL
    }
    private val backHillPath = Path()
    private val frontHillPath = Path()

    override fun onAttach(context: RendererAttachContext) {
        density = context.density.coerceAtLeast(1f)
        loadedBitmap = resolveBitmap(context)
    }

    override fun onResize(width: Int, height: Int) {
        this.width = width
        this.height = height
        rebuildFallbackShaders()
    }

    override fun update(state: ThemeRenderState) {
        if (!state.reduceMotion) {
            phase += state.deltaSeconds * (0.25f + 0.75f * state.flowFactor)
        }
    }

    override fun draw(canvas: Canvas, state: ThemeRenderState) {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val panX = if (state.reduceMotion) 0f else sin(phase * 0.18).toFloat() * 8f * density

        val bmp = loadedBitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        if (bmp != null) {
            val extraMargin = 20f * density
            val scale = max((w + extraMargin * 2f) / bmp.width.toFloat(), h / bmp.height.toFloat())
            val dx = (w - bmp.width * scale) * 0.5f + panX
            val dy = (h - bmp.height * scale) * 0.5f
            drawMatrix.reset()
            drawMatrix.setScale(scale, scale)
            drawMatrix.postTranslate(dx, dy)
            canvas.drawBitmap(bmp, drawMatrix, bitmapPaint)
            return
        }

        // 内置落日山峦插画兜底
        canvas.drawRect(0f, 0f, w, h, fallbackSkyPaint)

        canvas.save()
        canvas.translate(panX, 0f)
        canvas.drawCircle(w * 0.62f, h * 0.28f, 125f * density, fallbackSunPaint)
        canvas.restore()

        canvas.save()
        canvas.translate(panX * 0.45f, 0f)
        canvas.drawPath(backHillPath, backHillPaint)
        canvas.restore()

        canvas.save()
        canvas.translate(-panX * 0.35f, 0f)
        canvas.drawPath(frontHillPath, frontHillPaint)
        canvas.restore()
    }

    override fun release() {
        // 位图生命周期由 RenderResourceCache 统一托管，此处仅断开引用
        loadedBitmap = null
    }

    private fun resolveBitmap(attach: RendererAttachContext): Bitmap? {
        val ctx = attach.context ?: return null
        val plan = attach.plan
        val cache = attach.resourceCache
        val uri = plan.background.imageUri?.trim()?.takeIf { it.isNotEmpty() }
        val asset = plan.background.imageAsset?.trim()?.takeIf { it.isNotEmpty() && !it.contains("..") }

        val sourceKey = uri ?: asset ?: return null
        cache.getBitmap(plan.activeThemeId, "bg:$sourceKey")?.let { return it }

        val decoded = when {
            uri != null -> decodePrivateUserImage(ctx, uri)
            asset != null -> decodeThemeAssetImage(ctx, plan.assetRootPath, asset)
            else -> null
        } ?: return null

        val cached = cache.putBitmap(plan.activeThemeId, "bg:$sourceKey", decoded)
        return if (cached) decoded else null
    }

    private fun decodePrivateUserImage(context: Context, imageUri: String): Bitmap? {
        val clean = imageUri.trim()
        if (clean.contains("..")) return null
        val candidate = File(clean).let { file ->
            if (file.isAbsolute) file else File(context.filesDir, clean.trimStart('/'))
        }
        val canonicalFilesDir = runCatching { context.filesDir.canonicalFile }.getOrNull() ?: return null
        val canonicalCandidate = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        if (!canonicalCandidate.path.startsWith(canonicalFilesDir.path) || !canonicalCandidate.isFile) {
            return null
        }
        return decodeBoundedBitmap { opts -> BitmapFactory.decodeFile(canonicalCandidate.absolutePath, opts) }
    }

    private fun decodeThemeAssetImage(context: Context, assetRoot: String?, relativeAsset: String): Bitmap? {
        if (assetRoot.isNullOrBlank()) return null
        val cleanRel = relativeAsset.trim().trimStart('/')
        val rootFile = File(assetRoot)
        return if (rootFile.isAbsolute && rootFile.isDirectory) {
            val file = File(rootFile, cleanRel)
            if (!file.isFile) return null
            decodeBoundedBitmap { opts -> BitmapFactory.decodeFile(file.absolutePath, opts) }
        } else {
            val assetPath = "${assetRoot.trim().trim('/')}/$cleanRel"
            decodeBoundedBitmap { opts ->
                runCatching {
                    context.assets.open(assetPath).use { stream ->
                        BitmapFactory.decodeStream(stream, null, opts)
                    }
                }.getOrNull()
            }
        }
    }

    private fun decodeBoundedBitmap(decoder: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decoder(bounds)
        val outW = bounds.outWidth
        val outH = bounds.outHeight
        if (outW <= 0 || outH <= 0) return null
        var sample = 1
        while (outW / sample > MAX_EDGE_PX || outH / sample > MAX_EDGE_PX) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return runCatching { decoder(decodeOpts) }.getOrNull()
    }

    private fun rebuildFallbackShaders() {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()

        fallbackSkyPaint.shader = LinearGradient(
            0f,
            0f,
            w,
            h,
            intArrayOf(
                0xFF2B1B3D.toInt(),
                0xFF6D3B5C.toInt(),
                0xFF2B2C4E.toInt(),
                0xFF101526.toInt(),
            ),
            floatArrayOf(0f, 0.45f, 0.75f, 1f),
            Shader.TileMode.CLAMP,
        )
        fallbackSunPaint.shader = RadialGradient(
            w * 0.62f,
            h * 0.28f,
            (125f * density).coerceAtLeast(1f),
            intArrayOf(
                Color.argb(235, 254, 243, 199),
                Color.argb(122, 251, 146, 60),
                Color.argb(0, 251, 146, 60),
            ),
            floatArrayOf(0f, 0.34f, 1f),
            Shader.TileMode.CLAMP,
        )

        val pad = 16f * density
        backHillPath.reset()
        backHillPath.moveTo(-pad, h * 0.70f)
        backHillPath.quadTo(w * 0.30f, h * 0.56f, w * 0.62f, h * 0.68f)
        backHillPath.quadTo(w * 0.85f, h * 0.74f, w + pad, h * 0.64f)
        backHillPath.lineTo(w + pad, h)
        backHillPath.lineTo(-pad, h)
        backHillPath.close()

        frontHillPath.reset()
        frontHillPath.moveTo(-pad, h * 0.80f)
        frontHillPath.quadTo(w * 0.45f, h * 0.71f, w + pad, h * 0.82f)
        frontHillPath.lineTo(w + pad, h)
        frontHillPath.lineTo(-pad, h)
        frontHillPath.close()
    }

    companion object {
        private const val MAX_EDGE_PX = 2048
    }
}
