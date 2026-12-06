package cn.partialy.pm.network.checkin

import android.content.Context
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.auth.DeviceBoundSystemRequest
import cn.partialy.pm.network.config.ConfigManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CheckinRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: SystemApiService,
    private val deviceRequest: DeviceBoundSystemRequest,
) {
    suspend fun getStatus(): CheckinStatusDto = withContext(Dispatchers.IO) {
        val session = AccountSessionStore.read(context)
        val authHeader = session.token.takeIf { session.loggedIn }?.let { "Bearer $it" }
        val response = api.getCheckinStatus(authHeader)
        if (!response.success || response.code != 0 || response.data == null) {
            throw ConfigManager.ApiException(
                response.code,
                response.msg.ifBlank { "获取签到状态失败" },
            )
        }
        response.data
    }

    suspend fun submitCheckin(): CheckinSubmitData = withContext(Dispatchers.IO) {
        val response = deviceRequest.execute { authHeader, deviceToken ->
            if (authHeader.isNullOrBlank()) {
                throw ConfigManager.ApiException(401, "请先登录后再签到")
            }
            val result = api.submitCheckin(authHeader, deviceToken)
            if (result.code == 401) throw ConfigManager.ApiException(401, result.msg)
            result
        }
        if (!response.success || response.code != 0 || response.data == null) {
            throw ConfigManager.ApiException(
                response.code,
                response.msg.ifBlank { "签到失败，请稍后重试" },
            )
        }
        response.data
    }

    suspend fun getHistory(offset: Int = 0, limit: Int = 20): CheckinHistoryPage = withContext(Dispatchers.IO) {
        val session = AccountSessionStore.read(context)
        if (!session.loggedIn) throw ConfigManager.ApiException(401, "请先登录")
        val response = api.getCheckinHistory("Bearer ${session.token}", offset, limit)
        if (!response.success || response.code != 0 || response.data == null) {
            throw ConfigManager.ApiException(
                response.code,
                response.msg.ifBlank { "获取签到记录失败" },
            )
        }
        response.data
    }
}
