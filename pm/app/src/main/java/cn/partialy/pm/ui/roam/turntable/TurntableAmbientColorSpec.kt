package cn.partialy.pm.ui.roam.turntable

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 氛围灯唱盘马卡龙霓虹配色：白光夹杂封面柔和色相，避免过深或刺眼七彩。
 */
internal data class TurntableAmbientPalette(
    val rimCoreColor: Int,
    val haloSpillColor: Int,
    val vinylInnerGlowColor: Int,
    val vinylOuterMacaronColor: Int,
    val vinylAnalogousTintColor: Int,
)

/**
 * 纯 Kotlin 实现 HSL / RGB 换算，确保 Android 端与纯 JVM 单元测试均行为一致且无 Stub 异常。
 */
internal object TurntableAmbientColorSpec {

    private const val COLOR_WHITE = 0xFFFFFFFF.toInt()

    fun resolve(coverAccent: Int, hasRecord: Boolean): TurntableAmbientPalette {
        if (!hasRecord) {
            // 图 3 空盘：暖白核心 + 极淡粉白/奶桃马卡龙柔光晕
            val emptyMacaron = hslToArgb(h = 12f, s = 0.36f, l = 0.84f)
            return TurntableAmbientPalette(
                rimCoreColor = blendArgb(COLOR_WHITE, emptyMacaron, 0.20f),
                haloSpillColor = blendArgb(COLOR_WHITE, emptyMacaron, 0.56f),
                vinylInnerGlowColor = blendArgb(COLOR_WHITE, emptyMacaron, 0.22f),
                vinylOuterMacaronColor = emptyMacaron,
                vinylAnalogousTintColor = hslToArgb(h = 34f, s = 0.34f, l = 0.86f),
            )
        }

        val hsl = rgbToHsl(coverAccent)
        val rawH = hsl[0]
        val rawS = hsl[1]
        val rawL = hsl[2]

        val (h, mainS, mainL, outerS, outerL) = if (rawS < 0.08f || (rawL < 0.18f && rawS < 0.22f)) {
            // 灰白/深炭黑封面：柔和冰蓝珍珠马卡龙，绝不发黑也不刺眼
            MacaronSeeds(h = 205f, mainS = 0.28f, mainL = 0.72f, outerS = 0.34f, outerL = 0.54f)
        } else {
            MacaronSeeds(
                h = rawH,
                mainS = rawS.coerceIn(0.40f, 0.64f),
                mainL = (0.64f + rawL * 0.08f).coerceIn(0.64f, 0.74f),
                outerS = rawS.coerceIn(0.44f, 0.68f),
                outerL = (0.44f + rawL * 0.08f).coerceIn(0.44f, 0.54f),
            )
        }

        val macaronMain = hslToArgb(h, mainS, mainL)
        return TurntableAmbientPalette(
            rimCoreColor = blendArgb(COLOR_WHITE, macaronMain, 0.28f),
            haloSpillColor = blendArgb(COLOR_WHITE, macaronMain, 0.56f),
            vinylInnerGlowColor = blendArgb(COLOR_WHITE, macaronMain, 0.42f),
            vinylOuterMacaronColor = hslToArgb(h, outerS, outerL),
            vinylAnalogousTintColor = hslToArgb((h + 26f) % 360f, 0.38f, 0.68f),
        )
    }

    internal fun rgbToHsl(color: Int): FloatArray {
        val r = ((color ushr 16) and 0xFF) / 255f
        val g = ((color ushr 8) and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val delta = maxC - minC
        val l = (maxC + minC) * 0.5f

        val h: Float
        val s: Float
        if (delta < 1e-5f) {
            h = 0f
            s = 0f
        } else {
            s = if (l < 0.5f) delta / (maxC + minC) else delta / (2f - maxC - minC)
            h = when (maxC) {
                r -> ((g - b) / delta + (if (g < b) 6f else 0f)) * 60f
                g -> ((b - r) / delta + 2f) * 60f
                else -> ((r - g) / delta + 4f) * 60f
            }
        }
        return floatArrayOf((h % 360f + 360f) % 360f, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
    }

    internal fun hslToArgb(h: Float, s: Float, l: Float, alpha: Int = 255): Int {
        val hue = (h % 360f + 360f) % 360f
        val sat = s.coerceIn(0f, 1f)
        val lig = l.coerceIn(0f, 1f)
        val c = (1f - abs(2f * lig - 1f)) * sat
        val x = c * (1f - abs((hue / 60f) % 2f - 1f))
        val m = lig - c * 0.5f
        val (r1, g1, b1) = when {
            hue < 60f -> Triple(c, x, 0f)
            hue < 120f -> Triple(x, c, 0f)
            hue < 180f -> Triple(0f, c, x)
            hue < 240f -> Triple(0f, x, c)
            hue < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return (alpha.coerceIn(0, 255) shl 24) or (r shl 16) or (g shl 8) or b
    }

    internal fun blendArgb(from: Int, to: Int, ratio: Float): Int {
        val p = ratio.coerceIn(0f, 1f)
        val inv = 1f - p
        val a = (((from ushr 24) and 0xFF) * inv + ((to ushr 24) and 0xFF) * p).roundToInt().coerceIn(0, 255)
        val r = (((from ushr 16) and 0xFF) * inv + ((to ushr 16) and 0xFF) * p).roundToInt().coerceIn(0, 255)
        val g = (((from ushr 8) and 0xFF) * inv + ((to ushr 8) and 0xFF) * p).roundToInt().coerceIn(0, 255)
        val b = ((from and 0xFF) * inv + (to and 0xFF) * p).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    internal fun withAlpha(color: Int, alpha: Int): Int =
        (alpha.coerceIn(0, 255) shl 24) or (color and 0x00FFFFFF)

    private data class MacaronSeeds(
        val h: Float,
        val mainS: Float,
        val mainL: Float,
        val outerS: Float,
        val outerL: Float,
    )
}
