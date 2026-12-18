package cn.partialy.pm.ui.insets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PmImeAnimationMathTest {

    @Test
    fun translateDeferredOpenCloseCommitsAtomicallyWithoutBlankGap() {
        val sm = PmImeAnimationStateMachine(
            initialBottomPaddingPx = 16,
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
            strategy = PmImeAnimationStrategy.TRANSLATE_DEFERRED,
        )

        // 初始态：nav=100, ime=0
        val init = sm.onApplyWindowInsets(navBottomPx = 100, imeBottomPx = 0, imeVisible = false)
        assertEquals(16, init.rootPaddingBottomPx)
        assertEquals(0f, init.targetTranslationYPx, 0.001f)

        // 弹出：onPrepare -> onApplyWindowInsets(target=700) -> onStart -> onProgress -> onEnd
        val openGen = sm.onPrepare(hasImeTypeMask = true)!!
        val applyDuringPrepare = sm.onApplyWindowInsets(navBottomPx = 100, imeBottomPx = 700, imeVisible = true)
        // 拦截终态跳变：根 padding 保持初始 16，不提前裁切列表
        assertEquals(16, applyDuringPrepare.rootPaddingBottomPx)
        assertEquals(0f, applyDuringPrepare.targetTranslationYPx, 0.001f)
        assertTrue(applyDuringPrepare.state.animating)

        val startOpen = sm.onStart(openGen)!!
        assertEquals(16, startOpen.rootPaddingBottomPx)
        assertEquals(0f, startOpen.targetTranslationYPx, 0.001f)

        // ime < nav 早期帧：extraIme = 0，底栏不动
        val frameEarly = sm.onProgress(openGen, navBottomPx = 100, frameImeBottomPx = 60, imeVisible = true)!!
        assertEquals(16, frameEarly.rootPaddingBottomPx)
        assertEquals(0f, frameEarly.targetTranslationYPx, 0.001f)

        // 弹出中段：frameIme = 420 -> extraIme = 320，根 padding 仍延后，底栏纯平移 -320
        val frameMid = sm.onProgress(openGen, navBottomPx = 100, frameImeBottomPx = 420, imeVisible = true)!!
        assertEquals(16, frameMid.rootPaddingBottomPx)
        assertEquals(-320f, frameMid.targetTranslationYPx, 0.001f)
        assertEquals(320, frameMid.state.currentExtraImePx)

        // onEnd 同帧落盘最终 padding(16 + 600 = 616) 并清零 translationY
        val endOpen = sm.onEnd(openGen)!!
        assertEquals(616, endOpen.rootPaddingBottomPx)
        assertEquals(0f, endOpen.targetTranslationYPx, 0.001f)
        assertFalse(endOpen.state.animating)

        // 收起：第 0 帧释放根 padding 到 16，同时底栏顶到 -600 防止闪跳
        val closeGen = sm.onPrepare(hasImeTypeMask = true)!!
        val applyBeforeClose = sm.onApplyWindowInsets(navBottomPx = 100, imeBottomPx = 0, imeVisible = false)
        assertEquals(616, applyBeforeClose.rootPaddingBottomPx)

        val startClose = sm.onStart(closeGen)!!
        assertEquals(16, startClose.rootPaddingBottomPx)
        assertEquals(-600f, startClose.targetTranslationYPx, 0.001f)

        val midClose = sm.onProgress(closeGen, navBottomPx = 100, frameImeBottomPx = 250, imeVisible = true)!!
        assertEquals(16, midClose.rootPaddingBottomPx)
        assertEquals(-150f, midClose.targetTranslationYPx, 0.001f)

        val endClose = sm.onEnd(closeGen)!!
        assertEquals(16, endClose.rootPaddingBottomPx)
        assertEquals(0f, endClose.targetTranslationYPx, 0.001f)
        assertFalse(endClose.state.animating)
    }

    @Test
    fun animatedPaddingTracksFrameImeDirectlyWithoutTranslation() {
        val sm = PmImeAnimationStateMachine(
            initialBottomPaddingPx = 20,
            windowMode = PmImeWindowMode.SHEET_INTERNAL_COMPRESS,
            paddingMode = PmImePaddingMode.MAX_WITH_NAV,
            strategy = PmImeAnimationStrategy.ANIMATED_PADDING,
        )

        val steady = sm.onApplyWindowInsets(navBottomPx = 80, imeBottomPx = 0, imeVisible = false)
        assertEquals(100, steady.rootPaddingBottomPx)
        assertEquals(0f, steady.targetTranslationYPx, 0.001f)

        val gen = sm.onPrepare(true)!!
        // 拦截终态跳变
        val intercepted = sm.onApplyWindowInsets(navBottomPx = 80, imeBottomPx = 720, imeVisible = true)
        assertEquals(100, intercepted.rootPaddingBottomPx)

        val start = sm.onStart(gen)!!
        assertEquals(100, start.rootPaddingBottomPx)
        assertEquals(0f, start.targetTranslationYPx, 0.001f)

        val p1 = sm.onProgress(gen, navBottomPx = 80, frameImeBottomPx = 40, imeVisible = true)!!
        assertEquals(100, p1.rootPaddingBottomPx) // max(80, 40) + 20

        val p2 = sm.onProgress(gen, navBottomPx = 80, frameImeBottomPx = 500, imeVisible = true)!!
        assertEquals(520, p2.rootPaddingBottomPx) // max(80, 500) + 20
        assertEquals(0f, p2.targetTranslationYPx, 0.001f)

        val end = sm.onEnd(gen)!!
        assertEquals(740, end.rootPaddingBottomPx) // max(80, 720) + 20
        assertEquals(0f, end.targetTranslationYPx, 0.001f)
        assertFalse(end.state.animating)
    }

    @Test
    fun interruptionAndReversalContinueFromCurrentVisualFrameAndIgnoreStaleEnd() {
        val sm = PmImeAnimationStateMachine(
            initialBottomPaddingPx = 0,
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.MAX_WITH_NAV,
            strategy = PmImeAnimationStrategy.TRANSLATE_DEFERRED,
        )
        sm.onApplyWindowInsets(navBottomPx = 100, imeBottomPx = 0, imeVisible = false)

        // 开始弹出到 800
        val openGen = sm.onPrepare(true)!!
        sm.onApplyWindowInsets(navBottomPx = 100, imeBottomPx = 800, imeVisible = true)
        sm.onStart(openGen)
        sm.onProgress(openGen, navBottomPx = 100, frameImeBottomPx = 450, imeVisible = true)

        // 在 450px 处中途打断反向收起到 0
        val reverseGen = sm.onPrepare(true)!!
        sm.onApplyWindowInsets(navBottomPx = 100, imeBottomPx = 0, imeVisible = false)

        // 旧代次进度与结束必须被忽略，不能清掉新动画状态
        assertNull(sm.onProgress(openGen, navBottomPx = 100, frameImeBottomPx = 800, imeVisible = true))
        assertNull(sm.onEnd(openGen))
        assertTrue(sm.isAnimating)

        // 新代次从当前实时 450px 继续，而非旧终点 800px
        val reverseStart = sm.onStart(reverseGen)!!
        assertEquals(100, reverseStart.rootPaddingBottomPx)
        assertEquals(-350f, reverseStart.targetTranslationYPx, 0.001f)

        val reverseMid = sm.onProgress(reverseGen, navBottomPx = 100, frameImeBottomPx = 200, imeVisible = true)!!
        assertEquals(-100f, reverseMid.targetTranslationYPx, 0.001f)

        val reverseEnd = sm.onEnd(reverseGen)!!
        assertEquals(100, reverseEnd.rootPaddingBottomPx)
        assertEquals(0f, reverseEnd.targetTranslationYPx, 0.001f)
        assertFalse(reverseEnd.state.animating)
    }

    @Test
    fun noAnimationAndFloatingKeyboardFallbackCleanly() {
        val sm = PmImeAnimationStateMachine(
            initialBottomPaddingPx = 12,
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
            strategy = PmImeAnimationStrategy.TRANSLATE_DEFERRED,
        )

        // 无动画回调直接收终态（例如系统关闭动画）
        val direct = sm.onApplyWindowInsets(navBottomPx = 80, imeBottomPx = 680, imeVisible = true)
        assertEquals(612, direct.rootPaddingBottomPx)
        assertEquals(0f, direct.targetTranslationYPx, 0.001f)
        assertTrue(direct.state.imeVisible)
        assertFalse(direct.state.animating)

        // 浮动/硬件键盘：visible=true 但 bottom=0，几何不得猜高度，仅 HIDE_ON_IME 感知 visible
        val floating = sm.onApplyWindowInsets(navBottomPx = 80, imeBottomPx = 0, imeVisible = true)
        assertEquals(12, floating.rootPaddingBottomPx)
        assertEquals(0, floating.state.currentExtraImePx)
        assertTrue(floating.hideTargets)
        assertTrue(floating.state.imeVisible)
    }

    @Test
    fun nonImeAnimationPrepareIsIgnored() {
        val sm = PmImeAnimationStateMachine(
            initialBottomPaddingPx = 0,
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
        )
        assertNull(sm.onPrepare(hasImeTypeMask = false))
        assertEquals(0L, sm.generation)
        assertFalse(sm.isAnimating)
    }

    @Test
    fun sheetWholeTranslateUsesZeroTranslationAnimatedPaddingWithoutEndJump() {
        val sm = PmImeAnimationStateMachine(
            initialBottomPaddingPx = 24,
            windowMode = PmImeWindowMode.SHEET_WHOLE_TRANSLATE,
        )

        val init = sm.onApplyWindowInsets(navBottomPx = 80, imeBottomPx = 0, imeVisible = false)
        assertEquals(104, init.rootPaddingBottomPx)
        assertEquals(0f, init.targetTranslationYPx, 0.001f)

        val gen = sm.onPrepare(hasImeTypeMask = true)!!
        val intercepted = sm.onApplyWindowInsets(navBottomPx = 80, imeBottomPx = 680, imeVisible = true)
        assertEquals(104, intercepted.rootPaddingBottomPx)
        assertEquals(0f, intercepted.targetTranslationYPx, 0.001f)

        val start = sm.onStart(gen)!!
        assertEquals(104, start.rootPaddingBottomPx)
        assertEquals(0f, start.targetTranslationYPx, 0.001f)

        val mid = sm.onProgress(gen, navBottomPx = 80, frameImeBottomPx = 400, imeVisible = true)!!
        assertEquals(424, mid.rootPaddingBottomPx)
        assertEquals(0f, mid.targetTranslationYPx, 0.001f)

        val finalFrame = sm.onProgress(gen, navBottomPx = 80, frameImeBottomPx = 680, imeVisible = true)!!
        val end = sm.onEnd(gen)!!
        // 末帧与 onEnd 稳态完全一致，无平移归零造成的闪跳或回弹
        assertEquals(finalFrame.rootPaddingBottomPx, end.rootPaddingBottomPx)
        assertEquals(704, end.rootPaddingBottomPx)
        assertEquals(0f, end.targetTranslationYPx, 0.001f)
        assertFalse(end.state.animating)
    }

    @Test
    fun reconfigureUpdatesInitialBottomPaddingBaselineForNewTarget() {
        val sm = PmImeAnimationStateMachine(
            initialBottomPaddingPx = 12,
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.MAX_WITH_NAV,
            strategy = PmImeAnimationStrategy.ANIMATED_PADDING,
        )
        sm.onApplyWindowInsets(navBottomPx = 60, imeBottomPx = 500, imeVisible = true)

        val reconfigured = sm.reconfigure(initialBottomPaddingPx = 36)
        assertEquals(36, sm.initialBottomPaddingPx)
        assertEquals(536, reconfigured.rootPaddingBottomPx)
    }
}
