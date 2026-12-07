package cn.partialy.pm.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualUpdateGateTest {
    @Test fun firstClickAllowedAndExact120SecondBoundary() {
        val gate = ManualUpdateGate()
        assertTrue(gate.tryAcquire(0))
        gate.finish()
        assertFalse(gate.tryAcquire(0))
        assertFalse(gate.tryAcquire(119_999))
        assertTrue(gate.tryAcquire(120_000))
    }

    @Test fun blockedClicksDoNotExtendCooldown() {
        val gate = ManualUpdateGate()
        assertTrue(gate.tryAcquire(100))
        gate.finish()
        assertFalse(gate.tryAcquire(110_000))
        assertTrue(gate.tryAcquire(120_100))
    }

    @Test fun pendingRequestCannotBeDuplicatedEvenAfterCooldown() {
        val gate = ManualUpdateGate()
        assertTrue(gate.tryAcquire(1))
        assertFalse(gate.tryAcquire(120_001))
        gate.finish()
        assertTrue(gate.tryAcquire(120_001))
    }

    @Test fun failureStillConsumesCooldown() {
        val gate = ManualUpdateGate()
        assertTrue(gate.tryAcquire(1000))
        gate.finish()
        assertFalse(gate.tryAcquire(2000))
        assertTrue(gate.tryAcquire(121_000))
    }
}
