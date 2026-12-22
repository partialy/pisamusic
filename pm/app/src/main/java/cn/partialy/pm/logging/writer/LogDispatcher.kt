package cn.partialy.pm.logging.writer

import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogEvent
import cn.partialy.pm.logging.LogHardLimits
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.db.LogDbOpenHelper
import cn.partialy.pm.logging.db.LogEventDao
import java.util.EnumMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 日志批写入接收器抽象，便于单测注入内存 fake。
 */
interface LogBatchSink {
    fun writeEvents(events: List<LogEvent>)
}

/**
 * 生产环境 SQLite 批写入实现。
 */
class SqliteLogBatchSink(
    private val dbHelper: LogDbOpenHelper,
    private val dao: LogEventDao,
) : LogBatchSink {
    override fun writeEvents(events: List<LogEvent>) {
        if (events.isEmpty()) return
        val db = dbHelper.writableDatabase
        dao.insertBatch(db, events)
    }
}

/**
 * 单后台线程优先级有界写队列：
 * - 非阻塞 tryEnqueue，队列满时优先保留高优先级（ERROR/FATAL）256 槽。
 * - 按最多 `batchSize`（默认 50）条或 `flushIntervalMs`（默认 1000ms）攒批写入。
 * - 任何写入/维护异常严格隔离，限频输出错误回调，绝不递归写日志。
 */
class LogDispatcher(
    private val sink: LogBatchSink,
    private val maxCapacity: Int = LogHardLimits.QUEUE_CAPACITY,
    private val highPriorityReserve: Int = LogHardLimits.HIGH_PRIORITY_RESERVE,
    private val batchSize: Int = LogHardLimits.BATCH_SIZE,
    private val flushIntervalMs: Long = LogHardLimits.BATCH_FLUSH_INTERVAL_MS,
    private val errorLogCooldownMs: Long = 30_000L,
    private val internalErrorLogger: (String, Throwable?) -> Unit = { _, _ -> },
) {
    private val normalLimit: Int = (maxCapacity - highPriorityReserve).coerceAtLeast(0)
    private val lock = ReentrantLock()
    private val notEmpty = lock.newCondition()

    private val highEventQueue = ArrayDeque<LogEvent>()
    private val normalEventQueue = ArrayDeque<LogEvent>()
    private val controlQueue = ArrayDeque<LogWriteCommand>()

    private val writtenCount = AtomicLong(0L)
    private val writeFailureCount = AtomicLong(0L)
    private val lastErrorTimestampMs = AtomicLong(0L)
    private val lastInternalLogAtMs = AtomicLong(0L)

    private val droppedByCategory = EnumMap<LogCategory, Long>(LogCategory::class.java)
    private val droppedByLevel = EnumMap<LogLevel, Long>(LogLevel::class.java)

    private var clearing = false
    private val generation = AtomicLong(0)

    fun generation(): Long = generation.get()

    fun isCurrentGeneration(value: Long): Boolean = lock.withLock {
        !clearing && generation.get() == value
    }

    fun reset(block: () -> Unit): Boolean {
        val done = CountDownLatch(1)
        val success = AtomicBoolean(false)
        lock.withLock {
            if (!running.get() || clearing) return false
            clearing = true
            generation.incrementAndGet()
            highEventQueue.clear()
            normalEventQueue.clear()
            droppedByCategory.clear()
            droppedByLevel.clear()
            controlQueue.addLast(LogWriteCommand.MaintenanceTask("clear_logs") {
                try {
                    block()
                    success.set(true)
                } finally {
                    lock.withLock { clearing = false }
                    done.countDown()
                }
            })
            notEmpty.signal()
        }
        done.await()
        return success.get()
    }

    private val running = AtomicBoolean(true)
    private val workerThread = Thread(::runLoop, "pm-log-writer").apply {
        isDaemon = true
        start()
    }

    fun tryEnqueue(event: LogEvent, expectedGeneration: Long = generation()): Boolean {
        if (!running.get()) return false
        lock.withLock {
            if (clearing || expectedGeneration != generation.get()) return false
            val currentEvents = highEventQueue.size + normalEventQueue.size
            val accepted = if (event.isHighPriority) {
                if (currentEvents >= maxCapacity) {
                    false
                } else {
                    highEventQueue.addLast(event)
                    true
                }
            } else {
                if (currentEvents >= normalLimit) {
                    false
                } else {
                    normalEventQueue.addLast(event)
                    true
                }
            }
            if (!accepted) {
                droppedByCategory[event.category] = (droppedByCategory[event.category] ?: 0L) + 1L
                droppedByLevel[event.level] = (droppedByLevel[event.level] ?: 0L) + 1L
                return false
            }
            notEmpty.signal()
            return true
        }
    }

    fun enqueueMaintenance(name: String, block: () -> Unit): Boolean {
        if (!running.get()) return false
        lock.withLock {
            controlQueue.addLast(LogWriteCommand.MaintenanceTask(name, block))
            notEmpty.signal()
        }
        return true
    }

    fun flush(timeoutMs: Long = 2000L): Boolean {
        if (!running.get()) return false
        val latch = CountDownLatch(1)
        lock.withLock {
            controlQueue.addLast(LogWriteCommand.FlushBarrier(latch))
            notEmpty.signal()
        }
        return runCatching {
            latch.await(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
    }

    fun healthSnapshot(): LogHealthSnapshot = lock.withLock {
        val lastErr = lastErrorTimestampMs.get().takeIf { it > 0L }
        LogHealthSnapshot(
            queueSize = highEventQueue.size + normalEventQueue.size,
            writtenCount = writtenCount.get(),
            writeFailureCount = writeFailureCount.get(),
            droppedByCategory = droppedByCategory.toMap(),
            droppedByLevel = droppedByLevel.toMap(),
            lastErrorTimestampMs = lastErr,
        )
    }

    fun shutdown(timeoutMs: Long = 2000L) {
        if (!running.compareAndSet(true, false)) return
        lock.withLock {
            notEmpty.signalAll()
        }
        runCatching { workerThread.join(timeoutMs.coerceAtLeast(1L)) }
    }

    private fun runLoop() {
        val batch = ArrayList<LogEvent>(batchSize)
        while (true) {
            var pendingControl: LogWriteCommand? = null
            batch.clear()

            lock.withLock {
                val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(flushIntervalMs)
                while (batch.isEmpty() && controlQueue.isEmpty() && running.get()) {
                    if (highEventQueue.isEmpty() && normalEventQueue.isEmpty()) {
                        notEmpty.await()
                    } else {
                        break
                    }
                }

                // 在非空且未到达攒批上限前，尽量收集到 batchSize 或等待 flushIntervalMs。
                while (batch.size < batchSize) {
                    while (batch.size < batchSize && highEventQueue.isNotEmpty()) {
                        batch.add(highEventQueue.removeFirst())
                    }
                    while (batch.size < batchSize && normalEventQueue.isNotEmpty()) {
                        batch.add(normalEventQueue.removeFirst())
                    }
                    if (batch.size >= batchSize || controlQueue.isNotEmpty() || !running.get()) {
                        break
                    }
                    val remainingNs = deadlineNs - System.nanoTime()
                    if (remainingNs <= 0L) break
                    notEmpty.awaitNanos(remainingNs)
                }

                if (highEventQueue.isEmpty() && normalEventQueue.isEmpty() && controlQueue.isNotEmpty()) {
                    pendingControl = controlQueue.removeFirst()
                }
            }

            if (batch.isNotEmpty()) {
                flushBatchSafely(batch)
            }

            pendingControl?.let { executeControlSafely(it) }

            if (!running.get()) {
                val hasRemaining = lock.withLock {
                    highEventQueue.isNotEmpty() || normalEventQueue.isNotEmpty() || controlQueue.isNotEmpty()
                }
                if (!hasRemaining) break
            }
        }
    }

    private fun flushBatchSafely(batch: List<LogEvent>) {
        try {
            sink.writeEvents(batch.toList())
            writtenCount.addAndGet(batch.size.toLong())
        } catch (t: Throwable) {
            writeFailureCount.incrementAndGet()
            val now = System.currentTimeMillis()
            lastErrorTimestampMs.set(now)
            logInternalRateLimited("LogDispatcher write batch failed (size=${batch.size})", t, now)
        }
    }

    private fun executeControlSafely(cmd: LogWriteCommand) {
        when (cmd) {
            is LogWriteCommand.FlushBarrier -> cmd.latch.countDown()
            is LogWriteCommand.MaintenanceTask -> {
                try {
                    cmd.block()
                } catch (t: Throwable) {
                    writeFailureCount.incrementAndGet()
                    val now = System.currentTimeMillis()
                    lastErrorTimestampMs.set(now)
                    logInternalRateLimited("LogDispatcher maintenance '${cmd.name}' failed", t, now)
                }
            }
            is LogWriteCommand.WriteEvent -> Unit
        }
    }

    private fun logInternalRateLimited(msg: String, error: Throwable, nowMs: Long) {
        val prev = lastInternalLogAtMs.get()
        if (nowMs - prev >= errorLogCooldownMs && lastInternalLogAtMs.compareAndSet(prev, nowMs)) {
            runCatching { internalErrorLogger(msg, error) }
        }
    }
}
