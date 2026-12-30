package cn.partialy.pm.ui.widget

import android.graphics.Color
import android.graphics.Paint
import kotlin.math.roundToInt

/**
 * 底部悬浮岛、左侧导航栏与 Mini 播放器共用的外镂空双层柔光阴影参数。
 * 保证全站悬浮胶囊在昼夜模式下的阴影深浅、扩散半径和垂直偏移完全一致。
 */
internal object PmCapsuleOuterShadow {
    const val AMBIENT_COLOR_LIGHT = 0x1A0F172A
    const val CONTACT_COLOR_LIGHT = 0x100F172A
    const val AMBIENT_COLOR_NIGHT = 0x6B000000
    const val CONTACT_COLOR_NIGHT = 0x45000000

    const val AMBIENT_RADIUS_DP = 10f
    const val AMBIENT_DY_DP = 3.5f
    const val CONTACT_RADIUS_DP = 3.2f
    const val CONTACT_DY_DP = 1.2f

    fun configurePaints(
        ambientPaint: Paint,
        contactPaint: Paint,
        density: Float,
        isNight: Boolean,
        alphaScale: Float = 1f,
    ) {
        val safeScale = alphaScale.coerceIn(0f, 1f)
        val ambientBase = if (isNight) AMBIENT_COLOR_NIGHT else AMBIENT_COLOR_LIGHT
        val contactBase = if (isNight) CONTACT_COLOR_NIGHT else CONTACT_COLOR_LIGHT
        ambientPaint.setShadowLayer(
            AMBIENT_RADIUS_DP * density,
            0f,
            AMBIENT_DY_DP * density,
            scaleColorAlpha(ambientBase, safeScale),
        )
        contactPaint.setShadowLayer(
            CONTACT_RADIUS_DP * density,
            0f,
            CONTACT_DY_DP * density,
            scaleColorAlpha(contactBase, safeScale),
        )
    }

    private fun scaleColorAlpha(color: Int, scale: Float): Int {
        if (scale >= 0.999f) return color
        val scaledAlpha = (Color.alpha(color) * scale).roundToInt().coerceIn(0, 255)
        return Color.argb(scaledAlpha, Color.red(color), Color.green(color), Color.blue(color))
    }
}
