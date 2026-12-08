package cn.partialy.pm.ui.player.theme.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.LruCache
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 按钮边缘窗花与密集细霜粉离屏 Bitmap 生成缓存：
 * - 按 (diameterPx, seed) 一次性离屏预渲染，避免每帧重复计算几十条窗花分支 Path
 * - 中心保持通透不遮挡 SVG 图标，外缘呈现冷白雾晕、二级分叉冰针与霜粉微粒
 */
object ButtonFrostSpriteCache {

    data class Sprite(
        val bitmap: Bitmap,
        val dimensionPx: Int,
        val padPx: Int,
    )

    private const val MAX_ENTRIES = 24
    private const val BASE_PAD_DP = 10f

    private val cache = object : LruCache<String, Sprite>(MAX_ENTRIES) {
        override fun entryRemoved(
            evicted: Boolean,
            key: String,
            oldValue: Sprite,
            newValue: Sprite?,
        ) {
            if (evicted && !oldValue.bitmap.isRecycled) {
                oldValue.bitmap.recycle()
            }
        }
    }

    fun getOrCreate(diameterPx: Int, density: Float, seed: Int): Sprite? {
        if (diameterPx <= 0 || !density.isFinite() || density <= 0f) return null
        val quantized = ((diameterPx + 1) / 2) * 2
        val padPx = (BASE_PAD_DP * density).roundToInt().coerceAtLeast(4)
        val normalizedSeed = ((seed % 16) + 16) % 16 + 1
        val key = "${quantized}_${padPx}_$normalizedSeed"
        cache.get(key)?.let { existing ->
            if (!existing.bitmap.isRecycled) return existing
            cache.remove(key)
        }
        val created = renderSprite(quantized, padPx, density, normalizedSeed) ?: return null
        cache.put(key, created)
        return created
    }

    fun clear() {
        cache.evictAll()
    }

    private fun renderSprite(
        diameterPx: Int,
        padPx: Int,
        density: Float,
        seed: Int,
    ): Sprite? {
        val dim = diameterPx + padPx * 2
        if (dim <= 0 || dim > 512) return null
        val bitmap = runCatching {
            Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888)
        }.getOrNull() ?: return null

        val canvas = Canvas(bitmap)
        val cx = dim * 0.5f
        val cy = dim * 0.5f
        val radius = diameterPx * 0.5f
        val rng = SeededRng(seed.toLong() * 7919L + diameterPx.toLong() * 31L)

        val clipPath = Path().apply {
            addCircle(cx, cy, (radius - 0.5f * density).coerceAtLeast(1f), Path.Direction.CW)
        }

        canvas.save()
        canvas.clipPath(clipPath)

        // 1. 边缘冷白冰雾渐晕（中心通透保证 SVG 图标绝对清晰）
        val mistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx,
                cy,
                radius.coerceAtLeast(1f),
                intArrayOf(
                    Color.argb(0, 220, 242, 255),
                    Color.argb(0, 220, 242, 255),
                    Color.argb(36, 186, 230, 253),
                    Color.argb(88, 232, 246, 255),
                    Color.argb(140, 255, 255, 255),
                ),
                floatArrayOf(0f, 0.42f, 0.68f, 0.92f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx, cy, radius, mistPaint)

        // 2. 窗花状精细树枝冰晶（沿圆周向内生长，集中在底部/侧缘与顶部）
        val isPrimary = diameterPx >= (48f * density)
        val branchCount = if (isPrimary) 22 else 16
        val branchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val twoPi = (Math.PI * 2.0).toFloat()
        for (i in 0 until branchCount) {
            val angle = (i.toFloat() / branchCount) * twoPi + (rng.nextFloat() - 0.5f) * 0.22f
            val weight = 0.55f + 0.45f * abs(sin((angle - 0.35f).toDouble()).toFloat())
            val len = radius * (0.18f + rng.nextFloat() * 0.26f) * weight
            val sx = cx + cos(angle.toDouble()).toFloat() * (radius + density)
            val sy = cy + sin(angle.toDouble()).toFloat() * (radius + density)
            val inAngle = angle + Math.PI.toFloat() + (rng.nextFloat() - 0.5f) * 0.42f
            val ex = sx + cos(inAngle.toDouble()).toFloat() * len
            val ey = sy + sin(inAngle.toDouble()).toFloat() * len

            val mainAlpha = ((0.24f + rng.nextFloat() * 0.36f) * 255f).roundToInt().coerceIn(0, 255)
            branchPaint.color = Color.argb(mainAlpha, 238, 248, 255)
            branchPaint.strokeWidth = (0.6f + rng.nextFloat() * 0.55f) * density
            canvas.drawLine(sx, sy, ex, ey, branchPaint)

            // 二级分叉冰针
            val twigs = 2 + rng.nextInt(3)
            for (k in 1..twigs) {
                val frac = k.toFloat() / (twigs + 0.6f)
                val mx = sx + (ex - sx) * frac
                val my = sy + (ey - sy) * frac
                val tLen = len * (0.28f + rng.nextFloat() * 0.22f) * (1f - frac * 0.45f)
                for (side in intArrayOf(-1, 1)) {
                    val ta = inAngle + side * (0.52f + rng.nextFloat() * 0.26f)
                    val twigAlpha = ((0.18f + rng.nextFloat() * 0.32f) * 255f).roundToInt().coerceIn(0, 255)
                    branchPaint.color = Color.argb(twigAlpha, 224, 244, 255)
                    branchPaint.strokeWidth = 0.48f * density
                    canvas.drawLine(
                        mx,
                        my,
                        mx + cos(ta.toDouble()).toFloat() * tLen,
                        my + sin(ta.toDouble()).toFloat() * tLen,
                        branchPaint,
                    )
                }
            }
        }

        // 3. 密集细霜粉微粒（越靠外圈越密）
        val dustCount = if (isPrimary) 145 else 90
        val dustPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        for (i in 0 until dustCount) {
            val a = rng.nextFloat() * twoPi
            val radialBias = 1f - rng.nextFloat().toDouble().pow(2.3).toFloat() * 0.54f
            val dist = radius * radialBias
            val dx = cx + cos(a.toDouble()).toFloat() * dist
            val dy = cy + sin(a.toDouble()).toFloat() * dist
            val dr = (0.35f + rng.nextFloat() * 0.78f) * density
            val alphaNorm = (0.22f + rng.nextFloat() * 0.58f) * min(1f, ((radialBias - 0.42f) / 0.55f).coerceAtLeast(0f))
            val alpha = (alphaNorm * 255f).roundToInt().coerceIn(0, 255)
            dustPaint.color = if (rng.nextFloat() > 0.32f) {
                Color.argb(alpha, 255, 255, 255)
            } else {
                Color.argb(alpha, 186, 230, 253)
            }
            canvas.drawCircle(dx, dy, dr, dustPaint)
        }

        canvas.restore()

        // 4. 外圈冷冽冰霜高光描边
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.05f * density
            color = Color.argb(148, 232, 247, 255)
        }
        canvas.drawCircle(cx, cy, (radius - 0.4f * density).coerceAtLeast(1f), rimPaint)

        return Sprite(bitmap = bitmap, dimensionPx = dim, padPx = padPx)
    }

    private class SeededRng(seed: Long) {
        private var state: Long = (seed and 0xFFFFFFFFL).let { if (it == 0L) 1L else it }

        fun nextFloat(): Float {
            state = (state * 1664525L + 1013904223L) and 0xFFFFFFFFL
            return state.toFloat() / 4294967296f
        }

        fun nextInt(bound: Int): Int {
            if (bound <= 1) return 0
            return (nextFloat() * bound).toInt().coerceIn(0, bound - 1)
        }
    }
}
