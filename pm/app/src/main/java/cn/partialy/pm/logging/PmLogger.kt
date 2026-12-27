package cn.partialy.pm.logging

import android.os.SystemClock
import cn.partialy.pm.logging.crash.CrashSpool
import cn.partialy.pm.logging.privacy.LogSanitizer
import cn.partialy.pm.logging.trace.TraceContext
import cn.partialy.pm.logging.writer.LogDispatcher
import cn.partialy.pm.logging.writer.LogHealthSnapshot

/**
 * PM 统一日志入口：best-effort 异步入队，绝不阻塞或抛异常影响业务。
 */
class PmLogger(
    val policyStore: LogPolicyStore,
    private val dispatcher: LogDispatcher,
    val crashSpool: CrashSpool,
    private val appVersion: String,
    private val isDebugBuild: Boolean,
    private val wallTimeProvider: () -> Long = { System.currentTimeMillis() },
    private val elapsedTimeProvider: () -> Long = { SystemClock.elapsedRealtime() },
) {
    @Volatile
    private var onEventEnqueued: ((LogEvent) -> Unit)? = null

    fun setOnEventEnqueuedListener(listener: ((LogEvent) -> Unit)?) {
        onEventEnqueued = listener
    }

    fun captureGeneration(): Long = dispatcher.generation()

    fun log(
        category: LogCategory,
        level: LogLevel,
        eventName: String,
        message: String = "",
        fields: Map<String, Any?> = emptyMap(),
        trace: TraceContext? = null,
        outcome: String? = null,
        source: String? = null,
        durationMs: Long? = null,
        errorCode: String? = null,
        accountScope: String = LogEvent.ACCOUNT_SCOPE_GUEST,
        throwable: Throwable? = null,
        captureGeneration: Long = dispatcher.generation(),
        eventId: String? = null,
    ): Boolean {
        val acceptedEvent = when (category) {
            LogCategory.NETWORK -> eventName == "http_request"
            LogCategory.CRASH, LogCategory.PLAYBACK, LogCategory.DOWNLOAD -> level.priority >= LogLevel.ERROR.priority
            LogCategory.SYSTEM -> level.priority >= LogLevel.WARN.priority
            else -> false
        }
        if (!acceptedEvent) return false
        return runCatching {
            if (!policyStore.shouldPersist(category, level, isDebugBuild)) {
                return false
            }
            val safeMessage = buildSafeMessage(message, throwable)
            val safeFields = if (throwable == null) {
                fields
            } else {
                fields.toMutableMap().apply {
                    putIfAbsent("error_type", throwable::class.java.name)
                    putIfAbsent("stack_trace", LogSanitizer.sanitizeStackTrace(throwable, maxLength = 12_000))
                }
            }
            val payloadJson = LogSanitizer.sanitizePayloadMap(safeFields)
            val event = LogEvent(
                eventId = eventId?.takeIf { it.isNotBlank() } ?: java.util.UUID.randomUUID().toString(),
                traceId = trace?.traceId,
                spanId = trace?.spanId,
                parentSpanId = trace?.parentSpanId,
                sessionId = trace?.sessionId,
                accountScope = accountScope.ifBlank { LogEvent.ACCOUNT_SCOPE_GUEST },
                occurredAt = wallTimeProvider(),
                elapsedMs = elapsedTimeProvider(),
                category = category,
                level = level,
                eventName = eventName,
                outcome = outcome,
                source = source,
                durationMs = durationMs,
                errorCode = errorCode,
                message = safeMessage,
                payloadJson = payloadJson,
                appVersion = appVersion,
            )
            val accepted = dispatcher.tryEnqueue(event, captureGeneration)
            if (accepted) {
                runCatching { onEventEnqueued?.invoke(event) }
            }
            accepted
        }.getOrDefault(false)
    }

    fun debug(
        category: LogCategory,
        eventName: String,
        message: String = "",
        fields: Map<String, Any?> = emptyMap(),
        trace: TraceContext? = null,
        accountScope: String = LogEvent.ACCOUNT_SCOPE_GUEST,
    ): Boolean = log(
        category = category,
        level = LogLevel.DEBUG,
        eventName = eventName,
        message = message,
        fields = fields,
        trace = trace,
        accountScope = accountScope,
    )

    fun info(
        category: LogCategory,
        eventName: String,
        message: String = "",
        fields: Map<String, Any?> = emptyMap(),
        trace: TraceContext? = null,
        outcome: String? = null,
        source: String? = null,
        durationMs: Long? = null,
        accountScope: String = LogEvent.ACCOUNT_SCOPE_GUEST,
    ): Boolean = log(
        category = category,
        level = LogLevel.INFO,
        eventName = eventName,
        message = message,
        fields = fields,
        trace = trace,
        outcome = outcome,
        source = source,
        durationMs = durationMs,
        accountScope = accountScope,
    )

    fun warn(
        category: LogCategory,
        eventName: String,
        message: String = "",
        fields: Map<String, Any?> = emptyMap(),
        trace: TraceContext? = null,
        outcome: String? = null,
        source: String? = null,
        errorCode: String? = null,
        accountScope: String = LogEvent.ACCOUNT_SCOPE_GUEST,
        throwable: Throwable? = null,
    ): Boolean = log(
        category = category,
        level = LogLevel.WARN,
        eventName = eventName,
        message = message,
        fields = fields,
        trace = trace,
        outcome = outcome,
        source = source,
        errorCode = errorCode,
        accountScope = accountScope,
        throwable = throwable,
    )

    fun error(
        category: LogCategory,
        eventName: String,
        message: String = "",
        fields: Map<String, Any?> = emptyMap(),
        trace: TraceContext? = null,
        outcome: String? = null,
        source: String? = null,
        errorCode: String? = null,
        accountScope: String = LogEvent.ACCOUNT_SCOPE_GUEST,
        throwable: Throwable? = null,
    ): Boolean = log(
        category = category,
        level = LogLevel.ERROR,
        eventName = eventName,
        message = message,
        fields = fields,
        trace = trace,
        outcome = outcome,
        source = source,
        errorCode = errorCode,
        accountScope = accountScope,
        throwable = throwable,
    )

    fun flush(timeoutMs: Long = 2000L): Boolean = dispatcher.flush(timeoutMs)

    fun healthSnapshot(): LogHealthSnapshot = dispatcher.healthSnapshot()

    private fun buildSafeMessage(message: String, throwable: Throwable?): String {
        val raw = when {
            message.isNotBlank() -> message
            throwable != null -> throwable.message ?: throwable::class.java.simpleName
            else -> ""
        }
        return LogSanitizer.sanitizeText(raw, LogHardLimits.MAX_MESSAGE_LENGTH)
    }
}
