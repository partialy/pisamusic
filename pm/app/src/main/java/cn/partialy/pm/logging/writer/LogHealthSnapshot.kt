package cn.partialy.pm.logging.writer

import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogLevel

/**
 * 异步日志写入器运行健康快照。
 */
data class LogHealthSnapshot(
    val queueSize: Int,
    val writtenCount: Long,
    val writeFailureCount: Long,
    val droppedByCategory: Map<LogCategory, Long>,
    val droppedByLevel: Map<LogLevel, Long>,
    val lastErrorTimestampMs: Long?,
)
