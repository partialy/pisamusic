package cn.partialy.pm.logging.trace

import cn.partialy.pm.logging.LogCategory

/**
 * 显式传递的链路上下文，不依赖 ThreadLocal。
 */
data class TraceContext(
    val traceId: String,
    val spanId: String,
    val parentSpanId: String? = null,
    val sessionId: String? = null,
)

/**
 * OkHttp `Request.tag` 承载对象，用于将业务链路关联到网络 Span。
 */
data class LogTraceTag(
    val context: TraceContext,
    val category: LogCategory,
    val internalRequest: Boolean = false,
    val source: String? = null,
    val accountScope: String? = null,
)
