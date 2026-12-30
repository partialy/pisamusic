package cn.partialy.pm.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.annotation.ColorInt
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 挂载于 [PmFloatingBottomNavView] 顶层的 1:1 AGSL 真折射液态玻璃滴覆盖层（API 33+）。
 * - 脱离卡片 clipToOutline 约束，按压 / 拖动 / 点击切换时可自由溢出底栏上下左右边缘；
 * - 静止态仅录制目标底栏（轻灰微凸玻璃胶囊，文字锐利）；
 * - 溢出/交互态按局部包围盒先录制外部 backdropSource（排除自身分支），再叠画目标底栏，
 *   使水滴溢出部分真实折射底栏外文字、封面与胶囊弧边，边缘高光与底盘共用材质；
 * - 全区域透传触摸事件，不拦截底层 Tab 手势。
 */
internal class PmBottomNavLiquidDroplet(
    context: Context,
    private val useBottomNavMaterial: Boolean = false,
    private val verticalOrientation: Boolean = false,
) : View(context) {

    enum class RenderMode {
        LIQUID_REFRACTION,
        FROSTED_LENS,
    }

    private val density = resources.displayMetrics.density
    private var renderLayerView: View? = null
    private var cardView: View? = null
    private var backdropSourceView: View? = null
    private var backdropExcludeView: View? = null
    @ColorInt
    private var fallbackBaseColor: Int = ContextCompat.getColor(context, R.color.pm_glass_fallback_surface)

    var renderMode: RenderMode = RenderMode.LIQUID_REFRACTION
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** 父容器动画平移期间的额外 Y 偏移补偿，确保按静止落位采样。 */
    var samplingTranslationYOffset: Float = 0f
    internal var backdropSampleTint: Int = Color.TRANSPARENT
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private var isNight: Boolean = false
    private var lightDirX: Float = PmGlassLightController.DEFAULT_X
    private var lightDirY: Float = PmGlassLightController.DEFAULT_Y
    private var shaderSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    private var isRecording: Boolean = false

    private val sourceLocation = IntArray(2)
    private val selfLocation = IntArray(2)

    private var state = PmLiquidDropletPhysics.DropletFrameState(
        centerX = 0f,
        width = 0f,
        scaleX = 1f,
        scaleY = 1f,
        lensIntensity = 0f,
        opacity = 1f,
        refractGain = 1f,
        lean = 0f,
    )

    private var api33Node: RenderNode? = null
    private var api33Shader: RuntimeShader? = null
    private var frostedExtNode: RenderNode? = null
    private var frostedExtBlurPx: Float = -1f

    // 复用轻量磨砂透镜模式的绘图对象，避免 onDraw 频繁分配
    private val dropletRect = RectF()
    private val dropletStrokeRect = RectF()
    private val dropletPath = Path()
    private val frostedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val frostedGlossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val frostedRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val frostedContourPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val frostedShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private var cachedRimKey: FrostedRimKey? = null

    private data class DropletGeometry(
        val centerX: Float,
        val centerY: Float,
        val halfW: Float,
        val halfH: Float,
    )

    private data class FrostedRimKey(
        val cxPx: Int,
        val cyPx: Int,
        val halfWPx: Int,
        val halfHPx: Int,
        val isNight: Boolean,
        val interactive: Boolean,
        val lightX: Int,
        val lightY: Int,
    )

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun bindOverlayTargets(renderLayer: View?, targetCard: View?) {
        if (renderLayerView === renderLayer && cardView === targetCard) return
        renderLayerView = renderLayer
        cardView = targetCard
        invalidate()
    }

    fun bindBackdropSource(source: View?, excludeBranch: View?) {
        if (backdropSourceView === source && backdropExcludeView === excludeBranch) return
        backdropSourceView = source
        backdropExcludeView = excludeBranch
        invalidate()
    }

    fun setFallbackBaseColor(@ColorInt color: Int) {
        if (fallbackBaseColor == color) return
        fallbackBaseColor = color
        if (visibility == VISIBLE) {
            invalidate()
        }
    }

    fun updateDropletState(next: PmLiquidDropletPhysics.DropletFrameState) {
        state = next
        if (visibility == VISIBLE) {
            invalidate()
        }
    }

    fun updateLightDirection(dx: Float, dy: Float) {
        if (abs(lightDirX - dx) < 0.005f && abs(lightDirY - dy) < 0.005f) return
        lightDirX = dx
        lightDirY = dy
        if (visibility == VISIBLE) {
            invalidate()
        }
    }

    fun setNightTheme(night: Boolean) {
        if (isNight == night) return
        isNight = night
        if (visibility == VISIBLE) {
            invalidate()
        }
    }

    fun release() {
        renderLayerView = null
        cardView = null
        backdropSourceView = null
        backdropExcludeView = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            api33Node?.discardDisplayList()
            frostedExtNode?.discardDisplayList()
        }
        api33Node = null
        api33Shader = null
        frostedExtNode = null
        frostedExtBlurPx = -1f
        cachedRimKey = null
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean = false

    override fun onDetachedFromWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            api33Node?.discardDisplayList()
            frostedExtNode?.discardDisplayList()
        }
        api33Node = null
        api33Shader = null
        frostedExtNode = null
        frostedExtBlurPx = -1f
        cachedRimKey = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (isRecording) return
        val renderLayer = renderLayerView ?: return
        val targetCard = cardView ?: return
        if (width <= 0 || height <= 0 || targetCard.width <= 0 || targetCard.height <= 0) return
        if (state.width <= 1f || state.opacity <= 0.01f) return
        when (renderMode) {
            RenderMode.LIQUID_REFRACTION -> {
                if (!shaderSupported || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
                if (!canvas.isHardwareAccelerated) return
                drawDropletApi33(canvas, renderLayer, targetCard)
            }
            RenderMode.FROSTED_LENS -> {
                drawDropletFrostedLens(canvas, renderLayer, targetCard)
            }
        }
    }

    private fun computeDropletGeometry(targetCard: View): DropletGeometry {
        val overlayParent = parent
        var cardOffsetX = 0f
        var cardOffsetY = 0f
        var cursor: View? = targetCard
        while (cursor != null && cursor !== overlayParent) {
            cardOffsetX += cursor.left + cursor.translationX
            cardOffsetY += cursor.top + cursor.translationY
            cursor = cursor.parent as? View
        }
        val w = width
        val h = height
        return if (verticalOrientation) {
            val dropletCenterX = cardOffsetX + targetCard.width * 0.5f
            val dropletCenterY = cardOffsetY + state.centerX
            val baseHalfW = (targetCard.width * 0.5f - 4.0f * density).coerceAtLeast(1f)
            val maxHalfW = minOf(dropletCenterX - 1f, w - dropletCenterX - 1f).coerceAtLeast(baseHalfW)
            DropletGeometry(
                centerX = dropletCenterX,
                centerY = dropletCenterY,
                halfW = (baseHalfW * state.scaleY).coerceIn(1f, maxHalfW),
                halfH = (state.width * state.scaleX * 0.5f).coerceAtLeast(1f),
            )
        } else {
            val dropletCenterX = cardOffsetX + state.centerX
            val dropletCenterY = cardOffsetY + targetCard.height * 0.5f
            val baseHalfH = (targetCard.height * 0.5f - 4.0f * density).coerceAtLeast(1f)
            val maxHalfH = minOf(dropletCenterY - 1f, h - dropletCenterY - 1f).coerceAtLeast(baseHalfH)
            DropletGeometry(
                centerX = dropletCenterX,
                centerY = dropletCenterY,
                halfW = (state.width * state.scaleX * 0.5f).coerceAtLeast(1f),
                halfH = (baseHalfH * state.scaleY).coerceIn(1f, maxHalfH),
            )
        }
    }

    private fun drawDropletFrostedLens(canvas: Canvas, renderLayer: View, targetCard: View) {
        val geom = computeDropletGeometry(targetCard)
        val cx = geom.centerX
        val cy = geom.centerY
        val halfW = geom.halfW
        val halfH = geom.halfH
        val radius = minOf(halfW, halfH)
        val opacity = state.opacity.coerceIn(0f, 1f)
        val lensIntensity = state.lensIntensity.coerceIn(0f, 1f)

        dropletRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        dropletPath.rewind()
        dropletPath.addRoundRect(dropletRect, radius, radius, Path.Direction.CW)

        // 静止态零 RenderNode 录制，仅纯 Canvas 绘制清透微凸胶囊与轻高光描边
        if (lensIntensity <= 0.01f) {
            val baseTint = if (isNight) 0x20FFFFFF else 0x228C96A8
            frostedFillPaint.color = baseTint
            frostedFillPaint.alpha = (Color.alpha(baseTint) * opacity).roundToInt().coerceIn(0, 255)
            canvas.drawRoundRect(dropletRect, radius, radius, frostedFillPaint)
            drawFrostedLensRim(cx, cy, halfW, halfH, radius, interactive = false, opacity = opacity, canvas = canvas)
            return
        }

        // 1. 外侧悬浮果冻阴影
        val shadowBaseAlpha = if (isNight) 0.24f else 0.11f
        val shadowAlpha = (shadowBaseAlpha * lensIntensity * opacity * 255f).roundToInt().coerceIn(0, 255)
        if (shadowAlpha > 0) {
            frostedShadowPaint.setShadowLayer(7.5f * density, 0f, 2.5f * density, shadowAlpha shl 24)
            val shadowSave = canvas.save()
            canvas.clipOutPath(dropletPath)
            canvas.drawRoundRect(dropletRect, radius, radius, frostedShadowPaint)
            canvas.restoreToCount(shadowSave)
        }

        // 2. 胶囊内轻量凸透镜放大（单次 Canvas scale，零折射、零色散）
        val clipSave = canvas.save()
        canvas.clipPath(dropletPath)
        val magnify = 1f + (if (useBottomNavMaterial) 0.055f else 0.075f) * lensIntensity * state.refractGain.coerceIn(0f, 1f)
        val source = backdropSourceView
        val shouldCaptureExternal = source != null && source.isLaidOut && renderLayer.visibility == VISIBLE
        val clipPad = 8f * density
        val recClipL = (cx - halfW - clipPad).coerceIn(0f, width.toFloat())
        val recClipT = (cy - halfH - clipPad).coerceIn(0f, height.toFloat())
        val recClipR = (cx + halfW + clipPad).coerceIn(recClipL, width.toFloat())
        val recClipB = (cy + halfH + clipPad).coerceIn(recClipT, height.toFloat())

        isRecording = true
        val lensSave = canvas.save()
        try {
            canvas.scale(magnify, magnify, cx, cy)
            if (shouldCaptureExternal) {
                drawExternalFrostedBackdrop(canvas, source, recClipL, recClipT, recClipR, recClipB)
            }
            if (renderLayer.visibility == VISIBLE && renderLayer.alpha > 0.001f) {
                val layerSave = canvas.save()
                canvas.translate(
                    renderLayer.left + renderLayer.translationX,
                    renderLayer.top + renderLayer.translationY,
                )
                if (!renderLayer.matrix.isIdentity) {
                    canvas.concat(renderLayer.matrix)
                }
                renderLayer.draw(canvas)
                canvas.restoreToCount(layerSave)
            }
        } catch (_: Throwable) {
            // 捕获极端绘制异常，避免拖垮整帧
        } finally {
            canvas.restoreToCount(lensSave)
            isRecording = false
        }

        // 3. 清透表面染色 + 顶部微凸光泽 + 对角玻璃亮边高光
        val tintAlphaRatio = if (isNight) {
            0.10f + (0.06f - 0.10f) * lensIntensity
        } else {
            0.14f + (0.05f - 0.14f) * lensIntensity
        }
        frostedFillPaint.color = if (isNight) 0xFFF2F6FF.toInt() else 0xFFFFFFFF.toInt()
        frostedFillPaint.alpha = (tintAlphaRatio * opacity * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawRoundRect(dropletRect, radius, radius, frostedFillPaint)

        frostedGlossPaint.alpha = (opacity * 255f).roundToInt().coerceIn(0, 255)
        frostedGlossPaint.shader = LinearGradient(
            0f,
            dropletRect.top,
            0f,
            dropletRect.top + dropletRect.height() * 0.62f,
            if (isNight) 0x1EFFFFFF else 0x42FFFFFF,
            0x00FFFFFF,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(dropletRect, radius, radius, frostedGlossPaint)

        drawFrostedLensRim(cx, cy, halfW, halfH, radius, interactive = true, opacity = opacity, canvas = canvas)
        canvas.restoreToCount(clipSave)
    }

    private fun drawExternalFrostedBackdrop(
        canvas: Canvas,
        source: View,
        recClipL: Float,
        recClipT: Float,
        recClipR: Float,
        recClipB: Float,
    ) {
        val recW = ceil(recClipR - recClipL).toInt()
        val recH = ceil(recClipB - recClipT).toInt()
        if (recW <= 0 || recH <= 0) return
        source.getLocationInWindow(sourceLocation)
        getLocationInWindow(selfLocation)
        val dx = sourceLocation[0] - (selfLocation[0] - translationX)
        val dy = sourceLocation[1] - (selfLocation[1] - translationY - samplingTranslationYOffset)
        val clipLeft = -dx + recClipL
        val clipTop = -dy + recClipT
        val clipRight = -dx + recClipR
        val clipBottom = -dy + recClipB
        val exclude = backdropExcludeView

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && canvas.isHardwareAccelerated) {
            val node = frostedExtNode ?: RenderNode("PmDropletFrostedExt").also { frostedExtNode = it }
            val blurPx = (2.4f * density).coerceAtLeast(1f)
            if (abs(frostedExtBlurPx - blurPx) > 0.25f) {
                frostedExtBlurPx = blurPx
                node.setRenderEffect(RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP))
            }
            node.setPosition(0, 0, recW, recH)
            val extCanvas = node.beginRecording(recW, recH)
            try {
                extCanvas.drawColor(fallbackBaseColor)
                extCanvas.translate(dx - recClipL, dy - recClipT)
                if (exclude != null && source is ViewGroup) {
                    drawExcludedBackdrop(extCanvas, source, exclude, clipLeft, clipTop, clipRight, clipBottom)
                } else {
                    source.draw(extCanvas)
                }
                if (backdropSampleTint != Color.TRANSPARENT) extCanvas.drawColor(backdropSampleTint)
            } finally {
                node.endRecording()
            }
            val save = canvas.save()
            canvas.translate(recClipL, recClipT)
            canvas.drawRenderNode(node)
            canvas.restoreToCount(save)
        } else {
            val save = canvas.save()
            canvas.clipRect(recClipL, recClipT, recClipR, recClipB)
            canvas.translate(dx, dy)
            if (exclude != null && source is ViewGroup) {
                drawExcludedBackdrop(canvas, source, exclude, clipLeft, clipTop, clipRight, clipBottom)
            } else {
                canvas.drawColor(fallbackBaseColor)
                source.draw(canvas)
            }
            if (backdropSampleTint != Color.TRANSPARENT) canvas.drawColor(backdropSampleTint)
            canvas.restoreToCount(save)
        }
    }

    private fun drawFrostedLensRim(
        cx: Float,
        cy: Float,
        halfW: Float,
        halfH: Float,
        radius: Float,
        interactive: Boolean,
        opacity: Float,
        canvas: Canvas,
    ) {
        val lightLen = sqrt(lightDirX * lightDirX + lightDirY * lightDirY)
        val lx = if (lightLen > 1e-4f) lightDirX / lightLen else PmGlassLightController.DEFAULT_X
        val ly = if (lightLen > 1e-4f) lightDirY / lightLen else PmGlassLightController.DEFAULT_Y
        val key = FrostedRimKey(
            cxPx = cx.roundToInt(),
            cyPx = cy.roundToInt(),
            halfWPx = halfW.roundToInt(),
            halfHPx = halfH.roundToInt(),
            isNight = isNight,
            interactive = interactive,
            lightX = (lx * 100f).roundToInt(),
            lightY = (ly * 100f).roundToInt(),
        )
        if (cachedRimKey != key) {
            cachedRimKey = key
            frostedRimPaint.strokeWidth = (if (interactive) 1.15f else 0.85f) * density
            val colors = when {
                isNight && interactive -> intArrayOf(0x66FFFFFF, 0x16FFFFFF, 0x3EFFFFFF)
                isNight -> intArrayOf(0x38FFFFFF, 0x10FFFFFF, 0x24FFFFFF)
                interactive -> intArrayOf(0xE0FFFFFF.toInt(), 0x2EFFFFFF, 0x8AFFFFFF.toInt())
                else -> intArrayOf(0x88FFFFFF.toInt(), 0x20FFFFFF, 0x50FFFFFF)
            }
            frostedRimPaint.shader = LinearGradient(
                cx - lx * halfW,
                cy - ly * halfH,
                cx + lx * halfW,
                cy + ly * halfH,
                colors,
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )
            frostedContourPaint.strokeWidth = 0.65f * density
            frostedContourPaint.color = if (isNight) 0x20FFFFFF else 0x18000000
        }
        val alphaInt = (opacity * 255f).roundToInt().coerceIn(0, 255)
        frostedRimPaint.alpha = alphaInt
        val rimInset = frostedRimPaint.strokeWidth * 0.5f
        dropletStrokeRect.set(
            dropletRect.left + rimInset,
            dropletRect.top + rimInset,
            dropletRect.right - rimInset,
            dropletRect.bottom - rimInset,
        )
        val rimR = (radius - rimInset).coerceAtLeast(0f)
        canvas.drawRoundRect(dropletStrokeRect, rimR, rimR, frostedRimPaint)
        if (interactive && !isNight) {
            frostedContourPaint.alpha = alphaInt
            val cInset = frostedContourPaint.strokeWidth * 0.5f
            dropletStrokeRect.set(
                dropletRect.left + cInset,
                dropletRect.top + cInset,
                dropletRect.right - cInset,
                dropletRect.bottom - cInset,
            )
            val cR = (radius - cInset).coerceAtLeast(0f)
            canvas.drawRoundRect(dropletStrokeRect, cR, cR, frostedContourPaint)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawDropletApi33(canvas: Canvas, renderLayer: View, targetCard: View) {
        val node = api33Node ?: RenderNode("PmBottomNavLiquidDroplet").also { api33Node = it }
        val shader = api33Shader ?: try {
            RuntimeShader(DROPLET_SHADER_SRC).also { api33Shader = it }
        } catch (_: IllegalArgumentException) {
            shaderSupported = false
            return
        }

        val w = width
        val h = height
        node.setPosition(0, 0, w, h)

        val geom = computeDropletGeometry(targetCard)
        val dropletCenterX = geom.centerX
        val dropletCenterY = geom.centerY
        val halfW = geom.halfW
        val halfH = geom.halfH

        val lightLen = sqrt(lightDirX * lightDirX + lightDirY * lightDirY)
        val lx = if (lightLen > 1e-4f) lightDirX / lightLen else PmGlassLightController.DEFAULT_X
        val ly = if (lightLen > 1e-4f) lightDirY / lightLen else PmGlassLightController.DEFAULT_Y

        val clipPad = 16f * density
        val recClipL = (dropletCenterX - halfW - clipPad).coerceIn(0f, w.toFloat())
        val recClipT = (dropletCenterY - halfH - clipPad).coerceIn(0f, h.toFloat())
        val recClipR = (dropletCenterX + halfW + clipPad).coerceIn(recClipL, w.toFloat())
        val recClipB = (dropletCenterY + halfH + clipPad).coerceIn(recClipT, h.toFloat())

        val source = backdropSourceView
        val shouldCaptureExternal = state.lensIntensity > 0.01f &&
            source != null &&
            source.isLaidOut &&
            renderLayer.visibility == VISIBLE

        isRecording = true
        val recCanvas = node.beginRecording(w, h)
        try {
            recCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            if (shouldCaptureExternal) {
                source.getLocationInWindow(sourceLocation)
                getLocationInWindow(selfLocation)
                val dx = sourceLocation[0] - (selfLocation[0] - translationX)
                val dy = sourceLocation[1] - (selfLocation[1] - translationY - samplingTranslationYOffset)
                val extSave = recCanvas.save()
                recCanvas.clipRect(recClipL, recClipT, recClipR, recClipB)
                recCanvas.translate(dx, dy)
                val clipLeft = -dx + recClipL
                val clipTop = -dy + recClipT
                val clipRight = -dx + recClipR
                val clipBottom = -dy + recClipB
                val exclude = backdropExcludeView
                if (exclude != null && source is ViewGroup) {
                    drawExcludedBackdrop(recCanvas, source, exclude, clipLeft, clipTop, clipRight, clipBottom)
                } else {
                    recCanvas.drawColor(fallbackBaseColor)
                    source.draw(recCanvas)
                }
                if (backdropSampleTint != Color.TRANSPARENT) recCanvas.drawColor(backdropSampleTint)
                recCanvas.restoreToCount(extSave)
            }

            if (renderLayer.visibility == VISIBLE && renderLayer.alpha > 0.001f) {
                val layerSave = recCanvas.save()
                recCanvas.translate(
                    renderLayer.left + renderLayer.translationX,
                    renderLayer.top + renderLayer.translationY,
                )
                if (!renderLayer.matrix.isIdentity) {
                    recCanvas.concat(renderLayer.matrix)
                }
                renderLayer.draw(recCanvas)
                recCanvas.restoreToCount(layerSave)
            }
        } catch (_: Throwable) {
            shaderSupported = false
            return
        } finally {
            node.endRecording()
            isRecording = false
        }

        try {
            shader.setFloatUniform("viewSize", w.toFloat(), h.toFloat())
            shader.setFloatUniform("dropletCenter", dropletCenterX, dropletCenterY)
            shader.setFloatUniform("dropletHalfSize", halfW, halfH)
            shader.setFloatUniform("density", density.coerceAtLeast(0.5f))
            shader.setFloatUniform("lensIntensity", state.lensIntensity.coerceIn(0f, 1f))
            shader.setFloatUniform("refractGain", state.refractGain.coerceIn(0f, 1f))
            shader.setFloatUniform("opacity", state.opacity.coerceIn(0f, 1f))
            shader.setFloatUniform("isNight", if (isNight) 1f else 0f)
            shader.setFloatUniform("bottomNavMaterial", if (useBottomNavMaterial) 1f else 0f)
            shader.setFloatUniform("lightDir", lx, ly)
            node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "backdrop"))
            canvas.drawRenderNode(node)
        } catch (_: IllegalArgumentException) {
            shaderSupported = false
        }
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

    companion object {
        private const val DROPLET_SHADER_SRC = """
            uniform shader backdrop;
            uniform float2 viewSize;
            uniform float2 dropletCenter;
            uniform float2 dropletHalfSize;
            uniform float density;
            uniform float lensIntensity;
            uniform float refractGain;
            uniform float opacity;
            uniform float isNight;
            uniform float bottomNavMaterial;
            uniform float2 lightDir;

            ${PmBottomNavGlassShape.SHADER}

            half4 sampleSafe(float2 pos) {
                return backdrop.eval(clamp(pos, float2(0.5), viewSize - float2(0.5)));
            }

            half4 main(float2 coord) {
                float2 p = coord - dropletCenter;
                float pad = 12.0 * density;
                if (abs(p.x) > dropletHalfSize.x + pad || abs(p.y) > dropletHalfSize.y + pad) {
                    return half4(0.0);
                }

                float radius = min(dropletHalfSize.x, dropletHalfSize.y);
                float d = sdRoundedBox(p, dropletHalfSize, radius);
                float cov = edgeCoverage(d);
                bool isBottomNav = bottomNavMaterial > 0.5;

                // 外侧悬浮果冻阴影（仅交互膨大态显现）
                float shadowAlpha = 0.0;
                if (d > -0.5 && lensIntensity > 0.01) {
                    float sdShadow = sdRoundedBox(p - float2(0.0, 2.5 * density), dropletHalfSize, radius);
                    float sStrength = isBottomNav
                        ? ((isNight > 0.5) ? 0.18 : 0.09)
                        : ((isNight > 0.5) ? 0.34 : 0.14);
                    shadowAlpha = (1.0 - smoothstep(0.0, 7.5 * density, max(sdShadow, 0.0)))
                        * (1.0 - cov) * lensIntensity * opacity * sStrength;
                }
                if (cov <= 0.002) {
                    return (shadowAlpha > 0.002)
                        ? half4(0.0, 0.0, 0.0, half(shadowAlpha))
                        : half4(0.0);
                }

                float2 n = float2(
                    sdRoundedBox(p + float2(1.0, 0.0), dropletHalfSize, radius) -
                        sdRoundedBox(p - float2(1.0, 0.0), dropletHalfSize, radius),
                    sdRoundedBox(p + float2(0.0, 1.0), dropletHalfSize, radius) -
                        sdRoundedBox(p - float2(0.0, 1.0), dropletHalfSize, radius)
                );
                float nLen = length(n);
                n = (nLen > 0.0001) ? (n / nLen) : float2(0.0, -1.0);
                if (isBottomNav) n = smoothCapsuleNormal(n);

                // 静止态仅最外 4.5dp 极轻折射、内部平坦保证文字锐利；
                // 交互态贴边折射使用底盘强度，中心轻微放大。
                float bevel = mix(4.5, isBottomNav ? 13.0 : 17.5, lensIntensity) * density;
                float refractDp = isBottomNav ? ${PmBottomNavGlassShape.REFRACTION_DP} : 21.0;
                float refractPx = mix(1.6, refractDp, lensIntensity) * density * refractGain;
                float t = clamp(-d / max(bevel, 1.0), 0.0, 1.0);
                float gB = pow(5.0, -2.0);
                float slope = (pow(1.0 + 4.0 * t, -2.0) - gB) / max(1.0 - gB, 0.0001);

                float magnify = isBottomNav ? 0.02 : 0.065;
                float2 magnifyOffset = p * (-magnify * lensIntensity * refractGain);
                float2 edgeOffset = -n * (slope * refractPx);
                float2 offset = edgeOffset + magnifyOffset;

                float dispersion = mix(0.01, isBottomNav ? ${PmBottomNavGlassShape.DISPERSION} : 0.22, lensIntensity) * refractGain;
                float2 cR = coord + offset * (1.0 - dispersion * slope);
                float2 cG = coord + offset;
                float2 cB = coord + offset * (1.0 + dispersion * slope);

                float3 col;
                if (lensIntensity > 0.05 && slope > 0.03) {
                    float2 sm = n * (0.9 * density * slope * lensIntensity);
                    col = float3(
                        (float(sampleSafe(cR).r) + float(sampleSafe(cR - sm).r)) * 0.5,
                        (float(sampleSafe(cG).g) + float(sampleSafe(cG - sm).g)) * 0.5,
                        (float(sampleSafe(cB).b) + float(sampleSafe(cB - sm).b)) * 0.5
                    );
                } else {
                    col = float3(
                        float(sampleSafe(cR).r),
                        float(sampleSafe(cG).g),
                        float(sampleSafe(cB).b)
                    );
                }

                // 交互态轻微 Vibrancy 提饱和，让折进边缘的彩色图标更通透鲜活
                if (lensIntensity > 0.05) {
                    float lumV = dot(col, float3(0.2126, 0.7152, 0.0722));
                    float satNow = max(col.r, max(col.g, col.b)) - min(col.r, min(col.g, col.b));
                    float room = 1.0 - smoothstep(0.20, 0.85, satNow);
                    float hl = 1.0 - smoothstep(0.76, 0.98, lumV);
                    float satAmount = 1.0 + (0.18 * lensIntensity) * mix(0.30, 1.0, room * hl);
                    col = clamp(mix(float3(lumV), col, satAmount), float3(0.0), float3(1.0));
                }

                // 静止时在同一块玻璃上轻提底色，按压和拖动时逐渐减弱染色。
                if (isNight < 0.5) {
                    float tintAlpha = mix(isBottomNav ? 0.14 : 0.24, 0.025, lensIntensity);
                    float3 tintColor = mix(float3(0.80, 0.82, 0.86), float3(1.0), lensIntensity);
                    col = mix(col, tintColor, tintAlpha);
                } else {
                    float tintAlpha = mix(isBottomNav ? 0.075 : 0.18, 0.04, lensIntensity);
                    col = mix(col, float3(0.95, 0.97, 1.0), tintAlpha);
                }

                float facing = dot(n, -lightDir);
                float lobeF = pow(max(facing, 0.0), 4.0);
                float lobeB = pow(max(-facing, 0.0), 4.0);
                float hairWidth = max((isBottomNav ? 0.9 : 1.2) * density, 1.0);
                float hair = clamp(1.0 - abs(d + hairWidth * 0.5) / hairWidth, 0.0, 1.0);
                float glowBand = max(5.0 * density, 1.0);
                float glow = clamp((-d - 0.8 * density) / max(1.2 * density, 1.0), 0.0, 1.0)
                    * pow(clamp(1.0 - (-d - 1.8 * density) / glowBand, 0.0, 1.0), 1.5);
                float rim = hair * 0.72 * (lobeF + lobeB) + glow * 0.16 * lobeF;
                float spec;
                if (isBottomNav) {
                    spec = mix(rim * 0.25, glassEdgeHighlight(d, n, lightDir, density, bevel), lensIntensity);
                } else {
                    float innerRing = clamp(1.0 - abs(d + 3.6 * density) / max(2.0 * density, 1.0), 0.0, 1.0)
                        * (0.14 + 0.14 * (lobeF + lobeB)) * lensIntensity;
                    spec = rim * mix(0.42, 1.05, lensIntensity) + innerRing;
                }

                // 亮白底外缘细轮廓补偿
                float lum = dot(col, float3(0.2126, 0.7152, 0.0722));
                float bright = smoothstep(0.76, 0.96, lum);
                float contour = clamp(1.0 - abs(d + 0.55 * density) / max(1.0 * density, 1.0), 0.0, 1.0);
                float contourDark = contour * bright * mix(0.11, 0.12, lensIntensity) * (1.0 - 0.42 * lobeF);
                col = col * (1.0 - contourDark) + float3(spec * mix(1.0, 0.72, bright));
                col = clamp(col, float3(0.0), float3(1.0));

                float glassAlpha = cov * opacity;
                float outAlpha = glassAlpha + shadowAlpha;
                float3 premulRgb = col * glassAlpha;
                return half4(half3(premulRgb), half(outAlpha));
            }
        """
    }
}
