package cn.partialy.pm.logging.writer

import cn.partialy.pm.logging.LogEvent
import java.util.concurrent.CountDownLatch

/**
 * 异步日志写入线程指令。
 */
sealed interface LogWriteCommand {
    data class WriteEvent(
        val event: LogEvent,
        val highPriority: Boolean,
    ) : LogWriteCommand

    data class MaintenanceTask(
        val name: String,
        val block: () -> Unit,
    ) : LogWriteCommand

    data class FlushBarrier(
        val latch: CountDownLatch,
    ) : LogWriteCommand
}
