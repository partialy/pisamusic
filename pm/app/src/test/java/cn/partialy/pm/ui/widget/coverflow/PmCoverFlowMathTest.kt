package cn.partialy.pm.ui.widget.coverflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PmCoverFlowMathTest {

    @Test
    fun computeCardTransform_centerFlatSidesFoldedAndFarSlotsHidden() {
        val center = PmCoverFlowMath.computeCardTransform(0f)
        assertEquals(1f, center.scale, 0.0001f)
        assertEquals(0f, center.rotationYDeg, 0.0001f)
        assertEquals(0f, center.translationXFactor, 0.0001f)
        assertEquals(1f, center.alpha, 0.0001f)
        assertEquals(1f, center.zFactor, 0.0001f)
        assertEquals(0f, center.shadeAlpha, 0.0001f)
        assertTrue(center.visible)

        val left = PmCoverFlowMath.computeCardTransform(-1f)
        val right = PmCoverFlowMath.computeCardTransform(1f)
        assertTrue(left.rotationYDeg in 22f..26f)
        assertEquals(-left.rotationYDeg, right.rotationYDeg, 0.0001f)
        assertEquals(left.scale, right.scale, 0.0001f)
        assertTrue(left.translationXFactor in 0.16f..0.20f)
        assertEquals(-left.translationXFactor, right.translationXFactor, 0.0001f)
        assertTrue(left.visible)
        assertTrue(right.visible)
        assertTrue(left.shadeAlpha > 0f)

        val farLeft = PmCoverFlowMath.computeCardTransform(-2f)
        val farRight = PmCoverFlowMath.computeCardTransform(2f)
        assertFalse(farLeft.visible)
        assertFalse(farRight.visible)
        assertEquals(0f, farLeft.alpha, 0.0001f)
        assertEquals(0f, farRight.alpha, 0.0001f)
    }

    @Test
    fun indexHelpers_rubberBandAndShortestDeltaWork() {
        assertEquals(-1, PmCoverFlowMath.wrapIndex(0, 0))
        assertEquals(9, PmCoverFlowMath.wrapIndex(-1, 10))
        assertEquals(2, PmCoverFlowMath.wrapIndex(12, 10))

        assertEquals(0, PmCoverFlowMath.clampTarget(-3, 5, loopEnabled = false))
        assertEquals(4, PmCoverFlowMath.clampTarget(9, 5, loopEnabled = false))
        assertEquals(-3, PmCoverFlowMath.clampTarget(-3, 5, loopEnabled = true))

        assertEquals(-0.28f, PmCoverFlowMath.applyEdgeRubberBand(-1f, 5, loopEnabled = false), 0.0001f)
        assertEquals(4.28f, PmCoverFlowMath.applyEdgeRubberBand(5f, 5, loopEnabled = false), 0.0001f)
        assertEquals(-1f, PmCoverFlowMath.applyEdgeRubberBand(-1f, 5, loopEnabled = true), 0.0001f)

        assertEquals(-1f, PmCoverFlowMath.shortestDelta(4, 0f, 5, loopEnabled = true), 0.0001f)
        assertEquals(4f, PmCoverFlowMath.shortestDelta(4, 0f, 5, loopEnabled = false), 0.0001f)
    }

    @Test
    fun realDeviceNormalSwipes_neverTriggerFastMultiStepFling() {
        val density = 3.25f
        // 来自真机 120Hz 实测常规 #1~#5（dx / durationMs 作为平均水平速度，peak 偏保守按 peakTotal 注入）
        val normalSamples = listOf(
            // #1 右滑: dx=166.8dp, duration=177ms, peakTotal=1806dp/s
            Triple(166.8f / 0.177f, 1806f, 1f),
            // #2 右滑: dx=167.1dp, duration=216ms, peakTotal=1671dp/s
            Triple(167.1f / 0.216f, 1671f, 1f),
            // #3 右滑: dx=163.1dp, duration=163ms, peakTotal=1509dp/s
            Triple(163.1f / 0.163f, 1509f, 1f),
            // #4 左滑: dx=-175.4dp, duration=163ms, peakTotal=2525dp/s
            Triple(175.4f / 0.163f, 2525f, -1f),
            // #5 左滑: dx=-169.8dp, duration=193ms, peakTotal=2063dp/s
            Triple(169.8f / 0.193f, 2063f, -1f),
        )

        normalSamples.forEachIndexed { idx, (avgDp, peakDp, dirSign) ->
            val plan = PmCoverFlowMath.planHorizontalSnap(
                currentPos = if (dirSign < 0f) 0.6f else -0.6f,
                startPos = 0f,
                releaseVelocityXPxPerSec = dirSign * avgDp * density,
                peakVelocityXPxPerSec = peakDp * density,
                avgSpeedXPxPerSec = avgDp * density,
                density = density,
                itemCount = 20,
                loopEnabled = true,
                fastScrollEnabled = true,
            )
            assertFalse("normal #${idx + 1} should not trigger fling", plan.isFling)
            assertEquals("normal #${idx + 1} should move exactly 1 card", 1, plan.steps)
        }
    }

    @Test
    fun realDeviceFastSwipes_triggerMultiStepFlingAndScaleWithSpeed() {
        val density = 3.25f
        // 来自真机 120Hz 实测快速 #1~#4（按 dx/durationMs 计算均速，保守使用略低于 peakTotal 的水平峰值）
        val fastSamples = listOf(
            // #1 右滑: dx=232.9dp, duration=95ms, avg=2452dp/s, peak≈4600dp/s
            Triple(232.9f / 0.095f, 4600f, 1f),
            // #2 左滑: dx=-256.0dp, duration=111ms, avg=2306dp/s, peak≈4890dp/s
            Triple(256.0f / 0.111f, 4890f, -1f),
            // #3 右滑: dx=231.7dp, duration=81ms, avg=2860dp/s, peak≈5649dp/s
            Triple(231.7f / 0.081f, 5649f, 1f),
            // #4 左滑: dx=-244.6dp, duration=126ms, avg=1941dp/s, peak≈4130dp/s
            Triple(244.6f / 0.126f, 4130f, -1f),
        )

        val plans = fastSamples.mapIndexed { idx, (avgDp, peakDp, dirSign) ->
            val plan = PmCoverFlowMath.planHorizontalSnap(
                currentPos = if (dirSign < 0f) 0.7f else -0.7f,
                startPos = 0f,
                releaseVelocityXPxPerSec = dirSign * peakDp * 0.75f * density,
                peakVelocityXPxPerSec = peakDp * density,
                avgSpeedXPxPerSec = avgDp * density,
                density = density,
                itemCount = 20,
                loopEnabled = true,
                fastScrollEnabled = true,
            )
            assertTrue("fast #${idx + 1} should trigger fling", plan.isFling)
            assertTrue("fast #${idx + 1} steps=${plan.steps} out of 2..10", plan.steps in 2..10)
            plan
        }

        // #3 最快，步数与时长均应大于相对较慢的 #4
        assertTrue(plans[2].steps > plans[3].steps)
        assertTrue(plans[2].durationMs > plans[3].durationMs)

        // 验证前快后慢缓动曲线
        assertEquals(0f, PmCoverFlowMath.evaluateFlingEasing(0f), 0.0001f)
        assertEquals(1f, PmCoverFlowMath.evaluateFlingEasing(1f), 0.0001f)
        assertTrue(PmCoverFlowMath.evaluateFlingEasing(0.25f) > 0.65f)
    }

    @Test
    fun fastSwipe_respectsReleaseHoldSmallListLoopAndFiniteBounds() {
        val density = 3.25f

        // 峰值很高但离手前手指按停（releaseVelocity 很低）：禁止误甩
        val heldStop = PmCoverFlowMath.planHorizontalSnap(
            currentPos = 0.5f,
            startPos = 0f,
            releaseVelocityXPxPerSec = -200f * density,
            peakVelocityXPxPerSec = 5200f * density,
            avgSpeedXPxPerSec = 2400f * density,
            density = density,
            itemCount = 20,
            loopEnabled = true,
            fastScrollEnabled = true,
        )
        assertFalse(heldStop.isFling)
        assertEquals(1, heldStop.steps)

        // 小列表（5 张）循环模式下单次快滑不超过 itemCount（5 张）
        val smallLoop = PmCoverFlowMath.planHorizontalSnap(
            currentPos = 0.6f,
            startPos = 0f,
            releaseVelocityXPxPerSec = -5000f * density,
            peakVelocityXPxPerSec = 6200f * density,
            avgSpeedXPxPerSec = 3000f * density,
            density = density,
            itemCount = 5,
            loopEnabled = true,
            fastScrollEnabled = true,
        )
        assertTrue(smallLoop.steps <= 5)

        // 非循环模式靠近尾部时正确夹紧边界
        val finiteTail = PmCoverFlowMath.planHorizontalSnap(
            currentPos = 3.4f,
            startPos = 3f,
            releaseVelocityXPxPerSec = -4800f * density,
            peakVelocityXPxPerSec = 5800f * density,
            avgSpeedXPxPerSec = 2800f * density,
            density = density,
            itemCount = 5,
            loopEnabled = false,
            fastScrollEnabled = true,
        )
        assertEquals(4, finiteTail.targetPosition)
    }

    @Test
    fun defaultConfig_matchesConfirmedDefaults() {
        val cfg = PmCoverFlowConfig()
        assertEquals(PmCoverFlowShape.SQUARE, cfg.shape)
        assertEquals(18f, cfg.cornerRadiusDp, 0.0001f)
        assertFalse(cfg.isCd)
        assertTrue(cfg.loopEnabled)
        assertTrue(cfg.autoScrollEnabled)
        assertEquals(5_000L, cfg.autoScrollIntervalMs)
        assertTrue(cfg.reflectionEnabled)
        assertTrue(cfg.showIndicator)
        assertEquals(PmCoverFlowIndicatorStyle.DOTS, cfg.indicatorStyle)
        assertTrue(cfg.showAmbientGlow)
        assertTrue(cfg.fastScrollEnabled)
        assertEquals(10, cfg.maxVisibleIndicators)
        assertFalse(cfg.switchHapticEnabled)
        assertTrue(cfg.longPressHapticEnabled)
    }

    @Test
    fun computeIndicatorWindow_handlesSmallMidAndTailRanges() {
        // <= 10 张：全量展示，无左右微缩点
        val small = PmCoverFlowMath.computeIndicatorWindow(totalCount = 10, activeIndex = 5, maxVisible = 10)
        assertEquals(0, small.windowStart)
        assertEquals(10, small.windowCount)
        assertEquals(5, small.activeSlotInWindow)
        assertFalse(small.hasLeftMore)
        assertFalse(small.hasRightMore)

        // 100 张前段（第 6 张，index=5）：尚未滚动窗口，左侧无点右侧有点
        val start = PmCoverFlowMath.computeIndicatorWindow(totalCount = 100, activeIndex = 5, maxVisible = 10)
        assertEquals(0, start.windowStart)
        assertEquals(10, start.windowCount)
        assertEquals(5, start.activeSlotInWindow)
        assertFalse(start.hasLeftMore)
        assertTrue(start.hasRightMore)

        // 100 张中段（第 7 张，index=6）：窗口后移，选中点锚定在第 6 位（slot=5），两侧均有点
        val mid1 = PmCoverFlowMath.computeIndicatorWindow(totalCount = 100, activeIndex = 6, maxVisible = 10)
        assertEquals(1, mid1.windowStart)
        assertEquals(5, mid1.activeSlotInWindow)
        assertTrue(mid1.hasLeftMore)
        assertTrue(mid1.hasRightMore)

        val mid2 = PmCoverFlowMath.computeIndicatorWindow(totalCount = 100, activeIndex = 50, maxVisible = 10)
        assertEquals(45, mid2.windowStart)
        assertEquals(5, mid2.activeSlotInWindow)
        assertTrue(mid2.hasLeftMore)
        assertTrue(mid2.hasRightMore)

        // 100 张末段（最后 1 张，index=99）：窗口贴底（90..99），左侧有点右侧无点，选中点滑至末尾（slot=9）
        val tail = PmCoverFlowMath.computeIndicatorWindow(totalCount = 100, activeIndex = 99, maxVisible = 10)
        assertEquals(90, tail.windowStart)
        assertEquals(10, tail.windowCount)
        assertEquals(9, tail.activeSlotInWindow)
        assertTrue(tail.hasLeftMore)
        assertFalse(tail.hasRightMore)

        // 自定义 maxVisible=6
        val custom = PmCoverFlowMath.computeIndicatorWindow(totalCount = 20, activeIndex = 8, maxVisible = 6)
        assertEquals(5, custom.windowStart)
        assertEquals(6, custom.windowCount)
        assertEquals(3, custom.activeSlotInWindow)
        assertTrue(custom.hasLeftMore)
        assertTrue(custom.hasRightMore)
    }
}
