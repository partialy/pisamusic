package cn.partialy.pm.network.auth

import android.content.Context
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.util.DeviceInfoCollector
import cn.partialy.pm.utils.ServerDevicePrefs
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DeviceBoundSystemRequest @Inject constructor(
    @ApplicationContext private val context: Context,
    private val configManager: ConfigManager,
) {
    private val authMutex = Mutex()

    suspend fun <T> execute(block: suspend (String?, String) -> T): T =
        executeForUser(AccountSessionStore.read(context).user.id, block)

    private suspend fun <T> executeForUser(
        expectedUserId: String,
        block: suspend (authHeader: String?, deviceToken: String) -> T,
    ): T {
        authMutex.withLock {
            if (ServerDevicePrefs.getMessageToken(context).isBlank() || ServerDevicePrefs.getDeviceId(context).isBlank()) {
                refreshDevice(expectedUserId)
            }
            val session = AccountSessionStore.read(context)
            check(session.user.id == expectedUserId) { "账号状态已变更，请重试" }
            if (session.loggedIn && session.expiresAt <= System.currentTimeMillis() + 60_000) {
                refreshAccount(expectedUserId)
            }
        }

        return try {
            invokeWithCurrentCredentials(expectedUserId, block)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            val unauthorized = (error is HttpException && error.code() == 401) ||
                (error is ConfigManager.ApiException && error.code == 401)
            if (!unauthorized) throw error
            authMutex.withLock {
                refreshDevice(expectedUserId)
                if (expectedUserId.isNotBlank()) refreshAccount(expectedUserId)
            }
            invokeWithCurrentCredentials(expectedUserId, block)
        }
    }

    private suspend fun <T> invokeWithCurrentCredentials(
        expectedUserId: String,
        block: suspend (authHeader: String?, deviceToken: String) -> T,
    ): T {
        val session = AccountSessionStore.read(context)
        check(session.user.id == expectedUserId) { "账号状态已变更，请重试" }
        check(session.user.id.isBlank() || session.loggedIn) { "登录已失效，请重新登录" }
        val deviceToken = ServerDevicePrefs.getMessageToken(context)
        check(deviceToken.isNotBlank()) { "设备身份不可用，请联网后重试" }
        val authHeader = session.token.takeIf { expectedUserId.isNotBlank() }?.let { "Bearer $it" }
        val result = block(authHeader, deviceToken)
        check(AccountSessionStore.read(context).user.id == expectedUserId) { "账号状态已变更，请重试" }
        return result
    }

    private suspend fun refreshDevice(expectedUserId: String) {
        val report = configManager.reportDevice(DeviceInfoCollector.build(context))
        check(AccountSessionStore.read(context).user.id == expectedUserId) { "账号状态已变更，请重试" }
        check(!report.locked) { "当前设备不可用" }
        require(report.id.isNotBlank() && report.messageToken.isNotBlank()) { "设备凭证无效" }
        ServerDevicePrefs.saveReportIdentity(context, report.id, report.messageToken)
    }

    private suspend fun refreshAccount(expectedUserId: String) {
        val session = AccountSessionStore.read(context)
        check(session.user.id == expectedUserId && session.loggedIn) { "登录已失效，请重新登录" }
        val refreshed = configManager.refreshAccountToken(session.token)
        check(refreshed.user.id == expectedUserId) { "账号状态已变更，请重试" }
        AccountSessionStore.save(context, refreshed)
    }
}
