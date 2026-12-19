package cn.partialy.pm.player

/**
 * 曲尾预热下一曲的纯决策规则。
 *
 * 在当前歌曲接近播完前提前解析下一首需要延迟取链/换源的曲目，
 * 避免自然切歌时临时调用 `player.pause()` 导致后台释放音频焦点或切歌停顿。
 */
internal object NextTrackPrewarmPolicy {
    const val PREWARM_REMAINING_THRESHOLD_MS = 15_000L
    const val MIN_TRACK_DURATION_MS = 5_000L
    const val CLOUD_PREWARM_FRESHNESS_MS = 30_000L

    fun shouldTriggerPrewarm(
        isPlaying: Boolean,
        playWhenReady: Boolean,
        listenTogetherActive: Boolean,
        positionMs: Long,
        durationMs: Long,
    ): Boolean {
        if (!isPlaying || !playWhenReady || listenTogetherActive) return false
        if (durationMs < MIN_TRACK_DURATION_MS || positionMs < 0L) return false
        val remainingMs = durationMs - positionMs
        return remainingMs in 1L..PREWARM_REMAINING_THRESHOLD_MS
    }

    /**
     * 优先预热插播队首歌曲（不提前出队）；无插播时按播放器下一曲索引预热。
     * 单曲循环且无插播时不预热其他歌曲。
     */
    fun selectPrewarmTargetIndex(
        currentIndex: Int,
        repeatModeOne: Boolean,
        playNextHeadKey: String?,
        nextTimelineIndex: Int,
        size: Int,
        keyAt: (Int) -> String?,
    ): Int? {
        if (size <= 0 || currentIndex !in 0 until size) return null
        if (playNextHeadKey != null) {
            val playNextIndex = (0 until size).firstOrNull { keyAt(it) == playNextHeadKey }
            return playNextIndex?.takeIf { it != currentIndex }
        }
        if (repeatModeOne) return null
        return nextTimelineIndex.takeIf { it in 0 until size && it != currentIndex }
    }
}
