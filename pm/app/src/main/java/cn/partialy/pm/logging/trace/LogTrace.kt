package cn.partialy.pm.logging.trace

import java.util.UUID

/**
 * 链路与 Span ID 生成工具。
 */
object LogTrace {
    fun newId(): String = UUID.randomUUID().toString().replace("-", "")

    fun newTrace(sessionId: String? = null): TraceContext {
        val id = newId()
        return TraceContext(
            traceId = id,
            spanId = id.take(16),
            parentSpanId = null,
            sessionId = sessionId,
        )
    }

    fun childSpan(parent: TraceContext): TraceContext = TraceContext(
        traceId = parent.traceId,
        spanId = newId().take(16),
        parentSpanId = parent.spanId,
        sessionId = parent.sessionId,
    )
}
