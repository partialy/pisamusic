package cn.partialy.pm.logging.trace

import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.PmLoggerRuntime
import kotlinx.coroutines.ThreadContextElement
import okhttp3.Call
import okhttp3.Request
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Coroutine-owned immutable state; restored by the coroutine runtime at every suspension.
 * Worker threads receive only the immutable Request tag, not a thread-local lookup. */
class RequestTraceContext(val tag: LogTraceTag) :
    ThreadContextElement<LogTraceTag?>, AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RequestTraceContext> {
        private val bridge = ThreadLocal<LogTraceTag?>()
        fun snapshot(): LogTraceTag? = bridge.get()
    }

    override fun updateThreadContext(context: CoroutineContext): LogTraceTag? =
        bridge.get().also { bridge.set(tag) }

    override fun restoreThreadContext(context: CoroutineContext, oldState: LogTraceTag?) {
        if (oldState == null) bridge.remove() else bridge.set(oldState)
    }
}

fun Request.withDiagnosticTrace(parent: LogTraceTag? = RequestTraceContext.snapshot()): Request {
    if (tag(LogTraceTag::class.java) != null) return this
    val child = parent?.copy(context = LogTrace.childSpan(parent.context))
        ?: header("X-PM-Playback-Trace-Id")?.takeIf { it.matches(Regex("[a-fA-F0-9-]{32,36}")) }?.let { id ->
            LogTraceTag(LogTrace.childSpan(TraceContext(id, id.replace("-", "").take(16))), LogCategory.PLAYBACK)
        } ?: LogTraceTag(LogTrace.newTrace(), LogCategory.NETWORK)
    return newBuilder().tag(LogTraceTag::class.java, child.copy(accountScope = child.accountScope ?: PmLoggerRuntime.currentAccountScopeOrGuest())).build()
}

fun Call.Factory.traced(): Call.Factory = Call.Factory { request -> newCall(request.withDiagnosticTrace()) }

fun diagnosticScope(trace: TraceContext, category: LogCategory, source: String? = null, accountScope: String? = null) =
    RequestTraceContext(LogTraceTag(trace, category, source = source, accountScope = accountScope))
