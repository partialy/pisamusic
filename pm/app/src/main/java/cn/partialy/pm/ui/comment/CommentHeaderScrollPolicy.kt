package cn.partialy.pm.ui.comment

/**
 * 评论区范式一滚动联动的纯计算快照（供 Activity 与单元测试共享）。
 * 所有属性均按当前滚动像素位置确定性推导，保证跟手渐变、无缝融合及快速甩动/回顶的一致性。
 */
internal data class CommentHeaderScrollState(
    /** 顶栏清透磨砂 + 16dp 羽化的跟手不透明度 [0f..1f] */
    val glassProgress: Float,
    /** 磨砂实体区高度（不含底部 16dp 羽化区），随吸顶贴合平滑从 topChromeHeight 扩张到 topChromeHeight + stickyBarHeight */
    val glassSolidHeightPx: Float,
    /** 吸顶排序栏相对 topChrome 底缘的纵向位移（>= 0f，0f 表示已吸顶融合） */
    val stickyBarTranslationYPx: Float,
    /** 顶栏标题淡出 / 迷你歌曲条淡入进度 [0f..1f] */
    val titleTransitionProgress: Float,
)

internal object CommentHeaderScrollPolicy {
    const val GLASS_START_DP = 4f
    const val GLASS_END_DP = 20f
    const val MERGE_RAMP_DP = 16f

    fun resolve(
        scrollYPx: Float,
        topChromeHeightPx: Float,
        songCardHeightPx: Float,
        stickyBarHeightPx: Float,
        density: Float,
    ): CommentHeaderScrollState {
        val safeScrollY = scrollYPx.coerceAtLeast(0f)
        val safeTopH = topChromeHeightPx.coerceAtLeast(0f)
        val safeCardH = songCardHeightPx.coerceAtLeast(1f)
        val safeStickyH = stickyBarHeightPx.coerceAtLeast(0f)
        val safeDensity = density.coerceAtLeast(0.5f)

        val glassStartPx = GLASS_START_DP * safeDensity
        val glassEndPx = GLASS_END_DP * safeDensity
        val glassProgress = ((safeScrollY - glassStartPx) / (glassEndPx - glassStartPx)).coerceIn(0f, 1f)

        val stickyGapPx = (safeCardH - safeScrollY).coerceAtLeast(0f)
        val mergeRampPx = MERGE_RAMP_DP * safeDensity
        val mergeProgress = (1f - stickyGapPx / mergeRampPx).coerceIn(0f, 1f)
        val glassSolidHeightPx = safeTopH + safeStickyH * mergeProgress

        val collapseRatio = (safeScrollY / safeCardH).coerceIn(0f, 1f)
        val titleTransitionProgress = ((collapseRatio - 0.5f) / 0.4f).coerceIn(0f, 1f)

        return CommentHeaderScrollState(
            glassProgress = glassProgress,
            glassSolidHeightPx = glassSolidHeightPx,
            stickyBarTranslationYPx = stickyGapPx,
            titleTransitionProgress = titleTransitionProgress,
        )
    }
}
