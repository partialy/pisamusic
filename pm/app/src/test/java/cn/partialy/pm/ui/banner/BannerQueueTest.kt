package cn.partialy.pm.ui.banner

import org.junit.Assert.*
import org.junit.Test

class BannerQueueTest {
    private fun spec(id: String, priority: BannerPriority = BannerPriority.NORMAL, ms: Long? = 5000L) =
        BannerSpec(id, id, "", durationMs = ms, priority = priority)

    @Test fun priorityAndFifo() {
        val queue = BannerQueue<BannerSpec> { it }
        queue.add(spec("a"))
        queue.add(spec("b"))
        queue.add(spec("high", BannerPriority.HIGH))
        assertEquals("high", queue.next()?.id)
        assertEquals("a", queue.next()?.id)
        assertEquals("b", queue.next()?.id)
        assertNull(queue.next())
    }

    @Test fun persistentMayBeInterruptedWithoutPingPong() {
        val queue = BannerQueue<BannerSpec> { it }
        val guide = spec("guide", BannerPriority.HIGH, null)
        val news = spec("news")
        queue.add(news)
        assertEquals(news, queue.preempting(guide))
        queue.suspendEntry(guide)
        assertNull(queue.preempting(news))
        assertEquals(guide, queue.next())
    }

    @Test fun lowerTimedItemDoesNotDisturbTimedAndSameIdReplaces() {
        val queue = BannerQueue<BannerSpec> { it }
        val active = spec("active", BannerPriority.HIGH)
        queue.add(spec("news"))
        queue.add(spec("next"))
        assertNull(queue.preempting(active))
        val updated = spec("news").copy(badgeCount = 4)
        assertNotNull(queue.find("news"))
        queue.add(updated)
        assertEquals("next", queue.next()?.id)
        assertEquals(updated, queue.next())
        assertNull(queue.next())
    }

    @Test fun suspendedEntryMayBeUpdatedOrRemovedById() {
        val queue = BannerQueue<BannerSpec> { it }
        val guide = spec("guide", BannerPriority.HIGH, null)
        queue.suspendEntry(guide)
        assertEquals(guide, queue.find("guide"))
        assertEquals(guide, queue.remove("guide"))
        assertNull(queue.next())
    }
}
