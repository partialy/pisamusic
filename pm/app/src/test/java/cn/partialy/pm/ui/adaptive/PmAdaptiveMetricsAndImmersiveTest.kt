package cn.partialy.pm.ui.adaptive

import cn.partialy.pm.ui.player.controller.LandscapeImmersiveStateMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class PmAdaptiveMetricsAndImmersiveTest {
    @Test
    fun drawerReservesOnlyTheOverlappingChromeAboveExistingSpace() {
        val narrowDrawerLeft = 800 - PmAdaptiveMetrics.computeActivityDrawerWidthPx(800, 1f)
        assertEquals(
            130,
            PmAdaptiveMetrics.computeDrawerBottomOverlapPx(narrowDrawerLeft, 492f, 140, 16, 6),
        )

        val wideDrawerLeft = 1000 - PmAdaptiveMetrics.computeActivityDrawerWidthPx(1000, 1f)
        assertEquals(
            0,
            PmAdaptiveMetrics.computeDrawerBottomOverlapPx(wideDrawerLeft, 505f, 140, 16, 6),
        )
        assertEquals(
            0,
            PmAdaptiveMetrics.computeDrawerBottomOverlapPx(narrowDrawerLeft, 492f, 10, 16, 6),
        )
        assertEquals(
            50,
            PmAdaptiveMetrics.computeDrawerBottomOverlapPx(narrowDrawerLeft, 492f, 140, 16 + 80, 6),
        )
    }


    @Test
    fun portraitAlwaysKeepsPhoneSpanAndDisablesWideOverrides() {
        val density = 2f
        // 平板竖屏 720x960 dp：保持手机列数且不启用宽屏底窗限宽
        assertEquals(
            3,
            PmAdaptiveMetrics.computeGridSpanCount(
                containerWidthPx = (720 * density).toInt(),
                isLandscape = false,
                density = density,
                portraitSpan = 3,
                minCardWidthDp = 152,
            ),
        )
        assertFalse(PmAdaptiveMetrics.isWideLandscape((720 * density).toInt(), (960 * density).toInt(), density))
        assertEquals(-1, PmAdaptiveMetrics.computeBottomSheetMaxWidthPx((720 * density).toInt(), (960 * density).toInt(), density))
    }

    @Test
    fun landscapeExpandsGridAndCapsHorizontalCardsAndSheets() {
        val density = 2f
        // 1100dp 横屏宽容器：1100 / 152 = 7 -> 封顶 6 列
        assertEquals(
            6,
            PmAdaptiveMetrics.computeGridSpanCount(
                containerWidthPx = (1100 * density).toInt(),
                isLandscape = true,
                density = density,
                portraitSpan = 3,
                minCardWidthDp = 152,
            ),
        )
        // 平行双栏左栏 460dp：460 / 152 = 3 列
        assertEquals(
            3,
            PmAdaptiveMetrics.computeGridSpanCount(
                containerWidthPx = (460 * density).toInt(),
                isLandscape = true,
                density = density,
                portraitSpan = 3,
                minCardWidthDp = 152,
            ),
        )
        // 横向歌曲卡片在横屏封顶 340dp
        assertEquals(
            (340 * density).toInt(),
            PmAdaptiveMetrics.computeHorizontalCardWidthPx(
                containerWidthPx = (1100 * density).toInt(),
                isLandscape = true,
                density = density,
                portraitFraction = 0.9f,
                landscapeMaxWidthDp = PmAdaptiveMetrics.HORIZONTAL_SONG_CARD_MAX_WIDTH_DP,
            ),
        )
        // 宽屏横屏 BottomSheet 限宽 560dp，侧栏限宽 380dp
        assertEquals(
            (560 * density).toInt(),
            PmAdaptiveMetrics.computeBottomSheetMaxWidthPx((1100 * density).toInt(), (700 * density).toInt(), density),
        )
        assertEquals(
            (380 * density).toInt(),
            PmAdaptiveMetrics.computeWideDrawerWidthPx((1100 * density).toInt(), density),
        )
        // 横屏右侧拉栏宽度：min(windowWidth * 48%, 400dp)，手机横屏 840dp -> 400dp；小屏 520dp -> 280dp
        assertEquals(
            (400 * density).toInt(),
            PmAdaptiveMetrics.computeSideSheetWidthPx((840 * density).toInt(), density),
        )
        assertEquals(
            (280 * density).toInt(),
            PmAdaptiveMetrics.computeSideSheetWidthPx((520 * density).toInt(), density),
        )
    }

    @Test
    fun landscapeCoverSizeIsFixedAndVerticalTranslationMatchesAllThreeStates() {
        val density = 2f
        val phoneCover = PmAdaptiveMetrics.computeFixedLandscapeCoverSizePx(
            columnWidthPx = (340 * density).toInt(),
            rootHeightPx = (392 * density).toInt(),
            density = density,
            isCompactHeight = true,
        )
        val padCover = PmAdaptiveMetrics.computeFixedLandscapeCoverSizePx(
            columnWidthPx = (460 * density).toInt(),
            rootHeightPx = (680 * density).toInt(),
            density = density,
            isCompactHeight = false,
        )
        assertTrue(padCover > phoneCover)

        // 校验封面位移方向：
        // 1) 展开四周 UI（常规态）：位于顶底栏之间居中（正偏移）
        // 2) 沉浸态 + 显示播控：整体上移至 translationY = 0（让封面+底部播控一起居中）
        // 3) 沉浸态 + 隐藏播控：整体下移至 +halfMini（仅封面+信息在全屏居中）
        val tyNormal = PmAdaptiveMetrics.computeLandscapeCoverTranslationY(
            rootHeightPx = 392,
            headerHeightPx = 44,
            bottomChromeHeightPx = 84,
            miniControlsTotalHeightPx = 92,
            isImmersive = false,
            showImmersiveControls = true,
        )
        val tyImmersiveWithControls = PmAdaptiveMetrics.computeLandscapeCoverTranslationY(
            rootHeightPx = 392,
            headerHeightPx = 44,
            bottomChromeHeightPx = 84,
            miniControlsTotalHeightPx = 92,
            isImmersive = true,
            showImmersiveControls = true,
        )
        val tyImmersivePure = PmAdaptiveMetrics.computeLandscapeCoverTranslationY(
            rootHeightPx = 392,
            headerHeightPx = 44,
            bottomChromeHeightPx = 84,
            miniControlsTotalHeightPx = 92,
            isImmersive = true,
            showImmersiveControls = false,
        )
        assertEquals(26f, tyNormal, 0.01f)
        assertEquals(0f, tyImmersiveWithControls, 0.01f)
        assertEquals(46f, tyImmersivePure, 0.01f)
        assertTrue(tyImmersiveWithControls < tyNormal)
        assertTrue(tyImmersivePure > tyNormal)
    }

    @Test
    fun immersiveStateMachineHandlesAutoTimeoutManualTapAndMiniControls() {
        val sm = LandscapeImmersiveStateMachine(autoImmersiveEnabled = true, showImmersiveControls = true)
        assertTrue(sm.shouldScheduleAutoTimer)
        assertFalse(sm.isImmersive)
        assertFalse(sm.shouldShowMiniControlsUnderCover)

        // 5s 到时自动进入沉浸式，并展示封面下精简控件
        assertTrue(sm.onAutoTimeout())
        assertTrue(sm.isImmersive)
        assertTrue(sm.shouldShowMiniControlsUnderCover)
        assertFalse(sm.shouldScheduleAutoTimer)

        // 沉浸态操作封面下精简播控，不退出沉浸式
        assertTrue(sm.onImmersiveMiniControlInteraction())
        assertTrue(sm.isImmersive)

        // 轻触空白处退出沉浸式
        assertTrue(sm.onBlankSpaceTapped())
        assertFalse(sm.isImmersive)
        assertTrue(sm.shouldScheduleAutoTimer)

        // 关闭自动进入沉浸式后：不再调度 5s 定时，但仍可点击空白处手动进入沉浸式
        sm.updateSettings(autoImmersive = false, showControls = false)
        assertFalse(sm.shouldScheduleAutoTimer)
        assertFalse(sm.onAutoTimeout())
        assertTrue(sm.onBlankSpaceTapped())
        assertTrue(sm.isImmersive)
        assertFalse(sm.shouldShowMiniControlsUnderCover)

        // 弹窗阻塞期间不允许自动或手动进入
        sm.exitImmersive()
        sm.updateSettings(autoImmersive = true, showControls = true)
        sm.setOverlayBlocking(true)
        assertFalse(sm.shouldScheduleAutoTimer)
        assertFalse(sm.onAutoTimeout())
        assertFalse(sm.onBlankSpaceTapped())
        sm.setOverlayBlocking(false)
        assertTrue(sm.shouldScheduleAutoTimer)
    }

    @Test
    fun homeRefreshedAdaptiveRulesMatchPhoneTabletAndSplitPanes() {
        val density = 2f

        // 推荐歌单行数：竖屏 2 行，平板横屏(680dp 高) 2 行，仅手机横屏(392dp 高) 1 行
        assertEquals(2, PmAdaptiveMetrics.computeHomeRecommendPlaylistSpanCount((900 * density).toInt(), isLandscape = false, density = density))
        assertEquals(2, PmAdaptiveMetrics.computeHomeRecommendPlaylistSpanCount((680 * density).toInt(), isLandscape = true, density = density))
        assertEquals(1, PmAdaptiveMetrics.computeHomeRecommendPlaylistSpanCount((392 * density).toInt(), isLandscape = true, density = density))

        // 歌曲区块行数：竖屏 6 行，横屏统一 3 行
        assertEquals(6, PmAdaptiveMetrics.computeHomeSongGridSpanCount(isLandscape = false))
        assertEquals(3, PmAdaptiveMetrics.computeHomeSongGridSpanCount(isLandscape = true))

        // 焦点区横屏双栏：横屏宽容器开启；平板 P1 平行分栏左栏(460dp)自动退回竖向 1+2；竖屏不启用
        assertTrue(PmAdaptiveMetrics.shouldUseHomeLandscapeFeatureSplit((760 * density).toInt(), isLandscape = true, density = density))
        assertFalse(PmAdaptiveMetrics.shouldUseHomeLandscapeFeatureSplit((460 * density).toInt(), isLandscape = true, density = density))
        assertFalse(PmAdaptiveMetrics.shouldUseHomeLandscapeFeatureSplit((760 * density).toInt(), isLandscape = false, density = density))

        // 焦点区尺寸比例：手机横屏与平板横屏都留足右侧双卡宽度且每日推荐卡不拉爆高度
        val phoneHero = PmAdaptiveMetrics.computeHomeFeatureSplitMetrics(
            contentWidthPx = (740 * density).toInt(),
            density = density,
            gapPx = (10 * density).toInt(),
            isCompactHeight = true,
        )
        val tabletHero = PmAdaptiveMetrics.computeHomeFeatureSplitMetrics(
            contentWidthPx = (1060 * density).toInt(),
            density = density,
            gapPx = (10 * density).toInt(),
            isCompactHeight = false,
        )
        assertTrue(phoneHero.rowHeightPx in (120 * density).toInt()..(144 * density).toInt())
        assertTrue(tabletHero.rowHeightPx in (140 * density).toInt()..(168 * density).toInt())
        assertTrue(tabletHero.dailyCardWidthPx > phoneHero.dailyCardWidthPx)
        assertTrue((740 * density).toInt() - phoneHero.dailyCardWidthPx - (10 * density).toInt() >= (192 * density).toInt())

        // 云盘 Tab 双栏：宽屏横屏(>=600dp)启用双栏；P1 平行分栏窄栏(460dp)与竖屏退回单列
        assertTrue(PmAdaptiveMetrics.shouldUseCloudTwoColumn((760 * density).toInt(), isLandscape = true, density = density))
        assertFalse(PmAdaptiveMetrics.shouldUseCloudTwoColumn((460 * density).toInt(), isLandscape = true, density = density))
        assertFalse(PmAdaptiveMetrics.shouldUseCloudTwoColumn((760 * density).toInt(), isLandscape = false, density = density))
    }

    @Test
    fun settingsAdaptiveCenteredWidthAndTwoColumnRulesWorkAcrossFormFactors() {
        val density = 2f

        // 竖屏：即使平板竖屏(800dp)也仅保留安全区，零额外居中留白
        assertEquals(
            12 to 12,
            PmAdaptiveMetrics.computeCenteredHorizontalPaddingPx(
                containerWidthPx = (800 * density).toInt(),
                safeLeftPx = 12,
                safeRightPx = 12,
                isLandscape = false,
                density = density,
                maxContentWidthDp = PmAdaptiveMetrics.SETTINGS_CONTENT_MAX_WIDTH_DP,
            ),
        )

        // 横屏宽屏子设置页（如 1097dp，限宽 720dp，含左侧挖孔 48px）：安全区内对称居中
        val (subLeft, subRight) = PmAdaptiveMetrics.computeCenteredHorizontalPaddingPx(
            containerWidthPx = (1100 * density).toInt(),
            safeLeftPx = 48,
            safeRightPx = 0,
            isLandscape = true,
            density = density,
            maxContentWidthDp = PmAdaptiveMetrics.SETTINGS_CONTENT_MAX_WIDTH_DP,
        )
        // usable = 2200 - 48 = 2152, max = 1440, extraEach = (2152 - 1440) / 2 = 356
        assertEquals(48 + 356, subLeft)
        assertEquals(356, subRight)

        // 横屏系统双栏右子栏(680dp <= 720dp)：零额外留白
        assertEquals(
            0 to 0,
            PmAdaptiveMetrics.computeCenteredHorizontalPaddingPx(
                containerWidthPx = (680 * density).toInt(),
                safeLeftPx = 0,
                safeRightPx = 0,
                isLandscape = true,
                density = density,
                maxContentWidthDp = PmAdaptiveMetrics.SETTINGS_CONTENT_MAX_WIDTH_DP,
            ),
        )

        // 设置首页居中限宽 960dp（1100dp 宽 -> 每侧留白 70dp = 140px）
        assertEquals(
            140 to 140,
            PmAdaptiveMetrics.computeCenteredHorizontalPaddingPx(
                containerWidthPx = (1100 * density).toInt(),
                safeLeftPx = 0,
                safeRightPx = 0,
                isLandscape = true,
                density = density,
                maxContentWidthDp = PmAdaptiveMetrics.SETTINGS_HOME_MAX_WIDTH_DP,
            ),
        )

        // 设置首页双栏阈值：横屏 >= 680dp 开启，分屏窄左栏(417dp)与竖屏关闭
        assertTrue(PmAdaptiveMetrics.shouldUseSettingsHomeTwoColumn((960 * density).toInt(), isLandscape = true, density = density))
        assertTrue(PmAdaptiveMetrics.shouldUseSettingsHomeTwoColumn((680 * density).toInt(), isLandscape = true, density = density))
        assertFalse(PmAdaptiveMetrics.shouldUseSettingsHomeTwoColumn((417 * density).toInt(), isLandscape = true, density = density))
        assertFalse(PmAdaptiveMetrics.shouldUseSettingsHomeTwoColumn((960 * density).toInt(), isLandscape = false, density = density))
    }

    @Test
    fun activityEmbeddingDividerAttributesUseOpaqueColors() {
        val lightColor = PmActivityEmbedding.resolveSplitDividerColor(isNight = false)
        val darkColor = PmActivityEmbedding.resolveSplitDividerColor(isNight = true)
        assertEquals(0xFF, lightColor ushr 24)
        assertEquals(0xFF, darkColor ushr 24)
        // 验证 AndroidX DividerAttributes 校验通过且不抛 IllegalArgumentException
        val lightDivider = PmActivityEmbedding.buildDividerAttributes(isNight = false)
        val darkDivider = PmActivityEmbedding.buildDividerAttributes(isNight = true)
        assertEquals(1, lightDivider.widthDp)
        assertEquals(1, darkDivider.widthDp)
        assertEquals(lightColor, lightDivider.color)
        assertEquals(darkColor, darkDivider.color)
    }

    @Test
    fun bottomChromeWidthPlaylistSquareHeightAndMineAdaptiveRules() {
        val density = 2f

        // 底部导航栏横屏最大宽度收敛至 480dp
        assertEquals(480f, PmAdaptiveMetrics.BOTTOM_CHROME_MAX_WIDTH_DP, 0.001f)

        // 首页推荐歌单在横屏与平板平行双栏左窄栏(460dp，isLandscape=false 且 isTablet=true)均按 1:1 封面反推行高，避免压扁
        val tabletCardW = PmAdaptiveMetrics.computeHomeRecommendPlaylistCardWidthPx(
            containerWidthPx = (1097 * density).toInt(),
            isLandscape = true,
            isTablet = true,
            density = density,
        )
        val splitLeftPaneCardW = PmAdaptiveMetrics.computeHomeRecommendPlaylistCardWidthPx(
            containerWidthPx = (460 * density).toInt(),
            isLandscape = false,
            isTablet = true,
            density = density,
        )
        assertEquals((136 * density).toInt(), tabletCardW)
        assertEquals((136 * density).toInt(), splitLeftPaneCardW)
        val oneRowH = PmAdaptiveMetrics.computeHomeRecommendPlaylistStripHeightPx(tabletCardW, spanCount = 1, density = density)
        val twoRowH = PmAdaptiveMetrics.computeHomeRecommendPlaylistStripHeightPx(splitLeftPaneCardW, spanCount = 2, density = density)
        // 封面宽 128dp + 垂直非封面占用 56dp = 184dp/行 -> 封面严格接近 1:1 正方形
        assertEquals((184 * density).toInt(), oneRowH)
        assertEquals((368 * density).toInt(), twoRowH)

        // 平板形态与顶/底栏切页收缩避让开关：平板(短边 >= 600dp)关闭，手机(短边 < 600dp)保留
        assertTrue(PmAdaptiveMetrics.isTabletByShortestEdgePx((617 * density).toInt(), density))
        assertFalse(PmAdaptiveMetrics.isTabletByShortestEdgePx((393 * density).toInt(), density))
        assertTrue(PmAdaptiveMetrics.shouldDisablePageChromeTransition(isTablet = true))
        assertFalse(PmAdaptiveMetrics.shouldDisablePageChromeTransition(isTablet = false))

        // 「我的」页横屏大屏布局规则：平板(1097dp) 3列+Bento+横排头图，手机横屏(840dp) 2列+Bento+横排头图，P1分栏窄左栏(460dp)与竖屏回退单列
        assertTrue(PmAdaptiveMetrics.shouldUseMineWideHero((1097 * density).toInt(), isLandscape = true, density = density))
        assertTrue(PmAdaptiveMetrics.shouldUseMineWideHero((840 * density).toInt(), isLandscape = true, density = density))
        assertFalse(PmAdaptiveMetrics.shouldUseMineWideHero((460 * density).toInt(), isLandscape = true, density = density))
        assertFalse(PmAdaptiveMetrics.shouldUseMineWideHero((800 * density).toInt(), isLandscape = false, density = density))

        assertTrue(PmAdaptiveMetrics.shouldUseMineBentoCards((1097 * density).toInt(), isLandscape = true, density = density))
        assertTrue(PmAdaptiveMetrics.shouldUseMineBentoCards((840 * density).toInt(), isLandscape = true, density = density))
        assertFalse(PmAdaptiveMetrics.shouldUseMineBentoCards((460 * density).toInt(), isLandscape = true, density = density))
        assertFalse(PmAdaptiveMetrics.shouldUseMineBentoCards((800 * density).toInt(), isLandscape = false, density = density))

        assertEquals(3, PmAdaptiveMetrics.computeMinePlaylistSpanCount((1097 * density).toInt(), isLandscape = true, density = density))
        assertEquals(2, PmAdaptiveMetrics.computeMinePlaylistSpanCount((680 * density).toInt(), isLandscape = true, density = density))
        assertEquals(2, PmAdaptiveMetrics.computeMinePlaylistSpanCount((840 * density).toInt(), isLandscape = true, density = density))
        assertEquals(1, PmAdaptiveMetrics.computeMinePlaylistSpanCount((460 * density).toInt(), isLandscape = true, density = density))
        assertEquals(1, PmAdaptiveMetrics.computeMinePlaylistSpanCount((800 * density).toInt(), isLandscape = false, density = density))

        // 「我的」平板双栏断点：仅横屏且 w >= 720dp、h >= 500dp 开启；手机横屏(840x392)与竖屏不开启
        assertTrue(PmAdaptiveMetrics.shouldUseMineDualPane((1097 * density).toInt(), (617 * density).toInt(), isLandscape = true, density = density))
        assertFalse(PmAdaptiveMetrics.shouldUseMineDualPane((840 * density).toInt(), (392 * density).toInt(), isLandscape = true, density = density))
        assertFalse(PmAdaptiveMetrics.shouldUseMineDualPane((617 * density).toInt(), (1097 * density).toInt(), isLandscape = false, density = density))

        // 透明 Activity 侧栏抽屉宽度：默认 430dp，支持固定 dp 与窗口占比，均受窗口 90% 上限约束
        assertEquals((430 * density).toInt(), PmAdaptiveMetrics.computeActivityDrawerWidthPx((1097 * density).toInt(), density))
        assertEquals((400 * 0.90f * density).toInt(), PmAdaptiveMetrics.computeActivityDrawerWidthPx((400 * density).toInt(), density))
        assertEquals(
            (780 * density).toInt(),
            PmAdaptiveMetrics.computeActivityDrawerWidthPx(
                (1097 * density).toInt(),
                density,
                PmAdaptiveMetrics.ActivityDrawerWidth.FixedDp(780f),
            ),
        )
        assertEquals(
            (800 * 0.90f * density).toInt(),
            PmAdaptiveMetrics.computeActivityDrawerWidthPx(
                (800 * density).toInt(),
                density,
                PmAdaptiveMetrics.ActivityDrawerWidth.FixedDp(800f),
            ),
        )
        assertEquals(
            ((1097 * density).toInt() * 0.75f).roundToInt(),
            PmAdaptiveMetrics.computeActivityDrawerWidthPx(
                (1097 * density).toInt(),
                density,
                PmAdaptiveMetrics.ActivityDrawerWidth.Fraction(0.75f),
            ),
        )
        assertEquals(
            ((1097 * density).toInt() * 0.90f).roundToInt(),
            PmAdaptiveMetrics.computeActivityDrawerWidthPx(
                (1097 * density).toInt(),
                density,
                PmAdaptiveMetrics.ActivityDrawerWidth.Fraction(0.95f),
            ),
        )

        // 平板「我的」歌单封面画廊列数：1025dp -> 6 列，888dp -> 5 列，648dp -> 4 列
        assertEquals(6, PmAdaptiveMetrics.computeMineTabletGallerySpanCount((1025 * density).toInt(), density))
        assertEquals(5, PmAdaptiveMetrics.computeMineTabletGallerySpanCount((888 * density).toInt(), density))

        // 平板横屏首页焦点区三卡同行判定与比例计算
        assertTrue(PmAdaptiveMetrics.shouldUseHomeTabletThreeCardRow((1097 * density).toInt(), (617 * density).toInt(), isLandscape = true, density = density))
        assertFalse(PmAdaptiveMetrics.shouldUseHomeTabletThreeCardRow((840 * density).toInt(), (392 * density).toInt(), isLandscape = true, density = density))
        assertFalse(PmAdaptiveMetrics.shouldUseHomeTabletThreeCardRow((617 * density).toInt(), (1097 * density).toInt(), isLandscape = false, density = density))
        val threeCard = PmAdaptiveMetrics.computeHomeTabletThreeCardMetrics(
            contentWidthPx = (1025 * density).toInt(),
            density = density,
            gapPx = (14 * density).toInt(),
        )
        assertTrue(threeCard.rowHeightPx in (136 * density).toInt()..(162 * density).toInt())
        val remainingForPair = (1025 * density).toInt() - threeCard.dailyCardWidthPx - (28 * density).toInt()
        assertTrue(remainingForPair >= (352 * density).toInt())
        assertEquals(4, PmAdaptiveMetrics.computeMineTabletGallerySpanCount((648 * density).toInt(), density))
    }

    @Test
    fun tabletWideHorizontalPaddingMatchesHomeBreakpoint() {
        val density = 2f
        assertEquals(36, PmAdaptiveMetrics.TABLET_WIDE_HORIZONTAL_PADDING_DP)
        assertTrue(
            PmAdaptiveMetrics.shouldUseTabletWideHorizontalPadding(
                containerWidthPx = (960 * density).toInt(),
                windowHeightPx = (600 * density).toInt(),
                isLandscape = true,
                density = density,
            ),
        )
        assertFalse(
            PmAdaptiveMetrics.shouldUseTabletWideHorizontalPadding(
                containerWidthPx = (800 * density).toInt(),
                windowHeightPx = (390 * density).toInt(),
                isLandscape = true,
                density = density,
            ),
        )
        assertFalse(
            PmAdaptiveMetrics.shouldUseTabletWideHorizontalPadding(
                containerWidthPx = (600 * density).toInt(),
                windowHeightPx = (960 * density).toInt(),
                isLandscape = false,
                density = density,
            ),
        )
        assertFalse(
            PmAdaptiveMetrics.shouldUseTabletWideHorizontalPadding(
                containerWidthPx = (420 * density).toInt(),
                windowHeightPx = (600 * density).toInt(),
                isLandscape = true,
                density = density,
            ),
        )
    }
}
