package cn.partialy.pm.ui.player.theme.cover

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.graphics.drawable.toBitmap
import cn.partialy.pm.ui.home.MiniPlayerCoverMotionState
import cn.partialy.pm.ui.player.theme.data.BuiltinThemeCatalog
import cn.partialy.pm.ui.player.theme.model.ThemeCoverStageSpec
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.VinylFrameId
import coil.ImageLoader
import coil.decode.SvgDecoder
import coil.request.Disposable
import coil.request.ImageRequest
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 黑胶唱片机舞台视图：
 * - 居中黑胶碟盘（复用 MiniPlayerCoverMotionState：20秒/圈、480ms 起转、380ms 惯性停转）
 * - 中心圆形封面（共享 SongCoverRequestBinder 封面位图，绝不发二次图片请求）
 * - 拟真金属唱臂（580ms 落针/抬针动画，播放落针 -2°，暂停抬针 -28°）
 * - 可选透明 coverFrame 装饰框图层（SVG/PNG/WebP，不随碟盘旋转）
 */
class VinylRecordStageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val motionState = MiniPlayerCoverMotionState()
    private val choreographer = Choreographer.getInstance()
    private val tonearmInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private val svgImageLoader: ImageLoader by lazy {
        ImageLoader.Builder(context.applicationContext)
            .okHttpClient(cn.partialy.pm.logging.network.imageDiagnosticClient)
            .components { add(SvgDecoder.Factory()) }
            .build()
    }

    private var frameDisposable: Disposable? = null
    private var frameLoadGeneration = 0
    private var frameDrawable: Drawable? = null
    private var loadedFrameKey: String? = null

    private var artworkBitmap: Bitmap? = null
    private var ownsArtworkBitmap: Boolean = false
    private var coverShader: BitmapShader? = null
    private val coverMatrix = Matrix()

    private var active: Boolean = false
    private var playing: Boolean = false
    private var currentSongKey: String? = null
    private var frameScheduled: Boolean = false
    private var lastFrameNanos: Long = 0L

    private var tonearmAngleDeg: Float = TONEARM_LIFTED_DEG
    private var tonearmAnimator: ValueAnimator? = null

    private var stageSizePx: Float = 0f
    private var centerX: Float = 0f
    private var centerY: Float = 0f
    private var platterRadius: Float = 0f
    private var coverRadius: Float = 0f
    private var shadersDirty: Boolean = true

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val platterBasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * density
    }
    private val platterRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = Color.argb(36, 255, 255, 255)
    }
    private val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val coverPlaceholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF172033.toInt()
    }
    private val coverCollarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xEB0E121C.toInt()
        strokeWidth = 4f * density
    }
    private val coverCollarRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(42, 255, 255, 255)
        strokeWidth = 1f * density
    }
    private val centerHoleRenderer = VinylCenterHoleRenderer()
    private val tonearmPivotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val tonearmBasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tonearmShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(90, 0, 0, 0)
    }
    private val tonearmMetalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val headshellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tonearmPath = Path()
    private val headshellRect = RectF()

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled = false
            if (!motionState.needsNextFrame()) {
                lastFrameNanos = 0L
                return
            }
            val dtSec = if (lastFrameNanos == 0L) {
                1f / 60f
            } else {
                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceAtLeast(0f)
            }
            lastFrameNanos = frameTimeNanos
            if (motionState.step(dtSec)) {
                invalidate()
            }
            if (motionState.needsNextFrame()) {
                scheduleNextFrame()
            } else {
                lastFrameNanos = 0L
            }
        }
    }

    fun setSongKey(songKey: String?) {
        currentSongKey = songKey
        reconcileMotion()
    }

    fun setPlayback(isPlaying: Boolean) {
        if (playing == isPlaying) return
        playing = isPlaying
        animateTonearm(engaged = isPlaying)
        reconcileMotion()
    }

    fun setActive(isActive: Boolean) {
        if (active == isActive) return
        active = isActive
        if (!isActive) {
            tonearmAnimator?.cancel()
            tonearmAngleDeg = if (playing) TONEARM_ENGAGED_DEG else TONEARM_LIFTED_DEG
        }
        reconcileMotion()
    }

    fun setArtwork(drawable: Drawable?) {
        val recycledOld = if (ownsArtworkBitmap) artworkBitmap else null
        artworkBitmap = null
        ownsArtworkBitmap = false
        coverShader = null

        if (drawable != null) {
            val existing = (drawable as? BitmapDrawable)?.bitmap?.takeIf { !it.isRecycled }
            if (existing != null) {
                artworkBitmap = existing
                ownsArtworkBitmap = false
            } else {
                val created = runCatching { drawable.toBitmap(512, 512, Bitmap.Config.ARGB_8888) }.getOrNull()
                artworkBitmap = created
                ownsArtworkBitmap = created != null
            }
            rebuildCoverShader()
        }

        if (recycledOld != null && recycledOld !== artworkBitmap && !recycledOld.isRecycled) {
            recycledOld.recycle()
        }
        invalidate()
    }

    fun bindFrame(spec: ThemeCoverStageSpec, assetRootPath: String?) {
        val resolvedModel = resolveFrameModel(spec, assetRootPath)
        val key = resolvedModel?.toString()
        if (key == loadedFrameKey) return

        loadedFrameKey = key
        val token = ++frameLoadGeneration
        frameDisposable?.dispose()
        frameDisposable = null

        if (resolvedModel == null) {
            frameDrawable = null
            invalidate()
            return
        }

        val targetPx = (stageSizePx.takeIf { it > 0f } ?: (274f * density)).roundToInt().coerceIn(256, 1024)
        val request = ImageRequest.Builder(context)
            .data(resolvedModel)
            .size(targetPx, targetPx)
            .allowHardware(false)
            .target(
                onSuccess = { drawable ->
                    if (token != frameLoadGeneration) return@target
                    frameDrawable = drawable.mutate()
                    invalidate()
                },
                onError = {
                    if (token != frameLoadGeneration) return@target
                    frameDrawable = null
                    invalidate()
                },
            )
            .build()
        frameDisposable = svgImageLoader.enqueue(request)
    }

    fun release() {
        active = false
        playing = false
        stopFrameLoop()
        tonearmAnimator?.cancel()
        tonearmAnimator = null
        frameDisposable?.dispose()
        frameDisposable = null
        frameDrawable = null
        loadedFrameKey = null
        setArtwork(null)
        motionState.reconcile(songKey = null, isPlaying = false, active = false, reduceMotion = true)
        svgImageLoader.shutdown()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        reconcileMotion()
    }

    override fun onDetachedFromWindow() {
        stopFrameLoop()
        tonearmAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        reconcileMotion()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val hSize = MeasureSpec.getSize(heightMeasureSpec)
        val maxStageByWidth = min(w.toFloat() * 0.94f, 286f * density)
        val desiredH = (maxStageByWidth + 12f * density).roundToInt()
        val measuredH = when (hMode) {
            MeasureSpec.EXACTLY -> hSize
            MeasureSpec.AT_MOST -> min(desiredH, hSize)
            else -> desiredH
        }.coerceAtLeast(0)
        setMeasuredDimension(w, measuredH)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val maxByHeight = (h.toFloat() - 12f * density).coerceAtLeast(0f)
        stageSizePx = min(min(w.toFloat() * 0.94f, maxByHeight), 286f * density)
        centerX = w * 0.5f
        centerY = h * 0.5f
        platterRadius = stageSizePx * 0.422f
        coverRadius = platterRadius * 0.55f
        shadersDirty = true
        rebuildCoverShader()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0 || platterRadius <= 0f) return
        ensureShaders()

        // 1. 碟盘与投影使用独立有界图层，中心孔可透出真实播放背景。
        val layerR = platterRadius * 1.12f + 8f * density
        val discLayer = canvas.saveLayer(centerX - layerR, centerY - layerR, centerX + layerR, centerY + layerR, null)
        canvas.drawCircle(centerX, centerY + 6f * density, platterRadius * 1.04f, shadowPaint)

        // 2. 旋转黑胶碟盘 + 中心圆封 + 轴心孔
        canvas.save()
        canvas.rotate(motionState.angleDeg, centerX, centerY)
        canvas.drawCircle(centerX, centerY, platterRadius, platterBasePaint)
        drawVinylGrooves(canvas)
        canvas.drawCircle(centerX, centerY, platterRadius, sheenPaint)
        canvas.drawCircle(centerX, centerY, platterRadius - 1f * density, platterRimPaint)

        // 中心圆形专辑封面
        val shader = coverShader
        if (shader != null) {
            coverPaint.shader = shader
            canvas.drawCircle(centerX, centerY, coverRadius, coverPaint)
        } else {
            canvas.drawCircle(centerX, centerY, coverRadius, coverPlaceholderPaint)
        }
        canvas.drawCircle(centerX, centerY, coverRadius + 2f * density, coverCollarPaint)
        canvas.drawCircle(centerX, centerY, coverRadius + 4.2f * density, coverCollarRimPaint)

        // CD 风格透明中心孔与半透明黑色内圈。
        centerHoleRenderer.draw(canvas, centerX, centerY, platterRadius)
        canvas.restore()
        canvas.restoreToCount(discLayer)

        // 3. 可选透明 coverFrame 装饰框（固定端正不随碟盘旋转）
        frameDrawable?.let { frame ->
            val half = (stageSizePx * 0.5f).roundToInt()
            val left = (centerX - half).roundToInt()
            val top = (centerY - half).roundToInt()
            frame.setBounds(left, top, left + half * 2, top + half * 2)
            frame.draw(canvas)
        }

        // 4. 拟真金属唱臂（位于右上角，随播放状态落针/抬针）
        drawTonearm(canvas)
    }

    private fun drawVinylGrooves(canvas: Canvas) {
        val inner = coverRadius + 7f * density
        val outer = platterRadius - 4f * density
        val steps = 16
        if (outer <= inner) return
        for (i in 0 until steps) {
            val t = i.toFloat() / steps
            val r = inner + (outer - inner) * t
            groovePaint.color = if (i % 2 == 0) {
                Color.argb(18, 255, 255, 255)
            } else {
                Color.argb(72, 0, 0, 0)
            }
            canvas.drawCircle(centerX, centerY, r, groovePaint)
        }
    }

    private fun drawTonearm(canvas: Canvas) {
        val pivotX = centerX + stageSizePx * 0.34f
        val pivotY = centerY - stageSizePx * 0.40f
        val baseR = 13f * density

        // 固定底座
        canvas.drawCircle(pivotX, pivotY + 2f * density, baseR + 2f * density, shadowPaint)
        canvas.drawCircle(pivotX, pivotY, baseR, tonearmBasePaint)
        canvas.drawCircle(pivotX, pivotY, baseR * 0.42f, tonearmPivotPaint)

        val armLen = stageSizePx * 0.44f
        val elbowX = pivotX - armLen * 0.14f
        val elbowY = pivotY + armLen * 0.68f
        val tipX = pivotX - armLen * 0.36f
        val tipY = pivotY + armLen * 0.94f

        tonearmPath.reset()
        tonearmPath.moveTo(pivotX, pivotY)
        tonearmPath.lineTo(elbowX, elbowY)
        tonearmPath.lineTo(tipX, tipY)

        canvas.save()
        canvas.rotate(tonearmAngleDeg, pivotX, pivotY)

        // 臂杆投影
        tonearmShadowPaint.strokeWidth = 5.5f * density
        canvas.save()
        canvas.translate(2f * density, 4f * density)
        canvas.drawPath(tonearmPath, tonearmShadowPaint)
        canvas.restore()

        // 金属拉丝臂杆
        tonearmMetalPaint.strokeWidth = 4.2f * density
        canvas.drawPath(tonearmPath, tonearmMetalPaint)

        // 唱头针壳
        canvas.save()
        canvas.translate(tipX, tipY)
        canvas.rotate(34f)
        headshellRect.set(-5.5f * density, -4f * density, 5.5f * density, 13f * density)
        canvas.drawRoundRect(headshellRect, 3f * density, 3f * density, headshellPaint)
        canvas.restore()

        canvas.restore()
    }

    private fun ensureShaders() {
        if (!shadersDirty) return
        shadersDirty = false
        val safeR = platterRadius.coerceAtLeast(1f)

        shadowPaint.shader = RadialGradient(
            centerX,
            centerY,
            safeR * 1.12f,
            intArrayOf(Color.argb(145, 0, 0, 0), Color.argb(48, 0, 0, 0), Color.TRANSPARENT),
            floatArrayOf(0.75f, 0.90f, 1f),
            Shader.TileMode.CLAMP,
        )

        platterBasePaint.shader = SweepGradient(
            centerX,
            centerY,
            intArrayOf(
                0xFF10131C.toInt(),
                0xFF252B3B.toInt(),
                0xFF0D1017.toInt(),
                0xFF2B3346.toInt(),
                0xFF0F121A.toInt(),
                0xFF1F2535.toInt(),
                0xFF10131C.toInt(),
            ),
            floatArrayOf(0f, 0.14f, 0.30f, 0.54f, 0.72f, 0.88f, 1f),
        )

        sheenPaint.shader = SweepGradient(
            centerX,
            centerY,
            intArrayOf(
                Color.TRANSPARENT,
                Color.argb(38, 255, 255, 255),
                Color.TRANSPARENT,
                Color.TRANSPARENT,
                Color.argb(30, 255, 255, 255),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.12f, 0.22f, 0.50f, 0.62f, 0.74f),
        )

        val spindleR = 8f * density
        tonearmPivotPaint.shader = RadialGradient(
            centerX - spindleR * 0.25f,
            centerY - spindleR * 0.25f,
            spindleR * 1.2f,
            intArrayOf(0xFFEEF2F8.toInt(), 0xFF7C879A.toInt(), 0xFF232A38.toInt()),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )

        val pivotX = centerX + stageSizePx * 0.34f
        val pivotY = centerY - stageSizePx * 0.40f
        val baseR = 13f * density
        tonearmBasePaint.shader = RadialGradient(
            pivotX - baseR * 0.2f,
            pivotY - baseR * 0.2f,
            baseR,
            intArrayOf(0xFFD8E0EC.toInt(), 0xFF5B6577.toInt(), 0xFF1E2430.toInt()),
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP,
        )
        tonearmMetalPaint.shader = LinearGradient(
            pivotX - 40f * density,
            pivotY,
            pivotX + 8f * density,
            pivotY + 120f * density,
            intArrayOf(0xFFF1F5F9.toInt(), 0xFF94A3B8.toInt(), 0xFFE2E8F0.toInt()),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        headshellPaint.color = 0xFF1E2534.toInt()
    }

    private fun rebuildCoverShader() {
        val bitmap = artworkBitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        if (bitmap == null || coverRadius <= 0f) {
            coverShader = null
            return
        }
        val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val diameter = coverRadius * 2f
        val scale = maxOf(diameter / bitmap.width.toFloat(), diameter / bitmap.height.toFloat())
        val dx = centerX - bitmap.width * scale * 0.5f
        val dy = centerY - bitmap.height * scale * 0.5f
        coverMatrix.reset()
        coverMatrix.setScale(scale, scale)
        coverMatrix.postTranslate(dx, dy)
        shader.setLocalMatrix(coverMatrix)
        coverShader = shader
    }

    private fun animateTonearm(engaged: Boolean) {
        val target = if (engaged) TONEARM_ENGAGED_DEG else TONEARM_LIFTED_DEG
        tonearmAnimator?.cancel()
        if (!active || !isAttachedToWindow || !isShown || !ValueAnimator.areAnimatorsEnabled()) {
            tonearmAngleDeg = target
            invalidate()
            return
        }
        tonearmAnimator = ValueAnimator.ofFloat(tonearmAngleDeg, target).apply {
            duration = TONEARM_ANIM_DURATION_MS
            interpolator = tonearmInterpolator
            addUpdateListener { anim ->
                tonearmAngleDeg = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun reconcileMotion() {
        val effectiveActive = active && isAttachedToWindow && isShown && visibility == VISIBLE
        val reduceMotion = !ValueAnimator.areAnimatorsEnabled()
        val reset = motionState.reconcile(
            songKey = currentSongKey ?: "vinyl-idle",
            isPlaying = playing,
            active = effectiveActive,
            reduceMotion = reduceMotion,
        )
        if (reset) invalidate()
        if (motionState.needsNextFrame()) {
            scheduleNextFrame()
        } else {
            stopFrameLoop()
        }
    }

    private fun scheduleNextFrame() {
        if (frameScheduled) return
        frameScheduled = true
        choreographer.postFrameCallback(frameCallback)
    }

    private fun stopFrameLoop() {
        if (!frameScheduled) return
        choreographer.removeFrameCallback(frameCallback)
        frameScheduled = false
        lastFrameNanos = 0L
    }

    private fun resolveFrameModel(spec: ThemeCoverStageSpec, assetRootPath: String?): Any? {
        if (spec.vinylFrameId == VinylFrameId.NONE && spec.frameAsset.isNullOrBlank()) return null

        val explicitAsset = spec.frameAsset?.trim()?.takeIf { it.isNotEmpty() && !it.contains("..") }
        if (explicitAsset != null && !assetRootPath.isNullOrBlank()) {
            val rootFile = File(assetRootPath)
            if (rootFile.isAbsolute && rootFile.isDirectory) {
                val target = File(rootFile, explicitAsset.trimStart('/'))
                if (target.isFile) return target
            } else {
                val cleanRoot = assetRootPath.trim().trim('/')
                return "file:///android_asset/$cleanRoot/${explicitAsset.trimStart('/')}"
            }
        }

        val builtinPath = when (spec.vinylFrameId) {
            VinylFrameId.WATER_RING -> "${BuiltinThemeCatalog.ASSETS_ROOT}/${ThemeIds.THEME_SPARKLING_WATER}/assets/frames/water-ring.svg"
            VinylFrameId.ICE_CRYSTAL -> "${BuiltinThemeCatalog.ASSETS_ROOT}/${ThemeIds.THEME_WINTER_SNOW}/assets/frames/ice-crystal.svg"
            VinylFrameId.GOLD_RING -> "${BuiltinThemeCatalog.ASSETS_ROOT}/${ThemeIds.THEME_PLANET}/assets/frames/gold-ring.svg"
            VinylFrameId.NONE -> return null
        }
        return "file:///android_asset/$builtinPath"
    }

    companion object {
        const val TONEARM_LIFTED_DEG = -28f
        const val TONEARM_ENGAGED_DEG = -2f
        const val TONEARM_ANIM_DURATION_MS = 580L
    }
}
