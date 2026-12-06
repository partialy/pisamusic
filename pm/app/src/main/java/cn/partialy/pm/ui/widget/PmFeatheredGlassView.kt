package cn.partialy.pm.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import cn.partialy.pm.R
import cn.partialy.pm.utils.SettingsPrefs
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * PM 范式一通用顶栏清透磨砂 + 底部边缘羽化渐隐组件（对齐 UI_DESIGN_SPEC.md §3.1 & §5.2）。
 *
 * 支持「外观设置」三项配置的 4 态实时切换：
 * - 磨砂玻璃开 + 边缘羽化开（默认）：API 31+ 硬件 RenderNode + RenderEffect(12dp) 实时采样
 *   兄弟 Backdrop 容器 + 75% 清透底色 + 底部 10–40dp DST_IN 羽化；API 29–30 降级为 90%→86%→0% 渐变。
 * - 磨砂玻璃开 + 边缘羽化关：保留实时模糊与 75% 清透底色，底缘平整收口。
 * - 磨砂玻璃关 + 边缘羽化开：释放 RenderNode（零模糊开销），100% 纯色画布底 + 底部 10–40dp 平滑羽化至透明。
 * - 磨砂玻璃关 + 边缘羽化关：100% 纯色画布底，底缘平整收口。
 *
 * 滚动期间仅调整 [glassProgress] 与 [activeSolidHeightPx]，零 requestLayout、全区域透传触摸事件。
 */
class PmFeatheredGlassView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density

    /** 默认对齐规范 blur(12dp) */
    private var blurRadiusPx: Float = DEFAULT_BLUR_DP * density

    /** 是否开启顶栏实时磨砂玻璃（关闭后改为纯色画布底并释放模糊资源） */
    var frostedGlassEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            cachedFallbackKey = null
            if (!value) {
                detachPreDrawListener()
                releaseBlurNode()
            } else {
                blurDirty = true
                syncPreDrawListener()
            }
            invalidate()
        }

    /** 是否开启衔接处边缘羽化（关闭后底缘平整收口） */
    var edgeFeatherEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            cachedFallbackKey = null
            blurDirty = true
            invalidate()
        }

    /** 羽化程度（10–40dp，默认 16dp） */
    var featherHeightDp: Int = SettingsPrefs.DEFAULT_HEADER_FEATHER_DP
        set(value) {
            val clamped = SettingsPrefs.clampHeaderFeatherHeightDp(value)
            if (field == clamped) return
            field = clamped
            rebuildFeatherShader()
            cachedFallbackKey = null
            blurDirty = true
            invalidate()
        }

    /** 当前实际生效的底部羽化像素高度（边缘羽化关闭时为 0f） */
    val effectiveFeatherHeightPx: Float
        get() = if (edgeFeatherEnabled) featherHeightDp * density else 0f

    /** 75% 半透明磨砂盖色（浅色 #BFFFFFFF / 深色 #BF111318） */
    @ColorInt
    private var glassTintColor: Int = ContextCompat.getColor(context, R.color.pm_glass_surface)

    /** 纯色画布底 / API 29-30 降级底色 */
    @ColorInt
    private var fallbackBaseColor: Int = ContextCompat.getColor(context, R.color.pm_glass_fallback_surface)

    /** 跟手进度 [0f..1f]：0 完全透明，1 完整磨砂/纯色与羽化 */
    var glassProgress: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (abs(field - clamped) < 0.001f) return
            field = clamped
            if (clamped > 0.001f && frostedGlassEnabled) {
                blurDirty = true
            }
            invalidate()
        }

    /**
     * 实体顶栏覆盖区高度（不含底部羽化区）。
     * 吸顶融合期间可跟随滚动平滑从 topChromeHeight 扩张到 topChromeHeight + stickyBarHeight，
     * 无需在滚动帧中触发 requestLayout。
     */
    var activeSolidHeightPx: Float = 0f
        set(value) {
            val clamped = value.coerceAtLeast(0f)
            if (abs(field - clamped) < 0.5f) return
            field = clamped
            if (glassProgress > 0.001f) {
                if (frostedGlassEnabled) blurDirty = true
                invalidate()
            }
        }

    private var backdropSourceView: View? = null
    private var blurNode: RenderNode? = null
    private var blurSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    private var blurDirty: Boolean = true
    private var isRecordingBackdrop: Boolean = false
    private var lastRecordedWidth: Int = 0
    private var lastRecordedHeight: Int = 0
    private var preDrawAttached: Boolean = false

    private val sourceLocation = IntArray(2)
    private val selfLocation = IntArray(2)

    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val featherMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val featherMaskMatrix = Matrix()
    private var featherMaskShader: LinearGradient = buildFeatherMaskShader(DEFAULT_FEATHER_DP * density)

    private val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var cachedFallbackKey: FallbackShaderKey? = null

    private data class FallbackShaderKey(
        val totalHPx: Int,
        val solidHPx: Int,
        val solidMode: Boolean,
        val feathered: Boolean,
        val baseColor: Int,
    )

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        val sourceDirty = backdropSourceView?.isDirty == true
        if (frostedGlassEnabled && (blurDirty || sourceDirty) && glassProgress > 0.001f && isShown && width > 0 && height > 0) {
            if (blurSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                recordBackdropIfNeeded()
            }
        }
        true
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        tintPaint.color = glassTintColor
        solidPaint.color = fallbackBaseColor
        featherMaskPaint.shader = featherMaskShader
        if (!isInEditMode) {
            applyAppearanceFromPrefs()
        }
    }

    /** 从「外观设置」同步磨砂开关、边缘羽化开关与 10–40dp 羽化程度。 */
    fun applyAppearanceFromPrefs() {
        frostedGlassEnabled = SettingsPrefs.isHeaderFrostedGlassEnabled(context)
        edgeFeatherEnabled = SettingsPrefs.isHeaderEdgeFeatherEnabled(context)
        featherHeightDp = SettingsPrefs.getHeaderFeatherHeightDp(context)
    }

    /** 绑定被实时采样的兄弟 Backdrop 容器（禁止传入自身祖先容器）。 */
    fun bindBackdropSource(source: View?) {
        if (backdropSourceView === source) return
        backdropSourceView = source
        blurDirty = true
        syncPreDrawListener()
        if (glassProgress > 0.001f) {
            invalidate()
        }
    }

    fun setSurfaceColors(@ColorInt tintColor: Int, @ColorInt fallbackColor: Int) {
        glassTintColor = tintColor
        fallbackBaseColor = fallbackColor
        tintPaint.color = tintColor
        solidPaint.color = fallbackColor
        cachedFallbackKey = null
        invalidate()
    }

    /** 通知底层列表内容发生滚动或重绘，下一帧刷新模糊采样。 */
    fun notifyBackdropChanged() {
        if (!frostedGlassEnabled || glassProgress <= 0.001f) return
        blurDirty = true
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncPreDrawListener()
    }

    override fun onDetachedFromWindow() {
        detachPreDrawListener()
        releaseBlurNode()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        blurDirty = true
        cachedFallbackKey = null
    }

    override fun onDraw(canvas: Canvas) {
        val progress = glassProgress
        if (progress <= 0.001f || width <= 0 || height <= 0) return

        val featherPx = effectiveFeatherHeightPx
        val effectiveTotalH = resolveEffectiveTotalHeight(featherPx)
        if (effectiveTotalH <= 0.5f) return
        val solidH = (effectiveTotalH - featherPx).coerceAtLeast(0f)

        if (!frostedGlassEnabled) {
            drawSolidOrFeatheredSurface(
                canvas = canvas,
                solidH = solidH,
                totalH = effectiveTotalH,
                featherPx = featherPx,
                progress = progress,
                solidMode = true,
            )
            return
        }

        val useLiveBlur = blurSupported &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            canvas.isHardwareAccelerated &&
            backdropSourceView != null

        if (useLiveBlur) {
            val node = blurNode
            if (node != null && node.hasDisplayList()) {
                drawFeatheredLiveBlur(canvas, node, solidH, effectiveTotalH, featherPx, progress)
                return
            }
        }

        drawSolidOrFeatheredSurface(
            canvas = canvas,
            solidH = solidH,
            totalH = effectiveTotalH,
            featherPx = featherPx,
            progress = progress,
            solidMode = false,
        )
    }

    private fun drawFeatheredLiveBlur(
        canvas: Canvas,
        node: RenderNode,
        solidH: Float,
        totalH: Float,
        featherPx: Float,
        progress: Float,
    ) {
        val w = width.toFloat()
        val layerAlpha = (progress * 255f).roundToInt().coerceIn(0, 255)
        if (layerAlpha <= 0) return

        val saveCount = canvas.saveLayerAlpha(0f, 0f, w, totalH, layerAlpha)
        try {
            // 1. 裁剪至有效显示高度并绘制实时模糊节点（含底部 blurBleed 余量，避免底缘采样缺失）
            canvas.save()
            canvas.clipRect(0f, 0f, w, totalH)
            canvas.scale(DOWNSAMPLE_FACTOR, DOWNSAMPLE_FACTOR)
            canvas.drawRenderNode(node)
            canvas.restore()

            // 2. 叠加官网同款 75% 清透底色
            canvas.drawRect(0f, 0f, w, totalH, tintPaint)

            // 3. 边缘羽化开启时，在底部羽化区应用平滑 Alpha 遮罩
            val featherTop = solidH.coerceAtMost(totalH)
            if (featherPx > 0.5f && totalH > featherTop) {
                featherMaskMatrix.reset()
                featherMaskMatrix.setTranslate(0f, featherTop)
                featherMaskShader.setLocalMatrix(featherMaskMatrix)
                canvas.drawRect(0f, featherTop, w, totalH, featherMaskPaint)
            }
        } finally {
            canvas.restoreToCount(saveCount)
        }
    }

    private fun drawSolidOrFeatheredSurface(
        canvas: Canvas,
        solidH: Float,
        totalH: Float,
        featherPx: Float,
        progress: Float,
        solidMode: Boolean,
    ) {
        val alphaInt = (progress * 255f).roundToInt().coerceIn(0, 255)
        if (alphaInt <= 0) return

        val feathered = featherPx > 0.5f && totalH > solidH + 0.5f
        if (solidMode && !feathered) {
            solidPaint.color = fallbackBaseColor
            solidPaint.alpha = (Color.alpha(fallbackBaseColor) * progress).roundToInt().coerceIn(0, 255)
            canvas.drawRect(0f, 0f, width.toFloat(), totalH, solidPaint)
            return
        }

        val key = FallbackShaderKey(
            totalHPx = totalH.roundToInt(),
            solidHPx = solidH.roundToInt(),
            solidMode = solidMode,
            feathered = feathered,
            baseColor = fallbackBaseColor,
        )
        if (cachedFallbackKey != key) {
            cachedFallbackKey = key
            val topAlpha = if (solidMode) 255 else (0.90f * 255f).roundToInt()
            val midAlpha = if (solidMode) 255 else (0.86f * 255f).roundToInt()
            val topColor = ColorUtils.setAlphaComponent(fallbackBaseColor, topAlpha)
            val midColor = ColorUtils.setAlphaComponent(fallbackBaseColor, midAlpha)
            val endColor = ColorUtils.setAlphaComponent(fallbackBaseColor, 0)
            fallbackPaint.shader = if (feathered) {
                val solidStop = (solidH / totalH).coerceIn(0f, 0.99f)
                LinearGradient(
                    0f,
                    0f,
                    0f,
                    totalH,
                    intArrayOf(topColor, midColor, endColor),
                    floatArrayOf(0f, solidStop, 1f),
                    Shader.TileMode.CLAMP,
                )
            } else {
                LinearGradient(
                    0f,
                    0f,
                    0f,
                    totalH,
                    intArrayOf(topColor, midColor),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
        }
        fallbackPaint.alpha = alphaInt
        canvas.drawRect(0f, 0f, width.toFloat(), totalH, fallbackPaint)
    }

    private fun recordBackdropIfNeeded() {
        if (!frostedGlassEnabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val source = backdropSourceView ?: return
        if (isRecordingBackdrop || !source.isLaidOut || width <= 0 || height <= 0) return

        val effectiveTotalH = resolveEffectiveTotalHeight(effectiveFeatherHeightPx)
        if (effectiveTotalH <= 0.5f) return

        val captureHeightPx = (effectiveTotalH + blurRadiusPx).coerceAtMost(source.height.toFloat())
        val nodeW = ceil(width / DOWNSAMPLE_FACTOR).toInt().coerceAtLeast(1)
        val nodeH = ceil(captureHeightPx / DOWNSAMPLE_FACTOR).toInt().coerceAtLeast(1)

        val node = blurNode ?: RenderNode("PmFeatheredGlassBlur").also { blurNode = it }
        if (nodeW != lastRecordedWidth || nodeH != lastRecordedHeight) {
            node.setPosition(0, 0, nodeW, nodeH)
            val scaledRadius = (blurRadiusPx / DOWNSAMPLE_FACTOR).coerceAtLeast(1f)
            node.setRenderEffect(
                RenderEffect.createBlurEffect(scaledRadius, scaledRadius, Shader.TileMode.CLAMP),
            )
            lastRecordedWidth = nodeW
            lastRecordedHeight = nodeH
        }

        source.getLocationInWindow(sourceLocation)
        getLocationInWindow(selfLocation)
        val dx = (sourceLocation[0] - selfLocation[0]).toFloat()
        val dy = (sourceLocation[1] - selfLocation[1]).toFloat()

        isRecordingBackdrop = true
        val recordingCanvas = node.beginRecording(nodeW, nodeH)
        try {
            recordingCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            recordingCanvas.scale(1f / DOWNSAMPLE_FACTOR, 1f / DOWNSAMPLE_FACTOR)
            recordingCanvas.translate(dx, dy)
            recordingCanvas.clipRect(-dx, -dy, -dx + width.toFloat(), -dy + captureHeightPx)
            source.draw(recordingCanvas)
            blurDirty = false
        } catch (_: Throwable) {
            blurSupported = false
            releaseBlurNode()
        } finally {
            node.endRecording()
            isRecordingBackdrop = false
        }
    }

    private fun resolveEffectiveTotalHeight(featherPx: Float): Float {
        val desired = if (activeSolidHeightPx > 0f) {
            activeSolidHeightPx + featherPx
        } else {
            height.toFloat()
        }
        return desired.coerceIn(0f, height.toFloat())
    }

    private fun rebuildFeatherShader() {
        featherMaskShader = buildFeatherMaskShader(featherHeightDp * density)
        featherMaskPaint.shader = featherMaskShader
    }

    private fun buildFeatherMaskShader(heightPx: Float): LinearGradient = LinearGradient(
        0f,
        0f,
        0f,
        heightPx.coerceAtLeast(1f),
        0xFFFFFFFF.toInt(),
        0x00FFFFFF,
        Shader.TileMode.CLAMP,
    )

    private fun syncPreDrawListener() {
        if (!isAttachedToWindow) return
        val shouldListen = frostedGlassEnabled &&
            backdropSourceView != null &&
            blurSupported &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        if (shouldListen && !preDrawAttached) {
            viewTreeObserver.addOnPreDrawListener(preDrawListener)
            preDrawAttached = true
        } else if (!shouldListen && preDrawAttached) {
            detachPreDrawListener()
        }
    }

    private fun detachPreDrawListener() {
        if (!preDrawAttached) return
        if (viewTreeObserver.isAlive) {
            viewTreeObserver.removeOnPreDrawListener(preDrawListener)
        }
        preDrawAttached = false
    }

    private fun releaseBlurNode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            blurNode?.discardDisplayList()
        }
        blurNode = null
        lastRecordedWidth = 0
        lastRecordedHeight = 0
    }

    companion object {
        const val DEFAULT_BLUR_DP = 12f
        const val DEFAULT_FEATHER_DP = 16f
        private const val DOWNSAMPLE_FACTOR = 2f
    }
}
