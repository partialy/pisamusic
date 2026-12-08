package cn.partialy.pm.ui.player.theme.render.progress

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import cn.partialy.pm.ui.player.theme.engine.ThemePlaybackEvent
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderState
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.ThemeProgressSpec
import cn.partialy.pm.ui.player.theme.render.ProgressRenderer
import cn.partialy.pm.ui.player.theme.render.RendererAttachContext
import cn.partialy.pm.ui.player.theme.render.SeekBarTrackGeometry
import cn.partialy.pm.ui.player.theme.themes.planet.CosmicBackgroundRenderer
import cn.partialy.pm.ui.player.theme.themes.planet.PlanetThumbRenderer
import cn.partialy.pm.ui.player.theme.themes.planet.ShockwaveEffect
import cn.partialy.pm.ui.player.theme.themes.winter.SnowflakeDrawer
import cn.partialy.pm.ui.player.theme.widget.PlayerButtonStylePolicy
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * 统一风格化进度条渲染底座：
 * - 支持 `water`（气泡水管 + 游动高光 + 透明水泡滑块 + 尾迹微泡）
 * - 支持 `winter`（离屏预绘冰裂纹冰壳 + 起伏积雪脊 + 旋转白色六角雪花滑块 + 冰屑碎星）
 * - 支持 `planet`（渐变光束星轨 + 12 种星体滑块 + 右向 U 形冲击波 + 星尘拖尾）
 */
class ParticleTrailProgressRenderer(
    private val styleId: String,
    private val random: Random = Random.Default,
) : ProgressRenderer {
    override val rendererId: String = styleId

    private class TrailParticle {
        var active: Boolean = false
        var x: Float = 0f
        var y: Float = 0f
        var vx: Float = 0f
        var vy: Float = 0f
        var radius: Float = 2f
        var life: Float = 0f
        var maxLife: Float = 0.8f
        var waveFreq: Float = 3f
        var waveAmp: Float = 2f
        var phase: Float = 0f
        var colorMix: Float = 0f
        var isCross: Boolean = false
    }

    private val trailPool = Array(MAX_TRAIL_PARTICLES) { TrailParticle() }
    private val frostCache = FrostTrackBitmapCache()
    private val planetThumbRenderer = PlanetThumbRenderer()
    private val shockwaveEffect = ShockwaveEffect()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val trackRect = RectF()
    private val playedRect = RectF()

    private var density: Float = 1f
    private var width: Int = 0
    private var height: Int = 0
    private var phase: Float = 0f
    private var thumbScale: Float = 1f
    private var emitAccumulator: Float = 0f
    private var lastThumbX: Float = 0f
    private var lastCenterY: Float = 0f
    private var lastStartX: Float = 0f
    private var lastIsRtl: Boolean = false
    private var trackSnowLevel: Float = 0.78f

    private var spec: ThemeProgressSpec = ThemeProgressSpec(rendererId = styleId)
    private var particleColor: Int = 0xFFF6D38B.toInt()
    private var particleSubColor: Int = 0xFF7C9CF5.toInt()
    private var orbColor: Int = 0xFFFFD98A.toInt()
    private var particleDensity: Int = 36
    private var speedMul: Float = 1f

    override fun onAttach(context: RendererAttachContext) {
        density = context.density.coerceAtLeast(1f)
        spec = context.plan.progress
        particleColor = PlayerButtonStylePolicy.parseColorOrDefault(spec.particleColor, 0xFFF6D38B.toInt())
        particleSubColor = PlayerButtonStylePolicy.parseColorOrDefault(spec.particleSubColor, 0xFF7C9CF5.toInt())
        orbColor = PlayerButtonStylePolicy.parseColorOrDefault(spec.orbColor, 0xFFFFD98A.toInt())
        particleDensity = context.plan.particles.density.coerceIn(10, 65)
        speedMul = context.plan.particles.speed.coerceIn(0.4f, 2.0f)
    }

    override fun onResize(width: Int, height: Int) {
        this.width = width
        this.height = height
    }

    override fun onEvent(event: ThemePlaybackEvent) {
        when (event) {
            is ThemePlaybackEvent.ScrubStarted -> {
                if (lastThumbX > 0f && lastCenterY > 0f) {
                    spawnBurst(lastThumbX, lastCenterY, count = 9)
                }
            }
            is ThemePlaybackEvent.ScrubMoved -> {
                if (lastThumbX > 0f && lastCenterY > 0f && random.nextFloat() < 0.65f) {
                    spawnBurst(lastThumbX, lastCenterY, count = 2)
                }
            }
            is ThemePlaybackEvent.ScrubEnded -> {
                if (lastThumbX > 0f && lastCenterY > 0f) {
                    spawnBurst(lastThumbX, lastCenterY, count = 6)
                }
            }
            else -> Unit
        }
    }

    override fun update(state: ThemeRenderState) {
        val dt = state.deltaSeconds
        val targetScale = if (state.isScrubbing) 1.22f else 1.0f
        if (state.reduceMotion) {
            thumbScale = targetScale
            return
        }
        if (dt <= 0f) return

        thumbScale += (targetScale - thumbScale) * min(1f, dt * 14f)
        phase += dt * (0.28f + 0.72f * state.flowFactor)

        val effectiveStyle = resolvedStyleId()
        if (effectiveStyle == ThemeIds.PROGRESS_WINTER) {
            trackSnowLevel = min(1f, trackSnowLevel + dt * 0.02f * state.flowFactor)
        }

        // 持续尾迹发射（仅在有效几何建立后）
        if (lastCenterY > 0f && (state.isPlaying || state.isScrubbing)) {
            val baseRate = when (effectiveStyle) {
                ThemeIds.PROGRESS_PLANET -> particleDensity * (0.25f + 0.75f * state.flowFactor) * (if (state.isScrubbing) 1.8f else 1.0f)
                ThemeIds.PROGRESS_WATER -> (10f + particleDensity * 0.25f) * (0.25f + 0.75f * state.flowFactor) * (if (state.isScrubbing) 1.6f else 1.0f)
                else -> (6f + particleDensity * 0.16f) * (0.25f + 0.75f * state.flowFactor) * (if (state.isScrubbing) 1.8f else 1.0f)
            }
            emitAccumulator += baseRate * dt
            var emitted = 0
            while (emitAccumulator >= 1f && emitted < 6) {
                emitAccumulator -= 1f
                spawnTrail(lastStartX, lastThumbX, lastCenterY, lastIsRtl)
                emitted++
            }
        }

        val drag = exp((-dt * 2.4f).toDouble()).toFloat()
        val motionFactor = 0.2f + 0.8f * state.flowFactor
        for (p in trailPool) {
            if (!p.active) continue
            val lifeMul = if (effectiveStyle == ThemeIds.PROGRESS_PLANET) {
                if (state.isScrubbing) 1.25f else 0.4f + 0.6f * state.flowFactor
            } else {
                1f
            }
            p.life += dt * lifeMul
            if (p.life >= p.maxLife) {
                p.active = false
                continue
            }
            p.x += p.vx * dt * motionFactor
            p.y += p.vy * dt * motionFactor
            if (effectiveStyle != ThemeIds.PROGRESS_PLANET) {
                p.vx *= drag
            }
            if (width > 0 && (p.x < 0f || p.x > width)) {
                p.active = false
            }
        }
    }

    override fun drawProgress(
        canvas: Canvas,
        geometry: SeekBarTrackGeometry,
        state: ThemeRenderState,
    ) {
        if (geometry.width <= 0 || geometry.height <= 0) return
        val effectiveStyle = resolvedStyleId()
        val insetPx = if (effectiveStyle == ThemeIds.PROGRESS_PLANET) 16f * density else 14f * density
        val span = TrackGeometry.resolveVisualSpan(geometry, state.displayProgress, minEdgeInsetPx = insetPx)

        lastStartX = span.startX
        lastThumbX = span.thumbX
        lastCenterY = span.centerY
        lastIsRtl = span.isRtl

        when (effectiveStyle) {
            ThemeIds.PROGRESS_WATER -> drawWaterProgress(canvas, span, state)
            ThemeIds.PROGRESS_WINTER -> drawWinterProgress(canvas, span, geometry, state)
            ThemeIds.PROGRESS_PLANET -> drawPlanetProgress(canvas, span, state)
            else -> drawWaterProgress(canvas, span, state)
        }
    }

    override fun release() {
        for (p in trailPool) p.active = false
        frostCache.release()
        planetThumbRenderer.release()
    }

    private fun resolvedStyleId(): String = when (styleId) {
        ThemeIds.PROGRESS_WATER,
        ThemeIds.PROGRESS_WINTER,
        ThemeIds.PROGRESS_PLANET,
        -> styleId
        else -> ThemeIds.PROGRESS_PLANET
    }

    // ================= 1. 气泡水进度条 =================
    private fun drawWaterProgress(
        canvas: Canvas,
        span: TrackGeometry.VisualSpan,
        state: ThemeRenderState,
    ) {
        val h = 6.5f * density
        val r = h * 0.5f
        val cy = span.centerY
        trackRect.set(span.startX, cy - r, span.endX, cy + r)

        // 透明水管底轨
        fillPaint.shader = null
        fillPaint.color = Color.argb(42, 186, 236, 255)
        canvas.drawRoundRect(trackRect, r, r, fillPaint)
        strokePaint.shader = null
        strokePaint.strokeWidth = 0.9f * density
        strokePaint.color = Color.argb(72, 224, 248, 255)
        canvas.drawRoundRect(trackRect, r, r, strokePaint)

        // 已播液体流光与游动高光点
        if (span.playedWidth > 2f * density) {
            playedRect.set(span.playedLeft, cy - r, span.playedRight, cy + r)
            fillPaint.shader = LinearGradient(
                span.playedLeft,
                cy,
                span.playedRight,
                cy,
                intArrayOf(
                    Color.argb(210, 14, 165, 233),
                    Color.argb(240, 56, 189, 248),
                    Color.argb(250, 224, 248, 255),
                ),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(playedRect, r, r, fillPaint)

            if (!state.reduceMotion) {
                val shimmerSpan = max(24f * density, span.playedWidth)
                val offset = ((phase * 58f * density) % shimmerSpan)
                val shimmerX = span.playedLeft + offset
                fillPaint.shader = RadialGradient(
                    shimmerX,
                    cy - density,
                    (18f * density).coerceAtLeast(1f),
                    Color.argb(180, 255, 255, 255),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRoundRect(playedRect, r, r, fillPaint)
            }
            fillPaint.shader = null
        }

        // 尾迹微泡
        for (p in trailPool) {
            if (!p.active) continue
            val a = (1f - (p.life / p.maxLife).coerceIn(0f, 1f)) * 0.85f
            if (a <= 0.02f) continue
            fillPaint.color = Color.argb((a * 82f).roundToInt(), 224, 248, 255)
            canvas.drawCircle(p.x, p.y, p.radius, fillPaint)
            strokePaint.strokeWidth = 0.8f * density
            strokePaint.color = Color.argb((a * 190f).roundToInt(), 255, 255, 255)
            canvas.drawCircle(p.x, p.y, p.radius, strokePaint)
        }

        // 玻璃水泡滑块
        val thumbR = (if (state.isScrubbing) 10.6f else 9.2f) * density
        fillPaint.shader = RadialGradient(
            span.thumbX,
            cy,
            (thumbR * 2.0f).coerceAtLeast(1f),
            Color.argb(140, 125, 211, 252),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(span.thumbX, cy, thumbR * 2.0f, fillPaint)

        canvas.save()
        canvas.translate(span.thumbX, cy)
        if (state.isScrubbing) canvas.scale(1.09f, 0.92f)
        fillPaint.shader = RadialGradient(
            -thumbR * 0.35f,
            -thumbR * 0.35f,
            thumbR.coerceAtLeast(1f),
            intArrayOf(
                Color.argb(220, 255, 255, 255),
                Color.argb(88, 125, 211, 252),
                Color.argb(158, 186, 236, 255),
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(0f, 0f, thumbR, fillPaint)
        fillPaint.shader = null

        strokePaint.strokeWidth = 1.4f * density
        strokePaint.color = Color.argb(235, 255, 255, 255)
        canvas.drawCircle(0f, 0f, thumbR, strokePaint)

        fillPaint.color = Color.WHITE
        canvas.drawCircle(-thumbR * 0.34f, -thumbR * 0.34f, thumbR * 0.26f, fillPaint)
        canvas.restore()
    }

    // ================= 2. 冬日结冰进度条 =================
    private fun drawWinterProgress(
        canvas: Canvas,
        span: TrackGeometry.VisualSpan,
        geometry: SeekBarTrackGeometry,
        state: ThemeRenderState,
    ) {
        val cy = span.centerY
        val layers = frostCache.getOrCreate(
            widthPx = geometry.width,
            heightPx = geometry.height,
            trackLeftPx = span.startX,
            trackRightPx = span.endX,
            centerYPx = cy,
            density = density,
        )
        val trackH = layers?.trackHeightPx ?: (7.4f * density)
        val r = trackH * 0.5f

        // 1. 离屏预绘的半透冰壳底轨
        if (layers != null) {
            canvas.drawBitmap(layers.baseTrack, 0f, 0f, bitmapPaint)
        } else {
            trackRect.set(span.startX, cy - r, span.endX, cy + r)
            fillPaint.shader = null
            fillPaint.color = Color.argb(64, 186, 230, 253)
            canvas.drawRoundRect(trackRect, r, r, fillPaint)
        }

        // 2. 已播白蓝结冰流光层
        if (span.playedWidth > 2f * density) {
            playedRect.set(span.playedLeft, cy - r, span.playedRight, cy + r)
            fillPaint.shader = LinearGradient(
                span.playedLeft,
                cy,
                span.playedRight,
                cy,
                intArrayOf(
                    Color.argb(218, 188, 232, 255),
                    Color.argb(242, 224, 244, 255),
                    Color.WHITE,
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(playedRect, r, r, fillPaint)
            fillPaint.shader = null
        }

        // 3. 离屏预绘的细微冰裂纹理与边缘霜晶（覆盖在进度之上保持通透结冰感）
        if (layers != null) {
            canvas.drawBitmap(layers.crackAndCrystalOverlay, 0f, 0f, bitmapPaint)
        }

        // 4. 轨道顶部柔和起伏白色积雪脊
        SnowflakeDrawer.drawWavySnowRidge(
            canvas = canvas,
            x0 = span.startX + 4f * density,
            x1 = span.endX - 4f * density,
            baseY = cy - trackH * 0.44f,
            maxThickness = 3.2f * density * trackSnowLevel,
            seed = 3.7f,
            density = density,
        )

        // 5. 拖动冰屑碎星
        for (p in trailPool) {
            if (!p.active) continue
            val a = (1f - (p.life / p.maxLife).coerceIn(0f, 1f)) * 0.92f
            if (a <= 0.02f) continue
            canvas.save()
            canvas.translate(p.x, p.y)
            canvas.rotate(p.life * 220f)
            fillPaint.shader = null
            fillPaint.color = Color.argb((a * 255f).roundToInt(), 240, 249, 255)
            val half = p.radius * 0.7f
            canvas.drawRect(-half, -half, half, half, fillPaint)
            canvas.restore()
        }

        // 6. 白色旋转六角雪花滑块 + 冰蓝柔光晕
        val sr = (if (state.isScrubbing) 11.2f else 9.8f) * density
        fillPaint.shader = SnowflakeDrawer.createSnowGlowShader(span.thumbX, cy, sr * 2.1f, alpha = 1f)
        canvas.drawCircle(span.thumbX, cy, sr * 2.1f, fillPaint)
        fillPaint.shader = null

        canvas.save()
        canvas.translate(span.thumbX, cy)
        val rotDeg = (phase * 32f + if (state.isScrubbing) 22f else 0f) % 360f
        canvas.rotate(rotDeg)
        SnowflakeDrawer.drawSnowflake(
            canvas = canvas,
            radius = sr,
            strokeWidth = 1.75f * density,
            color = Color.WHITE,
            detailed = false,
        )
        fillPaint.color = Color.WHITE
        canvas.drawCircle(0f, 0f, 2.3f * density, fillPaint)
        canvas.restore()
    }

    // ================= 3. 星球星轨进度条 =================
    private fun drawPlanetProgress(
        canvas: Canvas,
        span: TrackGeometry.VisualSpan,
        state: ThemeRenderState,
    ) {
        val cy = span.centerY
        val trackH = (if (state.isScrubbing) 4.4f else 3.4f) * density

        // 1. 未播放底层轨道 + 微星点刻度
        strokePaint.shader = null
        strokePaint.strokeWidth = trackH
        strokePaint.color = Color.argb(42, 255, 255, 255)
        canvas.drawLine(span.startX, cy, span.endX, cy, strokePaint)

        fillPaint.shader = null
        for (i in 1 until 12) {
            val dx = span.startX + (span.spanWidth * i) / 12f
            if (!span.isRtl && dx <= span.thumbX + 10f * density) continue
            if (span.isRtl && dx >= span.thumbX - 10f * density) continue
            val tw = 0.20f + 0.22f * sin(phase * 2.0 + i * 1.3).toFloat()
            fillPaint.color = CosmicBackgroundRenderer.withAlpha(Color.WHITE, tw)
            canvas.drawCircle(dx, cy, 0.9f * density, fillPaint)
        }

        // 2. 已播放流光星轨（外层发光 + 渐变核心 + 能量脉冲）
        if (span.playedWidth > 1f * density) {
            strokePaint.shader = null
            strokePaint.color = CosmicBackgroundRenderer.withAlpha(particleColor, min(0.45f, 0.24f * spec.glow))
            strokePaint.strokeWidth = trackH + 7f * density
            canvas.drawLine(span.playedLeft, cy, span.playedRight, cy, strokePaint)

            strokePaint.shader = LinearGradient(
                span.playedLeft,
                cy,
                span.playedRight,
                cy,
                intArrayOf(
                    CosmicBackgroundRenderer.withAlpha(particleSubColor, 0.65f),
                    CosmicBackgroundRenderer.withAlpha(particleColor, 0.92f),
                    orbColor,
                ),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP,
            )
            strokePaint.strokeWidth = trackH
            canvas.drawLine(span.playedLeft, cy, span.playedRight, cy, strokePaint)

            if (!state.reduceMotion) {
                val pulseFrac = ((phase * 0.42f * speedMul) % 1f).let { if (it < 0f) it + 1f else it }
                val pulsePos = span.playedLeft + pulseFrac * span.playedWidth
                val pulseLen = min(48f * density, span.playedWidth * 0.45f)
                if (pulseLen > 6f * density) {
                    val pStart = max(span.playedLeft, pulsePos - pulseLen)
                    val pEnd = min(span.playedRight, pulsePos)
                    strokePaint.shader = LinearGradient(
                        pStart,
                        cy,
                        pEnd,
                        cy,
                        intArrayOf(
                            Color.TRANSPARENT,
                            Color.argb(184, 255, 255, 255),
                            Color.TRANSPARENT,
                        ),
                        floatArrayOf(0f, 0.75f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                    strokePaint.strokeWidth = trackH * 0.95f
                    canvas.drawLine(pStart, cy, pEnd, cy, strokePaint)
                }
            }
            strokePaint.shader = null
        }

        // 3. 星尘尾迹粒子
        for (p in trailPool) {
            if (!p.active) continue
            val t = (p.life / p.maxLife).coerceIn(0f, 1f)
            val drawY = p.y + sin(p.life * p.waveFreq + p.phase) * p.waveAmp * (1f - t * 0.4f)
            val fade = sin(t * PI).toFloat()
            val col = when {
                p.colorMix < 0.55f -> particleColor
                p.colorMix < 0.85f -> particleSubColor
                else -> Color.WHITE
            }
            val alpha = fade * (0.85f * min(1.25f, spec.glow))
            val pr = p.radius * (0.55f + 0.55f * (1f - t))
            if (p.isCross) {
                planetThumbRenderer.drawFourPointStar(canvas, p.x, drawY, pr * 2.1f, col, alpha)
            } else {
                fillPaint.color = CosmicBackgroundRenderer.withAlpha(col, alpha * 0.32f)
                canvas.drawCircle(p.x, drawY, pr * 2.3f, fillPaint)
                fillPaint.color = CosmicBackgroundRenderer.withAlpha(col, min(1f, alpha))
                canvas.drawCircle(p.x, drawY, pr, fillPaint)
            }
        }

        // 4. 右向 U 形冲击波 + 12 种星体滑块
        val baseRadiusPx = spec.sizeDp.coerceIn(8.0f, 15.5f) * density
        shockwaveEffect.draw(
            canvas = canvas,
            cx = span.thumbX,
            cy = cy,
            radius = baseRadiusPx * thumbScale,
            phase = phase,
            speed = speedMul,
            flowFactor = state.flowFactor,
            isScrubbing = state.isScrubbing,
            color = orbColor,
            intensity = spec.shockwave,
            density = density,
        )
        planetThumbRenderer.draw(
            canvas = canvas,
            cx = span.thumbX,
            cy = cy,
            baseRadiusPx = baseRadiusPx,
            thumbScale = thumbScale,
            phase = phase,
            shapeId = spec.planetShape,
            bodyTintMode = spec.bodyTint,
            orbColor = orbColor,
            glow = spec.glow,
            haloScale = spec.haloScale,
            isScrubbing = state.isScrubbing,
            density = density,
        )
    }

    private fun spawnTrail(startX: Float, thumbX: Float, cy: Float, isRtl: Boolean) {
        val slot = trailPool.firstOrNull { !it.active } ?: return
        val effectiveStyle = resolvedStyleId()
        slot.active = true
        slot.life = 0f
        slot.phase = random.nextFloat() * (PI * 2.0).toFloat()
        slot.colorMix = random.nextFloat()

        if (effectiveStyle == ThemeIds.PROGRESS_PLANET) {
            val fromThumb = random.nextFloat() < 0.72f
            val dir = if (isRtl) 1f else -1f
            slot.x = if (fromThumb) {
                thumbX + dir * random.nextFloat() * 6f * density
            } else {
                val lo = min(startX, thumbX)
                val hi = max(startX, thumbX)
                lo + random.nextFloat() * max(4f * density, hi - lo)
            }
            slot.y = cy + (random.nextFloat() - 0.5f) * (if (fromThumb) 10f else 7f) * density
            slot.vx = dir * (14f + random.nextFloat() * 34f) * density * speedMul
            slot.vy = (random.nextFloat() - 0.5f) * 14f * density
            slot.radius = (0.85f + random.nextFloat() * 1.65f) * density
            slot.maxLife = 0.8f + random.nextFloat() * 1.1f
            slot.waveAmp = (2.0f + random.nextFloat() * 3.8f) * density
            slot.waveFreq = 2.2f + random.nextFloat() * 3.5f
            slot.isCross = random.nextFloat() < 0.25f
        } else {
            val angle = random.nextFloat() * (PI * 2.0).toFloat()
            val spd = (12f + random.nextFloat() * 24f) * density
            slot.x = thumbX + (random.nextFloat() - 0.5f) * 6f * density
            slot.y = cy + (random.nextFloat() - 0.5f) * 6f * density
            slot.vx = cos(angle.toDouble()).toFloat() * spd
            slot.vy = sin(angle.toDouble()).toFloat() * spd + (if (effectiveStyle == ThemeIds.PROGRESS_WATER) -18f * density else 0f)
            slot.radius = (if (effectiveStyle == ThemeIds.PROGRESS_WATER) 1.6f + random.nextFloat() * 2.4f else 1.2f + random.nextFloat() * 2.0f) * density
            slot.maxLife = 0.45f + random.nextFloat() * 0.50f
            slot.waveAmp = 0f
            slot.waveFreq = 1f
            slot.isCross = false
        }
    }

    private fun spawnBurst(thumbX: Float, cy: Float, count: Int) {
        val effectiveStyle = resolvedStyleId()
        repeat(count) {
            val slot = trailPool.firstOrNull { !it.active } ?: return
            val ang = random.nextFloat() * (PI * 2.0).toFloat()
            val spd = (20f + random.nextFloat() * 48f) * density
            slot.active = true
            slot.life = 0f
            slot.x = thumbX + (random.nextFloat() - 0.5f) * 6f * density
            slot.y = cy + (random.nextFloat() - 0.5f) * 6f * density
            slot.vx = cos(ang.toDouble()).toFloat() * spd
            slot.vy = sin(ang.toDouble()).toFloat() * spd * 0.65f + (if (effectiveStyle == ThemeIds.PROGRESS_WATER) -16f * density else 0f)
            slot.radius = (1.1f + random.nextFloat() * 2.0f) * density
            slot.maxLife = 0.42f + random.nextFloat() * 0.42f
            slot.waveAmp = 1.2f * density
            slot.waveFreq = 2.8f
            slot.phase = random.nextFloat() * (PI * 2.0).toFloat()
            slot.colorMix = random.nextFloat()
            slot.isCross = effectiveStyle == ThemeIds.PROGRESS_PLANET && random.nextFloat() < 0.45f
        }
    }

    companion object {
        const val MAX_TRAIL_PARTICLES = 72
    }
}
