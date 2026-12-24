package cn.partialy.pm.recognition

import android.content.Context

enum class RecognitionFloatingMode(val id: String) {
    OFF("off"),
    EXTERNAL_ONLY("external"),
    ALL("all"),
    ;

    companion object {
        fun fromId(raw: String?): RecognitionFloatingMode =
            entries.firstOrNull { it.id == raw } ?: OFF
    }
}

internal object SongRecognitionFloatingPrefs {
    private const val PREFS_NAME = "pm_song_recognition_floating"
    private const val KEY_MODE = "mode"
    private const val KEY_SIDE_LEFT = "side_left"
    private const val KEY_POS_Y_FRACTION = "pos_y_fraction"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun readMode(context: Context): RecognitionFloatingMode =
        RecognitionFloatingMode.fromId(prefs(context).getString(KEY_MODE, RecognitionFloatingMode.OFF.id))

    fun writeMode(context: Context, mode: RecognitionFloatingMode) {
        prefs(context).edit().putString(KEY_MODE, mode.id).apply()
    }

    fun readSideLeft(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SIDE_LEFT, false)

    fun writeSideLeft(context: Context, sideLeft: Boolean) {
        prefs(context).edit().putBoolean(KEY_SIDE_LEFT, sideLeft).apply()
    }

    fun readPosYFraction(context: Context): Float =
        prefs(context).getFloat(KEY_POS_Y_FRACTION, 0.45f).coerceIn(0.10f, 0.85f)

    fun writePosYFraction(context: Context, fraction: Float) {
        prefs(context).edit().putFloat(KEY_POS_Y_FRACTION, fraction.coerceIn(0.10f, 0.85f)).apply()
    }
}
