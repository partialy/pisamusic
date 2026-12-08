package cn.partialy.pm.ui.settings

import kotlin.math.max

/**
 * 存储与缓存多段环形容量图的纯数学分段计算：
 * - 多段之间留出固定角度间隙（与圆角端点协调，避免段间重叠）；
 * - 极小非零分类保底最小可见弧度，总弧度归一化确保不超出可用圆周。
 */
object StorageRingMath {

    data class SegmentInput(
        val id: String,
        val bytes: Long,
        val color: Int,
    )

    data class SegmentArc(
        val id: String,
        val color: Int,
        val startAngleDeg: Float,
        val sweepAngleDeg: Float,
    )

    /**
     * @param segments 按顺时针展示顺序排列的各分类字节数与颜色
     * @param startOffsetDeg 起始角度（默认 -90f，即 12 点钟方向）
     * @param gapDeg 多段之间圆角端点间隙角度（默认 15f）
     * @param minSweepDeg 多段时极小非零段的最小可见弧度（默认 10f）
     */
    fun computeArcs(
        segments: List<SegmentInput>,
        startOffsetDeg: Float = -90f,
        gapDeg: Float = 15f,
        minSweepDeg: Float = 10f,
    ): List<SegmentArc> {
        val active = segments.filter { it.bytes > 0L }
        if (active.isEmpty()) return emptyList()
        if (active.size == 1) {
            val single = active.first()
            return listOf(
                SegmentArc(
                    id = single.id,
                    color = single.color,
                    startAngleDeg = startOffsetDeg,
                    sweepAngleDeg = 360f,
                ),
            )
        }

        val totalBytes = active.sumOf { it.bytes }.toDouble()
        if (totalBytes <= 0.0) return emptyList()

        val effectiveGap = gapDeg.coerceIn(0f, 360f / (active.size * 2f))
        val usableDeg = max(360f - effectiveGap * active.size, 180f)
        val effectiveMin = minSweepDeg.coerceAtMost(usableDeg / active.size)

        val rawSweeps = active.map { (it.bytes.toDouble() / totalBytes * usableDeg).toFloat() }
        var adjusted = rawSweeps.map { max(it, effectiveMin) }
        val sumAdjusted = adjusted.sum()
        if (sumAdjusted > usableDeg && sumAdjusted > 0f) {
            val scale = usableDeg / sumAdjusted
            adjusted = adjusted.map { it * scale }
        }

        var cursor = startOffsetDeg
        return active.mapIndexed { index, input ->
            val sweep = adjusted[index]
            val arc = SegmentArc(
                id = input.id,
                color = input.color,
                startAngleDeg = cursor,
                sweepAngleDeg = sweep,
            )
            cursor += sweep + effectiveGap
            arc
        }
    }
}
