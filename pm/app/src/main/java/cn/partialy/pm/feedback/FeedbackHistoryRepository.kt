package cn.partialy.pm.feedback

import android.content.Context
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.discovery.ServiceDiscoveryManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import android.util.Log
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 反馈记录仓库：查询与已读全部走当前账号 User JWT，不再使用设备凭证。
 */
@Singleton
class FeedbackHistoryRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val systemApiService: SystemApiService,
    private val serviceDiscoveryManager: ServiceDiscoveryManager,
    private val configManager: ConfigManager,
) {
    private val refreshMutex = Mutex()
    private val readScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = mutableMapOf<Pair<Long, String>, Deferred<Boolean>>()

    fun accountGeneration() = AccountSessionStore.libraryGeneration

    fun resolveImageUrl(pathOrUrl: String?): String? {
        val raw = pathOrUrl?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
            return raw
        }
        return serviceDiscoveryManager.resolveApiUrl(raw)
    }

    fun isLoggedIn(): Boolean = AccountSessionStore.read(context).loggedIn

    suspend fun fetchHistory(offset: Int, limit: Int): FeedbackHistoryPageDto = withContext(Dispatchers.IO) {
        val generation = accountGeneration()
        val response = withAccountRequest(generation) { authorization ->
            requestHistory(offset, limit, authorization)
        }
        if (!response.success || response.code != 0 || response.data == null) {
            throw ConfigManager.ApiException(
                response.code,
                response.msg.ifBlank { "获取反馈记录失败" },
            )
        }
        if (generation != accountGeneration()) throw CancellationException("Account changed")
        response.data.copy(list = response.data.list.orEmpty())
    }

    /** 写回独立于详情及 Activity 生命周期，同账号同一记录合流。 */
    fun markReplyRead(item: FeedbackHistoryItemDto, generation: Long): Deferred<Boolean> {
        val key = generation to item.id
        synchronized(inFlight) {
            inFlight[key]?.let { return it }
            val task = readScope.async(start = CoroutineStart.LAZY) {
                if (generation != accountGeneration() || !isLoggedIn()) return@async false
                try {
                    val marked = withAccountRequest(generation) { authorization ->
                        val response = systemApiService.markFeedbackRepliesRead(
                            authorization = authorization,
                            body = FeedbackMarkReadRequest(listOf(item.id)),
                        )
                        if (!response.success || response.code != 0 || response.data == null) {
                            throw ConfigManager.ApiException(response.code, response.msg)
                        }
                        response.data.marked
                    }
                    if (marked !in 0..1) return@async false
                    // marked=0 可能是另一端已读，也可能没有有效回复；必须核对记录。
                    val confirmed = marked == 1 || fetchConfirmedDetail(item, generation)
                    if (!confirmed) return@async false
                    synchronized(AccountSessionStore.libraryBoundary) {
                        if (generation != accountGeneration()) return@async false
                        FeedbackUnreadStore.confirm(item.id, item.repliedAt, marked == 1)
                    }
                    // 跨端先读或摘要截断时，以服务端完整分页重新对账。
                    try {
                        reconcileUnread(generation)
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        Log.w("FeedbackRead", "Unread reconciliation failed", error)
                    }
                    true
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    Log.w("FeedbackRead", "Mark reply read failed", error)
                    false
                }
            }
            inFlight[key] = task
            task.invokeOnCompletion { synchronized(inFlight) { if (inFlight[key] === task) inFlight.remove(key) } }
            task.start()
            return task
        }
    }

    private fun authorizationFor(generation: Long): String =
        synchronized(AccountSessionStore.libraryBoundary) {
            if (generation != accountGeneration()) throw CancellationException("Account changed")
            requireAuthorization()
        }

    private suspend fun fetchConfirmedDetail(item: FeedbackHistoryItemDto, generation: Long): Boolean {
        val response = withAccountRequest(generation) { authorization ->
            val response = systemApiService.getMyFeedbackDetail(item.id, authorization)
            if (response.code == 401) throw ConfigManager.ApiException(401, response.msg)
            response
        }
        return response.success && response.code == 0 &&
            response.data?.let { it.replyRead && it.repliedAt == item.repliedAt } == true
    }

    fun refreshUnread(generation: Long) {
        readScope.async {
            try {
                reconcileUnread(generation)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                Log.w("FeedbackRead", "Unread refresh failed", error)
            }
        }
    }

    private suspend fun reconcileUnread(generation: Long) {
        val revision = FeedbackUnreadStore.revision
        var offset = 0
        val unread = mutableSetOf<String>()
        while (true) {
            val response = withAccountRequest(generation) { authorization ->
                val response = systemApiService.getMyFeedbackHistory(authorization, offset, 50)
                if (response.code == 401) throw ConfigManager.ApiException(401, response.msg)
                response
            }
            val page = response.data ?: return
            if (!response.success || response.code != 0) return
            val rows = page.list.orEmpty()
            rows.filter { it.status == "replied" && !it.replyRead }.forEach { unread.add(it.id) }
            if (!page.hasMore || rows.isEmpty()) break
            offset = page.offset + rows.size
        }
        synchronized(AccountSessionStore.libraryBoundary) {
            if (generation == accountGeneration()) FeedbackUnreadStore.replaceIfCurrent(revision, unread.size, unread)
        }
    }

    private suspend fun requestHistory(offset: Int, limit: Int, authorization: String): FeedbackHistoryResponse {
        val response = systemApiService.getMyFeedbackHistory(
            authorization = authorization,
            offset = offset,
            limit = limit,
        )
        if (response.code == 401) {
            throw ConfigManager.ApiException(401, response.msg)
        }
        return response
    }

    private fun requireAuthorization(): String {
        val session = AccountSessionStore.read(context)
        if (!session.loggedIn || session.token.isBlank()) {
            throw ConfigManager.ApiException(401, "请先登录后查看反馈记录")
        }
        return "Bearer ${session.token}"
    }

    private suspend fun <T> withAccountRequest(generation: Long, call: suspend (String) -> T): T {
        val authorization = authorizationFor(generation)
        val result = try { call(authorization) } catch (error: Exception) {
            retryAfterRefresh(error, generation, authorization.removePrefix("Bearer ")) {
                call(authorizationFor(generation))
            }
        }
        authorizationFor(generation)
        return result
    }

    /** 401 时刷新一次账号 Token 后重试，其余异常直接抛出 */
    private suspend fun <T> retryAfterRefresh(error: Exception, generation: Long, failedToken: String, retry: suspend () -> T): T {
        if (error is CancellationException) throw error
        val unauthorized = (error is HttpException && error.code() == 401) ||
            (error is ConfigManager.ApiException && (error.code == 401 || error.httpStatus == 401))
        if (!unauthorized) throw error
        val refreshed = refreshMutex.withLock {
            authorizationFor(generation)
            try {
                configManager.refreshAccountTokenSingleFlight(
                    context = context,
                    failedToken = failedToken,
                    expectedLibraryGeneration = generation,
                    clearOnAuthExpired = true,
                )
            } catch (refreshError: Exception) {
                if (refreshError is CancellationException) throw refreshError
                null
            }
        }
        if (refreshed == null) throw error
        authorizationFor(generation)
        return retry()
    }
}
