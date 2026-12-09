package cn.partialy.pm.statusbarlyric

import cn.partialy.pm.ui.player.lyricstyle.LyricEffectConfig
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectStyleId

/** 以实际渲染变化范围而非 isPlaying 决定连续帧。 */
internal object StatusBarFrameDemand {
    fun endMs(config: LyricEffectConfig, start: Long, end: Long, wordMode: Boolean,
        glyphCount: Int, lastGlyphStart: Long, lastGlyphEnd: Long,
        overflow: Boolean, animate: Boolean): Long {
        val style = config.styleId
        if (!animate) return if (wordMode) lastGlyphEnd else end
        if (wordMode) {
            return when (style) {
                LyricEffectStyleId.DEFAULT -> maxOf(lastGlyphEnd, lastGlyphStart + 700L)
                LyricEffectStyleId.TYPEWRITER -> lastGlyphEnd + 280L
                LyricEffectStyleId.SPOTLIGHT -> maxOf(lastGlyphEnd + 180L, start + 340L)
                LyricEffectStyleId.NEON -> if (config.neon.flowSpeed > 0f) maxOf(lastGlyphEnd, end) else lastGlyphEnd
                LyricEffectStyleId.OCEAN -> if (config.ocean.showWaveLine) maxOf(lastGlyphEnd + 280L, end) else lastGlyphEnd + 280L
                else -> lastGlyphEnd
            }
        }
        if (overflow) return end
        val visualDuration = when (style) {
            LyricEffectStyleId.TYPEWRITER -> config.typewriter.lineRevealDurationMs + 460L
            LyricEffectStyleId.INK -> config.ink.lineSweepDurationMs.toLong()
            LyricEffectStyleId.BOUNCE -> (glyphCount - 1).coerceAtLeast(0) * 32L + 420L
            LyricEffectStyleId.SPOTLIGHT -> 900L
            LyricEffectStyleId.NEON -> if (config.neon.flowSpeed > 0f) end - start else config.neon.lineRevealDurationMs.toLong()
            else -> end - start
        }
        return minOf(end, start + visualDuration.coerceAtLeast(1L))
    }
}
