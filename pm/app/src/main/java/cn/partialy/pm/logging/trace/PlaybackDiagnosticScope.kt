package cn.partialy.pm.logging.trace

import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.PmLoggerRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** Independent entry point for playback resolver and its async children; no cache dependency. */
suspend fun <T> withPlaybackDiagnosticScope(
    operation: String,
    source: String? = null,
    isFailure: (T) -> Boolean = { false },
    block: suspend () -> T,
): T {
    val parent = coroutineContext[RequestTraceContext]?.tag
    val trace = parent?.context?.let(LogTrace::childSpan) ?: LogTrace.newTrace()
    val scope = parent?.accountScope ?: PmLoggerRuntime.currentAccountScopeOrGuest()
    val started = System.nanoTime()
    fun event(outcome: String, level: LogLevel, error: Throwable? = null) {
        runCatching {
            PmLoggerRuntime.getOrNull()?.log(
                category = LogCategory.PLAYBACK, level = level,
                eventName = "playback_diagnostic_" + operation,
                trace = trace, source = source, accountScope = scope, outcome = outcome,
                durationMs = (System.nanoTime() - started) / 1_000_000L,
                errorCode = error?.javaClass?.simpleName,
                fields = mapOf("operation" to operation, "error_type" to error?.javaClass?.simpleName),
            )
        }
    }
    return withContext(diagnosticScope(trace, LogCategory.PLAYBACK, source, scope)) {
        event("started", LogLevel.INFO)
        try {
            block().also { if (isFailure(it)) event("failed", LogLevel.WARN) else event("success", LogLevel.INFO) }
        } catch (e: CancellationException) {
            event("cancelled", LogLevel.INFO, e)
            throw e
        } catch (e: Exception) {
            event("failed", LogLevel.ERROR, e)
            throw e
        }
    }
}
