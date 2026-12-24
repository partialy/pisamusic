package cn.partialy.pm.ui.player.cdswitcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicCdDeckMathTest {

    @Test
    fun wrapIndex_handlesPositiveNegativeAndEmptyQueues() {
        assertEquals(-1, ClassicCdDeckMath.wrapIndex(0, 0))
        assertEquals(0, ClassicCdDeckMath.wrapIndex(0, 10))
        assertEquals(9, ClassicCdDeckMath.wrapIndex(-1, 10))
        assertEquals(0, ClassicCdDeckMath.wrapIndex(10, 10))
        assertEquals(8, ClassicCdDeckMath.wrapIndex(-12, 10))
        assertEquals(2, ClassicCdDeckMath.wrapIndex(12, 10))
    }

    @Test
    fun formatCursor_usesParenthesizedOneBasedFormat() {
        assertEquals("", ClassicCdDeckMath.formatCursor(0, 0))
        assertEquals("(1/10)", ClassicCdDeckMath.formatCursor(0, 10))
        assertEquals("(10/10)", ClassicCdDeckMath.formatCursor(9, 10))
        assertEquals("(1/5)", ClassicCdDeckMath.formatCursor(-3, 5))
        assertEquals("(5/5)", ClassicCdDeckMath.formatCursor(99, 5))
    }

    @Test
    fun computeSlotTransform_onlyDrawsThreeDiscsAtRest() {
        val density = 3f
        val spacing = 148f * density

        val farLeft = ClassicCdDeckMath.computeSlotTransform(-2f, false, 0f, spacing, density)
        val left = ClassicCdDeckMath.computeSlotTransform(-1f, false, 0f, spacing, density)
        val center = ClassicCdDeckMath.computeSlotTransform(0f, true, 0f, spacing, density)
        val right = ClassicCdDeckMath.computeSlotTransform(1f, false, 0f, spacing, density)
        val farRight = ClassicCdDeckMath.computeSlotTransform(2f, false, 0f, spacing, density)

        assertFalse(farLeft.visible)
        assertFalse(farRight.visible)
        assertTrue(left.visible)
        assertTrue(center.visible)
        assertTrue(right.visible)

        assertEquals(1f, center.scale, 0.0001f)
        assertEquals(ClassicCdDeckMath.SIDE_SCALE, left.scale, 0.0001f)
        assertEquals(ClassicCdDeckMath.SIDE_SCALE, right.scale, 0.0001f)
        assertEquals(ClassicCdDeckMath.SIDE_DROP_DP * density, left.translationY, 0.01f)
        assertEquals(0f, center.translationY, 0.01f)
    }

    @Test
    fun verticalDragAndLaunch_blocksCurrentSongAndRequiresBottomForDelete() {
        val density = 3f
        val maxDown = 96f * density

        // 向下拖动未到底部：不触发删除也不触发抛飞
        val midDownDrag = ClassicCdDeckMath.computeVerticalDragY(50f * density, isCurrentSong = false, density = density, maxDownDragPx = maxDown)
        assertTrue(midDownDrag > 0f && midDownDrag < maxDown)
        assertFalse(ClassicCdDeckMath.isAtBottomForDelete(midDownDrag, maxDown, density))
        assertFalse(ClassicCdDeckMath.shouldLaunchThrow(midDownDrag, 0f, isCurrentSong = false, density = density))

        // 向下拉到底部：触底停靠并激活删除判定；拉离底部即取消
        val bottomDownDrag = ClassicCdDeckMath.computeVerticalDragY(180f * density, isCurrentSong = false, density = density, maxDownDragPx = maxDown)
        assertEquals(maxDown, bottomDownDrag, 0.1f)
        assertTrue(ClassicCdDeckMath.isAtBottomForDelete(bottomDownDrag, maxDown, density))
        assertFalse(ClassicCdDeckMath.isAtBottomForDelete(maxDown - 10f * density, maxDown, density))

        // 当前正在播放曲目向上拖动：受限于 42dp 阻尼且永不触发抛飞
        val currentUpDrag = ClassicCdDeckMath.computeVerticalDragY(-240f * density, isCurrentSong = true, density = density)
        assertTrue(currentUpDrag < 0f && currentUpDrag >= -42f * density - 0.1f)
        assertFalse(ClassicCdDeckMath.shouldLaunchThrow(-120f * density, -1200f * density, isCurrentSong = true, density = density))

        // 非当前曲目向上超过阈值或快速上抛：触发切歌
        val freeUpDrag = ClassicCdDeckMath.computeVerticalDragY(-100f * density, isCurrentSong = false, density = density)
        assertTrue(freeUpDrag < ClassicCdDeckMath.THROW_TRIGGER_DP * density)
        assertTrue(ClassicCdDeckMath.shouldLaunchThrow(freeUpDrag, 0f, isCurrentSong = false, density = density))
        assertTrue(ClassicCdDeckMath.shouldLaunchThrow(-40f * density, -600f * density, isCurrentSong = false, density = density))
        assertFalse(ClassicCdDeckMath.shouldLaunchThrow(-20f * density, -600f * density, isCurrentSong = false, density = density))
    }

    @Test
    fun planHorizontalSnap_normalSwipeAdvancesAtMostOneDisc() {
        val density = 3f

        // 轻微拖动且低速：回弹当前张
        val stay = ClassicCdDeckMath.planHorizontalSnap(
            currentDeckPos = 0.12f,
            startDeckPos = 0f,
            velocityPxPerSec = -120f * density,
            density = density,
            queueSize = 20,
        )
        assertEquals(0, stay.targetIndex)
        assertFalse(stay.isFling)

        // 正常轻滑（600 dp/s，在 3x 屏下是 1800 px/s）：严格只过 1 张，不误跳 2 张
        val normalLeft = ClassicCdDeckMath.planHorizontalSnap(
            currentDeckPos = 0.35f,
            startDeckPos = 0f,
            velocityPxPerSec = -600f * density,
            density = density,
            queueSize = 20,
        )
        assertEquals(1, normalLeft.targetIndex)
        assertEquals(1, normalLeft.steps)
        assertFalse(normalLeft.isFling)

        // 正常右滑：严格只退 1 张
        val normalRight = ClassicCdDeckMath.planHorizontalSnap(
            currentDeckPos = -0.18f,
            startDeckPos = 0f,
            velocityPxPerSec = 520f * density,
            density = density,
            queueSize = 20,
        )
        assertEquals(-1, normalRight.targetIndex)
        assertEquals(1, normalRight.steps)
        assertFalse(normalRight.isFling)
    }

    @Test
    fun planHorizontalSnap_fastFlingScalesTwoToTenAndRespectsSmallQueue() {
        val density = 3f

        // 刚过快滑阈值：至少 2 张，触发前快后慢 Fling
        val mildFling = ClassicCdDeckMath.planHorizontalSnap(
            currentDeckPos = 0.3f,
            startDeckPos = 0f,
            velocityPxPerSec = -1250f * density,
            density = density,
            queueSize = 30,
        )
        assertTrue(mildFling.isFling)
        assertTrue(mildFling.steps in 2..3)
        assertEquals(mildFling.steps, mildFling.targetIndex)

        // 中高速甩动：过 5~8 张，且时长随步数增长
        val midFling = ClassicCdDeckMath.planHorizontalSnap(
            currentDeckPos = 0.4f,
            startDeckPos = 0f,
            velocityPxPerSec = -3200f * density,
            density = density,
            queueSize = 30,
        )
        assertTrue(midFling.isFling)
        assertTrue(midFling.steps in 5..8)
        assertTrue(midFling.durationMs > mildFling.durationMs)

        // 极速猛甩：上限 10 张
        val maxFling = ClassicCdDeckMath.planHorizontalSnap(
            currentDeckPos = 0.5f,
            startDeckPos = 0f,
            velocityPxPerSec = 7000f * density,
            density = density,
            queueSize = 30,
        )
        assertTrue(maxFling.isFling)
        assertEquals(-10, maxFling.targetIndex)
        assertEquals(10, maxFling.steps)

        // 小队列（4 首）极速猛甩：跨度不超过队列长度 4
        val smallQueueFling = ClassicCdDeckMath.planHorizontalSnap(
            currentDeckPos = 0.4f,
            startDeckPos = 0f,
            velocityPxPerSec = -6500f * density,
            density = density,
            queueSize = 4,
        )
        assertEquals(4, smallQueueFling.steps)
        assertEquals(4, smallQueueFling.targetIndex)

        // 验证前快后慢曲线：t=0.25 时已完成超过 65% 行程，后 75% 时间缓慢减速停稳
        assertTrue(ClassicCdDeckMath.evaluateFlingEasing(0.25f) > 0.65f)
        assertEquals(0f, ClassicCdDeckMath.evaluateFlingEasing(0f), 0.0001f)
        assertEquals(1f, ClassicCdDeckMath.evaluateFlingEasing(1f), 0.0001f)
    }
}
