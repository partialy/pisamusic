package cn.partialy.pm.ui.roam.turntable

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import cn.partialy.pm.audioanalysis.model.AudioAnalysisFrame
import cn.partialy.pm.ui.roam.skin.TurntableFxPreset
import cn.partialy.pm.ui.roam.skin.TurntableSkinSpec
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * L6 轻量化氛围叠层：
 * - 固定对象池 28 颗漂浮黑胶星尘 + 24 颗落针/落轴径向星尘迸发（零 GC 逐帧）；
 * - 48 段盘缘外圈封面主色律动环（优先消费 AudioAnalysisManager 频谱帧，无数据时平滑降级正弦相位）。
 */
internal class TurntableFxOverlayRenderer {

    private class Particle {
        var x = 0f
        var y = 0f
        var vx = 0f
        var vy = 0f
        var radius = 1f
        var alpha = 0f
        var life = 0f
        var maxLife = 1f
    }

    private val random = Random(4242)
    private val dustPool = Array(28) { Particle().also(::resetDust) }
    private val burstPool = Array(24) { Particle() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    private var phaseSec = 0f
    private var burstActive = false

    fun triggerBurst(originNormX: Float, originNormY: Float) {
        burstActive = true
        for (i in burstPool.indices) {
            val p = burstPool[i]
            val a = (i.toFloat() / burstPool.size) * (2.0 * PI) + (random.nextFloat() - 0.5f) * 0.25f
            val speed = 0.08f + random.nextFloat() * 0.16f
            p.x = originNormX
            p.y = originNormY
            p.vx = (cos(a) * speed).toFloat()
            p.vy = (sin(a) * speed).toFloat()
            p.radius = 1.4f + random.nextFloat() * 1.8f
            p.maxLife = 0.45f + random.nextFloat() * 0.35f
            p.life = p.maxLife
            p.alpha = 0.9f
        }
    }

    fun resolveEffectivePreset(skin: TurntableSkinSpec, userMode: TurntableFxPreset): TurntableFxPreset =
        if (userMode == TurntableFxPreset.AUTO) skin.defaultFx else userMode

    fun hasActiveEffects(skin: TurntableSkinSpec, userMode: TurntableFxPreset, isPlaying: Boolean): Boolean {
        if (burstActive) return true
        val effective = resolveEffectivePreset(skin, userMode)
        if (effective == TurntableFxPreset.NONE) return false
        return isPlaying || effective == TurntableFxPreset.NEON_RING || effective == TurntableFxPreset.BOTH
    }

    fun step(dtSec: Float, isPlaying: Boolean) {
        val dt = dtSec.coerceIn(0f, 0.05f)
        phaseSec += dt * if (isPlaying) 1.0f else 0.35f

        for (p in dustPool) {
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.life -= dt
            if (p.life <= 0f || p.y < 0.04f || p.x < 0.04f || p.x > 0.96f) {
                resetDust(p)
            }
        }

        if (burstActive) {
            var anyAlive = false
            for (p in burstPool) {
                if (p.life <= 0f) continue
                p.life -= dt
                p.x += p.vx * dt
                p.y += p.vy * dt
                p.vx *= 0.94f
                p.vy *= 0.94f
                if (p.life > 0f) anyAlive = true
            }
            burstActive = anyAlive
        }
    }

    fun draw(
        canvas: Canvas,
        width: Float,
        height: Float,
        cx: Float,
        cy: Float,
        strobeOuterR: Float,
        skin: TurntableSkinSpec,
        userMode: TurntableFxPreset,
        coverAccent: Int,
        isPlaying: Boolean,
        audioFrame: AudioAnalysisFrame?,
        powerSave: Boolean,
    ) {
        val effective = resolveEffectivePreset(skin, userMode)
        if (effective == TurntableFxPreset.NONE && !burstActive) return

        val showNeon = (effective == TurntableFxPreset.NEON_RING || effective == TurntableFxPreset.BOTH) && !powerSave
        val showDust = (effective == TurntableFxPreset.STARDUST || effective == TurntableFxPreset.BOTH) && !powerSave

        if (showNeon) {
            drawNeonSpectrumRing(canvas, cx, cy, strobeOuterR, coverAccent, isPlaying, audioFrame)
        }
        if (showDust) {
            val r = Color.red(coverAccent)
            val g = Color.green(coverAccent)
            val b = Color.blue(coverAccent)
            for (p in dustPool) {
                val fade = sin(((p.life / p.maxLife).coerceIn(0f, 1f)) * PI).toFloat()
                val a = (p.alpha * fade * (if (isPlaying) 1f else 0.45f) * 255f).toInt().coerceIn(0, 255)
                if (a <= 2) continue
                paint.style = Paint.Style.FILL
                paint.color = Color.argb(a, (r + 255) / 2, (g + 255) / 2, (b + 255) / 2)
                canvas.drawCircle(p.x * width, p.y * height, p.radius, paint)
            }
        }
        if (burstActive) {
            for (p in burstPool) {
                if (p.life <= 0f) continue
                val ratio = (p.life / p.maxLife).coerceIn(0f, 1f)
                paint.style = Paint.Style.FILL
                paint.color = Color.argb((ratio * 220f).toInt().coerceIn(0, 255), 255, 250, 235)
                canvas.drawCircle(p.x * width, p.y * height, p.radius * (0.5f + 0.5f * ratio), paint)
            }
        }
    }

    private fun drawNeonSpectrumRing(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        strobeOuterR: Float,
        coverAccent: Int,
        isPlaying: Boolean,
        audioFrame: AudioAnalysisFrame?,
    ) {
        val barCount = 48
        val innerR = strobeOuterR + 4.5f
        val maxLen = strobeOuterR * 0.14f
        val validSpectrum = audioFrame != null && audioFrame.isValid && audioFrame.spectrumSize > 0
        val r = Color.red(coverAccent)
        val g = Color.green(coverAccent)
        val b = Color.blue(coverAccent)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(1.6f, strobeOuterR * 0.018f)

        for (i in 0 until barCount) {
            val angle = (i.toDouble() / barCount) * Math.PI * 2.0
            val energy = if (validSpectrum && isPlaying && audioFrame != null) {
                val idx = ((i.toFloat() / barCount) * audioFrame.spectrumSize).toInt()
                    .coerceIn(0, audioFrame.spectrumSize - 1)
                audioFrame.spectrumAt(idx).coerceIn(0f, 1f)
            } else {
                val amp = if (isPlaying) 0.55f else 0.18f
                val wave = (sin(phaseSec * 3.2f + i * 0.52f) * 0.5f + 0.5f) *
                    (0.55f + 0.45f * cos(phaseSec * 1.9f - i * 0.28f))
                (0.12f + wave * amp).coerceIn(0f, 1f)
            }
            val len = maxOf(2.5f, energy * maxLen)
            val cosA = cos(angle).toFloat()
            val sinA = sin(angle).toFloat()
            paint.color = Color.argb((72 + energy * 168).toInt().coerceIn(0, 255), r, g, b)
            canvas.drawLine(
                cx + cosA * innerR,
                cy + sinA * innerR,
                cx + cosA * (innerR + len),
                cy + sinA * (innerR + len),
                paint,
            )
        }
        paint.style = Paint.Style.FILL
    }

    private fun resetDust(p: Particle) {
        p.x = 0.08f + random.nextFloat() * 0.84f
        p.y = 0.10f + random.nextFloat() * 0.80f
        p.vx = (random.nextFloat() - 0.5f) * 0.018f
        p.vy = -0.012f - random.nextFloat() * 0.020f
        p.radius = 0.9f + random.nextFloat() * 1.4f
        p.maxLife = 2.8f + random.nextFloat() * 3.6f
        p.life = p.maxLife
        p.alpha = 0.28f + random.nextFloat() * 0.44f
    }
}
