package cn.partialy.pm.localmedia

import cn.partialy.pm.lyric.LyricContent
import cn.partialy.pm.lyric.RawLyric
import cn.partialy.pm.lyric.validMatch
import kotlin.math.max

enum class LocalMediaLyricNeed { NONE, ANY, WORD }

internal object LocalMediaResourcePolicy {
    fun lyricNeed(current: LyricContent, manual: Boolean, automatic: Boolean,
        enabled: Boolean, preferWord: Boolean, refreshAuto: Boolean): LocalMediaLyricNeed {
        if (!enabled || manual) return LocalMediaLyricNeed.NONE
        if (!current.hasLyrics) return LocalMediaLyricNeed.ANY
        if (current.hasWordTiming) return if (automatic && refreshAuto) LocalMediaLyricNeed.WORD else LocalMediaLyricNeed.NONE
        if (preferWord) return LocalMediaLyricNeed.WORD
        return if (automatic && refreshAuto) LocalMediaLyricNeed.ANY else LocalMediaLyricNeed.NONE
    }

    fun validLyric(raw: RawLyric, need: LocalMediaLyricNeed, durationMs: Long?): Boolean {
        if (need == LocalMediaLyricNeed.NONE) return false
        val parsed = validMatch(raw) ?: return false
        if (need == LocalMediaLyricNeed.WORD && !parsed.hasWordTiming) return false
        val lines = parsed.lines.filter { it.lineText.isNotBlank() }
        if (lines.isEmpty() || lines.any { it.startTime < 0 || it.endTime < it.startTime }) return false
        if (durationMs != null && durationMs > 0) {
            val tolerance = max(10_000L, durationMs / 20)
            if (lines.any { it.startTime > durationMs + tolerance }) return false
        }
        return true
    }
}
