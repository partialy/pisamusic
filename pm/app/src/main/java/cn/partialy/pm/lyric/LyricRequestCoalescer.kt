package cn.partialy.pm.lyric

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 合并同一首远端歌曲的重叠加载，不持久化结果，也不创建独立后台作用域。 */
internal class LyricRequestCoalescer<T> {
    private val pending = ConcurrentHashMap<String, CompletableDeferred<T>>()

    suspend fun run(key: String, load: suspend () -> T): T {
        var retried = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val request = CompletableDeferred<T>()
            val existing = pending.putIfAbsent(key, request)
            if (existing != null) {
                try {
                    return existing.await()
                } catch (e: CancellationException) {
                    // 原请求的调用方离开时，仍然存活的消费者可以接管一次。
                    currentCoroutineContext().ensureActive()
                    if (retried) throw e
                    retried = true
                    continue
                }
            }
            try {
                val result = load()
                request.complete(result)
                return result
            } catch (e: Throwable) {
                pending.remove(key, request)
                request.completeExceptionally(e)
                throw e
            } finally {
                pending.remove(key, request)
            }
        }
    }
}
