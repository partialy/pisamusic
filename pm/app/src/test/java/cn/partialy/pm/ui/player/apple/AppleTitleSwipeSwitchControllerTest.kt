package cn.partialy.pm.ui.player.apple

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AppleTitleSwipeSwitchControllerTest {

    @Test
    fun shouldTriggerSwitch_requiresAtLeastThirtyPercentOfSpan() {
        val span = 300f
        assertFalse(AppleTitleSwipeSwitchController.shouldTriggerSwitch(0f, span))
        assertFalse(AppleTitleSwipeSwitchController.shouldTriggerSwitch(89.9f, span))
        assertFalse(AppleTitleSwipeSwitchController.shouldTriggerSwitch(-89.9f, span))
        assertTrue(AppleTitleSwipeSwitchController.shouldTriggerSwitch(90f, span))
        assertTrue(AppleTitleSwipeSwitchController.shouldTriggerSwitch(-90f, span))
        assertTrue(AppleTitleSwipeSwitchController.shouldTriggerSwitch(150f, span))
        assertFalse(AppleTitleSwipeSwitchController.shouldTriggerSwitch(100f, 0f))
    }

    @Test
    fun computeRubberBandOffsetPx_isMonotonicSymmetricAndBounded() {
        val span = 300f
        assertEquals(0f, AppleTitleSwipeSwitchController.computeRubberBandOffsetPx(0f, span), 0.0001f)

        val d30 = AppleTitleSwipeSwitchController.computeRubberBandOffsetPx(30f, span)
        val d90 = AppleTitleSwipeSwitchController.computeRubberBandOffsetPx(90f, span)
        val d300 = AppleTitleSwipeSwitchController.computeRubberBandOffsetPx(300f, span)
        val dNeg90 = AppleTitleSwipeSwitchController.computeRubberBandOffsetPx(-90f, span)

        assertTrue(d30 > 0f && d30 < 30f)
        assertTrue(d90 > d30 && d90 < 90f)
        assertTrue(d300 > d90 && d300 < span * 0.42f)
        assertEquals(-d90, dNeg90, 0.0001f)
        assertTrue((d90 - d30) / 60f < d30 / 30f)
    }

    @Test
    fun computeDragAlpha_staysWithinReadableRange() {
        val span = 300f
        assertEquals(1f, AppleTitleSwipeSwitchController.computeDragAlpha(0f, span), 0.0001f)
        val alphaAtPull = AppleTitleSwipeSwitchController.computeDragAlpha(60f, span)
        assertTrue(alphaAtPull in 0.68f..0.99f)
        val alphaExtreme = AppleTitleSwipeSwitchController.computeDragAlpha(500f, span)
        assertEquals(0.68f, alphaExtreme, 0.0001f)
        assertEquals(alphaAtPull, AppleTitleSwipeSwitchController.computeDragAlpha(-60f, span), 0.0001f)
        assertTrue(abs(alphaAtPull - 1f) > 0.05f)
    }

    @Test
    fun resolveRollDirection_handlesForwardBackwardAndWrapAround() {
        assertEquals(
            AppleTitleSwipeSwitchController.RollDirection.UP,
            AppleTitleSwipeSwitchController.resolveRollDirection(previousIndex = 2, currentIndex = 3, totalCount = 10),
        )
        assertEquals(
            AppleTitleSwipeSwitchController.RollDirection.DOWN,
            AppleTitleSwipeSwitchController.resolveRollDirection(previousIndex = 3, currentIndex = 2, totalCount = 10),
        )
        // 列表尾绕回首视为下一首（UP），首绕回尾视为上一首（DOWN）
        assertEquals(
            AppleTitleSwipeSwitchController.RollDirection.UP,
            AppleTitleSwipeSwitchController.resolveRollDirection(previousIndex = 9, currentIndex = 0, totalCount = 10),
        )
        assertEquals(
            AppleTitleSwipeSwitchController.RollDirection.DOWN,
            AppleTitleSwipeSwitchController.resolveRollDirection(previousIndex = 0, currentIndex = 9, totalCount = 10),
        )
        // 首次加载或未知索引默认 UP
        assertEquals(
            AppleTitleSwipeSwitchController.RollDirection.UP,
            AppleTitleSwipeSwitchController.resolveRollDirection(previousIndex = -1, currentIndex = 4, totalCount = 10),
        )
    }

    @Test
    fun computeStaggeredRowProgress_delaysSecondRowBehindFirst() {
        assertEquals(0f, AppleTitleSwipeSwitchController.computeStaggeredRowProgress(0f, 0), 0.0001f)
        assertEquals(0f, AppleTitleSwipeSwitchController.computeStaggeredRowProgress(0.10f, 1), 0.0001f)
        val titleMid = AppleTitleSwipeSwitchController.computeStaggeredRowProgress(0.50f, 0)
        val artistMid = AppleTitleSwipeSwitchController.computeStaggeredRowProgress(0.50f, 1)
        assertTrue(titleMid > artistMid)
        assertEquals(1f, AppleTitleSwipeSwitchController.computeStaggeredRowProgress(0.90f, 0), 0.0001f)
        assertEquals(1f, AppleTitleSwipeSwitchController.computeStaggeredRowProgress(1f, 1), 0.0001f)
    }
}
