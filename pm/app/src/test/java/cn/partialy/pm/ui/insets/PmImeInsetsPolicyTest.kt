package cn.partialy.pm.ui.insets

import org.junit.Assert.assertEquals
import org.junit.Test

class PmImeInsetsPolicyTest {

    @Test
    fun occlusionAndExtraImeCoverEdgeCases() {
        assertEquals(0, PmImeInsetsPolicy.computeOcclusion(navBottomPx = 0, imeBottomPx = 0))
        assertEquals(0, PmImeInsetsPolicy.computeExtraIme(navBottomPx = 0, imeBottomPx = 0))

        // nav = 0, ime > 0
        assertEquals(640, PmImeInsetsPolicy.computeOcclusion(navBottomPx = 0, imeBottomPx = 640))
        assertEquals(640, PmImeInsetsPolicy.computeExtraIme(navBottomPx = 0, imeBottomPx = 640))

        // ime < nav（例如弹出早期帧或仅导航栏可见）
        assertEquals(120, PmImeInsetsPolicy.computeOcclusion(navBottomPx = 120, imeBottomPx = 48))
        assertEquals(0, PmImeInsetsPolicy.computeExtraIme(navBottomPx = 120, imeBottomPx = 48))

        // ime > nav
        assertEquals(780, PmImeInsetsPolicy.computeOcclusion(navBottomPx = 120, imeBottomPx = 780))
        assertEquals(660, PmImeInsetsPolicy.computeExtraIme(navBottomPx = 120, imeBottomPx = 780))

        // 防御性负值输入
        assertEquals(0, PmImeInsetsPolicy.computeOcclusion(navBottomPx = -10, imeBottomPx = -5))
        assertEquals(0, PmImeInsetsPolicy.computeExtraIme(navBottomPx = -10, imeBottomPx = -5))
    }

    @Test
    fun targetBottomPaddingPreservesInitialPaddingAndSemantics() {
        // EXTRA_OVER_NAV：导航栏由页面底栏负责，根只补 max(0, ime - nav)
        assertEquals(
            24,
            PmImeInsetsPolicy.computeTargetBottomPadding(
                initialBottomPaddingPx = 24,
                paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
                navBottomPx = 96,
                imeBottomPx = 0,
            ),
        )
        assertEquals(
            24 + 604,
            PmImeInsetsPolicy.computeTargetBottomPadding(
                initialBottomPaddingPx = 24,
                paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
                navBottomPx = 96,
                imeBottomPx = 700,
            ),
        )

        // MAX_WITH_NAV：根同时拥有导航栏与 IME 所有权
        assertEquals(
            24 + 96,
            PmImeInsetsPolicy.computeTargetBottomPadding(
                initialBottomPaddingPx = 24,
                paddingMode = PmImePaddingMode.MAX_WITH_NAV,
                navBottomPx = 96,
                imeBottomPx = 0,
            ),
        )
        assertEquals(
            24 + 700,
            PmImeInsetsPolicy.computeTargetBottomPadding(
                initialBottomPaddingPx = 24,
                paddingMode = PmImePaddingMode.MAX_WITH_NAV,
                navBottomPx = 96,
                imeBottomPx = 700,
            ),
        )

        // NONE：始终保持初始 padding
        assertEquals(
            24,
            PmImeInsetsPolicy.computeTargetBottomPadding(
                initialBottomPaddingPx = 24,
                paddingMode = PmImePaddingMode.NONE,
                navBottomPx = 96,
                imeBottomPx = 700,
            ),
        )
    }

    @Test
    fun sheetHeightLimitRespectsStatusBarAndAvoidsDoubleDeduction() {
        // 2400px 屏高，状态栏 120px，90% 目标 = 2160px，可用 = 2280px -> 取 2160px
        assertEquals(
            2160,
            PmImeInsetsPolicy.computeSheetHeightLimitPx(
                windowHeightPx = 2400,
                statusBarTopPx = 120,
                imeBottomPx = 800,
                fraction = 0.90f,
                deductIme = false,
            ),
        )

        // 横屏小高度：1000px 屏高，状态栏 150px，90% = 900px > 可用 850px -> 钳制到 850px，绝不顶出状态栏
        assertEquals(
            850,
            PmImeInsetsPolicy.computeSheetHeightLimitPx(
                windowHeightPx = 1000,
                statusBarTopPx = 150,
                imeBottomPx = 400,
                fraction = 0.90f,
                deductIme = false,
            ),
        )

        // 扣除 IME 模式（未做内部 padding 的独立容器）
        assertEquals(
            450,
            PmImeInsetsPolicy.computeSheetHeightLimitPx(
                windowHeightPx = 1000,
                statusBarTopPx = 150,
                imeBottomPx = 400,
                fraction = 0.85f,
                deductIme = true,
            ),
        )
    }

    @Test
    fun independentWindowUsableHeightDoesNotDoubleSubtractNavigationBar() {
        // 完整坐标系窗口（如 PmMessageHost）：底部遮挡为 max(nav, ime)，不得 nav + ime 重复扣除
        assertEquals(
            2400 - 100 - 800,
            PmImeInsetsPolicy.computeUsableWindowHeightPx(
                windowHeightPx = 2400,
                topInsetPx = 100,
                navBottomPx = 120,
                imeBottomPx = 800,
            ),
        )
        assertEquals(
            2400 - 100 - 120,
            PmImeInsetsPolicy.computeUsableWindowHeightPx(
                windowHeightPx = 2400,
                topInsetPx = 100,
                navBottomPx = 120,
                imeBottomPx = 0,
            ),
        )
    }

    @Test
    fun sheetModesDefaultToAnimatedPaddingWithNavOwnership() {
        assertEquals(
            PmImePaddingMode.MAX_WITH_NAV,
            PmImeInsetsPolicy.defaultPaddingMode(PmImeWindowMode.SHEET_WHOLE_TRANSLATE),
        )
        assertEquals(
            PmImeAnimationStrategy.ANIMATED_PADDING,
            PmImeInsetsPolicy.defaultStrategy(PmImeWindowMode.SHEET_WHOLE_TRANSLATE),
        )
        assertEquals(
            PmImePaddingMode.MAX_WITH_NAV,
            PmImeInsetsPolicy.defaultPaddingMode(PmImeWindowMode.SHEET_INTERNAL_COMPRESS),
        )
        assertEquals(
            PmImeAnimationStrategy.ANIMATED_PADDING,
            PmImeInsetsPolicy.defaultStrategy(PmImeWindowMode.SHEET_INTERNAL_COMPRESS),
        )
    }
}
