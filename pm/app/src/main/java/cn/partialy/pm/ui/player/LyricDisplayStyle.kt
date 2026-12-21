package cn.partialy.pm.ui.player

import android.graphics.Color

enum class LyricSettingsScope {
    CLASSIC,
    APPLE_MUSIC,
}

enum class LyricAlignment(val prefValue: Int) {
    START(0),
    CENTER(1),
    END(2),
    ;

    companion object {
        fun fromPref(v: Int): LyricAlignment =
            values().firstOrNull { it.prefValue == v } ?: CENTER
    }
}

data class LyricDisplayStyle(
    val textSizeSp: Float,
    val normalColorArgb: Int,
    val currentColorArgb: Int,
    val currentLineBold: Boolean,
    val currentLineEnlarged: Boolean,
    val currentLineEnlargedDxSp: Int,
    val wordScaleEnabled: Boolean,
    /** 非当前行不透明度 0–100，作用于常规行颜色的 alpha 通道 */
    val inactiveOpacityPercent: Int,
    val alignment: LyricAlignment,
    val allLinesBold: Boolean = false,
    val inactiveLineBlurEnabled: Boolean = false,
    /** 非当前行模糊强度 1–6 */
    val inactiveLineBlurStrength: Int = 3,
) {
    fun resolvedNormalColor(): Int {
        val c = normalColorArgb
        val a = (255 * inactiveOpacityPercent / 100f).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))
    }

    companion object {
        const val MIN_BLUR_STRENGTH = 1
        const val MAX_BLUR_STRENGTH = 6

        val DEFAULT = LyricDisplayStyle(
            textSizeSp = 16f,
            normalColorArgb = Color.rgb(191, 191, 191),
            currentColorArgb = Color.WHITE,
            currentLineBold = true,
            currentLineEnlarged = true,
            currentLineEnlargedDxSp = 4,
            wordScaleEnabled = false,
            inactiveOpacityPercent = 30,
            alignment = LyricAlignment.CENTER,
            allLinesBold = false,
            inactiveLineBlurEnabled = false,
            inactiveLineBlurStrength = 3,
        )

        val APPLE_MUSIC_DEFAULT = LyricDisplayStyle(
            textSizeSp = 28f,
            normalColorArgb = Color.rgb(215, 215, 215),
            currentColorArgb = Color.WHITE,
            currentLineBold = true,
            currentLineEnlarged = true,
            currentLineEnlargedDxSp = 4,
            wordScaleEnabled = false,
            inactiveOpacityPercent = 38,
            alignment = LyricAlignment.START,
            allLinesBold = true,
            inactiveLineBlurEnabled = true,
            inactiveLineBlurStrength = 3,
        )

        fun defaultFor(scope: LyricSettingsScope): LyricDisplayStyle = when (scope) {
            LyricSettingsScope.CLASSIC -> DEFAULT
            LyricSettingsScope.APPLE_MUSIC -> APPLE_MUSIC_DEFAULT
        }
    }
}
