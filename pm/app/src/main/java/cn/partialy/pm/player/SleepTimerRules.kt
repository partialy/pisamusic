package cn.partialy.pm.player

import kotlin.math.ceil

object SleepTimerRules {
    const val MIN_MINUTES = 1
    const val MAX_MINUTES = 23 * 60 + 59
    const val PRESET_SLOT_COUNT = 4
    const val MAX_PRESET_SLOTS = 8
    val DEFAULT_PRESETS_MINUTES = listOf(5, 15, 30, 60)

    fun clampMinutes(minutes: Int): Int = minutes.coerceIn(MIN_MINUTES, MAX_MINUTES)

    fun toMinutes(hours: Int, minutes: Int): Int {
        val safeHours = hours.coerceIn(0, 23)
        val safeMinutes = minutes.coerceIn(0, 59)
        return clampMinutes(safeHours * 60 + safeMinutes)
    }

    fun splitMinutes(totalMinutes: Int): Pair<Int, Int> {
        val safeTotal = clampMinutes(totalMinutes)
        return safeTotal / 60 to safeTotal % 60
    }

    /**
     * 规范化快捷定时槽位：过滤非法值、去重、从小到大自动排序、最多保留 [MAX_PRESET_SLOTS] 个。
     * 首次未配置时（[fallbackToDefaultsIfEmpty] = true）空列表回退默认 4 档；用户主动清空时允许保留为空。
     */
    fun normalizePresets(
        values: List<Int>,
        fallbackToDefaultsIfEmpty: Boolean = true,
    ): List<Int> {
        val valid = values
            .asSequence()
            .filter { it in MIN_MINUTES..MAX_MINUTES }
            .distinct()
            .sorted()
            .take(MAX_PRESET_SLOTS)
            .toList()
        return if (valid.isEmpty() && fallbackToDefaultsIfEmpty) {
            DEFAULT_PRESETS_MINUTES
        } else {
            valid
        }
    }

    fun addPreset(current: List<Int>, minutes: Int): List<Int>? {
        if (minutes !in MIN_MINUTES..MAX_MINUTES) return null
        val normalized = normalizePresets(current, fallbackToDefaultsIfEmpty = false)
        if (minutes in normalized || normalized.size >= MAX_PRESET_SLOTS) return normalized
        return (normalized + minutes).sorted()
    }

    fun removePreset(current: List<Int>, minutes: Int): List<Int> =
        normalizePresets(current.filterNot { it == minutes }, fallbackToDefaultsIfEmpty = false)

    fun remainingSeconds(targetEpochMs: Long, nowEpochMs: Long): Long {
        val remainingMs = targetEpochMs - nowEpochMs
        if (remainingMs <= 0L) return 0L
        return ceil(remainingMs / 1000.0).toLong()
    }

    fun formatRemaining(remainingSeconds: Long): String {
        val safeSeconds = remainingSeconds.coerceAtLeast(0L)
        val hours = safeSeconds / 3600
        val minutes = (safeSeconds % 3600) / 60
        val seconds = safeSeconds % 60
        return if (hours > 0) {
            "%02d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%02d:%02d".format(minutes, seconds)
        }
    }
}
