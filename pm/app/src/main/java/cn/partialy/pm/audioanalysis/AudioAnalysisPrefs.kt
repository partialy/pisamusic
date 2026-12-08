package cn.partialy.pm.audioanalysis

import android.content.Context
import cn.partialy.pm.audioanalysis.model.AudioAnalysisQuality

/** Persist only user-selected analysis settings, never audio or derived features. */
internal class AudioAnalysisPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("pm_audio_analysis", Context.MODE_PRIVATE)
    fun quality(): AudioAnalysisQuality = AudioAnalysisQuality.entries.firstOrNull {
        it.name == prefs.getString("quality", null)
    } ?: AudioAnalysisQuality.BALANCED
    fun offsetMs(): Int = prefs.getInt("sync_offset_ms", 0).coerceIn(-500, 500)
    fun saveQuality(value: AudioAnalysisQuality) { prefs.edit().putString("quality", value.name).apply() }
    fun saveOffset(value: Int) { prefs.edit().putInt("sync_offset_ms", value).apply() }
}
