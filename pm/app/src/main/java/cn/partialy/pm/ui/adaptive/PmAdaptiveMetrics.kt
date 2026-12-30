package cn.partialy.pm.ui.adaptive

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.window.layout.WindowMetricsCalculator
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 横屏大屏自适应尺寸计算工具（竖屏——含平板竖屏——统一沿用原手机布局，不做额外改写）。
 */
object PmAdaptiveMetrics {

    const val TABLET_MIN_SHORTEST_WIDTH_DP = 600f
    const val WIDE_LANDSCAPE_MIN_WIDTH_DP = 600f
    const val SPLIT_MIN_WIDTH_DP = 680
    const val SPLIT_MIN_SMALLEST_WIDTH_DP = 600
    const val BOTTOM_CHROME_MAX_WIDTH_DP = 480f
    const val BOTTOM_SHEET_MAX_WIDTH_DP = 560f
    const val WIDE_DRAWER_MAX_WIDTH_DP = 380f
    const val ACTIVITY_DRAWER_WIDTH_DP = 430f
    const val ACTIVITY_DRAWER_MAX_WIDTH_FRACTION = 0.90f
    const val SIDE_SHEET_MAX_WIDTH_DP = 400f
    const val SIDE_SHEET_MIN_WIDTH_DP = 280f
    const val HORIZONTAL_SONG_CARD_MAX_WIDTH_DP = 340f
    const val HORIZONTAL_PLAYLIST_CARD_MAX_WIDTH_DP = 136f
    const val PLAYER_COMPACT_LANDSCAPE_HEIGHT_DP = 500f
    const val HOME_LANDSCAPE_FEATURE_SPLIT_MIN_WIDTH_DP = 540f
    const val HOME_TABLET_THREE_CARD_MIN_WIDTH_DP = 720f
    const val TABLET_WIDE_HORIZONTAL_PADDING_DP = 36
    const val CLOUD_TWO_COLUMN_MIN_WIDTH_DP = 600f
    const val SETTINGS_CONTENT_MAX_WIDTH_DP = 720f
    const val SETTINGS_HOME_MAX_WIDTH_DP = 960f
    const val SETTINGS_HOME_TWO_COLUMN_MIN_WIDTH_DP = 680f
    const val MINE_WIDE_HERO_MIN_WIDTH_DP = 600f
    const val MINE_WIDE_BENTO_MIN_WIDTH_DP = 680f
    const val MINE_DUAL_PANE_MIN_WIDTH_DP = 720f
    const val MINE_DUAL_PANE_MIN_HEIGHT_DP = 500f
    const val MINE_PLAYLIST_GRID_MIN_WIDTH_DP = 320
    const val MINE_TABLET_GALLERY_MIN_CARD_WIDTH_DP = 160
    const val MINE_TABLET_GALLERY_MIN_SPAN = 4
    const val MINE_TABLET_GALLERY_MAX_SPAN = 6

    data class HomeFeatureSplitMetrics(
        val dailyCardWidthPx: Int,
        val rowHeightPx: Int,
    )

    fun isLandscape(context: Context): Boolean =
        context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /**
     * 判断当前窗口是否启用平板横屏顶部三段式导航栏与底部常驻宽幅迷你播放器（与 `values-w720dp-h500dp-land` 同步）。
     */
    fun isTabletTopNavMode(context: Context): Boolean =
        context.resources.getBoolean(cn.partialy.pm.R.bool.pm_tablet_top_nav)

    /**
     * 判断当前是否处于平板/展开大屏设备形态（基于最大窗口短边 >= 600dp，不受 Activity Embedding 左窄栏覆写配置干扰）：
     * - 平板全屏、平板平行双栏（即使左栏被裁成 460dp×617dp）均稳定返回 true
     * - 手机竖屏与手机横屏（短边 < 600dp）均返回 false
     */
    fun isTablet(context: Context): Boolean {
        val density = context.resources.displayMetrics.density
        if (density <= 0f) return false
        val activity = findActivity(context)
        val maxBounds = runCatching {
            val calc = WindowMetricsCalculator.getOrCreate()
            if (activity != null) {
                calc.computeMaximumWindowMetrics(activity).bounds
            } else {
                calc.computeMaximumWindowMetrics(context).bounds
            }
        }.getOrNull()
        val shortestPx = if (maxBounds != null && maxBounds.width() > 0 && maxBounds.height() > 0) {
            min(maxBounds.width(), maxBounds.height())
        } else {
            val dm = context.resources.displayMetrics
            min(dm.widthPixels, dm.heightPixels)
        }
        return isTabletByShortestEdgePx(shortestPx, density)
    }

    fun isTabletByShortestEdgePx(shortestEdgePx: Int, density: Float): Boolean {
        if (shortestEdgePx <= 0 || density <= 0f) return false
        return (shortestEdgePx / density) >= TABLET_MIN_SHORTEST_WIDTH_DP
    }

    /**
     * 页面切换时是否关闭顶栏、底栏与迷你播放器的收缩避让转场动画：平板关闭，手机保留。
     */
    fun shouldDisablePageChromeTransition(isTablet: Boolean): Boolean = isTablet

    private fun findActivity(context: Context): Activity? {
        var ctx: Context? = context
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }

    fun isWideLandscape(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        minWidthDp: Float = WIDE_LANDSCAPE_MIN_WIDTH_DP,
    ): Boolean {
        if (widthPx <= 0 || heightPx <= 0 || density <= 0f) return false
        return widthPx > heightPx && (widthPx / density) >= minWidthDp
    }

    fun isCompactLandscapeHeight(heightPx: Int, density: Float): Boolean {
        if (heightPx <= 0 || density <= 0f) return false
        return (heightPx / density) < PLAYER_COMPACT_LANDSCAPE_HEIGHT_DP
    }

    /**
     * 仅横屏按实际容器宽度扩展网格列数；竖屏严格维持 [portraitSpan]。
     */
    fun computeGridSpanCount(
        containerWidthPx: Int,
        isLandscape: Boolean,
        density: Float,
        portraitSpan: Int,
        minCardWidthDp: Int,
        maxSpan: Int = 6,
    ): Int {
        val safePortrait = portraitSpan.coerceAtLeast(1)
        if (!isLandscape || containerWidthPx <= 0 || density <= 0f || minCardWidthDp <= 0) {
            return safePortrait
        }
        val widthDp = containerWidthPx / density
        val computed = floor(widthDp / minCardWidthDp.toFloat()).toInt()
        return computed.coerceIn(safePortrait, maxSpan.coerceAtLeast(safePortrait))
    }

    /**
     * 横向滑动卡片（如日推单曲、推荐歌单）宽度计算：
     * 竖屏沿用原屏幕比例；横屏以容器实宽并设置合理上限，避免大屏单列拉爆。
     */
    fun computeHorizontalCardWidthPx(
        containerWidthPx: Int,
        isLandscape: Boolean,
        density: Float,
        portraitFraction: Float,
        landscapeMaxWidthDp: Float,
    ): Int {
        val safeContainer = containerWidthPx.coerceAtLeast(1)
        val raw = (safeContainer * portraitFraction).roundToInt().coerceAtLeast(1)
        if (!isLandscape || density <= 0f || landscapeMaxWidthDp <= 0f) return raw
        val maxPx = (landscapeMaxWidthDp * density).roundToInt().coerceAtLeast(1)
        return min(raw, maxPx)
    }

    /**
     * 宽屏横屏下 BottomSheet 最大宽度（560dp）；非宽屏横屏返回 -1 表示不限制。
     */
    fun computeBottomSheetMaxWidthPx(
        windowWidthPx: Int,
        windowHeightPx: Int,
        density: Float,
    ): Int {
        if (!isWideLandscape(windowWidthPx, windowHeightPx, density)) return -1
        return (BOTTOM_SHEET_MAX_WIDTH_DP * density).roundToInt().coerceAtLeast(1)
    }

    /**
     * 宽屏横屏下侧边抽屉面板宽度（上限 380dp，且不超过窗口宽度 45%）。
     */
    fun computeWideDrawerWidthPx(
        windowWidthPx: Int,
        density: Float,
    ): Int {
        if (windowWidthPx <= 0 || density <= 0f) return 0
        val maxByDp = (WIDE_DRAWER_MAX_WIDTH_DP * density).roundToInt()
        val maxByRatio = (windowWidthPx * 0.45f).roundToInt()
        return min(maxByDp, maxByRatio).coerceAtLeast(1)
    }

    /**
     * 透明 Activity 侧栏抽屉的宽度配置：
     * - [Default]：沿用全局默认宽度（430dp）
     * - [FixedDp]：指定固定宽度（dp），适合双栏页面（如 780dp / 800dp）
     * - [Fraction]：按当前窗口宽度占比指定（如 0.5f / 0.75f）
     * 所有模式均受窗口宽度上限 90%（[ACTIVITY_DRAWER_MAX_WIDTH_FRACTION]）约束。
     */
    sealed class ActivityDrawerWidth {
        data object Default : ActivityDrawerWidth()
        data class FixedDp(val widthDp: Float) : ActivityDrawerWidth()
        data class Fraction(val fraction: Float) : ActivityDrawerWidth()
    }

    /** 抽屉外壳避让上层底栏，页面继续处理系统导航栏和输入法留白。 */
    internal fun computeDrawerBottomOverlapPx(
        drawerLeftPx: Int,
        chromeRightPx: Float,
        chromeHeightFromBottomPx: Int,
        reservedBottomPx: Int,
        gapPx: Int,
    ): Int {
        if (chromeHeightFromBottomPx <= 0 || chromeRightPx + gapPx <= drawerLeftPx) return 0
        return (chromeHeightFromBottomPx + gapPx - reservedBottomPx).coerceAtLeast(0)
    }

    /**
     * 宽屏横屏下透明 Activity 侧栏抽屉宽度：
     * - 默认 430dp，支持按固定 dp 或窗口占比覆盖；
     * - 任意模式下均不超过当前窗口宽度的 90%，避免遮满屏幕或窄自由窗口溢出。
     */
    fun computeActivityDrawerWidthPx(
        windowWidthPx: Int,
        density: Float,
        widthSpec: ActivityDrawerWidth = ActivityDrawerWidth.Default,
    ): Int {
        val safeDensity = density.coerceAtLeast(1f)
        val defaultPx = (ACTIVITY_DRAWER_WIDTH_DP * safeDensity).roundToInt().coerceAtLeast(1)
        val desired = when (widthSpec) {
            ActivityDrawerWidth.Default -> defaultPx
            is ActivityDrawerWidth.FixedDp -> {
                val safeDp = widthSpec.widthDp.takeIf { it.isFinite() && it > 0f } ?: ACTIVITY_DRAWER_WIDTH_DP
                (safeDp * safeDensity).roundToInt().coerceAtLeast(1)
            }
            is ActivityDrawerWidth.Fraction -> {
                val safeFraction = widthSpec.fraction
                    .takeIf { it.isFinite() && it > 0f }
                    ?.coerceAtMost(ACTIVITY_DRAWER_MAX_WIDTH_FRACTION)
                if (safeFraction != null && windowWidthPx > 0) {
                    (windowWidthPx * safeFraction).roundToInt().coerceAtLeast(1)
                } else {
                    defaultPx
                }
            }
        }
        if (windowWidthPx <= 0) return desired
        val cap = (windowWidthPx * ACTIVITY_DRAWER_MAX_WIDTH_FRACTION).roundToInt().coerceAtLeast(1)
        return min(desired, cap)
    }

    /**
     * 横屏播放页右侧拉栏宽度：取 `min(windowWidth * 48%, 400dp)`，并保障最小 280dp 且不超过 85% 屏幕宽。
     */
    fun computeSideSheetWidthPx(
        windowWidthPx: Int,
        density: Float,
    ): Int {
        if (windowWidthPx <= 0 || density <= 0f) return 0
        val maxByRatio = (windowWidthPx * 0.48f).roundToInt()
        val maxByDp = (SIDE_SHEET_MAX_WIDTH_DP * density).roundToInt()
        val minByDp = (SIDE_SHEET_MIN_WIDTH_DP * density).roundToInt()
        val hardCap = (windowWidthPx * 0.85f).roundToInt().coerceAtLeast(1)
        return min(maxByRatio, maxByDp).coerceAtLeast(minByDp).coerceAtMost(hardCap)
    }

    /**
     * 横屏播放页左侧封面（含方封/黑胶）固定尺寸：不随沉浸模式切换变化，彻底消除忽大忽小。
     */
    fun computeFixedLandscapeCoverSizePx(
        columnWidthPx: Int,
        rootHeightPx: Int,
        density: Float,
        isCompactHeight: Boolean,
    ): Int {
        if (columnWidthPx <= 0 || rootHeightPx <= 0 || density <= 0f) {
            return (156f * density.coerceAtLeast(1f)).roundToInt()
        }
        val heightRatio = if (isCompactHeight) 0.39f else 0.40f
        val widthRatio = 0.72f
        val maxCapDp = if (isCompactHeight) 164f else 276f
        val byHeight = (rootHeightPx * heightRatio).roundToInt()
        val byWidth = (columnWidthPx * widthRatio).roundToInt()
        val capPx = (maxCapDp * density).roundToInt()
        return min(min(byHeight, byWidth), capPx).coerceAtLeast((96f * density).roundToInt())
    }

    /**
     * 横屏播放页左侧封面编组（[cover + songInfo + immersiveMiniControls]）的垂直平滑位移量：
     * - 沉浸态 + 显示封面下播控：整体在全屏垂直居中（translationY = 0）
     * - 沉浸态 + 不显示封面下播控：仅封面+信息在全屏垂直居中（向下位移 miniControls/2）
     * - 常规态（四周 UI 展开）：仅封面+信息位于顶栏与底栏之间垂直居中
     */
    fun computeLandscapeCoverTranslationY(
        rootHeightPx: Int,
        headerHeightPx: Int,
        bottomChromeHeightPx: Int,
        miniControlsTotalHeightPx: Int,
        isImmersive: Boolean,
        showImmersiveControls: Boolean,
    ): Float {
        if (rootHeightPx <= 0) return 0f
        val halfMini = miniControlsTotalHeightPx * 0.5f
        return when {
            isImmersive && showImmersiveControls -> 0f
            isImmersive -> halfMini
            else -> {
                val openCenterY = (headerHeightPx + (rootHeightPx - bottomChromeHeightPx)) * 0.5f
                val baseCoverCenterY = rootHeightPx * 0.5f - halfMini
                openCenterY - baseCoverCenterY
            }
        }
    }

    /**
     * 焕新首页「今日推荐歌单」横滑行数：
     * - 竖屏 & 平板横屏（heightDp >= 500）：保持 2 行
     * - 手机横屏（heightDp < 500）：改为 1 行，避免单区撑爆屏幕高度
     */
    fun computeHomeRecommendPlaylistSpanCount(
        windowHeightPx: Int,
        isLandscape: Boolean,
        density: Float,
    ): Int {
        if (!isLandscape) return 2
        return if (isCompactLandscapeHeight(windowHeightPx, density)) 1 else 2
    }

    /**
     * 首页「今日推荐歌单」卡片宽度：
     * - 手机竖屏：保持 `containerWidth * 0.3`
     * - 横屏或平板（含平板平行双栏左窄栏）：上限收敛至 `136dp`，防止宽容器或 460dp 分栏下封面被拉宽压扁
     */
    fun computeHomeRecommendPlaylistCardWidthPx(
        containerWidthPx: Int,
        isLandscape: Boolean,
        isTablet: Boolean,
        density: Float,
    ): Int = computeHorizontalCardWidthPx(
        containerWidthPx = containerWidthPx,
        isLandscape = isLandscape || isTablet,
        density = density,
        portraitFraction = 0.3f,
        landscapeMaxWidthDp = HORIZONTAL_PLAYLIST_CARD_MAX_WIDTH_DP,
    )

    /**
     * 计算横屏/平板「今日推荐歌单」横滑容器总高度，保证每张歌单封面严格按 1:1 正方形渲染不被压扁：
     * - `item_home_recommend_playlist.xml` 右内边距 8dp，故封面宽 = cardWidthPx - 8dp
     * - Adapter 使用无外边距 `RecyclerView.LayoutParams(w, MATCH_PARENT)`，垂直非封面占用：
     *   paddingBottom(8) + titleMarginTop(6) + 两行 13sp 标题(42) = 56dp
     */
    fun computeHomeRecommendPlaylistStripHeightPx(
        cardWidthPx: Int,
        spanCount: Int,
        density: Float,
    ): Int {
        val safeDensity = density.coerceAtLeast(1f)
        val safeSpan = spanCount.coerceAtLeast(1)
        val coverSizePx = (cardWidthPx - (8f * safeDensity).roundToInt())
            .coerceAtLeast((96f * safeDensity).roundToInt())
        val verticalChromePx = (56f * safeDensity).roundToInt()
        return (coverSizePx + verticalChromePx) * safeSpan
    }

    /**
     * 焕新首页「今日歌曲推荐」及榜单卡片横滑行数：竖屏 6 行，横屏统一降为 3 行。
     */
    fun computeHomeSongGridSpanCount(isLandscape: Boolean): Int = if (isLandscape) 3 else 6

    /**
     * 焕新首页顶部 1+2 焦点区是否启用横向双栏（左每日推荐大卡 + 右上下堆叠音乐空间/雷达歌单）。
     * 平板进入 P1 平行双栏导致左栏变窄（< 540dp）时自动退回竖向 1+2 堆叠。
     */
    fun shouldUseHomeLandscapeFeatureSplit(
        containerWidthPx: Int,
        isLandscape: Boolean,
        density: Float,
    ): Boolean {
        if (!isLandscape || containerWidthPx <= 0 || density <= 0f) return false
        return (containerWidthPx / density) >= HOME_LANDSCAPE_FEATURE_SPLIT_MIN_WIDTH_DP
    }

    /**
     * 焕新首页焦点区横屏双栏尺寸计算：保持每日推荐卡接近 800:250 原比例且右侧留足双卡宽度。
     */
    fun computeHomeFeatureSplitMetrics(
        contentWidthPx: Int,
        density: Float,
        gapPx: Int,
        isCompactHeight: Boolean,
    ): HomeFeatureSplitMetrics {
        val safeDensity = density.coerceAtLeast(1f)
        val safeContent = contentWidthPx.coerceAtLeast(1)
        val minRightColPx = (192f * safeDensity).roundToInt()
        val maxDailyByDp = ((if (isCompactHeight) 448f else 544f) * safeDensity).roundToInt()
        val maxDailyByRatio = (safeContent * 0.60f).roundToInt()
        val maxDailyByRight = (safeContent - gapPx - minRightColPx).coerceAtLeast(1)
        val maxDailyWidth = min(min(maxDailyByDp, maxDailyByRatio), maxDailyByRight)
        val minRowH = (120f * safeDensity).roundToInt()
        val maxRowH = ((if (isCompactHeight) 144f else 168f) * safeDensity).roundToInt()
        val rowHeightPx = (maxDailyWidth * (250f / 800f)).roundToInt().coerceIn(minRowH, maxRowH)
        val dailyCardWidthPx = (rowHeightPx * (800f / 250f)).roundToInt()
            .coerceAtMost(maxDailyByRight)
            .coerceAtLeast(1)
        return HomeFeatureSplitMetrics(
            dailyCardWidthPx = dailyCardWidthPx,
            rowHeightPx = rowHeightPx,
        )
    }

    /**
     * 平板横屏首页焦点区三卡同行（左每日推荐 + 右音乐空间/雷达歌单左右并排）判定。
     */
    fun shouldUseHomeTabletThreeCardRow(
        containerWidthPx: Int,
        windowHeightPx: Int,
        isLandscape: Boolean,
        density: Float,
    ): Boolean {
        if (!isLandscape || containerWidthPx <= 0 || windowHeightPx <= 0 || density <= 0f) return false
        val widthDp = containerWidthPx / density
        val heightDp = windowHeightPx / density
        return widthDp >= HOME_TABLET_THREE_CARD_MIN_WIDTH_DP && heightDp >= 500f
    }

    /**
     * 平板横屏页面统一宽边距（36dp）判定：与 `layout-w720dp-h500dp-land` 断点及首页顶栏对齐。
     */
    fun shouldUseTabletWideHorizontalPadding(
        containerWidthPx: Int,
        windowHeightPx: Int,
        isLandscape: Boolean,
        density: Float,
    ): Boolean = shouldUseHomeTabletThreeCardRow(
        containerWidthPx = containerWidthPx,
        windowHeightPx = windowHeightPx,
        isLandscape = isLandscape,
        density = density,
    )

    /**
     * 平板横屏首页三卡同行尺寸计算：目标宽度比例 1.75 : 1 : 1，并贴合每日推荐 800:250 比例避免 Lottie 裁切。
     */
    fun computeHomeTabletThreeCardMetrics(
        contentWidthPx: Int,
        density: Float,
        gapPx: Int,
    ): HomeFeatureSplitMetrics {
        val safeDensity = density.coerceAtLeast(1f)
        val safeContent = contentWidthPx.coerceAtLeast(1)
        val minSideCardPx = (176f * safeDensity).roundToInt()
        val maxDailyByRight = (safeContent - gapPx * 2 - minSideCardPx * 2).coerceAtLeast(1)
        val targetDaily = ((safeContent - gapPx * 2) * (1.75f / 3.75f)).roundToInt()
        val dailyCap = min(targetDaily, maxDailyByRight)
        val minRowH = (136f * safeDensity).roundToInt()
        val maxRowH = (162f * safeDensity).roundToInt()
        val rowHeightPx = (dailyCap * (250f / 800f)).roundToInt().coerceIn(minRowH, maxRowH)
        val dailyCardWidthPx = (rowHeightPx * (800f / 250f)).roundToInt()
            .coerceAtMost(maxDailyByRight)
            .coerceAtLeast(1)
        return HomeFeatureSplitMetrics(
            dailyCardWidthPx = dailyCardWidthPx,
            rowHeightPx = rowHeightPx,
        )
    }

    /**
     * 云盘 Tab 是否启用宽屏左右双栏（容器实宽 >= 600dp 且横屏）；窄分栏或竖屏退回单列。
     */
    fun shouldUseCloudTwoColumn(
        containerWidthPx: Int,
        isLandscape: Boolean,
        density: Float,
    ): Boolean {
        if (!isLandscape || containerWidthPx <= 0 || density <= 0f) return false
        return (containerWidthPx / density) >= CLOUD_TWO_COLUMN_MIN_WIDTH_DP
    }

    /**
     * 设置体系横屏宽屏居中限宽左右内边距计算（同时避让系统栏与挖孔安全区）：
     * - 竖屏或非限宽场景（maxContentWidthDp <= 0）：仅返回左右安全区，零额外留白
     * - 横屏且安全区内可用宽度超出 [maxContentWidthDp]：在安全区内部对称居中留白，保持背景与磨砂顶栏全宽
     */
    fun computeCenteredHorizontalPaddingPx(
        containerWidthPx: Int,
        safeLeftPx: Int,
        safeRightPx: Int,
        isLandscape: Boolean,
        density: Float,
        maxContentWidthDp: Float = SETTINGS_CONTENT_MAX_WIDTH_DP,
    ): Pair<Int, Int> {
        val leftSafe = safeLeftPx.coerceAtLeast(0)
        val rightSafe = safeRightPx.coerceAtLeast(0)
        if (!isLandscape || containerWidthPx <= 0 || density <= 0f || maxContentWidthDp <= 0f) {
            return leftSafe to rightSafe
        }
        val usableWidthPx = (containerWidthPx - leftSafe - rightSafe).coerceAtLeast(0)
        val maxContentPx = (maxContentWidthDp * density).roundToInt().coerceAtLeast(1)
        if (usableWidthPx <= maxContentPx) {
            return leftSafe to rightSafe
        }
        val extraEach = (usableWidthPx - maxContentPx) / 2
        return (leftSafe + extraEach) to (rightSafe + extraEach)
    }

    /**
     * 设置首页是否启用宽屏平衡双栏（横屏且安全区内容器宽 >= 680dp）；
     * 系统平行分栏窄左栏（如 38% 约 417dp）或竖屏自动退回原单列。
     */
    fun shouldUseSettingsHomeTwoColumn(
        containerWidthPx: Int,
        isLandscape: Boolean,
        density: Float,
    ): Boolean {
        if (!isLandscape || containerWidthPx <= 0 || density <= 0f) return false
        return (containerWidthPx / density) >= SETTINGS_HOME_TWO_COLUMN_MIN_WIDTH_DP
    }

    /**
     * 「我的」焕新版顶部个人名片是否切为紧凑横向头图（横屏且容器宽 >= 600dp）；
     * 竖屏或平行分栏窄左栏（< 600dp）维持原居中竖排大头像。
     */
    fun shouldUseMineWideHero(
        containerWidthPx: Int,
        isLandscape: Boolean,
        density: Float,
    ): Boolean {
        if (!isLandscape || containerWidthPx <= 0 || density <= 0f) return false
        return (containerWidthPx / density) >= MINE_WIDE_HERO_MIN_WIDTH_DP
    }

    /**
     * 「我的」焕新版资产磁贴区是否切为单行 Bento（左「我的收藏」大卡 + 右 2×2 副磁贴）：
     * 横屏且容器宽 >= 680dp 启用；竖屏或平行分栏窄左栏自动退回原 1 + 2×2 竖向堆叠。
     */
    fun shouldUseMineBentoCards(
        containerWidthPx: Int,
        isLandscape: Boolean,
        density: Float,
    ): Boolean {
        if (!isLandscape || containerWidthPx <= 0 || density <= 0f) return false
        return (containerWidthPx / density) >= MINE_WIDE_BENTO_MIN_WIDTH_DP
    }

    /**
     * 「我的」焕新版是否启用平板横屏左右双栏（左身份+5卡片+顶栏操作，右吸顶歌单栏+2列歌单）：
     * 仅横屏且窗口宽 >= 720dp、高 >= 500dp 时生效；手机横屏（h < 500dp）与竖屏/窄分栏保持单列或紧凑布局。
     */
    fun shouldUseMineDualPane(
        windowWidthPx: Int,
        windowHeightPx: Int,
        isLandscape: Boolean,
        density: Float,
    ): Boolean {
        if (!isLandscape || windowWidthPx <= 0 || windowHeightPx <= 0 || density <= 0f) return false
        return (windowWidthPx / density) >= MINE_DUAL_PANE_MIN_WIDTH_DP &&
            (windowHeightPx / density) >= MINE_DUAL_PANE_MIN_HEIGHT_DP
    }

    /**
     * 「我的」焕新版歌单列表列数：
     * - 竖屏或平行分栏窄左栏（< 640dp）：1 列
     * - 手机横屏（~840dp）：2 列
     * - 平板横屏（>= 960dp）：3 列
     */
    fun computeMinePlaylistSpanCount(
        containerWidthPx: Int,
        isLandscape: Boolean,
        density: Float,
    ): Int = computeGridSpanCount(
        containerWidthPx = containerWidthPx,
        isLandscape = isLandscape,
        density = density,
        portraitSpan = 1,
        minCardWidthDp = MINE_PLAYLIST_GRID_MIN_WIDTH_DP,
        maxSpan = 3,
    )

    /**
     * 平板端「我的」歌单封面画廊列数（按 `tablet-redesign-v2.html` `minmax(156px, 1fr)`）：
     * 标准 10–12 寸横屏平板输出 5–6 列，720dp 窄横屏平滑降为 4 列。
     */
    fun computeMineTabletGallerySpanCount(
        containerWidthPx: Int,
        density: Float,
    ): Int {
        if (containerWidthPx <= 0 || density <= 0f) return 5
        val widthDp = containerWidthPx / density
        val computed = floor(widthDp / MINE_TABLET_GALLERY_MIN_CARD_WIDTH_DP.toFloat()).toInt()
        return computed.coerceIn(MINE_TABLET_GALLERY_MIN_SPAN, MINE_TABLET_GALLERY_MAX_SPAN)
    }

    /**
     * 为纵向网格 RecyclerView 绑定横屏自适应列数（竖屏固定为 [portraitSpan]）。
     */
    fun attachAdaptiveGrid(
        recyclerView: RecyclerView,
        layoutManager: GridLayoutManager,
        portraitSpan: Int,
        minCardWidthDp: Int,
        maxSpan: Int = 6,
        onSpanChanged: ((Int) -> Unit)? = null,
    ) {
        fun resolveWidthPx(): Int {
            val measured = recyclerView.width - recyclerView.paddingStart - recyclerView.paddingEnd
            return if (measured > 0) measured else recyclerView.resources.displayMetrics.widthPixels
        }

        fun syncSpan() {
            val landscape = isLandscape(recyclerView.context)
            val density = recyclerView.resources.displayMetrics.density
            val target = computeGridSpanCount(
                containerWidthPx = resolveWidthPx(),
                isLandscape = landscape,
                density = density,
                portraitSpan = portraitSpan,
                minCardWidthDp = minCardWidthDp,
                maxSpan = maxSpan,
            )
            if (layoutManager.spanCount != target) {
                layoutManager.spanCount = target
                onSpanChanged?.invoke(target)
                recyclerView.recycledViewPool.clear()
                recyclerView.adapter?.notifyDataSetChanged()
            }
        }

        syncSpan()
        recyclerView.addOnLayoutChangeListener { _: View, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                syncSpan()
            }
        }
    }
}
