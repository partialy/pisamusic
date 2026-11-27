package cn.partialy.pm.ui.web

import android.content.Context
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.discovery.SystemServiceEndpointInterceptor
import cn.partialy.pm.util.DeviceInfoCollector
import cn.partialy.pm.utils.ServerDevicePrefs
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

data class SystemApiProxyResult(
    val ok: Boolean,
    val httpStatus: Int,
    val bodyJson: String?,
    val error: String?,
)

/**
 * H5 业务页通用加密系统接口代理：
 * - 复用 `@Named("system_okhttp")` 完成服务发现改写与 AES-GCM 端到端加解密；
 * - 严格限制请求方法与路径白名单前缀，不向 WebView 暴露 JWT 或设备凭证；
 * - 自动维护设备凭证与账号 JWT 刷新，遇到 401 自动刷新后重试一次。
 */
@Singleton
class WebHostSystemApiProxy @Inject constructor(
    @ApplicationContext private val context: Context,
    @Named("system_okhttp") private val systemOkHttp: OkHttpClient,
    private val configManager: ConfigManager,
) {
    private val authMutex = Mutex()

    suspend fun execute(method: String, path: String, bodyJson: String?): SystemApiProxyResult =
        withContext(Dispatchers.IO) {
            val cleanMethod = method.trim().uppercase()
            if (cleanMethod !in ALLOWED_METHODS) {
                return@withContext SystemApiProxyResult(false, 400, null, "不支持的请求方法")
            }

            val cleanPath = sanitizeAllowedPath(path)
                ?: return@withContext SystemApiProxyResult(false, 400, null, "接口路径不在允许范围内")

            val expectedUserId = AccountSessionStore.read(context).user.id
            ensureCredentials(expectedUserId)

            var response = executeOnce(expectedUserId, cleanMethod, cleanPath, bodyJson)
            if (isUnauthorized(response)) {
                authMutex.withLock {
                    refreshDevice(expectedUserId)
                    if (expectedUserId.isNotBlank()) refreshAccount(expectedUserId)
                }
                response = executeOnce(expectedUserId, cleanMethod, cleanPath, bodyJson)
            }
            response
        }

    private fun executeOnce(
        expectedUserId: String,
        method: String,
        cleanPath: String,
        bodyJson: String?,
    ): SystemApiProxyResult {
        val session = AccountSessionStore.read(context)
        check(session.user.id == expectedUserId) { "账号状态已变更，请重试" }
        check(session.user.id.isBlank() || session.loggedIn) { "登录已失效，请重新登录" }
        val deviceToken = ServerDevicePrefs.getMessageToken(context)
        check(deviceToken.isNotBlank()) { "设备身份不可用，请联网后重试" }

        val targetUrl = SystemServiceEndpointInterceptor.PLACEHOLDER_BASE_URL + cleanPath.removePrefix("/")
        val reqBuilder = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .header("x-pm-device-token", deviceToken)

        session.token.takeIf { expectedUserId.isNotBlank() && it.isNotBlank() }?.let { token ->
            reqBuilder.header("Authorization", "Bearer $token")
        }

        if (method == "POST") {
            val rawJson = bodyJson?.trim().takeIf { !it.isNullOrEmpty() } ?: "{}"
            reqBuilder.post(rawJson.toRequestBody(JSON_MEDIA_TYPE))
        } else {
            reqBuilder.get()
        }

        return systemOkHttp.newCall(reqBuilder.build()).execute().use { resp ->
            val rawBody = resp.body?.string().orEmpty()
            SystemApiProxyResult(
                ok = resp.isSuccessful,
                httpStatus = resp.code,
                bodyJson = rawBody.ifBlank { null },
                error = if (resp.isSuccessful) null else extractErrorMsg(rawBody) ?: "请求失败 (${resp.code})",
            )
        }
    }

    private suspend fun ensureCredentials(expectedUserId: String) {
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

    private fun isUnauthorized(result: SystemApiProxyResult): Boolean {
        if (result.httpStatus == 401) return true
        val body = result.bodyJson ?: return false
        return runCatching { JSONObject(body).optInt("code", -1) == 401 }.getOrDefault(false)
    }

    private fun extractErrorMsg(rawBody: String): String? {
        if (rawBody.isBlank()) return null
        return runCatching {
            JSONObject(rawBody).optString("msg").takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun sanitizeAllowedPath(rawPath: String): String? {
        val clean = rawPath.trim()
        if (!clean.startsWith("/") || clean.startsWith("//")) return null
        if (clean.contains("..") || clean.contains('\r') || clean.contains('\n')) return null
        if (clean.contains("http:", ignoreCase = true) || clean.contains("https:", ignoreCase = true)) return null
        val pathOnly = clean.substringBefore('?').substringBefore('#')
        val matched = ALLOWED_PATH_PREFIXES.any { prefix ->
            pathOnly == prefix || pathOnly.startsWith("$prefix/")
        }
        return if (matched) clean else null
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val ALLOWED_METHODS = setOf("GET", "POST")
        private val ALLOWED_PATH_PREFIXES = listOf(
            "/api/checkin",
            "/api/redemption-codes",
            "/api/song-downloads",
        )
    }
}
