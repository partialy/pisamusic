package cn.partialy.pm.logging

import java.util.UUID

/**
 * 统一持久化日志事件模型。
 */
data class LogEvent(
    val eventId: String = UUID.randomUUID().toString(),
    val traceId: String? = null,
    val spanId: String? = null,
    val parentSpanId: String? = null,
    val sessionId: String? = null,
    val accountScope: String = ACCOUNT_SCOPE_GUEST,
    val occurredAt: Long,
    val elapsedMs: Long,
    val category: LogCategory,
    val level: LogLevel,
    val eventName: String,
    val outcome: String? = null,
    val source: String? = null,
    val durationMs: Long? = null,
    val errorCode: String? = null,
    val message: String = "",
    val payloadJson: String = "{}",
    val appVersion: String = "",
    val schemaVersion: Int = 1,
) {
    val isHighPriority: Boolean
        get() = level.priority >= LogLevel.ERROR.priority

    companion object {
        const val ACCOUNT_SCOPE_GUEST = "guest"
        const val ACCOUNT_SCOPE_LEGACY_UNKNOWN = "legacy_unknown"
    }
}
