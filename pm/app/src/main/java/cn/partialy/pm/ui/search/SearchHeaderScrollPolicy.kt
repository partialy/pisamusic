package cn.partialy.pm.ui.search

/**
 * 搜索页顶栏双范式滚动联动的纯计算策略（供 Activity、PmTopFadingRecyclerView 与单元测试共享）。
 *
 * - 范式一（发现态 / 联想态）：滚动 4dp–20dp 线性跟手过渡顶栏清透磨砂 + 底部羽化，
 *   并在进入磨砂态时通知搜索框切换为通透底色。
 * - 范式二（结果态）：顶栏固定透明不磨砂，仅下方独立滚动列表在滚离顶端 > 4dp 时开启顶部羽化渐隐。
 */
internal data class SearchParadigmOneScrollState(
    /** 顶栏清透磨砂 + 底部羽化不透明度 [0f..1f] */
    val glassProgress: Float,
    /** 搜索输入框是否切换至磨砂态通透样式 */
    val useScrolledFieldStyle: Boolean,
)

internal object SearchHeaderScrollPolicy {
    const val GLASS_START_DP = 4f
    const val GLASS_END_DP = 20f
    const val FIELD_STYLE_THRESHOLD = 0.25f

    const val FEATHER_START_DP = 4f
    const val FEATHER_END_DP = 16f

    fun resolveParadigmOne(
        scrollYPx: Float,
        density: Float,
    ): SearchParadigmOneScrollState {
        val safeScrollY = scrollYPx.coerceAtLeast(0f)
        val safeDensity = density.coerceAtLeast(0.5f)
        val startPx = GLASS_START_DP * safeDensity
        val endPx = GLASS_END_DP * safeDensity
        val progress = ((safeScrollY - startPx) / (endPx - startPx)).coerceIn(0f, 1f)
        return SearchParadigmOneScrollState(
            glassProgress = progress,
            useScrolledFieldStyle = progress >= FIELD_STYLE_THRESHOLD,
        )
    }

    fun resolveParadigmTwoTopFeatherStrength(
        scrollYPx: Float,
        density: Float,
    ): Float {
        val safeScrollY = scrollYPx.coerceAtLeast(0f)
        val safeDensity = density.coerceAtLeast(0.5f)
        val startPx = FEATHER_START_DP * safeDensity
        val endPx = FEATHER_END_DP * safeDensity
        return ((safeScrollY - startPx) / (endPx - startPx)).coerceIn(0f, 1f)
    }
}
