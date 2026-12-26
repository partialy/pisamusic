package cn.partialy.pm.statusbarlyric

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import cn.partialy.pm.lyric.SecondaryLyricMode

data class StatusBarLyricConfig(
    val enabled: Boolean,
    val xPercent: Int,
    val yDp: Int,
    val widthPercent: Int,
    val fontSizeLevel: Int,
    val sungColorArgb: Int,
    val unsungColorArgb: Int,
    val lineTransitionEnabled: Boolean = true,
    val secondaryMode: SecondaryLyricMode = SecondaryLyricMode.OFF,
)

object StatusBarLyricPrefs {
    const val PREFS_NAME = "status_bar_lyric"

    private const val KEY_ENABLED = "enabled"
    private const val KEY_X_PERCENT = "x_percent"
    private const val KEY_Y_DP = "y_dp"
    private const val KEY_WIDTH_PERCENT = "width_percent"
    private const val KEY_FONT_SIZE_LEVEL = "font_size_level"
    private const val KEY_SUNG_COLOR = "sung_color"
    private const val KEY_UNSUNG_COLOR = "unsung_color"
    private const val KEY_LINE_TRANSITION = "line_transition_enabled"
    private const val KEY_SECONDARY_MODE = "secondary_mode"

    val DEFAULT = StatusBarLyricConfig(
        enabled = false,
        xPercent = 50,
        yDp = 22,
        widthPercent = 72,
        fontSizeLevel = 1,
        sungColorArgb = Color.parseColor("#FFFF5BA8").toInt(),
        unsungColorArgb = Color.parseColor("#FFFFFFFF").toInt(),
        secondaryMode = SecondaryLyricMode.OFF,
    )

    fun parseSecondaryMode(raw: String?): SecondaryLyricMode = when (raw) {
        SecondaryLyricMode.TRANSLATION.prefValue -> SecondaryLyricMode.TRANSLATION
        SecondaryLyricMode.ROMANIZATION.prefValue -> SecondaryLyricMode.ROMANIZATION
        else -> SecondaryLyricMode.OFF
    }

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun read(context: Context): StatusBarLyricConfig {
        val p = prefs(context)
        return StatusBarLyricConfig(
            enabled = p.getBoolean(KEY_ENABLED, DEFAULT.enabled),
            xPercent = p.getInt(KEY_X_PERCENT, DEFAULT.xPercent).coerceIn(0, 100),
            yDp = p.getInt(KEY_Y_DP, DEFAULT.yDp).coerceIn(0, 160),
            widthPercent = p.getInt(KEY_WIDTH_PERCENT, DEFAULT.widthPercent).coerceIn(30, 100),
            fontSizeLevel = p.getInt(KEY_FONT_SIZE_LEVEL, DEFAULT.fontSizeLevel).coerceIn(0, 4),
            sungColorArgb = p.getInt(KEY_SUNG_COLOR, DEFAULT.sungColorArgb),
            unsungColorArgb = p.getInt(KEY_UNSUNG_COLOR, DEFAULT.unsungColorArgb),
            lineTransitionEnabled = p.getBoolean(KEY_LINE_TRANSITION, true),
            secondaryMode = parseSecondaryMode(p.getString(KEY_SECONDARY_MODE, null)),
        )
    }

    fun write(context: Context, config: StatusBarLyricConfig) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, config.enabled)
            .putInt(KEY_X_PERCENT, config.xPercent.coerceIn(0, 100))
            .putInt(KEY_Y_DP, config.yDp.coerceIn(0, 160))
            .putInt(KEY_WIDTH_PERCENT, config.widthPercent.coerceIn(30, 100))
            .putInt(KEY_FONT_SIZE_LEVEL, config.fontSizeLevel.coerceIn(0, 4))
            .putInt(KEY_SUNG_COLOR, config.sungColorArgb)
            .putInt(KEY_UNSUNG_COLOR, config.unsungColorArgb)
            .putBoolean(KEY_LINE_TRANSITION, config.lineTransitionEnabled)
            .putString(KEY_SECONDARY_MODE, config.secondaryMode.prefValue)
            .apply()
    }

    fun reset(context: Context) {
        write(context, DEFAULT.copy(enabled = read(context).enabled))
    }

    fun isEnabled(context: Context): Boolean = read(context).enabled

    fun fontSizeSp(level: Int): Float = when (level.coerceIn(0, 4)) {
        0 -> 11f
        1 -> 13f
        2 -> 15f
        3 -> 17f
        else -> 19f
    }
}
