package cn.partialy.pm.logging

import cn.partialy.pm.logging.writer.LogBatchSink
import cn.partialy.pm.logging.writer.LogDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LogDispatcherTest {

    private fun makeEvent(
        id: String,
        level: LogLevel = LogLevel.INFO,
        category: LogCategory = LogCategory.SEARCH,
    ) = LogEvent(
        eventId = id,
        occurredAt = 1_700_000_000_000L,
        elapsedMs = 100L,
        category = category,
        level = level,
        eventName = "test_event",
    )

    @Test
    fun `batches up to 50 events and flushes via barrier`() {
        val batches = CopyOnWriteArrayList<List<LogEvent>>()
        val dispatcher = LogDispatcher(
            sink = object : LogBatchSink {
                override fun writeEvents(events: List<LogEvent>) {
                    batches.add(events)
                }
            },
            batchSize = 50,
            flushIntervalMs = 5000L,
        )
        try {
            repeat(55) { i ->
                assertTrue(dispatcher.tryEnqueue(makeEvent("e-$i")))
            }
            assertTrue(dispatcher.flush(3000L))
            val totalWritten = batches.sumOf { it.size }
            assertEquals(55, totalWritten)
            assertEquals(55L, dispatcher.healthSnapshot().writtenCount)
        } finally {
            dispatcher.shutdown()
        }
    }

    @Test
    fun `drops normal events when normal limit reached while keeping high priority slots`() {
        val sinkGate = CountDownLatch(1)
        val firstBatchStarted = CountDownLatch(1)
        val written = CopyOnWriteArrayList<LogEvent>()

        val dispatcher = LogDispatcher(
            sink = object : LogBatchSink {
                override fun writeEvents(events: List<LogEvent>) {
                    firstBatchStarted.countDown()
                    sinkGate.await(3, TimeUnit.SECONDS)
                    written.addAll(events)
                }
            },
            maxCapacity = 10,
            highPriorityReserve = 3, // normalLimit = 7
            batchSize = 1,
            flushIntervalMs = 50L,
        )
        try {
            // 先入队 1 条把后台线程卡在 sinkGate 上，使后续事件稳定留在队列中验证背压。
            assertTrue(dispatcher.tryEnqueue(makeEvent("blocker", LogLevel.INFO)))
            assertTrue(firstBatchStarted.await(2, TimeUnit.SECONDS))

            // 填满 7 个普通槽位
            repeat(7) { i ->
                assertTrue("normal #$i should fit", dispatcher.tryEnqueue(makeEvent("n-$i", LogLevel.INFO, LogCategory.PLAYBACK)))
            }
            // 第 8 个普通事件应被丢弃
            assertFalse(dispatcher.tryEnqueue(makeEvent("n-overflow", LogLevel.INFO, LogCategory.PLAYBACK)))

            // 但高优先 ERROR 事件仍可使用保留的 3 个槽位
            repeat(3) { i ->
                assertTrue("high #$i should fit", dispatcher.tryEnqueue(makeEvent("h-$i", LogLevel.ERROR, LogCategory.CRASH)))
            }
            // 再入高优先应达到总上限 10 被丢弃
            assertFalse(dispatcher.tryEnqueue(makeEvent("h-overflow", LogLevel.FATAL, LogCategory.CRASH)))

            val snap = dispatcher.healthSnapshot()
            assertEquals(1L, snap.droppedByCategory[LogCategory.PLAYBACK])
            assertEquals(1L, snap.droppedByCategory[LogCategory.CRASH])
            assertEquals(1L, snap.droppedByLevel[LogLevel.INFO])
            assertEquals(1L, snap.droppedByLevel[LogLevel.FATAL])

            sinkGate.countDown()
            assertTrue(dispatcher.flush(3000L))
            assertEquals(11, written.size)
        } finally {
            sinkGate.countDown()
            dispatcher.shutdown()
        }
    }

    @Test
    fun `sink failure is isolated and subsequent batches still succeed`() {
        val attempt = AtomicInteger(0)
        val written = CopyOnWriteArrayList<LogEvent>()
        val dispatcher = LogDispatcher(
            sink = object : LogBatchSink {
                override fun writeEvents(events: List<LogEvent>) {
                    if (attempt.incrementAndGet() == 1) {
                        throw IllegalStateException("disk full simulated")
                    }
                    written.addAll(events)
                }
            },
            batchSize = 1,
            flushIntervalMs = 50L,
        )
        try {
            assertTrue(dispatcher.tryEnqueue(makeEvent("fail-1", LogLevel.ERROR)))
            assertTrue(dispatcher.flush(2000L))
            assertTrue(dispatcher.tryEnqueue(makeEvent("ok-2", LogLevel.INFO)))
            assertTrue(dispatcher.flush(2000L))

            val snap = dispatcher.healthSnapshot()
            assertEquals(1L, snap.writeFailureCount)
            assertEquals(1L, snap.writtenCount)
            assertEquals(listOf("ok-2"), written.map { it.eventId })
        } finally {
            dispatcher.shutdown()
        }
    }
    @Test
    fun `reset discards queued events and rejects old request callbacks`() {
        val rows = CopyOnWriteArrayList<LogEvent>()
        val entered = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val resetDone = CountDownLatch(1)
        val dispatcher = LogDispatcher(object : LogBatchSink {
            override fun writeEvents(events: List<LogEvent>) {
                if (events.any { it.eventId == "active" }) {
                    entered.countDown()
                    finish.await(2, TimeUnit.SECONDS)
                }
                rows.addAll(events)
            }
        }, batchSize = 1)
        try {
            val previous = dispatcher.generation()
            assertTrue(dispatcher.tryEnqueue(makeEvent("active")))
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            assertTrue(dispatcher.tryEnqueue(makeEvent("queued")))
            val resetThread = Thread {
                dispatcher.reset {
                    rows.clear()
                    resetDone.countDown()
                }
            }
            resetThread.start()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (dispatcher.generation() == previous && System.nanoTime() < deadline) Thread.yield()
            assertFalse(dispatcher.tryEnqueue(makeEvent("stale"), previous))
            finish.countDown()
            assertTrue(resetDone.await(2, TimeUnit.SECONDS))
            resetThread.join(2000)
            assertTrue(dispatcher.flush())
            assertTrue(rows.isEmpty())
            assertTrue(dispatcher.tryEnqueue(makeEvent("new")))
            assertTrue(dispatcher.flush())
            assertEquals(listOf("new"), rows.map { it.eventId })
        } finally {
            finish.countDown()
            dispatcher.shutdown()
        }
    }
}
