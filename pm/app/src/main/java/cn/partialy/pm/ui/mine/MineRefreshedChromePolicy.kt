package cn.partialy.pm.ui.mine

import cn.partialy.pm.ui.collapsing.CollapsingHeaderPolicy

internal data class MineRefreshedChromeState(
    val glassProgress: Float,
    val usePhotoWhiteIcons: Boolean,
    val showMiniTitle: Boolean,
    val stickyMerged: Boolean,
    val stickyTranslationYPx: Float,
    val glassSolidHeightPx: Float,
)

/**
 * 「我的」焕新版顶栏折叠、无图/有图反色与吸顶歌单栏磨砂融合的纯策略计算。
 */
internal object MineRefreshedChromePolicy {

    private const val AMBIENT_GLASS_START_DP = 4f
    private const val AMBIENT_GLASS_RANGE_DP = 34f
    private const val STICKY_MERGE_TOLERANCE_PX = 2f
    private const val MERGE_MIN_GLASS_ALPHA = 0.94f

    fun ambientGlassProgress(scrolledPx: Float, density: Float): Float {
        val startPx = AMBIENT_GLASS_START_DP * density
        val rangePx = (AMBIENT_GLASS_RANGE_DP * density).coerceAtLeast(1f)
        return ((scrolledPx - startPx) / rangePx).coerceIn(0f, 1f)
    }

    fun resolve(
        verticalOffsetPx: Int,
        totalScrollRangePx: Int,
        appBarBottomPx: Int,
        topChromeHeightPx: Int,
        stickyBarHeightPx: Int,
        heroCollapseTriggerPx: Int,
        hasPhoto: Boolean,
        density: Float,
    ): MineRefreshedChromeState {
        val scrolledPx = (-verticalOffsetPx).coerceAtLeast(0).toFloat()
        val safeTopH = topChromeHeightPx.coerceAtLeast(0).toFloat()
        val safeStickyH = stickyBarHeightPx.coerceAtLeast(0).toFloat()
        val safeTriggerPx = heroCollapseTriggerPx.coerceAtLeast(1)

        val glassProgress: Float
        val usePhotoWhiteIcons: Boolean
        val showMiniTitle: Boolean

        if (hasPhoto) {
            val chrome = CollapsingHeaderPolicy.resolveChrome(
                verticalOffset = verticalOffsetPx,
                triggerPx = safeTriggerPx,
            )
            glassProgress = chrome.progress
            usePhotoWhiteIcons = !chrome.useSurfaceIcons
            showMiniTitle = chrome.showTitle
        } else {
            glassProgress = ambientGlassProgress(scrolledPx, density)
            usePhotoWhiteIcons = false
            showMiniTitle = scrolledPx >= safeTriggerPx * 0.72f
        }

        val clampedStickyY = appBarBottomPx.toFloat().coerceAtLeast(safeTopH)
        val distanceToChrome = clampedStickyY - safeTopH
        val atTopLimit = totalScrollRangePx > 0 && distanceToChrome <= STICKY_MERGE_TOLERANCE_PX
        val stickyMerged = atTopLimit && glassProgress >= MERGE_MIN_GLASS_ALPHA

        val glassSolidHeightPx = if (stickyMerged) {
            safeTopH + safeStickyH
        } else {
            safeTopH
        }

        return MineRefreshedChromeState(
            glassProgress = glassProgress,
            usePhotoWhiteIcons = usePhotoWhiteIcons,
            showMiniTitle = showMiniTitle,
            stickyMerged = stickyMerged,
            stickyTranslationYPx = clampedStickyY,
            glassSolidHeightPx = glassSolidHeightPx,
        )
    }
}
