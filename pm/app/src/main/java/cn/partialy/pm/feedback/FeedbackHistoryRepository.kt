package cn.partialy.pm.feedback

import android.content.Context
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.discovery.ServiceDiscoveryManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
        val response = try {
            requestHistory(offset, limit)
        } catch (error: Exception) {
            retryAfterRefresh(error) { requestHistory(offset, limit) }
        }
        if (!response.success || response.code != 0 || response.data == null) {
            throw ConfigManager.ApiException(
                response.code,
                response.msg.ifBlank { "获取反馈记录失败" },
            )
        }
        response.data.copy(list = response.data.list.orEmpty())
    }

    /** 进入记录页时把本账号全部未读回复标记为已读，失败由下次冷启动重新下发兜底 */
    suspend fun markAllRepliesRead(): Boolean = withContext(Dispatchers.IO) {
        if (!isLoggedIn()) return@withContext false
        val call: suspend () -> Boolean = {
            val response = systemApiService.markFeedbackRepliesRead(
                authorization = requireAuthorization(),
                body = mapOf("all" to true),
            )
            if (response.code == 401) throw ConfigManager.ApiException(401, response.msg)
            response.success && response.code == 0
        }
        runCatching {
            try {
                call()
            } catch (error: Exception) {
                retryAfterRefresh(error) { call() }
            }
        }.getOrDefault(false)
    }

    private suspend fun requestHistory(offset: Int, limit: Int): FeedbackHistoryResponse {
        val response = systemApiService.getMyFeedbackHistory(
            authorization = requireAuthorization(),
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

    /** 401 时刷新一次账号 Token 后重试，其余异常直接抛出 */
    private suspend fun <T> retryAfterRefresh(error: Exception, retry: suspend () -> T): T {
        if (error is CancellationException) throw error
        val unauthorized = (error is HttpException && error.code() == 401) ||
            (error is ConfigManager.ApiException && (error.code == 401 || error.httpStatus == 401))
        if (!unauthorized) throw error
        val failedToken = AccountSessionStore.read(context).token.ifBlank { null }
        val refreshed = refreshMutex.withLock {
            runCatching {
                configManager.refreshAccountTokenSingleFlight(
                    context = context,
                    failedToken = failedToken,
                    clearOnAuthExpired = true,
                )
            }.getOrNull()
        }
        if (refreshed == null) throw error
        return retry()
    }
}
