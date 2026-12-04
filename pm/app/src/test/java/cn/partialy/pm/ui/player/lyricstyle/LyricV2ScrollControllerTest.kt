package cn.partialy.pm.ui.player.lyricstyle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricV2ScrollControllerTest {

    @Test
    fun focusLeadsWhileAboveRowsSqueezeUpwardAndBelowRowsWave() {
        val controller = LyricV2ScrollController()
        controller.updateTarget(
            nextCurrentIndex = 2,
            nextSelectedIndex = 2,
            animate = false,
            totalRows = 12,
            visibleStart = 0,
            visibleEnd = 8,
        )
        assertFalse(controller.hasActiveAnimation)

        controller.updateTarget(
            nextCurrentIndex = 3,
            nextSelectedIndex = 3,
            animate = true,
            totalRows = 12,
            visibleStart = 0,
            visibleEnd = 8,
        )
        assertTrue(controller.hasActiveAnimation)

        repeat(8) {
            controller.step(16f)
        }

        val pos0 = controller.scrollPositionForLine(0, 3)
        val pos1 = controller.scrollPositionForLine(1, 3)
        val pos2 = controller.scrollPositionForLine(2, 3)
        val pos3 = controller.scrollPositionForLine(3, 3)
        val pos4 = controller.scrollPositionForLine(4, 3)
        val pos5 = controller.scrollPositionForLine(5, 3)
        val pos6 = controller.scrollPositionForLine(6, 3)

        // 焦点行领跑，下方待唱行逐行滞后形成波浪，上方已唱行形成向上挤压波且不重叠
        assertTrue("Focus row 3 should lead above row 2", pos3 > pos2)
        assertTrue("Row 2 should squeeze above row 1", pos2 > pos1)
        assertTrue("Row 1 should squeeze above row 0", pos1 > pos0)
        assertTrue("Gap 2-3 must not overlap", 1f - (pos3 - pos2) >= 0.719f)
        assertTrue("Gap 1-2 must not overlap", 1f - (pos2 - pos1) >= 0.719f)
        assertTrue("Gap 0-1 must not overlap", 1f - (pos1 - pos0) >= 0.719f)

        assertTrue("Focus row should lead row 4", pos3 > pos4)
        assertTrue("Row 4 should lead row 5 via coupling", pos4 > pos5)
        assertTrue("Row 5 should lead row 6 via coupling", pos5 > pos6)

        var frames = 0
        while (controller.step(16f) && frames < 360) {
            frames++
        }
        assertFalse(controller.hasActiveAnimation)
        assertEquals(3f, controller.scrollPositionForLine(0, 3), 0.001f)
        assertEquals(3f, controller.scrollPositionForLine(6, 3), 0.001f)
    }

    @Test
    fun rapidConsecutiveSwitchesPreventUpwardOverlapAndSettle() {
        val controller = LyricV2ScrollController()
        controller.updateTarget(4, 4, animate = false, totalRows = 15, visibleStart = 0, visibleEnd = 12)

        for (nextFocus in 5..7) {
            controller.updateTarget(nextFocus, nextFocus, animate = true, totalRows = 15, visibleStart = 0, visibleEnd = 12)
            repeat(22) {
                controller.step(16f)
                for (i in 0 until nextFocus) {
                    val gap = 1f - (
                        controller.scrollPositionForLine(i + 1, nextFocus) -
                            controller.scrollPositionForLine(i, nextFocus)
                        )
                    assertTrue("Upward gap between $i and ${i + 1} shrank too far: $gap", gap >= 0.719f)
                }
            }
        }

        var frames = 0
        while (controller.step(16f) && frames < 360) {
            frames++
            for (i in 0 until 7) {
                val gap = 1f - (
                    controller.scrollPositionForLine(i + 1, 7) -
                        controller.scrollPositionForLine(i, 7)
                    )
                assertTrue("Settling gap between $i and ${i + 1} shrank too far: $gap", gap >= 0.719f)
            }
        }
        assertFalse(controller.hasActiveAnimation)
        assertEquals(7f, controller.scrollPositionForLine(2, 7), 0.001f)
        assertEquals(7f, controller.scrollPositionForLine(7, 7), 0.001f)
        assertEquals(7f, controller.scrollPositionForLine(10, 7), 0.001f)
    }

    @Test
    fun continuousRetargetPreservesVelocityAndBasisWithoutJump() {
        val controller = LyricV2ScrollController()
        controller.updateTarget(0, 0, animate = false, totalRows = 10, visibleStart = 0, visibleEnd = 8)
        controller.updateTarget(1, 1, animate = true, totalRows = 10, visibleStart = 0, visibleEnd = 8)

        repeat(10) {
            controller.step(16f)
        }
        val beforeRetargetRow1 = controller.scrollPositionForLine(1, 1)
        val beforeRetargetRow2 = controller.scrollPositionForLine(2, 1)
        assertTrue(beforeRetargetRow1 > 0.1f && beforeRetargetRow1 < 1f)

        // 运动中途连续切到第 2 行，第 2 行从待唱变为焦点行，坐标基转换后不应跳变
        controller.updateTarget(2, 2, animate = true, totalRows = 10, visibleStart = 0, visibleEnd = 8)
        assertEquals(beforeRetargetRow1, controller.scrollPositionForLine(1, 2), 0.0001f)
        assertEquals(beforeRetargetRow2, controller.scrollPositionForLine(2, 2), 0.0001f)

        controller.step(16f)
        val afterOneFrameRow2 = controller.scrollPositionForLine(2, 2)
        assertTrue("Row 2 should continue moving forward smoothly", afterOneFrameRow2 > beforeRetargetRow2)

        var frames = 0
        while (controller.step(16f) && frames < 360) {
            frames++
        }
        assertFalse(controller.hasActiveAnimation)
        assertEquals(2f, controller.scrollPositionForLine(1, 2), 0.001f)
        assertEquals(2f, controller.scrollPositionForLine(2, 2), 0.001f)
    }

    @Test
    fun interludeSelectionTransitionSmoothlyFadesEmphasis() {
        val controller = LyricV2ScrollController()
        controller.updateTarget(1, 1, animate = false, totalRows = 8, visibleStart = 0, visibleEnd = 6)
        assertEquals(1f, controller.emphasisForLine(1, 1), 0.0001f)

        // 进入间奏：焦点在间奏槽位 2，高亮歌词选中索引为 -1
        controller.updateTarget(2, -1, animate = true, totalRows = 8, visibleStart = 0, visibleEnd = 6)
        repeat(3) {
            controller.step(16f)
        }
        val exitingEmphasis = controller.emphasisForLine(1, -1)
        assertTrue("Previous line emphasis should decay smoothly", exitingEmphasis in 0.1f..0.95f)

        var frames = 0
        while (controller.step(16f) && frames < 240) {
            frames++
        }
        assertEquals(0f, controller.emphasisForLine(1, -1), 0.001f)
    }

    @Test
    fun largeJumpRebasesAndSettlesCleanly() {
        val controller = LyricV2ScrollController()
        controller.updateTarget(0, 0, animate = false, totalRows = 60, visibleStart = 0, visibleEnd = 8)
        controller.updateTarget(40, 40, animate = true, totalRows = 60, visibleStart = 32, visibleEnd = 48)

        // 大跨度跳转应从接近目标的 rebase 位置起步，而不是从 0 开始狂飙
        assertTrue(controller.anchorIndex(40) >= 30)

        var frames = 0
        while (controller.step(16f) && frames < 360) {
            frames++
        }
        assertFalse(controller.hasActiveAnimation)
        assertEquals(40f, controller.scrollPositionForLine(42, 40), 0.001f)
    }
}
