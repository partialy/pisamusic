package cn.partialy.pm.ui.player.lyricstyle

/**
 * 视觉行级扫光游标：顺序播放时 O(1) 前向推进，Seek/大跨度跳变时二分重定位。
 */
class RowSweepCursor {
    var index: Int = 0
    var previousTimeMs: Long = Long.MIN_VALUE

    fun reset() {
        index = 0
        previousTimeMs = Long.MIN_VALUE
    }
}

/**
 * 1:1 复刻 Accompanist v2 `RowRenderState` 的视觉行扫光时间表：
 * 将排版后的字素横向坐标与时间戳绑定，首尾段各自延展半个软边宽度 [fadeWidth]，
 * 使首帧不提前亮起、末帧不在行尾留半截暗角。
 */
class RowSweepTimeline(
    val starts: LongArray,
    val ends: LongArray,
    val lefts: FloatArray,
    val rights: FloatArray,
    val fadeWidth: Float,
    val rowLeft: Float,
    val rowRight: Float,
    val rowStartMs: Long,
    val rowEndMs: Long,
) {
    val isEmpty: Boolean
        get() = starts.isEmpty()

    fun sweepCenter(nowMs: Long, cursor: RowSweepCursor): Float {
        if (starts.isEmpty()) return rowLeft
        if (nowMs < cursor.previousTimeMs || nowMs - cursor.previousTimeMs > SEEK_BINARY_SEARCH_THRESHOLD_MS) {
            var low = 0
            var high = starts.size
            while (low < high) {
                val middle = (low + high) ushr 1
                if (starts[middle] <= nowMs) {
                    low = middle + 1
                } else {
                    high = middle
                }
            }
            cursor.index = (low - 1).coerceAtLeast(0)
        }
        while (cursor.index < starts.lastIndex && nowMs >= starts[cursor.index + 1]) {
            cursor.index++
        }
        cursor.previousTimeMs = nowMs

        val i = cursor.index
        val start = starts[i]
        val end = ends[i]
        val progress = if (end <= start) {
            if (nowMs >= start) 1f else 0f
        } else {
            ((nowMs - start).toFloat() / (end - start).toFloat()).coerceIn(0f, 1f)
        }
        val halfFade = fadeWidth * 0.5f
        val from = lefts[i] - if (i == 0) halfFade else 0f
        val to = rights[i] + if (i == starts.lastIndex) halfFade else 0f
        return from + (to - from) * progress
    }

    companion object {
        private const val SEEK_BINARY_SEARCH_THRESHOLD_MS = 1000L

        val EMPTY = RowSweepTimeline(
            starts = LongArray(0),
            ends = LongArray(0),
            lefts = FloatArray(0),
            rights = FloatArray(0),
            fadeWidth = 0f,
            rowLeft = 0f,
            rowRight = 0f,
            rowStartMs = 0L,
            rowEndMs = 0L,
        )

        fun build(
            glyphs: List<EffectGlyph>,
            fadeWidth: Float,
            rowLeft: Float,
            rowRight: Float,
        ): RowSweepTimeline {
            if (glyphs.isEmpty()) return EMPTY
            var validCount = 0
            for (glyph in glyphs) {
                if (glyph.width > 0f) validCount++
            }
            if (validCount == 0) return EMPTY

            val starts = LongArray(validCount)
            val ends = LongArray(validCount)
            val lefts = FloatArray(validCount)
            val rights = FloatArray(validCount)
            var idx = 0
            var lastStart = Long.MIN_VALUE
            var maxEnd = Long.MIN_VALUE
            for (glyph in glyphs) {
                if (glyph.width <= 0f) continue
                val start = if (lastStart == Long.MIN_VALUE) glyph.startTimeMs else maxOf(lastStart, glyph.startTimeMs)
                val end = maxOf(start, glyph.endTimeMs)
                starts[idx] = start
                ends[idx] = end
                lefts[idx] = glyph.x
                rights[idx] = glyph.x + glyph.width
                lastStart = start
                if (end > maxEnd) maxEnd = end
                idx++
            }
            return RowSweepTimeline(
                starts = starts,
                ends = ends,
                lefts = lefts,
                rights = rights,
                fadeWidth = fadeWidth.coerceAtLeast(1f),
                rowLeft = rowLeft,
                rowRight = rowRight,
                rowStartMs = starts[0],
                rowEndMs = maxEnd,
            )
        }
    }
}

/**
 * 700ms 二次缓出微浮起曲线：未到时间时返回 0f，唱到后从 0f 平滑上浮到 -maxLiftPx。
 */
internal fun computeV2GlyphLiftY(nowMs: Long, startMs: Long, maxLiftPx: Float): Float {
    if (nowMs <= startMs || maxLiftPx <= 0f) return 0f
    val progress = ((nowMs - startMs).toFloat() / V2_LIFT_DURATION_MS).coerceIn(0f, 1f)
    val remaining = 1f - progress
    return -maxLiftPx * (1f - remaining * remaining)
}

private const val V2_LIFT_DURATION_MS = 700f
