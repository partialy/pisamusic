package cn.partialy.pm.ui.player.theme.themes.rainysea

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import cn.partialy.pm.ui.player.theme.engine.ThemePlaybackEvent
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderState
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.render.BackgroundRenderer
import cn.partialy.pm.ui.player.theme.render.RendererAttachContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 暗夜雨海底层背景渲染器（严格零 onDraw 对象分配）：
 * - 深午夜蓝灰天空渐变 + 14 层积雨云 + 局部双闪云内闪电
 * - 底部 29% 透视暗海（沉入 #020408）+ 横向涌浪微光/暗槽 + 闪电光柱倒影
 * - 海平线柔和雨雾过渡带（atmospheric haze）+ 电影级四周暗角（vignette）
 */
class RainySeaBackgroundRenderer(
    val sharedState: RainySeaSharedState = RainySeaSharedState(),
) : BackgroundRenderer {

    override val rendererId: String = ThemeIds.BG_RAINY_SEA

    private var width: Int = 0
    private var height: Int = 0

    // 预分配复用 Paint 与 Shader Matrix（onDraw 零分配）
    private val shaderMatrix = Matrix()

    private val skyBasePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val skyFlashPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val seaBasePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val seaFlashPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hazeBasePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hazeFlashPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val unitCloudDarkShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(Color.argb(255, 4, 8, 15), Color.argb(130, 8, 15, 26), Color.argb(0, 8, 14, 24)),
        floatArrayOf(0.08f, 0.6f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val unitCloudSlateShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(Color.argb(255, 28, 44, 66), Color.argb(120, 16, 28, 44), Color.argb(0, 12, 20, 34)),
        floatArrayOf(0.08f, 0.55f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val unitCloudLitShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(Color.argb(255, 76, 108, 142), Color.argb(115, 42, 64, 92), Color.argb(0, 12, 20, 34)),
        floatArrayOf(0.08f, 0.55f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val unitLightningMainShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            Color.argb(165, 218, 240, 255),
            Color.argb(92, 148, 198, 242),
            Color.argb(32, 74, 118, 168),
            Color.argb(0, 20, 40, 68),
        ),
        floatArrayOf(0f, 0.28f, 0.65f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val unitLightningSubShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            Color.argb(112, 200, 232, 255),
            Color.argb(38, 110, 165, 220),
            Color.argb(0, 15, 30, 52),
        ),
        floatArrayOf(0f, 0.5f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val unitSeaReflShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            Color.argb(92, 185, 222, 250),
            Color.argb(38, 98, 146, 196),
            Color.argb(0, 10, 20, 36),
        ),
        floatArrayOf(0f, 0.42f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val unitWaveLightShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            Color.argb(255, 175, 202, 230),
            Color.argb(90, 118, 146, 178),
            Color.argb(0, 20, 34, 52),
        ),
        floatArrayOf(0f, 0.65f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val unitWaveDarkShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(Color.argb(255, 1, 3, 7), Color.argb(0, 1, 3, 7)),
        floatArrayOf(0f, 1f),
        Shader.TileMode.CLAMP,
    )

    private val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lightningPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onAttach(context: RendererAttachContext) {
        sharedState.configure(
            background = context.plan.background,
            density = context.plan.particles.density,
            screenDensity = context.density,
        )
    }

    override fun onResize(width: Int, height: Int) {
        this.width = width
        this.height = height
        sharedState.resize(width, height)
        rebuildStaticShaders()
    }

    override fun onEvent(event: ThemePlaybackEvent) {
        if (event is ThemePlaybackEvent.TriggerLightning) {
            sharedState.triggerLightning()
        }
    }

    override fun update(state: ThemeRenderState) {
        val activeMotion = !state.reduceMotion && (state.isPlaying || state.flowFactor > 0.01f)
        sharedState.step(state.deltaSeconds, activeMotion)
    }

    override fun draw(canvas: Canvas, state: ThemeRenderState) {
        if (width < 2 || height < 2) return
        val w = width.toFloat()
        val h = height.toFloat()
        val horizonY = sharedState.horizonY
        val waterH = sharedState.waterH
        val flash = sharedState.flashIntensity

        // 1. 天空渐变底色 + 闪电微提亮叠加
        canvas.drawRect(0f, 0f, w, horizonY + 4f, skyBasePaint)
        if (flash > 0.01f) {
            skyFlashPaint.alpha = (flash * 90f).roundToInt().coerceIn(0, 255)
            canvas.drawRect(0f, 0f, w, horizonY + 4f, skyFlashPaint)
        }

        // 2. 局部云内双闪光晕
        if (flash > 0.01f) {
            val cx = sharedState.lightningX * w
            val cy = sharedState.lightningY * h
            val rad = max(w, h) * 0.46f * sharedState.lightningScale
            shaderMatrix.reset()
            shaderMatrix.setScale(rad, rad)
            shaderMatrix.postTranslate(cx, cy)
            unitLightningMainShader.setLocalMatrix(shaderMatrix)
            lightningPaint.shader = unitLightningMainShader
            lightningPaint.alpha = (flash * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawRect(0f, 0f, w, horizonY + h * 0.12f, lightningPaint)

            val cx2 = sharedState.subX * w
            val cy2 = sharedState.subY * h
            val rad2 = rad * 0.62f
            shaderMatrix.reset()
            shaderMatrix.setScale(rad2, rad2)
            shaderMatrix.postTranslate(cx2, cy2)
            unitLightningSubShader.setLocalMatrix(shaderMatrix)
            lightningPaint.shader = unitLightningSubShader
            canvas.drawRect(0f, 0f, w, horizonY + h * 0.10f, lightningPaint)
        }

        // 3. 14 层缓慢翻涌积雨云
        val clouds = sharedState.clouds
        val simTime = sharedState.time
        for (i in clouds.indices) {
            val c = clouds[i]
            val cxNorm = (((c.x % 1.4f) + 1.4f) % 1.4f) - 0.2f
            val x = cxNorm * w
            val y = c.y * horizonY + sin((simTime * 0.16f + c.phase).toDouble()).toFloat() * (horizonY * 0.025f)
            val rx = (c.rx * w).coerceAtLeast(1f)
            val ry = (c.ry * horizonY).coerceAtLeast(1f)

            shaderMatrix.reset()
            shaderMatrix.setScale(rx, ry)
            shaderMatrix.postTranslate(x, y)
            if (c.isDark) {
                unitCloudDarkShader.setLocalMatrix(shaderMatrix)
                cloudPaint.shader = unitCloudDarkShader
                cloudPaint.alpha = (c.alpha * 1.1f * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawOval(x - rx, y - ry, x + rx, y + ry, cloudPaint)
            } else {
                unitCloudSlateShader.setLocalMatrix(shaderMatrix)
                cloudPaint.shader = unitCloudSlateShader
                cloudPaint.alpha = (c.alpha * 0.85f * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawOval(x - rx, y - ry, x + rx, y + ry, cloudPaint)
                if (flash > 0.02f) {
                    unitCloudLitShader.setLocalMatrix(shaderMatrix)
                    cloudPaint.shader = unitCloudLitShader
                    cloudPaint.alpha = (c.alpha * flash * 0.85f * 255f).roundToInt().coerceIn(0, 255)
                    canvas.drawOval(x - rx, y - ry, x + rx, y + ry, cloudPaint)
                }
            }
        }

        // 4. 暗色透视海面底色 + 闪电海面光柱倒影
        canvas.drawRect(0f, horizonY, w, h, seaBasePaint)
        if (flash > 0.01f) {
            seaFlashPaint.alpha = (flash * 95f).roundToInt().coerceIn(0, 255)
            canvas.drawRect(0f, horizonY, w, h, seaFlashPaint)

            val lx = sharedState.lightningX * w
            val reflRx = (w * 0.42f).coerceAtLeast(1f)
            val reflRy = (waterH * 0.45f).coerceAtLeast(1f)
            val reflCy = horizonY + waterH * 0.18f
            shaderMatrix.reset()
            shaderMatrix.setScale(reflRx, reflRy)
            shaderMatrix.postTranslate(lx, reflCy)
            unitSeaReflShader.setLocalMatrix(shaderMatrix)
            lightningPaint.shader = unitSeaReflShader
            lightningPaint.alpha = (flash * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawRect(0f, horizonY, w, h, lightningPaint)
        }

        // 5. 多层横向透视涌浪（远密微亮、近宽暗沉）
        val windSin = sin(sharedState.smoothWindRad.toDouble()).toFloat()
        val windFactor = 1f + abs(windSin) * 2.2f
        val windDir = if (sharedState.smoothWindRad >= 0f) 1f else -1f
        val drift = simTime * 0.35f * windFactor * windDir
        val lx = sharedState.lightningX * w
        val bands = sharedState.seaBands

        for (i in bands.indices) {
            val b = bands[i]
            val y = horizonY + b.depth * waterH
            val bandH = RainySeaSharedState.lerp(1.6f, 14.5f, b.depth)
            val segCount = b.segments
            val segW = w / segCount.toFloat()
            val proximityToHorizon = 1f - b.u

            for (s in -1..segCount) {
                val n = sin((s * b.freq + simTime * b.speed * 0.75f + b.phase + drift * (0.4f + b.u)).toDouble()).toFloat()
                val n2 = cos((s * (b.freq * 0.63f) - simTime * 0.42f + b.seed).toDouble()).toFloat()
                val waveVal = (n + n2) * 0.5f

                val cx = (s + 0.5f) * segW + n2 * segW * 0.32f
                val rx = (segW * RainySeaSharedState.lerp(0.55f, 0.92f, b.depth)).coerceAtLeast(1f)
                val ry = (bandH * (0.75f + abs(waveVal) * 0.45f)).coerceAtLeast(1f)

                if (waveVal > 0f) {
                    val flashAlign = if (flash > 0.01f) max(0f, 1f - abs(cx - lx) / (w * 0.45f)) else 0f
                    val alpha = (RainySeaSharedState.lerp(0.02f, 0.09f, proximityToHorizon) +
                        flashAlign * flash * 0.16f * (0.35f + proximityToHorizon)) * waveVal
                    val alphaInt = (alpha * 255f).roundToInt().coerceIn(0, 255)
                    if (alphaInt > 1) {
                        shaderMatrix.reset()
                        shaderMatrix.setScale(rx, ry)
                        shaderMatrix.postTranslate(cx, y)
                        unitWaveLightShader.setLocalMatrix(shaderMatrix)
                        wavePaint.shader = unitWaveLightShader
                        wavePaint.alpha = alphaInt
                        canvas.drawOval(cx - rx, y - ry, cx + rx, y + ry, wavePaint)
                    }
                } else {
                    val alpha = RainySeaSharedState.lerp(0.16f, 0.34f, b.depth) * (-waveVal)
                    val alphaInt = (alpha * 255f).roundToInt().coerceIn(0, 255)
                    if (alphaInt > 1) {
                        val cy = y + bandH * 0.25f
                        val darkRy = ry * 1.15f
                        shaderMatrix.reset()
                        shaderMatrix.setScale(rx, darkRy)
                        shaderMatrix.postTranslate(cx, cy)
                        unitWaveDarkShader.setLocalMatrix(shaderMatrix)
                        wavePaint.shader = unitWaveDarkShader
                        wavePaint.alpha = alphaInt
                        canvas.drawOval(cx - rx, cy - darkRy, cx + rx, cy + darkRy, wavePaint)
                    }
                }
            }
        }

        // 6. 海平线柔和雨雾过渡带（atmospheric haze）
        val hazeTop = horizonY - h * 0.11f * 0.65f
        val hazeBottom = horizonY + h * 0.11f * 0.55f
        canvas.drawRect(0f, hazeTop, w, hazeBottom, hazeBasePaint)
        if (flash > 0.01f) {
            hazeFlashPaint.alpha = (flash * 140f).roundToInt().coerceIn(0, 255)
            canvas.drawRect(0f, hazeTop, w, hazeBottom, hazeFlashPaint)
        }

        // 7. 轻柔四周暗角（vignette）
        canvas.drawRect(0f, 0f, w, h, vignettePaint)
    }

    private fun rebuildStaticShaders() {
        if (width < 2 || height < 2) return
        val w = width.toFloat()
        val h = height.toFloat()
        val horizonY = sharedState.horizonY

        skyBasePaint.shader = LinearGradient(
            0f, 0f, 0f, horizonY + h * 0.08f,
            intArrayOf(
                Color.rgb(5, 9, 17),
                Color.rgb(11, 20, 34),
                Color.rgb(19, 32, 51),
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )

        skyFlashPaint.shader = LinearGradient(
            0f, 0f, 0f, horizonY + h * 0.08f,
            intArrayOf(
                Color.rgb(28, 46, 72),
                Color.rgb(42, 68, 102),
                Color.rgb(62, 92, 132),
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )

        seaBasePaint.shader = LinearGradient(
            0f, horizonY, 0f, h,
            intArrayOf(
                Color.rgb(30, 43, 60),
                Color.rgb(18, 29, 46),
                Color.rgb(9, 17, 30),
                Color.rgb(4, 8, 16),
                Color.rgb(2, 4, 8),
            ),
            floatArrayOf(0f, 0.14f, 0.45f, 0.78f, 1f),
            Shader.TileMode.CLAMP,
        )

        seaFlashPaint.shader = LinearGradient(
            0f, horizonY, 0f, h,
            intArrayOf(
                Color.rgb(88, 122, 162),
                Color.rgb(52, 80, 118),
                Color.rgb(24, 42, 68),
                Color.rgb(10, 18, 32),
                Color.rgb(4, 8, 15),
            ),
            floatArrayOf(0f, 0.14f, 0.45f, 0.78f, 1f),
            Shader.TileMode.CLAMP,
        )

        val hazeH = h * 0.11f
        val hazeTop = horizonY - hazeH * 0.65f
        val hazeBottom = horizonY + hazeH * 0.55f
        hazeBasePaint.shader = LinearGradient(
            0f, hazeTop, 0f, hazeBottom,
            intArrayOf(
                Color.argb(0, 22, 34, 52),
                Color.argb(143, 34, 48, 68),
                Color.argb(107, 28, 40, 58),
                Color.argb(0, 12, 20, 34),
            ),
            floatArrayOf(0f, 0.48f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )
        hazeFlashPaint.shader = LinearGradient(
            0f, hazeTop, 0f, hazeBottom,
            intArrayOf(
                Color.argb(0, 68, 98, 138),
                Color.argb(175, 92, 128, 172),
                Color.argb(128, 72, 102, 142),
                Color.argb(0, 20, 36, 58),
            ),
            floatArrayOf(0f, 0.48f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )

        val maxR = hypot((w * 0.5f).toDouble(), (h * 0.5f).toDouble()).toFloat().coerceAtLeast(1f)
        vignettePaint.shader = RadialGradient(
            w * 0.5f, h * 0.48f, maxR * 1.05f,
            intArrayOf(
                Color.argb(0, 0, 0, 0),
                Color.argb(54, 2, 5, 10),
                Color.argb(158, 1, 3, 7),
            ),
            floatArrayOf(0.42f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
}
