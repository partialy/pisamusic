package cn.partialy.pm.ui.player.theme.settings

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import cn.partialy.pm.ui.player.theme.engine.FramePaceController
import cn.partialy.pm.ui.player.theme.engine.ThemeFrameScheduler
import cn.partialy.pm.ui.player.theme.engine.ThemePlaybackEvent
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderSession
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderState
import cn.partialy.pm.ui.player.theme.cover.VinylCenterHoleRenderer
import cn.partialy.pm.ui.player.theme.model.ButtonShellStyle
import cn.partialy.pm.ui.player.theme.model.ClassicBackgroundStyle
import cn.partialy.pm.ui.player.theme.model.CoverStageType
import cn.partialy.pm.ui.player.theme.model.PlayerThemeConfigSpec
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.ResolvedThemePlan
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.ThemePerformanceConfig
import cn.partialy.pm.ui.player.theme.model.VinylFrameId
import cn.partialy.pm.ui.player.theme.render.RendererRegistry
import cn.partialy.pm.ui.player.theme.render.SeekBarTrackGeometry
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 独立实时预览画布（供内置自定义工坊 9:16 悬浮卡与沉浸式全屏预览共用）：
 * - 持有完全隔离的 ThemeRenderSession 与 ThemeFrameScheduler，不接触主播放页与真实播放进度
 * - 仅在 active && 可见 时跑帧，隐藏或离开立即停帧释放
 * - 点击画面可即时触发气泡水折射水波交互
 */
class ThemeLivePreviewCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val session = ThemeRenderSession(
        context = context.applicationContext,
        density = density,
        rendererRegistry = RendererRegistry.default,
    )
    private val scheduler = ThemeFrameScheduler(
        canSchedule = ::canRunFrames,
        wantsBackgroundTick = { active && !reduceMotion },
        wantsProgressTick = { active && !reduceMotion },
        onTick = ::onFrameTick,
    )

    private val buttonLayer = ThemePreviewButtonLayer(context) { invalidate() }
    private var scrubbing = false
    private var active: Boolean = false
    private var playing: Boolean = true
    private var reduceMotion: Boolean = false
    private var compactMode: Boolean = true
    private var currentConfig: PlayerThemeConfigSpec = PlayerThemeConfigSpec()
    private var simElapsedSec: Float = 66f
    private var discAngleDeg: Float = 0f

    private val fallbackBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val centerHoleRenderer = VinylCenterHoleRenderer()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }
    private val rectF = RectF()

    var showMockChrome: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    fun bindConfig(
        config: PlayerThemeConfigSpec,
        performance: ThemePerformanceConfig = ThemePerformanceConfig(),
        assetRootPath: String? = null,
        displayName: String = "预览",
        compact: Boolean = true,
    ) {
        currentConfig = config.normalized()
        compactMode = compact
        reduceMotion = performance.reduceMotion || !ValueAnimator.areAnimatorsEnabled()

        val plan = ResolvedThemePlan(
            mode = PlayerThemeMode.REFRESHED,
            classicBackground = when (currentConfig.background.rendererId) {
                ThemeIds.BG_BLUR -> ClassicBackgroundStyle.COVER_BLUR
                ThemeIds.BG_BLACK -> ClassicBackgroundStyle.BLACK
                else -> ClassicBackgroundStyle.COVER_FLOW
            },
            activeThemeId = "preview",
            displayName = displayName,
            isCustomTheme = true,
            surfaceTone = currentConfig.tone,
            background = currentConfig.background,
            particles = currentConfig.particles,
            coverStage = currentConfig.coverStage,
            progress = currentConfig.progress,
            buttons = currentConfig.buttons,
            performance = performance.normalized(),
            assetRootPath = assetRootPath,
        )
        session.applyPlan(plan, preserveUnchanged = true)
        buttonLayer.bind(currentConfig.buttons, assetRootPath)
        scheduler.configure(performance.normalized(), 60f)
        session.syncState(buildPreviewState(dt = 0f))
        syncScheduler()
        invalidate()
    }

    fun setPreviewPlaying(isPlaying: Boolean) {
        if (playing == isPlaying) return
        playing = isPlaying
        buttonLayer.setPlaying(isPlaying)
        session.dispatchEvent(ThemePlaybackEvent.PlaybackChanged(isPlaying))
        session.syncState(buildPreviewState(dt = 0f))
        invalidate()
    }

    fun isPreviewPlaying(): Boolean = playing

    fun setPreviewActive(isActive: Boolean) {
        if (active == isActive) return
        active = isActive
        syncScheduler()
        if (isActive) invalidate()
    }

    fun triggerRippleAt(x: Float, y: Float) {
        if (!active || width <= 0 || height <= 0) return
        session.dispatchEvent(ThemePlaybackEvent.TouchRipple(x, y))
        if (currentConfig.buttons.shellStyle == ButtonShellStyle.FROZEN) {
            session.dispatchEvent(ThemePlaybackEvent.ButtonTap(ThemeIds.SLOT_PLAY, x, y))
        }
        invalidate()
    }

    fun triggerLightning() {
        if (width <= 0 || height <= 0) return
        session.dispatchEvent(ThemePlaybackEvent.TriggerLightning)
        invalidate()
    }

    fun release() {
        active = false
        scheduler.release()
        buttonLayer.release()
        session.release()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val trackY = height * (if (compactMode) .80f else .68f)
        val trackPad = (if (compactMode) 18f else 28f) * (width / (if (compactMode) 234f else 380f))
        fun updateProgress() {
            val fraction = ((event.x-trackPad)/(width-2*trackPad).coerceAtLeast(1f)).coerceIn(0f,1f)
            simElapsedSec = fraction * 240f
            session.dispatchEvent(ThemePlaybackEvent.ScrubMoved(fraction, (fraction*240000).toLong()))
            session.syncState(buildPreviewState(0f))
            invalidate()
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (showMockChrome && kotlin.math.abs(event.y-trackY) < width*.065f) {
                    scrubbing = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    session.dispatchEvent(ThemePlaybackEvent.ScrubStarted(simElapsedSec/240f))
                    updateProgress()
                } else if (showMockChrome) {
                    val slot = buttonLayer.tap(event.x,event.y,width.toFloat(),height.toFloat(),compactMode)
                    if (slot == ThemeIds.SLOT_PLAY) setPreviewPlaying(!playing)
                    if (slot != null) session.dispatchEvent(ThemePlaybackEvent.ButtonTap(slot,event.x,event.y))
                    else triggerRippleAt(event.x,event.y)
                } else triggerRippleAt(event.x,event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> if (scrubbing) { updateProgress(); return true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (scrubbing) {
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        updateProgress()
                        session.dispatchEvent(ThemePlaybackEvent.ScrubEnded(simElapsedSec/240f,(simElapsedSec*1000).toLong()))
                    } else session.dispatchEvent(ThemePlaybackEvent.ScrubCancelled)
                    scrubbing = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    session.syncState(buildPreviewState(0f))
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncScheduler()
    }

    override fun onDetachedFromWindow() {
        scheduler.stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) syncScheduler() else scheduler.stop()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            syncSizes(w, h)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()

        // 1. 背景层（若当前为 classic-flow/blur/black 等无专用 Canvas 渲染器，则绘制对应经典预览渐变）
        if (session.hasActiveBackgroundCanvas) {
            session.drawBackground(canvas)
        } else {
            drawClassicFallbackBackground(canvas, w, h)
        }

        // 2. 全屏氛围粒子层
        if (session.hasActiveEffectCanvas) {
            session.drawEffect(canvas)
        }

        // 3. 轻量可读性遮罩
        val scrimAlpha = (currentConfig.background.scrimAlpha.coerceIn(0f, 0.7f) * 255f).roundToInt()
        if (scrimAlpha > 0 && currentConfig.background.rendererId != ThemeIds.BG_BLACK) {
            scrimPaint.color = Color.argb(scrimAlpha, 0, 0, 0)
            canvas.drawRect(0f, 0f, w, h, scrimPaint)
        }

        // 4. 模拟播放页封面舞台、歌词、真实进度条渲染与按钮底壳
        if (showMockChrome) {
            drawMockPlayerChrome(canvas, w, h)
        }

        // 5. 前景碎冰粒子层
        if (session.hasActiveForegroundCanvas) {
            session.drawForeground(canvas)
        }
    }

    private fun drawClassicFallbackBackground(canvas: Canvas, w: Float, h: Float) {
        when (currentConfig.background.rendererId) {
            ThemeIds.BG_BLACK -> {
                fallbackBgPaint.shader = null
                fallbackBgPaint.color = Color.BLACK
            }
            ThemeIds.BG_BLUR -> {
                fallbackBgPaint.shader = LinearGradient(
                    0f, 0f, 0f, h,
                    intArrayOf(0xFF1E3A5F.toInt(), 0xFF1B2848.toInt(), 0xFF0C1322.toInt()),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            else -> {
                fallbackBgPaint.shader = LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(0xFF13244A.toInt(), 0xFF312E81.toInt(), 0xFF0C1324.toInt()),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
        }
        canvas.drawRect(0f, 0f, w, h, fallbackBgPaint)
    }

    private fun drawMockPlayerChrome(canvas: Canvas, w: Float, h: Float) {
        val scale = if (compactMode) (w / 234f) else (w / 380f)
        val stageCy = if (compactMode) h * 0.34f else h * 0.36f
        val stageR = min(w, h) * (if (compactMode) 0.27f else 0.25f)

        // A. 封面舞台
        if (currentConfig.coverStage.stageType == CoverStageType.VINYL_PLAYER) {
            drawMockVinyl(canvas, w * 0.5f, stageCy, stageR)
        } else {
            drawMockClassicDisc(canvas, w * 0.5f, stageCy, stageR)
        }

        // B. 歌词双行预览（仅紧凑卡绘制，全屏预览外层已有原生文字与控件）
        if (compactMode) {
            textPaint.textSize = (11f * scale).coerceAtLeast(8f)
            textPaint.color = Color.WHITE
            textPaint.isFakeBoldText = true
            val lyricLine = when (currentConfig.background.rendererId) {
                ThemeIds.BG_UNDERWATER -> "透明的气泡浮向海面，折射晚风的蓝"
                ThemeIds.BG_COSMIC -> "穿过亿万光年尘埃，听见星环旋转"
                ThemeIds.BG_RAINY_SEA -> "细雨敲开远方灰蓝海面的无声涟漪"
                else -> "零下三度的风里，细雪落在冰面轨道"
            }
            canvas.drawText(lyricLine, w * 0.5f, h * 0.61f, textPaint)

            textPaint.textSize = (9.5f * scale).coerceAtLeast(7f)
            textPaint.color = Color.argb(165, 255, 255, 255)
            textPaint.isFakeBoldText = false
            canvas.drawText("把这一刻的旋律留在指尖的微光里", w * 0.5f, h * 0.65f, textPaint)
        }

        // C. 进度条（真实调用 ThemeRenderSession 中的 ProgressRenderer）
        val progressY = if (compactMode) h * 0.80f else h * 0.68f
        val progPadX = (if (compactMode) 18f else 28f) * scale
        val progH = (if (compactMode) 28f else 40f) * scale
        val progressFraction = (simElapsedSec / 240f).coerceIn(0f, 1f)
        val geometry = SeekBarTrackGeometry.compute(
            width = width,
            height = progH.roundToInt().coerceAtLeast(16),
            paddingLeft = progPadX.roundToInt(),
            paddingRight = progPadX.roundToInt(),
            paddingTop = 0,
            paddingBottom = 0,
            progressFraction = progressFraction,
            isRtl = false,
        )
        canvas.save()
        canvas.translate(0f, progressY - progH * 0.5f)
        if (session.hasActiveProgressCanvas) {
            session.drawProgress(canvas, geometry)
        } else {
            strokePaint.strokeWidth = 3f * scale
            strokePaint.color = Color.argb(68, 255, 255, 255)
            canvas.drawLine(geometry.trackLeft, geometry.trackCenterY, geometry.trackRight, geometry.trackCenterY, strokePaint)
            strokePaint.color = Color.WHITE
            canvas.drawLine(geometry.trackLeft, geometry.trackCenterY, geometry.thumbX, geometry.trackCenterY, strokePaint)
            fillPaint.color = Color.WHITE
            canvas.drawCircle(geometry.thumbX, geometry.trackCenterY, 4.5f * scale, fillPaint)
        }
        canvas.restore()

        // D. 复用真实按钮底壳、语义图标与覆盖策略。
        buttonLayer.draw(canvas, w, h, compactMode)
    }

    private fun drawMockVinyl(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val layerR = r + 2f * density
        val discLayer = canvas.saveLayer(cx - layerR, cy - layerR, cx + layerR, cy + layerR, null)
        canvas.save()
        canvas.rotate(discAngleDeg, cx, cy)
        fillPaint.color = 0xFF10141F.toInt()
        canvas.drawCircle(cx, cy, r, fillPaint)
        strokePaint.strokeWidth = 1.2f * density
        strokePaint.color = Color.argb(46, 255, 255, 255)
        canvas.drawCircle(cx, cy, r, strokePaint)
        strokePaint.strokeWidth = 0.8f * density
        strokePaint.color = Color.argb(24, 255, 255, 255)
        canvas.drawCircle(cx, cy, r * 0.78f, strokePaint)
        fillPaint.color = 0xFF1D406B.toInt()
        canvas.drawCircle(cx, cy, r * 0.54f, fillPaint)
        centerHoleRenderer.draw(canvas, cx, cy, r)
        canvas.restore()
        canvas.restoreToCount(discLayer)

        if (currentConfig.coverStage.vinylFrameId != VinylFrameId.NONE) {
            strokePaint.strokeWidth = 1.6f * density
            strokePaint.color = when (currentConfig.coverStage.vinylFrameId) {
                VinylFrameId.WATER_RING -> 0xCCBAECFF.toInt()
                VinylFrameId.ICE_CRYSTAL -> 0xDDE0F2FE.toInt()
                VinylFrameId.GOLD_RING -> 0xCCFEF08A.toInt()
                VinylFrameId.NONE -> Color.TRANSPARENT
            }
            canvas.drawCircle(cx, cy, r * 1.12f, strokePaint)
        }
    }

    private fun drawMockClassicDisc(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        canvas.save()
        canvas.rotate(discAngleDeg, cx + r * 0.34f, cy)
        fillPaint.color = 0xFF121826.toInt()
        canvas.drawCircle(cx + r * 0.34f, cy, r * 0.82f, fillPaint)
        strokePaint.strokeWidth = 1f * density
        strokePaint.color = Color.argb(45, 255, 255, 255)
        canvas.drawCircle(cx + r * 0.34f, cy, r * 0.82f, strokePaint)
        canvas.restore()

        val half = r * 0.88f
        rectF.set(cx - half - r * 0.16f, cy - half, cx + half - r * 0.16f, cy + half)
        fillPaint.color = 0xFF1D406B.toInt()
        canvas.drawRoundRect(rectF, 12f * density, 12f * density, fillPaint)
        strokePaint.strokeWidth = 1f * density
        strokePaint.color = Color.argb(66, 255, 255, 255)
        canvas.drawRoundRect(rectF, 12f * density, 12f * density, strokePaint)
    }

    private fun onFrameTick(decision: FramePaceController.TickDecision) {
        if (!active) return
        val dt = maxOf(decision.backgroundDeltaSeconds, decision.progressDeltaSeconds)
        if (playing && !reduceMotion && !scrubbing) {
            simElapsedSec = (simElapsedSec + dt) % 240f
            discAngleDeg = (discAngleDeg + 18f * dt) % 360f
        }
        val state = buildPreviewState(dt)
        if (decision.renderBackground) {
            session.stepBackgroundAndEffects(decision.backgroundDeltaSeconds, state)
        }
        if (decision.renderProgress) {
            session.stepProgress(decision.progressDeltaSeconds, state)
        }
        invalidate()
    }

    private fun buildPreviewState(dt: Float): ThemeRenderState {
        val progress = (simElapsedSec / 240f).coerceIn(0f, 1f)
        return ThemeRenderState(
            positionMs = (progress * 240_000L).toLong(),
            durationMs = 240_000L,
            progressFraction = progress,
            isPlaying = playing,
            isSeekable = true,
            isScrubbing = scrubbing,
            scrubFraction = progress,
            deltaSeconds = dt,
            reduceMotion = reduceMotion,
            songKey = "preview-song",
        )
    }

    private fun syncSizes(w: Int, h: Int) {
        session.onBackgroundResize(w, h)
        session.onEffectResize(w, h)
        session.onForegroundResize(w, h)
        session.onProgressResize(w, (40f * density).roundToInt())
    }

    private fun canRunFrames(): Boolean =
        active && isAttachedToWindow && windowVisibility == VISIBLE && isShown

    private fun syncScheduler() {
        if (canRunFrames() && !reduceMotion) {
            scheduler.start()
        } else {
            scheduler.stop()
        }
    }
}
