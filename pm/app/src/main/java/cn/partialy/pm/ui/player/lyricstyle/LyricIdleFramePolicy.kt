package cn.partialy.pm.ui.player.lyricstyle

import cn.partialy.pm.lyric.LyricLine

/**
 * 完整歌词页与封面歌词共用的纯逻辑空闲停帧与边界唤醒策略。
 * 保证无动态动画时彻底停止 Choreographer 空刷，同时防止周期校准饿死边界定时器导致漏切首句。
 */
internal object LyricIdleFramePolicy {

    const val DEFAULT_MAX_WAIT_MS = 400L
    const val DEFAULT_MIN_WAIT_MS = 16L
    const val WAKE_GUARD_MS = 4L
    const val WAKE_REUSE_TOLERANCE_MS = 8L
    const val DEFAULT_SETTLE_TAIL_MS = 750L
    const val EFFECT_SETTLE_TAIL_MS = 800L
    const val EFFECT_LEAD_MS = 16L

    fun shouldRunContinuousFrame(
        isPlaying: Boolean,
        isBrowsing: Boolean,
        hasScrollAnimation: Boolean,
        hasActiveInterlude: Boolean,
        isOutroActive: Boolean,
        styleId: LyricEffectStyleId,
        useWordTiming: Boolean,
        currentLine: LyricLine?,
        lineEndMs: Long,
        positionMs: Long,
    ): Boolean {
        if (isBrowsing || hasScrollAnimation || hasActiveInterlude || isOutroActive) return true
        if (!isPlaying || currentLine == null) return false

        return when (styleId) {
            LyricEffectStyleId.DEFAULT, LyricEffectStyleId.ACCOMPANIST -> {
                if (!useWordTiming || !currentLine.hasWordTiming || currentLine.words.isEmpty()) {
                    false
                } else {
                    val firstStart = currentLine.words.first().startTime
                    val lastEnd = currentLine.words.fold(currentLine.startTime) { acc, w ->
                        maxOf(acc, w.endTime)
                    }
                    positionMs in firstStart..(lastEnd + DEFAULT_SETTLE_TAIL_MS)
                }
            }
            LyricEffectStyleId.NEON -> true
            else -> {
                val start = currentLine.startTime - EFFECT_LEAD_MS
                val end = maxOf(currentLine.endTime, lineEndMs) + EFFECT_SETTLE_TAIL_MS
                positionMs in start..end
            }
        }
    }

    fun findNextWakeBoundaryMs(
        lines: List<LyricLine>,
        interludes: List<KaraokeInterlude>,
        outroStartMs: Long?,
        currentLine: LyricLine?,
        useWordTiming: Boolean,
        nowMs: Long,
    ): Long? {
        var nextMs = Long.MAX_VALUE

        for (i in lines.indices) {
            val start = lines[i].startTime
            if (start > nowMs && start < nextMs) {
                nextMs = start
                break
            }
        }

        if (useWordTiming && currentLine != null && currentLine.hasWordTiming && currentLine.words.isNotEmpty()) {
            val firstWordStart = currentLine.words.first().startTime
            if (firstWordStart > nowMs && firstWordStart < nextMs) {
                nextMs = firstWordStart
            }
        }

        for (interlude in interludes) {
            if (interlude.startMs > nowMs && interlude.startMs < nextMs) nextMs = interlude.startMs
            if (interlude.endMs > nowMs && interlude.endMs < nextMs) nextMs = interlude.endMs
        }

        if (outroStartMs != null && outroStartMs > nowMs && outroStartMs < nextMs) {
            nextMs = outroStartMs
        }

        return if (nextMs == Long.MAX_VALUE) null else nextMs
    }

    fun computeWakeDelayMs(
        nowMs: Long,
        nextBoundaryMs: Long?,
        minWaitMs: Long = DEFAULT_MIN_WAIT_MS,
        maxWaitMs: Long = DEFAULT_MAX_WAIT_MS,
    ): Long {
        if (nextBoundaryMs == null) return maxWaitMs
        val raw = (nextBoundaryMs - nowMs).coerceAtLeast(1L) + WAKE_GUARD_MS
        return raw.coerceIn(minWaitMs, maxWaitMs)
    }

    fun shouldKeepExistingWake(
        nowUptimeMs: Long,
        existingDueUptimeMs: Long,
        nextDueUptimeMs: Long,
        forceReschedule: Boolean,
    ): Boolean {
        if (forceReschedule || existingDueUptimeMs <= nowUptimeMs) return false
        return existingDueUptimeMs <= nextDueUptimeMs + WAKE_REUSE_TOLERANCE_MS
    }
}
