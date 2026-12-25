package cn.partialy.pm.ui.home.fm

import cn.partialy.pm.ui.home.fm.radio.FmRadioVolumeKnobPhysics
import cn.partialy.pm.ui.home.fm.radio.KnobStepEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FmRadioVolumeKnobPhysicsTest {

    @Test
    fun `上滑加一格，下滑减一格，阈值为 26dp`() {
        val physics = FmRadioVolumeKnobPhysics(density = 2f) // 52px per step
        physics.beginGesture()

        val small = physics.onDragDelta(-30f)
        assertTrue(small.events.isEmpty())

        val up = physics.onDragDelta(-25f) // total -55px
        assertEquals(listOf(KnobStepEvent.StepUp), up.events)

        val down = physics.onDragDelta(60f) // accum -3 + 60 = 57px -> StepDown
        assertEquals(listOf(KnobStepEvent.StepDown), down.events)
    }

    @Test
    fun `单次连续手势硬上限最多 3 格且触发阻尼衰减与止动事件`() {
        val physics = FmRadioVolumeKnobPhysics(density = 1f) // 26px per step
        physics.beginGesture()

        val frame = physics.onDragDelta(200f) // 足以触发 7 格，但必须被截断在 3 格
        assertEquals(
            listOf(KnobStepEvent.StepDown, KnobStepEvent.StepDown, KnobStepEvent.StepDown),
            frame.events,
        )
        assertTrue(frame.limitActive)

        // 继续大力滑动不再触发音量变化，仅反馈一次止动事件且视觉阻尼降至 0.14f
        val extra1 = physics.onDragDelta(40f)
        assertEquals(listOf(KnobStepEvent.LimitReached), extra1.events)
        assertEquals(40f * FmRadioVolumeKnobPhysics.LIMIT_SCROLL_GAIN, extra1.scrollDeltaPx, 0.001f)

        val extra2 = physics.onDragDelta(40f)
        assertTrue(extra2.events.isEmpty())
    }

    @Test
    fun `松手重置计数并正确识别轻点提示`() {
        val physics = FmRadioVolumeKnobPhysics(density = 1f)
        physics.beginGesture()
        physics.onDragDelta(2f)
        assertTrue(physics.endGesture()) // 轻点

        physics.beginGesture()
        val f1 = physics.onDragDelta(-90f)
        assertEquals(3, f1.events.size)
        assertFalse(physics.endGesture())

        // 新一次手势可重新调节
        physics.beginGesture()
        val f2 = physics.onDragDelta(-30f)
        assertEquals(listOf(KnobStepEvent.StepUp), f2.events)
    }
}
