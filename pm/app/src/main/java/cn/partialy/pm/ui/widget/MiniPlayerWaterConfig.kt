package cn.partialy.pm.ui.widget

import androidx.annotation.ColorInt
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 迷你播放器底盘模式：
 * - [FOLLOW_BOTTOM_NAV]：跟随底部导航栏效果（磨砂 / 液态玻璃 / 经典实底）
 * - [WATER]：气泡水 + 清透微模糊磨砂底层
 * - [CLASSIC]：经典简约实底
 */
enum class MiniPlayerBackdropMode(val key: String) {
    FOLLOW_BOTTOM_NAV("follow_bottom_nav"),
    WATER("water"),
    CLASSIC("classic"),
    ;

    val isWaterEnabled: Boolean
        get() = this == WATER

    val isFollowBottomNav: Boolean
        get() = this == FOLLOW_BOTTOM_NAV

    companion object {
        fun fromKey(key: String?): MiniPlayerBackdropMode? = when (key) {
            "follow_bottom_nav", "glass", "liquid_glass" -> FOLLOW_BOTTOM_NAV
            "water", "water_glass", "water_solid" -> WATER
            "classic" -> CLASSIC
            else -> null
        }
    }
}

/**
 * 气泡水底盘色调与交互按钮联动配色模式。
 */
enum class MiniPlayerWaterTintMode(val key: String) {
    ICE_BLUE("ice_blue"),
    MINT_SODA("mint_soda"),
    PEACH_FIZZ("peach_fizz"),
    FOLLOW_COVER("follow_cover"),
    CUSTOM("custom"),
    ;

    companion object {
        fun fromKey(key: String?): MiniPlayerWaterTintMode? =
            values().firstOrNull { it.key == key }
    }
}

/**
 * 封面位置定时自动扩散水波的频率。
 */
enum class MiniPlayerAutoRippleFrequency(val key: String, val intervalMs: Long) {
    FAST("fast", 3_000L),
    RECOMMENDED("recommended", 5_000L),
    SLOW("slow", 8_000L),
    OFF("off", 0L),
    ;

    companion object {
        fun fromKey(key: String?): MiniPlayerAutoRippleFrequency? =
            values().firstOrNull { it.key == key }
    }
}

/**
 * 迷你播放器外观配置（含底盘模式、气泡水色调、自定义双色、6 项物理参数与目标帧率）。
 */
data class MiniPlayerAppearanceConfig(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val backdropMode: MiniPlayerBackdropMode = MiniPlayerBackdropMode.FOLLOW_BOTTOM_NAV,
    val tintMode: MiniPlayerWaterTintMode = MiniPlayerWaterTintMode.ICE_BLUE,
    @ColorInt val customPrimaryColor: Int = DEFAULT_CUSTOM_PRIMARY_COLOR,
    @ColorInt val customAccentColor: Int? = null,
    val bubbleCount: Int = DEFAULT_BUBBLE_COUNT,
    val riseSpeedX100: Int = DEFAULT_RISE_SPEED_X100,
    val bubbleAlphaX100: Int = DEFAULT_BUBBLE_ALPHA_X100,
    val rippleDurationMs: Int = DEFAULT_RIPPLE_DURATION_MS,
    val rippleAlphaX100: Int = DEFAULT_RIPPLE_ALPHA_X100,
    val pushStrengthX100: Int = DEFAULT_PUSH_STRENGTH_X100,
    val targetFps: Int = DEFAULT_TARGET_FPS,
    val autoRippleFrequency: MiniPlayerAutoRippleFrequency = MiniPlayerAutoRippleFrequency.RECOMMENDED,
) {
    fun normalized(): MiniPlayerAppearanceConfig = copy(
        schemaVersion = CURRENT_SCHEMA_VERSION,
        customPrimaryColor = (0xFF shl 24) or (customPrimaryColor and 0x00FFFFFF),
        customAccentColor = customAccentColor?.let { (0xFF shl 24) or (it and 0x00FFFFFF) },
        bubbleCount = bubbleCount.coerceIn(BUBBLE_COUNT_RANGE.first, BUBBLE_COUNT_RANGE.last),
        riseSpeedX100 = riseSpeedX100.coerceIn(RISE_SPEED_RANGE.first, RISE_SPEED_RANGE.last),
        bubbleAlphaX100 = bubbleAlphaX100.coerceIn(BUBBLE_ALPHA_RANGE.first, BUBBLE_ALPHA_RANGE.last),
        rippleDurationMs = rippleDurationMs.coerceIn(RIPPLE_DURATION_RANGE.first, RIPPLE_DURATION_RANGE.last),
        rippleAlphaX100 = rippleAlphaX100.coerceIn(RIPPLE_ALPHA_RANGE.first, RIPPLE_ALPHA_RANGE.last),
        pushStrengthX100 = pushStrengthX100.coerceIn(PUSH_STRENGTH_RANGE.first, PUSH_STRENGTH_RANGE.last),
        targetFps = if (targetFps in SUPPORTED_FPS) targetFps else DEFAULT_TARGET_FPS,
    )

    fun resetWaterParamsKeepingModeAndTint(): MiniPlayerAppearanceConfig = copy(
        customPrimaryColor = DEFAULT_CUSTOM_PRIMARY_COLOR,
        customAccentColor = null,
        bubbleCount = DEFAULT_BUBBLE_COUNT,
        riseSpeedX100 = DEFAULT_RISE_SPEED_X100,
        bubbleAlphaX100 = DEFAULT_BUBBLE_ALPHA_X100,
        rippleDurationMs = DEFAULT_RIPPLE_DURATION_MS,
        rippleAlphaX100 = DEFAULT_RIPPLE_ALPHA_X100,
        pushStrengthX100 = DEFAULT_PUSH_STRENGTH_X100,
        targetFps = DEFAULT_TARGET_FPS,
        autoRippleFrequency = MiniPlayerAutoRippleFrequency.RECOMMENDED,
    )

    fun toJsonString(): String {
        val safe = normalized()
        return JsonObject().apply {
            addProperty("schemaVersion", safe.schemaVersion)
            addProperty("backdropMode", safe.backdropMode.key)
            addProperty("tintMode", safe.tintMode.key)
            addProperty("customPrimaryColor", safe.customPrimaryColor)
            if (safe.customAccentColor != null) {
                addProperty("customAccentColor", safe.customAccentColor)
            }
            addProperty("bubbleCount", safe.bubbleCount)
            addProperty("riseSpeedX100", safe.riseSpeedX100)
            addProperty("bubbleAlphaX100", safe.bubbleAlphaX100)
            addProperty("rippleDurationMs", safe.rippleDurationMs)
            addProperty("rippleAlphaX100", safe.rippleAlphaX100)
            addProperty("pushStrengthX100", safe.pushStrengthX100)
            addProperty("targetFps", safe.targetFps)
            addProperty("autoRippleFrequency", safe.autoRippleFrequency.key)
        }.toString()
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val DEFAULT_CUSTOM_PRIMARY_COLOR = 0xFF0077FF.toInt()
        const val DEFAULT_BUBBLE_COUNT = 14
        const val DEFAULT_RISE_SPEED_X100 = 100
        const val DEFAULT_BUBBLE_ALPHA_X100 = 100
        const val DEFAULT_RIPPLE_DURATION_MS = 2100
        const val DEFAULT_RIPPLE_ALPHA_X100 = 100
        const val DEFAULT_PUSH_STRENGTH_X100 = 100
        const val DEFAULT_TARGET_FPS = 30

        val BUBBLE_COUNT_RANGE = 6..28
        val RISE_SPEED_RANGE = 40..200
        val BUBBLE_ALPHA_RANGE = 40..160
        val RIPPLE_DURATION_RANGE = 1000..3400
        val RIPPLE_ALPHA_RANGE = 40..160
        val PUSH_STRENGTH_RANGE = 0..220
        val SUPPORTED_FPS = listOf(30, 60, 90, 120, 0)

        /**
         * 配置解析与旧配置迁移：
         * - 新 JSON 存在且合法：按新配置解析并夹紧，兼容旧 `"glass"/"liquid_glass"` -> FOLLOW_BOTTOM_NAV，
         *   `"water_glass"/"water_solid"` -> WATER，`"classic"` -> CLASSIC；
         * - 新 JSON 缺失且存在旧开关：true -> FOLLOW_BOTTOM_NAV，false -> CLASSIC；
         * - 两者皆无（全新安装或从未调整过旧开关）：默认 FOLLOW_BOTTOM_NAV。
         */
        fun fromJsonOrMigrate(
            rawJson: String?,
            hasLegacyGlassKey: Boolean,
            legacyGlassEnabled: Boolean,
        ): MiniPlayerAppearanceConfig {
            if (!rawJson.isNullOrBlank()) {
                val parsed = runCatching {
                    val elem = JsonParser.parseString(rawJson)
                    if (!elem.isJsonObject) return@runCatching null
                    val json = elem.asJsonObject
                    fun optInt(key: String, fallback: Int): Int =
                        json.get(key)?.takeIf { it.isJsonPrimitive }?.asInt ?: fallback
                    fun optStr(key: String): String? =
                        json.get(key)?.takeIf { it.isJsonPrimitive }?.asString

                    val mode = MiniPlayerBackdropMode.fromKey(optStr("backdropMode"))
                        ?: MiniPlayerBackdropMode.FOLLOW_BOTTOM_NAV
                    val tint = MiniPlayerWaterTintMode.fromKey(optStr("tintMode"))
                        ?: MiniPlayerWaterTintMode.ICE_BLUE
                    val primary = optInt("customPrimaryColor", DEFAULT_CUSTOM_PRIMARY_COLOR)
                    val accent = json.get("customAccentColor")?.takeIf { it.isJsonPrimitive }?.asInt
                    val autoRipple = MiniPlayerAutoRippleFrequency.fromKey(optStr("autoRippleFrequency"))
                        ?: MiniPlayerAutoRippleFrequency.RECOMMENDED

                    MiniPlayerAppearanceConfig(
                        schemaVersion = optInt("schemaVersion", CURRENT_SCHEMA_VERSION),
                        backdropMode = mode,
                        tintMode = tint,
                        customPrimaryColor = primary,
                        customAccentColor = accent,
                        bubbleCount = optInt("bubbleCount", DEFAULT_BUBBLE_COUNT),
                        riseSpeedX100 = optInt("riseSpeedX100", DEFAULT_RISE_SPEED_X100),
                        bubbleAlphaX100 = optInt("bubbleAlphaX100", DEFAULT_BUBBLE_ALPHA_X100),
                        rippleDurationMs = optInt("rippleDurationMs", DEFAULT_RIPPLE_DURATION_MS),
                        rippleAlphaX100 = optInt("rippleAlphaX100", DEFAULT_RIPPLE_ALPHA_X100),
                        pushStrengthX100 = optInt("pushStrengthX100", DEFAULT_PUSH_STRENGTH_X100),
                        targetFps = optInt("targetFps", DEFAULT_TARGET_FPS),
                        autoRippleFrequency = autoRipple,
                    ).normalized()
                }.getOrNull()
                if (parsed != null) return parsed
            }
            if (hasLegacyGlassKey) {
                return MiniPlayerAppearanceConfig(
                    backdropMode = if (legacyGlassEnabled) {
                        MiniPlayerBackdropMode.FOLLOW_BOTTOM_NAV
                    } else {
                        MiniPlayerBackdropMode.CLASSIC
                    },
                )
            }
            return MiniPlayerAppearanceConfig()
        }
    }
}

/**
 * 气泡水底盘与进度环/播放按钮/队列按钮的统一联动色板。
 */
data class MiniPlayerAccentPalette(
    @ColorInt val primary: Int,
    @ColorInt val light: Int,
    @ColorInt val glow: Int,
    @ColorInt val buttonPrimary: Int,
    @ColorInt val ringHead: Int,
)

object MiniPlayerWaterPalette {
    val ICE_BLUE = MiniPlayerAccentPalette(
        primary = 0xFF0077FF.toInt(),
        light = 0xFF38BDF8.toInt(),
        glow = 0xFFCCF2FF.toInt(),
        buttonPrimary = 0xFF0077FF.toInt(),
        ringHead = 0xFFE0FCFF.toInt(),
    )

    val MINT_SODA = MiniPlayerAccentPalette(
        primary = 0xFF0D9488.toInt(),
        light = 0xFF2DD4BF.toInt(),
        glow = 0xFFCCFBF1.toInt(),
        buttonPrimary = 0xFF0D9488.toInt(),
        ringHead = 0xFFE6FFFA.toInt(),
    )

    val PEACH_FIZZ = MiniPlayerAccentPalette(
        primary = 0xFFEC4899.toInt(),
        light = 0xFFFB7185.toInt(),
        glow = 0xFFFFE4E6.toInt(),
        buttonPrimary = 0xFFEC4899.toInt(),
        ringHead = 0xFFFFF1F5.toInt(),
    )

    val DEFAULT_BRAND = ICE_BLUE

    fun resolveStatic(config: MiniPlayerAppearanceConfig): MiniPlayerAccentPalette = when (config.tintMode) {
        MiniPlayerWaterTintMode.ICE_BLUE -> ICE_BLUE
        MiniPlayerWaterTintMode.MINT_SODA -> MINT_SODA
        MiniPlayerWaterTintMode.PEACH_FIZZ -> PEACH_FIZZ
        MiniPlayerWaterTintMode.FOLLOW_COVER -> ICE_BLUE
        MiniPlayerWaterTintMode.CUSTOM -> deriveFromPrimary(config.customPrimaryColor, config.customAccentColor)
    }

    fun deriveFromPrimary(
        @ColorInt primaryRgb: Int,
        @ColorInt explicitAccentRgb: Int? = null,
    ): MiniPlayerAccentPalette {
        val opaquePrimary = (0xFF shl 24) or (primaryRgb and 0x00FFFFFF)
        val hsl = FloatArray(3)
        rgbToHsl(opaquePrimary, hsl)

        val light = if (explicitAccentRgb != null) {
            (0xFF shl 24) or (explicitAccentRgb and 0x00FFFFFF)
        } else {
            hslToRgb(
                hue = hsl[0],
                sat = hsl[1].coerceIn(0.45f, 0.92f),
                lightness = (hsl[2] + 0.16f).coerceIn(0.54f, 0.78f),
            )
        }

        val glow = hslToRgb(
            hue = hsl[0],
            sat = (hsl[1] * 0.85f).coerceIn(0.25f, 0.85f),
            lightness = 0.90f,
        )
        val ringHead = blendRgb(light, 0xFFFFFFFF.toInt(), 0.72f)
        val buttonPrimary = ensurePlayButtonContrast(opaquePrimary)

        return MiniPlayerAccentPalette(
            primary = opaquePrimary,
            light = light,
            glow = glow,
            buttonPrimary = buttonPrimary,
            ringHead = ringHead,
        )
    }

    /**
     * 保证播放按钮底色与白色播放/暂停图标拥有足够对比度（防止高亮黄/浅白底导致图标隐身）。
     */
    @ColorInt
    fun ensurePlayButtonContrast(@ColorInt color: Int): Int {
        val opaque = (0xFF shl 24) or (color and 0x00FFFFFF)
        val hsl = FloatArray(3)
        rgbToHsl(opaque, hsl)
        if (hsl[2] > 0.56f) {
            return hslToRgb(
                hue = hsl[0],
                sat = hsl[1].coerceAtLeast(0.55f),
                lightness = 0.50f,
            )
        }
        return opaque
    }

    fun lerp(from: MiniPlayerAccentPalette, to: MiniPlayerAccentPalette, fraction: Float): MiniPlayerAccentPalette {
        val t = fraction.coerceIn(0f, 1f)
        if (t <= 0.001f) return from
        if (t >= 0.999f) return to
        return MiniPlayerAccentPalette(
            primary = blendRgb(from.primary, to.primary, t),
            light = blendRgb(from.light, to.light, t),
            glow = blendRgb(from.glow, to.glow, t),
            buttonPrimary = blendRgb(from.buttonPrimary, to.buttonPrimary, t),
            ringHead = blendRgb(from.ringHead, to.ringHead, t),
        )
    }

    private fun blendRgb(@ColorInt from: Int, @ColorInt to: Int, t: Float): Int {
        val inv = 1f - t
        val a = (((from ushr 24) and 0xFF) * inv + ((to ushr 24) and 0xFF) * t).roundToInt().coerceIn(0, 255)
        val r = (((from ushr 16) and 0xFF) * inv + ((to ushr 16) and 0xFF) * t).roundToInt().coerceIn(0, 255)
        val g = (((from ushr 8) and 0xFF) * inv + ((to ushr 8) and 0xFF) * t).roundToInt().coerceIn(0, 255)
        val b = ((from and 0xFF) * inv + (to and 0xFF) * t).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun rgbToHsl(@ColorInt rgb: Int, outHsl: FloatArray) {
        val r = ((rgb ushr 16) and 0xFF) / 255f
        val g = ((rgb ushr 8) and 0xFF) / 255f
        val b = (rgb and 0xFF) / 255f
        val max = max(r, max(g, b))
        val min = min(r, min(g, b))
        val d = max - min
        val l = (max + min) * 0.5f
        val s: Float
        var h: Float
        if (d == 0f) {
            h = 0f
            s = 0f
        } else {
            s = if (l > 0.5f) d / (2f - max - min) else d / (max + min)
            h = when (max) {
                r -> ((g - b) / d + (if (g < b) 6f else 0f))
                g -> ((b - r) / d + 2f)
                else -> ((r - g) / d + 4f)
            }
            h *= 60f
        }
        outHsl[0] = h
        outHsl[1] = s
        outHsl[2] = l
    }

    @ColorInt
    private fun hslToRgb(hue: Float, sat: Float, lightness: Float): Int {
        val h = ((hue % 360f) + 360f) % 360f
        val c = (1f - abs(2f * lightness - 1f)) * sat
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = lightness - c * 0.5f
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
