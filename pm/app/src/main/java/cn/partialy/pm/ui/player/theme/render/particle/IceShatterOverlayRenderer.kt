package cn.partialy.pm.ui.player.theme.render.particle

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import cn.partialy.pm.ui.player.theme.engine.ThemePlaybackEvent
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderState
import cn.partialy.pm.ui.player.theme.model.CoverStageType
import cn.partialy.pm.ui.player.theme.model.ParticlePresetId
import cn.partialy.pm.ui.player.theme.render.ForegroundRenderer
import cn.partialy.pm.ui.player.theme.render.RendererAttachContext
import cn.partialy.pm.ui.player.theme.themes.winter.SnowflakeDrawer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * 前景轻特效渲染器（位于 contentLayout 之上，非交互）：
 * - 点击冰冻按钮震碎飞溅 10-12 颗菱形冰晶碎片（固定池，零每帧 GC）
 * - 落雪命中按钮发射 2 颗微闪冰粒
 * - 下雪且展示默认方封时，在方形封面顶缘绘制柔和 3D 起伏白色积雪脊
 */
class IceShatterOverlayRenderer(
    private val random: Random = Random.Default,
) : ForegroundRenderer {
    override val rendererId: String = "ice-shatter-overlay"

    private class IceShard {
        var active: Boolean = false
        var x: Float = 0f
        var y: Float = 0f
        var vx: Float = 0f
        var vy: Float = 0f
        var radius: Float = 2f
        var rot: Float = 0f
        var vrot: Float = 0f
        var life: Float = 0f
        var maxLife: Float = 0.5f
        var crystal: Boolean = true
    }

    private val shards = Array(MAX_SHARDS) { IceShard() }
    private var nextCursor = 0
    private val shardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val diamondPath = Path()

    private var density: Float = 1f
    private var isSnowing: Boolean = false
    private var isClassicCover: Boolean = true
    private var coverSnowLevel: Float = 0.72f

    /** 由宿主按需提供当前可见方形封面的顶缘矩形（位于 foregroundView 坐标系）。 */
    var classicCoverBoundsProvider: (() -> RectF?)? = null

    fun activeShardCount(): Int = shards.count { it.active }

    override fun onAttach(context: RendererAttachContext) {
        density = context.density.coerceAtLeast(1f)
        val plan = context.plan
        isSnowing = plan.particles.presetId == ParticlePresetId.SNOW && plan.particles.density > 0
        isClassicCover = plan.coverStage.stageType == CoverStageType.CLASSIC_DISC
        coverSnowLevel = if (isSnowing && isClassicCover) 0.72f else 0f
    }

    override fun onEvent(event: ThemePlaybackEvent) {
        if (event is ThemePlaybackEvent.ButtonTap) {
            spawnShatter(event.centerX, event.centerY, count = 11, spreadRadius = 16f * density)
        }
    }

    /**
     * 在指定局部坐标发射碎冰微粒（按钮点击发射 10-12 颗，落雪命中发射 2 颗）。
     */
    fun spawnShatter(cx: Float, cy: Float, count: Int, spreadRadius: Float = 3f * density) {
        val safeCount = count.coerceIn(1, 24)
        for (i in 0 until safeCount) {
            val s = acquireShard()
            val angle = random.nextFloat() * (PI * 2.0).toFloat()
            val speed = (28f + random.nextFloat() * 64f) * density
            val startR = if (spreadRadius > 0f) random.nextFloat() * spreadRadius else 2f * density
            s.active = true
            s.x = cx + cos(angle.toDouble()).toFloat() * startR
            s.y = cy + sin(angle.toDouble()).toFloat() * startR
            s.vx = cos(angle.toDouble()).toFloat() * speed
            s.vy = sin(angle.toDouble()).toFloat() * speed - 26f * density
            s.radius = (0.9f + random.nextFloat() * 1.9f) * density
            s.rot = random.nextFloat() * (PI * 2.0).toFloat()
            s.vrot = (random.nextFloat() - 0.5f) * 8f
            s.life = 0f
            s.maxLife = 0.42f + random.nextFloat() * 0.38f
            s.crystal = random.nextFloat() > 0.45f
        }
    }

    override fun update(state: ThemeRenderState) {
        if (state.reduceMotion) return
        val dt = state.deltaSeconds
        if (dt <= 0f) return

        val drag = exp((-dt * 2.4f).toDouble()).toFloat()
        for (s in shards) {
            if (!s.active) continue
            s.life += dt
            if (s.life >= s.maxLife) {
                s.active = false
                continue
            }
            s.x += s.vx * dt
            s.y += s.vy * dt
            s.vy += 120f * density * dt
            s.vx *= drag
            s.rot += s.vrot * dt
        }

        if (isSnowing && isClassicCover) {
            coverSnowLevel = min(1f, coverSnowLevel + dt * 0.03f * state.flowFactor)
        } else {
            coverSnowLevel = (coverSnowLevel - dt * 0.6f).coerceAtLeast(0f)
        }
    }

    override fun draw(canvas: Canvas, state: ThemeRenderState) {
        // 1. 菱形碎冰与微闪雪晶
        for (s in shards) {
            if (!s.active) continue
            val t = (s.life / s.maxLife).coerceIn(0f, 1f)
            val a = (1f - t).toDouble().pow(1.3).toFloat()
            if (a <= 0.01f) continue

            canvas.save()
            canvas.translate(s.x, s.y)
            canvas.rotate(Math.toDegrees(s.rot.toDouble()).toFloat())
            if (s.crystal) {
                shardPaint.color = Color.argb((a * 235f).roundToInt(), 236, 249, 255)
                diamondPath.reset()
                diamondPath.moveTo(0f, -s.radius * 1.4f)
                diamondPath.lineTo(s.radius * 0.9f, 0f)
                diamondPath.lineTo(0f, s.radius * 1.4f)
                diamondPath.lineTo(-s.radius * 0.9f, 0f)
                diamondPath.close()
                canvas.drawPath(diamondPath, shardPaint)
            } else {
                shardPaint.color = Color.argb((a * 216f).roundToInt(), 186, 230, 253)
                canvas.drawCircle(0f, 0f, s.radius, shardPaint)
            }
            canvas.restore()
        }

        // 2. 下雪时默认方形封面顶部柔和积雪脊
        if (isSnowing && isClassicCover && coverSnowLevel > 0.05f) {
            val rect = classicCoverBoundsProvider?.invoke()
            if (rect != null && rect.width() > 40f * density) {
                val inset = 14f * density
                SnowflakeDrawer.drawWavySnowRidge(
                    canvas = canvas,
                    x0 = rect.left + inset,
                    x1 = rect.right - inset,
                    baseY = rect.top + 1f * density,
                    maxThickness = 4.6f * density * coverSnowLevel,
                    seed = 1.9f,
                    density = density,
                )
            }
        }
    }

    override fun release() {
        for (s in shards) s.active = false
        classicCoverBoundsProvider = null
    }

    private fun acquireShard(): IceShard {
        for (s in shards) {
            if (!s.active) return s
        }
        val reused = shards[nextCursor % MAX_SHARDS]
        nextCursor = (nextCursor + 1) % MAX_SHARDS
        return reused
    }

    companion object {
        const val MAX_SHARDS = 90
    }
}
