package cn.partialy.pm.player.queue

import org.junit.Assert.*
import org.junit.Test

class QueueMoveRulesTest {
    @Test fun movesForwardAndBackward() {
        val original = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "a", "d"), moveByKey(original, "a", 2) { it })
        assertEquals(listOf("d", "a", "b", "c"), moveByKey(original, "d", 0) { it })
        assertEquals(listOf("a", "b", "c", "d"), original)
    }

    @Test fun rejectsUnknownOrInvalidTarget() {
        val original = listOf("a", "b")
        assertNull(moveByKey(original, "c", 0) { it })
        assertNull(moveByKey(original, "a", 2) { it })
        assertNull(moveByKey(original, "a", -1) { it })
        assertSame(original, moveByKey(original, "a", 0) { it })
    }
}
