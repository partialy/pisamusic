package cn.partialy.pm.ui.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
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

    enum class FeatherEdge {
        BOTTOM,
        TOP,
        NONE,
    }

    private val density = resources.displayMetrics.density

    /** 羽化边界方向：BOTTOM（顶栏底部向下羽化）或 TOP（底栏顶部向上羽化） */
    var featherEdge: FeatherEdge = FeatherEdge.BOTTOM
        set(value) {
            if (field == value) return
            field = value
            rebuildFeatherShader()
            cachedFallbackKey = null
            blurDirty = true
            invalidate()
        }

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

    internal var liquidGlassEnabled: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            lastRecordedWidth = 0
            notifyBackdropChanged()
        }

    /** 磨砂档位轻量透镜模式：2× 降采样清透微模糊 + 零 Shader 矢量高光，不影响顶栏 12dp 羽化磨砂。 */
    internal var frostedLensEnabled: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            lastRecordedWidth = 0
            cachedFrostedChromeKey = null
            cachedFallbackKey = null
            blurDirty = true
            notifyBackdropChanged()
            invalidate()
        }

    /** 是否在轻量透镜磨砂模式下绘制导航栏同款白色高光边缘（气泡水底层关闭以保留自身彩边）。 */
    internal var frostedLensChromeEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            cachedFrostedChromeKey = null
            invalidate()
        }

    internal var frostedLensTintOverride: Int? = null
        set(value) {
            if (field == value) return
            field = value
            cachedFrostedChromeKey = null
            invalidate()
        }

    /** 采样后先统一底色，再应用模糊及液态折射。 */
    internal var backdropSampleTint: Int = Color.TRANSPARENT
        set(value) {
            if (field == value) return
            field = value
            notifyBackdropChanged()
        }

    internal var forceDarkSurface: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            liquidEffectDirty = true
            cachedFallbackKey = null
            notifyBackdropChanged()
        }

    internal var useBottomNavLiquidMaterial: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            liquidEffectDirty = true
            invalidate()
        }

    internal var liquidCornerRadiusPx: Float = Float.MAX_VALUE
        set(value) {
            if (abs(field - value) < 0.5f) return
            field = value
            if (liquidGlassEnabled) {
                liquidEffectDirty = true
                notifyBackdropChanged()
            }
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

    /** 当前实际生效的边缘羽化像素高度（边缘羽化关闭或 NONE 模式时为 0f） */
    val effectiveFeatherHeightPx: Float
        get() = if (edgeFeatherEnabled && featherEdge != FeatherEdge.NONE) featherHeightDp * density else 0f

    /** 父容器动画平移期间的额外 Y 偏移补偿，确保按静止落位采样。 */
    var samplingTranslationYOffset: Float = 0f

    /** 开启后按视图当前窗口可视化位置与外部缩放采样，用于形变转场实时玻璃。 */
    internal var sampleAtVisualPosition: Boolean = false
    internal var samplingVisualScale: Float = 1f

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
    private var backdropExcludeView: View? = null
    private var blurNode: RenderNode? = null
    private var blurSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    private var liquidGlassSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    private var drawsLiquidGlass: Boolean = false
    private var liquidLightDirX: Float = PmGlassLightController.DEFAULT_X
    private var liquidLightDirY: Float = PmGlassLightController.DEFAULT_Y
    private var liquidIsNight: Boolean = false
    private var liquidEffectDirty: Boolean = false
    internal var onBackdropRecorded: (() -> Unit)? = null
    /** 宿主按采样区域通知重绘时，跳过整棵背景的脏状态和全局滚动监听。 */
    internal var observeBackdropSourceChanges = true
        set(value) {
            if (field == value) return
            field = value
            syncPreDrawListener()
        }
    private var blurDirty: Boolean = true
    private var backdropRecordingPaused: Boolean = false
    private var drewLiveBlur: Boolean = false
    private var isRecordingBackdrop: Boolean = false
    private var lastRecordedWidth: Int = 0
    private var lastRecordedHeight: Int = 0
    private var preDrawAttached: Boolean = false
    private var scrollListenerAttached: Boolean = false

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

    private val frostedChromeRect = RectF()
    private val frostedStrokeRect = RectF()
    private val frostedTintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val frostedGlossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val frostedRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val frostedContourPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var cachedFrostedChromeKey: FrostedChromeKey? = null

    private data class FrostedChromeKey(
        val wPx: Int,
        val totalHPx: Int,
        val drawTopPx: Int,
        val cornerPx: Int,
        val isNight: Boolean,
        val forceDark: Boolean,
        val lightX: Int,
        val lightY: Int,
    )

    private data class FallbackShaderKey(
        val totalHPx: Int,
        val solidHPx: Int,
        val drawTopPx: Int,
        val solidMode: Boolean,
        val feathered: Boolean,
        val featherEdge: FeatherEdge,
        val baseColor: Int,
    )

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        if (backdropRecordingPaused || !frostedGlassEnabled || !isShown ||
            glassProgress <= 0.001f || width <= 0 || height <= 0 ||
            !blurSupported || Build.VERSION.SDK_INT < Build.VERSION_CODES.S
        ) return@OnPreDrawListener true
        if (blurDirty || liquidEffectDirty || blurNode?.hasDisplayList() != true ||
            (observeBackdropSourceChanges && isBackdropSourceDirty())
        ) {
            recordBackdropIfNeeded()
        }
        true
    }

    private val scrollChangedListener = ViewTreeObserver.OnScrollChangedListener {
        if (backdropRecordingPaused) return@OnScrollChangedListener
        if (backdropExcludeView != null && frostedGlassEnabled && glassProgress > 0.001f && isShown) {
            notifyBackdropChanged()
        }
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

    /** 从「外观设置」同步顶栏磨砂开关、边缘羽化开关与 10–40dp 羽化程度。 */
    fun applyAppearanceFromPrefs() {
        frostedGlassEnabled = SettingsPrefs.isHeaderFrostedGlassEnabled(context)
        edgeFeatherEnabled = SettingsPrefs.isHeaderEdgeFeatherEnabled(context)
        featherHeightDp = SettingsPrefs.getHeaderFeatherHeightDp(context)
    }

    /** 经典通栏在选择液态玻璃时使用磨砂，羽化继续由外观设置控制。 */
    fun applyBottomNavAppearanceFromPrefs() {
        val tint = ContextCompat.getColor(context, R.color.bottom_chrome_frosted_tint)
        if (glassTintColor != tint) {
            setSurfaceColors(tint, fallbackBaseColor)
        }
        frostedGlassEnabled = SettingsPrefs.getBottomNavEffect(context) != SettingsPrefs.BottomNavEffect.Classic
        edgeFeatherEnabled = SettingsPrefs.isHeaderEdgeFeatherEnabled(context)
        featherHeightDp = SettingsPrefs.getHeaderFeatherHeightDp(context)
    }

    /** 绑定被实时采样的 Backdrop 容器；传入 [excludeBranch] 可在祖先采样时跳过自身分支。 */
    fun bindBackdropSource(source: View?, excludeBranch: View? = null) {
        if (backdropSourceView === source && backdropExcludeView === excludeBranch) return
        backdropSourceView = source
        backdropExcludeView = excludeBranch
        blurDirty = true
        syncPreDrawListener()
        if (glassProgress > 0.001f) {
            invalidate()
        }
    }

    /** 完整同步另一处玻璃视图的材质、光学参数与背景采样源（含重力光源方向）。 */
    internal fun syncMaterialFrom(source: PmFeatheredGlassView) {
        featherEdge = source.featherEdge
        edgeFeatherEnabled = source.edgeFeatherEnabled
        featherHeightDp = source.featherHeightDp
        useBottomNavLiquidMaterial = source.useBottomNavLiquidMaterial
        liquidGlassEnabled = source.liquidGlassEnabled
        frostedLensEnabled = source.frostedLensEnabled
        frostedLensChromeEnabled = source.frostedLensChromeEnabled
        frostedLensTintOverride = source.frostedLensTintOverride
        backdropSampleTint = source.backdropSampleTint
        forceDarkSurface = source.forceDarkSurface
        frostedGlassEnabled = source.frostedGlassEnabled
        setSurfaceColors(source.glassTintColor, source.fallbackBaseColor)
        liquidLightDirX = source.liquidLightDirX
        liquidLightDirY = source.liquidLightDirY
        liquidEffectDirty = true
        cachedFrostedChromeKey = null
        bindBackdropSource(source.backdropSourceView, source.backdropExcludeView)
    }

    fun setSurfaceColors(@ColorInt tintColor: Int, @ColorInt fallbackColor: Int) {
        if (liquidGlassEnabled && glassTintColor != tintColor) {
            lastRecordedWidth = 0
            notifyBackdropChanged()
        }
        glassTintColor = tintColor
        fallbackBaseColor = fallbackColor
        tintPaint.color = tintColor
        solidPaint.color = fallbackColor
        cachedFallbackKey = null
        invalidate()
    }

    internal fun updateLiquidLightDirection(dx: Float, dy: Float) {
        if (liquidGlassEnabled && drawsLiquidGlass) {
            if (abs(liquidLightDirX - dx) < 0.005f && abs(liquidLightDirY - dy) < 0.005f) return
            liquidLightDirX = dx
            liquidLightDirY = dy
            liquidEffectDirty = true
            invalidate()
            return
        }
        if (frostedLensEnabled && frostedLensChromeEnabled && !liquidGlassEnabled) {
            if (abs(liquidLightDirX - dx) < 0.005f && abs(liquidLightDirY - dy) < 0.005f) return
            liquidLightDirX = dx
            liquidLightDirY = dy
            cachedFrostedChromeKey = null
            invalidate()
        }
    }

    /** 通知底层列表内容发生滚动或重绘，下一帧刷新模糊采样。 */
    fun notifyBackdropChanged() {
        if (isRecordingBackdrop || !frostedGlassEnabled || glassProgress <= 0.001f) return
        blurDirty = true
        if (backdropRecordingPaused) return
        invalidate()
    }

    /** 暂停或恢复底层实时模糊采样重录（如全屏播放页完全遮盖宿主期间）。 */
    fun setBackdropRecordingPaused(paused: Boolean) {
        if (backdropRecordingPaused == paused) return
        backdropRecordingPaused = paused
        if (!paused && frostedGlassEnabled && glassProgress > 0.001f && isShown &&
            (blurDirty || liquidEffectDirty || blurNode == null)
        ) {
            invalidate()
        }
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
        if (liquidGlassEnabled) lastRecordedWidth = 0
        cachedFallbackKey = null
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isShown && frostedGlassEnabled && glassProgress > 0.001f) {
            val missingDisplayList = blurNode == null ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && blurNode?.hasDisplayList() != true)
            if (missingDisplayList || !drewLiveBlur) {
                blurDirty = true
                invalidate()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val progress = glassProgress
        if (progress <= 0.001f || width <= 0 || height <= 0) {
            drewLiveBlur = false
            return
        }

        val featherPx = effectiveFeatherHeightPx
        val effectiveTotalH = resolveEffectiveTotalHeight(featherPx)
        if (effectiveTotalH <= 0.5f) {
            drewLiveBlur = false
            return
        }
        val solidH = (effectiveTotalH - featherPx).coerceAtLeast(0f)

        if (!frostedGlassEnabled) {
            drewLiveBlur = false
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
            var node = blurNode
            if ((node == null || !node.hasDisplayList() || (sampleAtVisualPosition && (blurDirty || liquidEffectDirty))) && !isRecordingBackdrop) {
                recordBackdropIfNeeded(fromOnDraw = true)
                node = blurNode
            }
            if (node != null && node.hasDisplayList()) {
                drewLiveBlur = true
                drawFeatheredLiveBlur(canvas, node, solidH, effectiveTotalH, featherPx, progress)
                return
            }
        }

        drewLiveBlur = false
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

        val isTopFeather = featherEdge == FeatherEdge.TOP
        val isNoneFeather = featherEdge == FeatherEdge.NONE
        val drawTop = if (isTopFeather) (height - totalH).coerceAtLeast(0f) else 0f
        val drawBottom = drawTop + totalH
        val nodeScale = if (drawsLiquidGlass) 1f else DOWNSAMPLE_FACTOR
        val nodeBleed = if (drawsLiquidGlass) LIQUID_BLEED_DP * density else effectiveBlurRadiusPx()
        val useFrostedLensChrome = frostedLensEnabled && frostedLensChromeEnabled && !drawsLiquidGlass

        val saveCount = canvas.saveLayerAlpha(0f, drawTop, w, drawBottom, layerAlpha)
        try {
            // 1. 裁剪至有效显示高度并绘制实时模糊/透镜节点（液态模式 1:1 分辨率，磨砂 2× 降采样）
            canvas.save()
            canvas.clipRect(0f, drawTop, w, drawBottom)
            if (isTopFeather || isNoneFeather) {
                canvas.translate(0f, drawTop - nodeBleed)
            }
            canvas.scale(nodeScale, nodeScale)
            canvas.drawRenderNode(node)
            canvas.restore()

            // 磨砂在画布上叠加底色；轻量透镜磨砂改用高透染色 + 零 Shader 矢量高光；液态玻璃由着色器完成。
            if (!drawsLiquidGlass) {
                if (useFrostedLensChrome) {
                    drawFrostedLensChrome(canvas, drawTop, totalH)
                } else {
                    canvas.drawRect(0f, drawTop, w, drawBottom, tintPaint)
                }
            }

            // 3. 边缘羽化开启时，在羽化区应用平滑 Alpha 遮罩
            if (featherPx > 0.5f && !isNoneFeather) {
                if (isTopFeather) {
                    val featherBottom = (drawTop + featherPx).coerceAtMost(drawBottom)
                    if (featherBottom > drawTop) {
                        featherMaskMatrix.reset()
                        featherMaskMatrix.setTranslate(0f, drawTop)
                        featherMaskShader.setLocalMatrix(featherMaskMatrix)
                        canvas.drawRect(0f, drawTop, w, featherBottom, featherMaskPaint)
                    }
                } else {
                    val featherTop = solidH.coerceAtMost(totalH)
                    if (totalH > featherTop) {
                        featherMaskMatrix.reset()
                        featherMaskMatrix.setTranslate(0f, featherTop)
                        featherMaskShader.setLocalMatrix(featherMaskMatrix)
                        canvas.drawRect(0f, featherTop, w, totalH, featherMaskPaint)
                    }
                }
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

        val isTopFeather = featherEdge == FeatherEdge.TOP
        val drawTop = if (isTopFeather) (height - totalH).coerceAtLeast(0f) else 0f
        val drawBottom = drawTop + totalH
        val feathered = featherPx > 0.5f && totalH > solidH + 0.5f
        if (solidMode && !feathered) {
            solidPaint.color = fallbackBaseColor
            solidPaint.alpha = (Color.alpha(fallbackBaseColor) * progress).roundToInt().coerceIn(0, 255)
            canvas.drawRect(0f, drawTop, width.toFloat(), drawBottom, solidPaint)
            return
        }

        val key = FallbackShaderKey(
            totalHPx = totalH.roundToInt(),
            solidHPx = solidH.roundToInt(),
            drawTopPx = drawTop.roundToInt(),
            solidMode = solidMode,
            feathered = feathered,
            featherEdge = featherEdge,
            baseColor = fallbackBaseColor,
        )
        if (cachedFallbackKey != key) {
            cachedFallbackKey = key
            val topAlpha = if (solidMode) 255 else (0.90f * 255f).roundToInt()
            val midAlpha = if (solidMode) 255 else (0.86f * 255f).roundToInt()
            val topColor = ColorUtils.setAlphaComponent(fallbackBaseColor, topAlpha)
            val midColor = ColorUtils.setAlphaComponent(fallbackBaseColor, midAlpha)
            val endColor = ColorUtils.setAlphaComponent(fallbackBaseColor, 0)
            fallbackPaint.shader = if (isTopFeather) {
                if (feathered) {
                    val featherStop = (featherPx / totalH).coerceIn(0.01f, 1f)
                    LinearGradient(
                        0f,
                        drawTop,
                        0f,
                        drawBottom,
                        intArrayOf(endColor, midColor, topColor),
                        floatArrayOf(0f, featherStop, 1f),
                        Shader.TileMode.CLAMP,
                    )
                } else {
                    LinearGradient(
                        0f,
                        drawTop,
                        0f,
                        drawBottom,
                        intArrayOf(midColor, topColor),
                        floatArrayOf(0f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                }
            } else if (feathered) {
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
        canvas.drawRect(0f, drawTop, width.toFloat(), drawBottom, fallbackPaint)
        if (frostedLensEnabled && frostedLensChromeEnabled && !solidMode) {
            val saveCount = canvas.saveLayerAlpha(0f, drawTop, width.toFloat(), drawBottom, alphaInt)
            try {
                drawFrostedLensChrome(canvas, drawTop, totalH)
            } finally {
                canvas.restoreToCount(saveCount)
            }
        }
    }

    private fun drawFrostedLensChrome(canvas: Canvas, drawTop: Float, totalH: Float) {
        val w = width.toFloat()
        if (w <= 1f || totalH <= 1f) return
        val nightNow = isNightTheme()
        val cornerR = minOf(liquidCornerRadiusPx, w * 0.5f, totalH * 0.5f).coerceAtLeast(0f)
        val key = FrostedChromeKey(
            wPx = w.roundToInt(),
            totalHPx = totalH.roundToInt(),
            drawTopPx = drawTop.roundToInt(),
            cornerPx = cornerR.roundToInt(),
            isNight = nightNow,
            forceDark = forceDarkSurface,
            lightX = (liquidLightDirX * 100f).roundToInt(),
            lightY = (liquidLightDirY * 100f).roundToInt(),
        )
        frostedChromeRect.set(0f, drawTop, w, drawTop + totalH)
        if (cachedFrostedChromeKey != key) {
            cachedFrostedChromeKey = key
            frostedTintPaint.color = if (forceDarkSurface) {
                glassTintColor
            } else {
                frostedLensTintOverride ?: if (nightNow) FROSTED_LENS_NIGHT_TINT else FROSTED_LENS_LIGHT_TINT
            }
            val glossTopColor = if (nightNow || forceDarkSurface) 0x10FFFFFF else 0x1CFFFFFF
            frostedGlossPaint.shader = LinearGradient(
                0f,
                drawTop,
                0f,
                drawTop + totalH * 0.65f,
                glossTopColor,
                0x00FFFFFF,
                Shader.TileMode.CLAMP,
            )
            val len = kotlin.math.sqrt(liquidLightDirX * liquidLightDirX + liquidLightDirY * liquidLightDirY)
            val lx = if (len > 1e-4f) liquidLightDirX / len else PmGlassLightController.DEFAULT_X
            val ly = if (len > 1e-4f) liquidLightDirY / len else PmGlassLightController.DEFAULT_Y
            val cx = w * 0.5f
            val cy = drawTop + totalH * 0.5f
            val rx = w * 0.5f
            val ry = totalH * 0.5f
            val rimColors = if (nightNow || forceDarkSurface) {
                intArrayOf(0x58FFFFFF, 0x12FFFFFF, 0x34FFFFFF)
            } else {
                intArrayOf(0xCCFFFFFF.toInt(), 0x24FFFFFF, 0x72FFFFFF)
            }
            frostedRimPaint.strokeWidth = 1.0f * density
            frostedRimPaint.shader = LinearGradient(
                cx - lx * rx,
                cy - ly * ry,
                cx + lx * rx,
                cy + ly * ry,
                rimColors,
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )
            frostedContourPaint.strokeWidth = 0.65f * density
            frostedContourPaint.color = if (nightNow || forceDarkSurface) 0x22FFFFFF else 0x18000000
        }

        // 1. 高透底色染色，保证文字轮廓隐约可辨
        canvas.drawRoundRect(frostedChromeRect, cornerR, cornerR, frostedTintPaint)
        // 2. 顶部极柔和镜面光泽
        canvas.drawRoundRect(frostedChromeRect, cornerR, cornerR, frostedGlossPaint)
        // 3. 迎光/背光对角细腻玻璃高光描边
        val rimInset = frostedRimPaint.strokeWidth * 0.5f
        frostedStrokeRect.set(
            rimInset,
            drawTop + rimInset,
            w - rimInset,
            drawTop + totalH - rimInset,
        )
        val rimR = (cornerR - rimInset).coerceAtLeast(0f)
        canvas.drawRoundRect(frostedStrokeRect, rimR, rimR, frostedRimPaint)
        // 4. 极细外轮廓补偿，避免浅色纯白背景边界丢失
        val contourInset = frostedContourPaint.strokeWidth * 0.5f
        frostedStrokeRect.set(
            contourInset,
            drawTop + contourInset,
            w - contourInset,
            drawTop + totalH - contourInset,
        )
        val contourR = (cornerR - contourInset).coerceAtLeast(0f)
        canvas.drawRoundRect(frostedStrokeRect, contourR, contourR, frostedContourPaint)
    }

    private fun isNightTheme(): Boolean =
        forceDarkSurface ||
            ((resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES)

    private fun effectiveBlurRadiusPx(): Float =
        if (frostedLensEnabled && !liquidGlassEnabled) FROSTED_LENS_BLUR_DP * density else blurRadiusPx

    private fun recordBackdropIfNeeded(fromOnDraw: Boolean = false) {
        if (!frostedGlassEnabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val source = backdropSourceView ?: return
        if (isRecordingBackdrop || !source.isLaidOut || width <= 0 || height <= 0) return

        val effectiveTotalH = resolveEffectiveTotalHeight(effectiveFeatherHeightPx)
        if (effectiveTotalH <= 0.5f) return

        val useLiquid = shouldUseLiquidLens()
        val effectiveBlurPx = effectiveBlurRadiusPx()
        val sampleScale = if (useLiquid) 1f else DOWNSAMPLE_FACTOR
        val bleedPx = if (useLiquid) LIQUID_BLEED_DP * density else effectiveBlurPx
        val isTopFeather = featherEdge == FeatherEdge.TOP
        val isNoneFeather = featherEdge == FeatherEdge.NONE
        val drawTop = if (isTopFeather) (height - effectiveTotalH).coerceAtLeast(0f) else 0f
        val bleedTop = if (isTopFeather || isNoneFeather) bleedPx else 0f
        val bleedBottom = if (!isTopFeather) bleedPx else 0f
        val captureTopInSelf = drawTop - bleedTop
        val excludeBranch = backdropExcludeView
        val desiredCaptureH = effectiveTotalH + bleedTop + bleedBottom
        val captureHeightPx = if (excludeBranch == null) {
            desiredCaptureH.coerceAtMost(source.height.toFloat()).coerceAtLeast(1f)
        } else {
            desiredCaptureH.coerceAtLeast(1f)
        }
        val nodeW = ceil(width / sampleScale).toInt().coerceAtLeast(1)
        val nodeH = ceil(captureHeightPx / sampleScale).toInt().coerceAtLeast(1)
        val nightNow = forceDarkSurface ||
            ((resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES)
        val nightChanged = useLiquid && liquidIsNight != nightNow
        if (nightChanged) {
            liquidIsNight = nightNow
        }

        val node = blurNode ?: RenderNode("PmFeatheredGlassBlur").also { blurNode = it }
        if (nodeW != lastRecordedWidth || nodeH != lastRecordedHeight || liquidEffectDirty || nightChanged) {
            node.setPosition(0, 0, nodeW, nodeH)
            val lens = if (useLiquid && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                try {
                    PmBottomNavLens.create(
                        width = width / sampleScale,
                        height = effectiveTotalH / sampleScale,
                        captureHeight = nodeH.toFloat(),
                        top = bleedTop / sampleScale,
                        density = density / sampleScale,
                        isNight = nightNow,
                        lightDirX = liquidLightDirX,
                        lightDirY = liquidLightDirY,
                        tint = glassTintColor,
                        cornerRadiusPx = liquidCornerRadiusPx / sampleScale,
                        useBottomNavMaterial = useBottomNavLiquidMaterial,
                    )
                } catch (_: IllegalArgumentException) {
                    liquidGlassSupported = false
                    null
                }
            } else {
                null
            }
            drawsLiquidGlass = lens != null
            liquidEffectDirty = false
            val scaledRadius = (effectiveBlurPx / sampleScale).coerceAtLeast(1f)
            node.setRenderEffect(
                lens ?: RenderEffect.createBlurEffect(scaledRadius, scaledRadius, Shader.TileMode.CLAMP),
            )
            lastRecordedWidth = nodeW
            lastRecordedHeight = nodeH
        }

        source.getLocationInWindow(sourceLocation)
        getLocationInWindow(selfLocation)
        // 进退转场继续按落位采样，底栏手势缩放与形变玻璃则按实际可视化位置和缩放采样。
        val surfaceScaleX: Float
        val surfaceScaleY: Float
        val dx: Float
        val dy: Float
        if (sampleAtVisualPosition) {
            val safeScale = samplingVisualScale.coerceAtLeast(0.05f)
            surfaceScaleX = safeScale
            surfaceScaleY = safeScale
            dx = (sourceLocation[0] - selfLocation[0]).toFloat()
            dy = (sourceLocation[1] - selfLocation[1]).toFloat()
        } else {
            surfaceScaleX = if (useBottomNavLiquidMaterial) scaleX else 1f
            surfaceScaleY = if (useBottomNavLiquidMaterial) scaleY else 1f
            val idleXOffset = if (useBottomNavLiquidMaterial) 0f else translationX
            dx = sourceLocation[0] - selfLocation[0] + idleXOffset
            dy = sourceLocation[1] - (selfLocation[1] - translationY - samplingTranslationYOffset)
        }

        isRecordingBackdrop = true
        backdropRecordingDepth++
        val recordingCanvas = node.beginRecording(nodeW, nodeH)
        try {
            recordingCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            recordingCanvas.scale(1f / (sampleScale * surfaceScaleX), 1f / (sampleScale * surfaceScaleY))
            val translateY = dy - captureTopInSelf * surfaceScaleY
            recordingCanvas.translate(dx, translateY)
            val clipLeft = -dx
            val clipTop = -translateY
            val clipRight = -dx + width * surfaceScaleX
            val clipBottom = -translateY + captureHeightPx * surfaceScaleY
            recordingCanvas.clipRect(clipLeft, clipTop, clipRight, clipBottom)
            if (excludeBranch != null && source is ViewGroup) {
                drawExcludedBackdrop(
                    canvas = recordingCanvas,
                    source = source,
                    excludeBranch = excludeBranch,
                    clipLeft = clipLeft,
                    clipTop = clipTop,
                    clipRight = clipRight,
                    clipBottom = clipBottom,
                )
            } else {
                if (frostedLensEnabled && !useLiquid) {
                    recordingCanvas.drawColor(fallbackBaseColor)
                }
                source.draw(recordingCanvas)
            }
            if (backdropSampleTint != Color.TRANSPARENT) recordingCanvas.drawColor(backdropSampleTint)
            blurDirty = false
        } catch (_: Throwable) {
            blurSupported = false
            releaseBlurNode()
        } finally {
            node.endRecording()
            isRecordingBackdrop = false
            backdropRecordingDepth = (backdropRecordingDepth - 1).coerceAtLeast(0)
        }
        if (!fromOnDraw && !drewLiveBlur && blurNode?.hasDisplayList() == true) {
            invalidate()
        }
        onBackdropRecorded?.invoke()
    }

    private fun shouldUseLiquidLens(): Boolean =
        liquidGlassEnabled && liquidGlassSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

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

    private fun buildFeatherMaskShader(heightPx: Float): LinearGradient {
        val startColor = if (featherEdge == FeatherEdge.TOP) 0x00FFFFFF else 0xFFFFFFFF.toInt()
        val endColor = if (featherEdge == FeatherEdge.TOP) 0xFFFFFFFF.toInt() else 0x00FFFFFF
        return LinearGradient(
            0f,
            0f,
            0f,
            heightPx.coerceAtLeast(1f),
            startColor,
            endColor,
            Shader.TileMode.CLAMP,
        )
    }

    private fun isBackdropSourceDirty(): Boolean {
        val source = backdropSourceView ?: return false
        val exclude = backdropExcludeView ?: return source.isDirty
        if (source !is ViewGroup) return source.isDirty
        for (i in 0 until source.childCount) {
            val child = source.getChildAt(i)
            if (child === exclude) break
            if (child.visibility == VISIBLE && child.isDirty) return true
        }
        return false
    }

    private fun drawExcludedBackdrop(
        canvas: Canvas,
        source: ViewGroup,
        excludeBranch: View,
        clipLeft: Float,
        clipTop: Float,
        clipRight: Float,
        clipBottom: Float,
    ) {
        canvas.drawColor(fallbackBaseColor)
        source.background?.let { bg ->
            bg.setBounds(0, 0, source.width, source.height)
            bg.draw(canvas)
        }
        val sx = source.scrollX.toFloat()
        val sy = source.scrollY.toFloat()
        for (i in 0 until source.childCount) {
            val child = source.getChildAt(i)
            if (child === excludeBranch) break
            if (child.visibility != VISIBLE || child.alpha <= 0.001f) continue
            val tx = child.left - sx
            val ty = child.top - sy
            if (tx + child.width < clipLeft || tx > clipRight || ty + child.height < clipTop || ty > clipBottom) {
                continue
            }
            val saveCount = canvas.save()
            canvas.translate(tx, ty)
            if (!child.matrix.isIdentity) {
                canvas.concat(child.matrix)
            }
            val childAlpha = (child.alpha * 255f).roundToInt().coerceIn(0, 255)
            val layerSave = if (childAlpha < 255) {
                canvas.saveLayerAlpha(0f, 0f, child.width.toFloat(), child.height.toFloat(), childAlpha)
            } else {
                -1
            }
            child.draw(canvas)
            if (layerSave != -1) {
                canvas.restoreToCount(layerSave)
            }
            canvas.restoreToCount(saveCount)
        }
    }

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
        val shouldListenScroll = shouldListen && observeBackdropSourceChanges && backdropExcludeView != null
        if (shouldListenScroll && !scrollListenerAttached) {
            viewTreeObserver.addOnScrollChangedListener(scrollChangedListener)
            scrollListenerAttached = true
        } else if (!shouldListenScroll && scrollListenerAttached) {
            if (viewTreeObserver.isAlive) {
                viewTreeObserver.removeOnScrollChangedListener(scrollChangedListener)
            }
            scrollListenerAttached = false
        }
    }

    private fun detachPreDrawListener() {
        if (preDrawAttached) {
            if (viewTreeObserver.isAlive) {
                viewTreeObserver.removeOnPreDrawListener(preDrawListener)
            }
            preDrawAttached = false
        }
        if (scrollListenerAttached) {
            if (viewTreeObserver.isAlive) {
                viewTreeObserver.removeOnScrollChangedListener(scrollChangedListener)
            }
            scrollListenerAttached = false
        }
    }

    private fun releaseBlurNode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            blurNode?.discardDisplayList()
        }
        blurNode = null
        drawsLiquidGlass = false
        drewLiveBlur = false
        liquidEffectDirty = false
        lastRecordedWidth = 0
        lastRecordedHeight = 0
    }

    companion object {
        const val DEFAULT_BLUR_DP = 12f
        const val DEFAULT_FEATHER_DP = 16f
        private const val DOWNSAMPLE_FACTOR = 2f
        private const val LIQUID_BLEED_DP = 4f
        private const val FROSTED_LENS_BLUR_DP = 2.2f
        private const val FROSTED_LENS_LIGHT_TINT = 0x28FFFFFF
        private const val FROSTED_LENS_NIGHT_TINT = 0x36141822

        private var backdropRecordingDepth: Int = 0
        internal val isAnyRecordingBackdrop: Boolean
            get() = backdropRecordingDepth > 0
    }
}
