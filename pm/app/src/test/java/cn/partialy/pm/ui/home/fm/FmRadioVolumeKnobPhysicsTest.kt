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

        val small = physics.onDragDelta(-30f, dtMs = 100L, velocityYPxPerSec = -300f)
        assertTrue(small.events.isEmpty())

        val up = physics.onDragDelta(-25f, dtMs = 100L, velocityYPxPerSec = -300f) // total -55px
        assertEquals(listOf(KnobStepEvent.StepUp), up.events)

        val down = physics.onDragDelta(60f, dtMs = 200L, velocityYPxPerSec = 300f) // accum -3 + 60 = 57px -> StepDown
        assertEquals(listOf(KnobStepEvent.StepDown), down.events)
    }

    @Test
    fun `常规慢中速及较快拖动无上限且不被单帧毛刺误判快滑`() {
        val physics = FmRadioVolumeKnobPhysics(density = 1f) // 26px per step
        physics.beginGesture()

        var totalUp = 0
        repeat(30) {
            // 模拟真机 120Hz/220Hz 下单帧瞬时速度毛刺（15dp/4ms = 3750dp/s），
            // 但 VelocityTracker 平滑速度仍为常规 1750 dp/s -> 不应误触快滑
            val frame = physics.onDragDelta(dyPx = -15f, dtMs = 4L, velocityYPxPerSec = -1750f)
            assertFalse(physics.isFastSwipeActive)
            assertFalse(frame.limitActive)
            totalUp += frame.events.count { it == KnobStepEvent.StepUp }
        }
        assertTrue("期望常规滑动无上限（>=15格），实际=$totalUp", totalUp >= 15)
    }

    @Test
    fun `真机快滑速度按速度加速且单次快滑最多 5 格，尾帧减速不泄露额外格数`() {
        val physics = FmRadioVolumeKnobPhysics(density = 1f) // 26px per step
        physics.beginGesture()

        // 模拟真机快滑 3950 dp/s 大幅下滑，单次快滑爆发最多 5 格
        val frame = physics.onDragDelta(dyPx = 226f, dtMs = 16L, velocityYPxPerSec = 3950f)
        assertEquals(5, frame.events.count { it == KnobStepEvent.StepDown })
        assertTrue(frame.limitActive)
        assertTrue(physics.isFastSwipeActive)

        // 继续超高速 9000 dp/s 快滑不再加减格数，触发一次止动反馈且视觉阻尼降至 0.14f
        val extra1 = physics.onDragDelta(dyPx = 40f, dtMs = 16L, velocityYPxPerSec = 9000f)
        assertEquals(listOf(KnobStepEvent.LimitReached), extra1.events)
        assertEquals(40f * FmRadioVolumeKnobPhysics.LIMIT_SCROLL_GAIN, extra1.scrollDeltaPx, 0.001f)

        // 抬手前短尾帧减速（总低速时间 < 120ms），不得泄露额外格数
        val tail1 = physics.onDragDelta(dyPx = 30f, dtMs = 32L, velocityYPxPerSec = 500f)
        val tail2 = physics.onDragDelta(dyPx = 30f, dtMs = 32L, velocityYPxPerSec = 500f)
        assertTrue(tail1.events.isEmpty())
        assertTrue(tail2.events.isEmpty())
    }

    @Test
    fun `快滑后持续低速保持超过恢复窗口则恢复常规无上限微调`() {
        val physics = FmRadioVolumeKnobPhysics(density = 1f)
        physics.beginGesture()

        val burst = physics.onDragDelta(dyPx = -230f, dtMs = 16L, velocityYPxPerSec = -4000f)
        assertEquals(5, burst.events.count { it == KnobStepEvent.StepUp })
        assertTrue(physics.isFastSwipeActive)

        // 连续低速 150ms（<= 1400 dp/s 且超过 120ms 恢复窗口）
        physics.onDragDelta(dyPx = -5f, dtMs = 60L, velocityYPxPerSec = -400f)
        physics.onDragDelta(dyPx = -5f, dtMs = 90L, velocityYPxPerSec = -400f)
        assertFalse(physics.isFastSwipeActive)

        // 恢复后可继续正常调节
        val next = physics.onDragDelta(dyPx = -30f, dtMs = 100L, velocityYPxPerSec = -500f)
        assertEquals(listOf(KnobStepEvent.StepUp), next.events)
    }

    @Test
    fun `松手重置计数并正确识别轻点提示`() {
        val physics = FmRadioVolumeKnobPhysics(density = 1f)
        physics.beginGesture()
        physics.onDragDelta(2f, dtMs = 40L, velocityYPxPerSec = 50f)
        assertTrue(physics.endGesture()) // 轻点

        physics.beginGesture()
        val f1 = physics.onDragDelta(-230f, dtMs = 16L, velocityYPxPerSec = -9000f)
        assertEquals(5, f1.events.size)
        assertFalse(physics.endGesture())

        // 新一次手势可重新调节
        physics.beginGesture()
        val f2 = physics.onDragDelta(-30f, dtMs = 100L, velocityYPxPerSec = -500f)
        assertEquals(listOf(KnobStepEvent.StepUp), f2.events)
    }
}
