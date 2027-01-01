package cn.partialy.pm.player.source

import cn.partialy.pm.logging.trace.RequestTraceContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.EmptyCoroutineContext

/** 同一请求可由多个调用方共享，最后一个调用方离开时停止剩余工作。 */
internal class PlaybackSourceInFlight<K, V> {
    private class Request<V>(val result: Deferred<V>, var callers: Int = 0)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val requests = mutableMapOf<K, Request<V>>()

    suspend fun await(key: K, resolve: suspend () -> V): V {
        val callerContext = currentCoroutineContext()
        callerContext.ensureActive()
        val trace = callerContext[RequestTraceContext] ?: EmptyCoroutineContext
        val request = synchronized(lock) {
            val existing = requests[key]?.takeUnless { it.result.isCompleted || it.result.isCancelled }
            val current = existing ?: Request(scope.async(trace, start = CoroutineStart.LAZY) { resolve() })
                .also { requests[key] = it }
            current.callers++
            current
        }
        try {
            return request.result.await()
        } finally {
            val unused = synchronized(lock) {
                request.callers--
                if (request.callers == 0 && requests[key] === request) requests.remove(key)
                request.callers == 0
            }
            if (unused) request.result.cancel()
        }
    }
}
