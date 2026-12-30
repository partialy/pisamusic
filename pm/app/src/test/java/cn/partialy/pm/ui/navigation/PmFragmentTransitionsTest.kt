package cn.partialy.pm.ui.navigation

import android.view.View
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PmFragmentTransitionsTest {

    private val dummySpecA = object : PmFragmentTransitionSpec {
        override val enterDurationMs: Long = 180L
        override val exitDurationMs: Long = 160L
        override fun applyFrame(frontView: View, backView: View?, progress: Float, isPush: Boolean, containerWidthPx: Int) = Unit
        override fun resetView(view: View) = Unit
    }

    private val dummySpecB = object : PmFragmentTransitionSpec {
        override val enterDurationMs: Long = 240L
        override val exitDurationMs: Long = 200L
        override fun applyFrame(frontView: View, backView: View?, progress: Float, isPush: Boolean, containerWidthPx: Int) = Unit
        override fun resetView(view: View) = Unit
    }

    @After
    fun tearDown() {
        PmFragmentTransitions.defaultSpec = HyperOsSpringSlideTransitionSpec
        PmFragmentTransitions.clearOverrides()
    }

    @Test
    fun resolveUsesPriorityOrder() {
        assertSame(HyperOsSpringSlideTransitionSpec, PmFragmentTransitions.resolve("kg_playlist_detail"))

        PmFragmentTransitions.defaultSpec = dummySpecA
        assertSame(dummySpecA, PmFragmentTransitions.resolve("kg_playlist_detail"))

        PmFragmentTransitions.register("kg_playlist_detail", dummySpecB)
        assertSame(dummySpecB, PmFragmentTransitions.resolve("kg_playlist_detail"))
        assertSame(dummySpecA, PmFragmentTransitions.resolve("wy_playlist_detail"))

        val explicit = DefaultSlideFragmentTransitionSpec
        assertSame(explicit, PmFragmentTransitions.resolve("kg_playlist_detail", overrideSpec = explicit))

        PmFragmentTransitions.unregister("kg_playlist_detail")
        assertSame(dummySpecA, PmFragmentTransitions.resolve("kg_playlist_detail"))
    }

    @Test
    fun hyperOsSpringSpecMatchesRecordedCurveAndSymmetry() {
        val spec = HyperOsSpringSlideTransitionSpec
        assertEquals(500L, spec.enterDurationMs)
        assertEquals(500L, spec.exitDurationMs)
        assertTrue(spec.useLinearTime)

        // 对照录屏 120Hz 实测关键采样点
        assertEquals(0f, spec.evaluateSpringProgress(0f), 0.0001f)
        assertEquals(0.139f, spec.evaluateSpringProgress(41.7f / 500f), 0.005f)
        assertEquals(0.516f, spec.evaluateSpringProgress(108.3f / 500f), 0.005f)
        assertEquals(0.920f, spec.evaluateSpringProgress(250f / 500f), 0.005f)
        assertEquals(1f, spec.evaluateSpringProgress(1f), 0.0001f)

        // 退场对称性与遮罩线性联动
        val samples = floatArrayOf(0f, 0.1f, 0.25f, 0.5f, 0.8f, 1f)
        for (raw in samples) {
            val expectedExit = 1f - spec.evaluateSpringProgress(1f - raw)
            assertEquals(expectedExit, spec.resolveEasedProgress(raw, isPush = false), 0.0001f)
            assertEquals(
                0.50f * spec.resolveEasedProgress(raw, isPush = true),
                spec.resolveScrimAlpha(raw, isPush = true),
                0.0001f,
            )
            assertEquals(
                0.50f * spec.resolveEasedProgress(raw, isPush = false),
                spec.resolveScrimAlpha(raw, isPush = false),
                0.0001f,
            )
            assertEquals(
                spec.resolveEasedProgress(raw, isPush = true),
                spec.resolveChromeProgress(raw, isPush = true),
                0.0001f,
            )
        }
    }

    @Test
    fun secondaryPageFragmentDefaultsDoNotPostponeEnter() {
        val page = object : PmSecondaryPageFragment {}
        assertEquals(0L, page.enterTransitionPostponeTimeoutMs)
        assertTrue(page.isSecondaryEnterContentReady)
    }

    @Test
    fun secondaryEnterTransitionDeferrerQueuesDeduplicatesAndResets() {
        val deferrer = SecondaryEnterTransitionDeferrer()
        val page = androidx.fragment.app.Fragment()
        val executed = mutableListOf<String>()

        assertEquals(80L, deferrer.postponeTimeoutMs(hostedInMain = true))
        assertEquals(0L, deferrer.postponeTimeoutMs(hostedInMain = false))

        // 非动画态立即执行
        deferrer.runOrDefer(page, host = null, markReady = false) { executed.add("immediate") }
        assertEquals(listOf("immediate"), executed)
        assertEquals(false, deferrer.isContentReady)

        // 动画飞行期间：普通动作按顺序排队，latest 动作按 key 合并保留最新一次
        deferrer.onTransitionStateChanged(isAnimating = true) { true }
        deferrer.runOrDefer(page, host = null, markReady = false) { executed.add("queued_1") }
        deferrer.runOrDefer(page, host = null, markReady = false) { executed.add("queued_2") }
        deferrer.runOrDeferLatest("state", page, host = null, markReady = false) { executed.add("state_v1") }
        deferrer.runOrDeferLatest("state", page, host = null, markReady = true) { executed.add("state_v2") }
        assertEquals(listOf("immediate"), executed)
        assertTrue(deferrer.isContentReady)

        // 动画结束一次性落地
        deferrer.onTransitionStateChanged(isAnimating = false) { true }
        assertEquals(listOf("immediate", "queued_1", "queued_2", "state_v2"), executed)

        // reset 清空状态与待执行队列
        deferrer.onTransitionStateChanged(isAnimating = true) { true }
        deferrer.runOrDefer(page, host = null) { executed.add("should_not_run") }
        deferrer.reset()
        deferrer.onTransitionStateChanged(isAnimating = false) { true }
        assertEquals(listOf("immediate", "queued_1", "queued_2", "state_v2"), executed)
        assertEquals(false, deferrer.isContentReady)
    }

    @Test
    fun hyperOsSpringScrimForEasedMatchesLinearClamp() {
        val spec = HyperOsSpringSlideTransitionSpec
        assertEquals(0f, spec.resolveScrimAlphaForEased(-0.2f), 0.0001f)
        assertEquals(0.25f, spec.resolveScrimAlphaForEased(0.5f), 0.0001f)
        assertEquals(0.50f, spec.resolveScrimAlphaForEased(1.5f), 0.0001f)

        // 中途折返插值从起点连续过渡到目标
        val start = 0.6f
        val target = 0f
        val midSpring = spec.evaluateSpringProgress(0.5f)
        val mid = start + (target - start) * midSpring
        assertTrue(mid < start && mid > target)
    }

    @Test
    fun firstEnterFrameReanchorTriggersOnlyOnceWhenJumpExceedsThreshold() {
        assertTrue(!MainSecondaryPageNavigator.shouldReanchorFirstEnterFrame(0.03f, alreadyReanchored = false))
        assertTrue(!MainSecondaryPageNavigator.shouldReanchorFirstEnterFrame(0.12f, alreadyReanchored = false))
        assertTrue(MainSecondaryPageNavigator.shouldReanchorFirstEnterFrame(0.13f, alreadyReanchored = false))
        assertTrue(MainSecondaryPageNavigator.shouldReanchorFirstEnterFrame(0.95f, alreadyReanchored = false))
        assertTrue(!MainSecondaryPageNavigator.shouldReanchorFirstEnterFrame(0.95f, alreadyReanchored = true))
    }
}
