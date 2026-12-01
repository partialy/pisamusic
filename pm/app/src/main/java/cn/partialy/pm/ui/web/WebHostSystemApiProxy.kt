package cn.partialy.pm.ui.web

import android.content.Context
import android.util.Log
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.discovery.SystemServiceEndpointInterceptor
import cn.partialy.pm.util.DeviceInfoCollector
import cn.partialy.pm.utils.ServerDevicePrefs
import com.google.gson.JsonParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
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
    val errorCode: String? = null,
)

@Singleton
class WebHostSystemApiProxy @Inject constructor(
    @ApplicationContext private val context: Context,
    @Named("h5_system_okhttp") private val client: OkHttpClient,
    private val configManager: ConfigManager,
    private val policy: WebHostApiPolicyManager,
) {
    private val authMutex = Mutex()
    private fun failure(code: String, message: String, status: Int = 403) =
        SystemApiProxyResult(false, status, null, message, code)

    internal suspend fun execute(origin: String, method: String, path: String, bodyJson: String?,
        identity: Long, pageValid: () -> Boolean): SystemApiProxyResult {
        fun valid() = pageValid() && AccountSessionStore.libraryGeneration == identity
        return try {
            withTimeout(15_000L) {
                if (!valid()) return@withTimeout failure("CONTEXT_CHANGED", "页面或账号状态已变更")
                val initial = policy.authorize(origin, method, path)
                if (!valid()) return@withTimeout failure("CONTEXT_CHANGED", "页面或账号状态已变更")
                val body = if (initial.method == "POST") {
                    val raw = bodyJson?.trim()?.ifBlank { "{}" } ?: "{}"
                    if (raw.toByteArray(Charsets.UTF_8).size > 64 * 1024)
                        return@withTimeout failure("INVALID_PARAMS", "请求体积超过限制", 400)
                    try { JsonParser().parse(raw).toString() }
                    catch (_: Exception) { return@withTimeout failure("INVALID_PARAMS", "请求体格式无效", 400) }
                } else {
                    if (bodyJson != null) return@withTimeout failure("INVALID_PARAMS", "GET 不支持请求体", 400)
                    null
                }
                val session = AccountSessionStore.read(context)
                val expectedUser = if (session.loggedIn) session.user.id else ""
                if (initial.auth == "user" && expectedUser.isEmpty())
                    return@withTimeout failure("LOGIN_REQUIRED", "请先登录", 401)
                suspend fun runOnce(): SystemApiProxyResult {
                    val allowed = policy.authorize(origin, initial.method, initial.path)
                    if (!valid() || allowed.auth != initial.auth)
                        return failure("CONTEXT_CHANGED", "页面或请求权限已变更")
                    if (initial.auth != "none") ensureCredentials(expectedUser, identity, initial.auth)
                    if (!valid()) return failure("CONTEXT_CHANGED", "页面或账号状态已变更")
                    val latest = policy.authorize(origin, initial.method, initial.path)
                    if (!valid() || latest.auth != initial.auth)
                        return failure("CONTEXT_CHANGED", "页面或请求权限已变更")
                    val result = executeOnce(expectedUser, identity, initial, body)
                    if (!valid()) return failure("CONTEXT_CHANGED", "页面或账号状态已变更")
                    val current = policy.authorize(origin, initial.method, initial.path)
                    if (!valid() || current.auth != initial.auth)
                        return failure("CONTEXT_CHANGED", "页面或请求权限已变更")
                    return result
                }
                val capturedDeviceToken = ServerDevicePrefs.getMessageToken(context)
                val capturedSessionToken = AccountSessionStore.read(context).token
                var result = runOnce()
                // 非幂等 POST 不自动重放，GET 凭证失效允许刷新一次。
                if (initial.method == "GET" && initial.auth != "none" && result.errorCode == null &&
                    isUnauthorized(result) && valid()) {
                    authMutex.withLock {
                        checkIdentity(expectedUser, identity)
                        refreshDevice(expectedUser, identity, failedMessageToken = capturedDeviceToken.ifBlank { null })
                        if (expectedUser.isNotBlank() && initial.auth in setOf("optional", "user"))
                            refreshAccount(expectedUser, identity, failedToken = capturedSessionToken.ifBlank { null })
                    }
                    if (!valid()) return@withTimeout failure("CONTEXT_CHANGED", "页面或账号状态已变更")
                    result = runOnce()
                }
                result
            }
        } catch (_: TimeoutCancellationException) {
            failure("REQUEST_TIMEOUT", "请求超时，请稍后重试", 408)
        } catch (e: CancellationException) {
            throw e
        } catch (e: WebHostPolicyException) {
            failure(e.code, e.message.orEmpty())
        } catch (e: ConfigManager.ApiException) {
            if (!valid()) failure("CONTEXT_CHANGED", "页面或账号状态已变更")
            else {
                Log.w(TAG, "System API proxy upstream error: method=$method path=$path code=${e.code}", e)
                val status = e.httpStatus ?: if (e.code == 401) 401 else 500
                failure(
                    if (status == 401) "AUTH_EXPIRED" else "API_ERROR",
                    e.message.ifBlank { "请求失败" },
                    status,
                )
            }
        } catch (e: IllegalStateException) {
            if (!valid()) failure("CONTEXT_CHANGED", "页面或账号状态已变更")
            else {
                Log.w(TAG, "System API proxy credential/state error: method=$method path=$path", e)
                failure("CREDENTIAL_ERROR", e.message?.takeIf { it.isNotBlank() } ?: "设备或账号状态异常，请重试", 401)
            }
        } catch (e: IllegalArgumentException) {
            if (!valid()) failure("CONTEXT_CHANGED", "页面或账号状态已变更")
            else {
                Log.w(TAG, "System API proxy credential invalid: method=$method path=$path", e)
                failure("CREDENTIAL_ERROR", e.message?.takeIf { it.isNotBlank() } ?: "设备凭证无效，请重试", 401)
            }
        } catch (e: Exception) {
            if (!valid()) failure("CONTEXT_CHANGED", "页面或账号状态已变更")
            else {
                Log.w(TAG, "System API proxy network error: method=$method path=$path", e)
                failure("NETWORK_ERROR", "网络请求失败", 0)
            }
        }
    }

    private fun checkIdentity(expectedUserId: String, identity: Long) {
        val session = AccountSessionStore.read(context)
        check(AccountSessionStore.libraryGeneration == identity &&
            (if (session.loggedIn) session.user.id else "") == expectedUserId) { "账号状态已变更，请重试" }
    }

    private suspend fun executeOnce(expectedUserId: String, identity: Long, authorized: WebHostAuthorizedRequest,
        body: String?): SystemApiProxyResult {
        checkIdentity(expectedUserId, identity)
        val session = AccountSessionStore.read(context)
        val req = Request.Builder()
            .url(SystemServiceEndpointInterceptor.PLACEHOLDER_BASE_URL + authorized.path.removePrefix("/"))
            .header("Accept", "application/json")
        if (authorized.auth != "none") {
            val deviceToken = ServerDevicePrefs.getMessageToken(context)
            check(deviceToken.isNotBlank()) { "设备身份不可用" }
            req.header("x-pm-device-token", deviceToken)
        }
        if (authorized.auth in setOf("optional", "user") && expectedUserId.isNotBlank()) {
            check(session.loggedIn && session.token.isNotBlank()) { "登录已失效，请重新登录" }
            req.header("Authorization", "Bearer ${session.token}")
        }
        if (authorized.method == "POST") req.post((body ?: "{}").toRequestBody(JSON_MEDIA_TYPE)) else req.get()
        return client.newCall(req.build()).awaitWebHostResponse { resp ->
            val raw = resp.body?.string().orEmpty()
            val parsed = runCatching { JSONObject(raw) }.getOrNull()
            val ok = resp.isSuccessful && parsed != null && parsed.optBoolean("success") && parsed.optInt("code", -1) == 0
            SystemApiProxyResult(ok, resp.code, raw.ifBlank { null },
                if (ok) null else parsed?.optString("msg")?.takeIf { it.isNotBlank() } ?: "请求失败")
        }
    }

    private suspend fun ensureCredentials(expectedUserId: String, identity: Long, auth: String) {
        authMutex.withLock {
            checkIdentity(expectedUserId, identity)
            if (ServerDevicePrefs.getMessageToken(context).isBlank() || ServerDevicePrefs.getDeviceId(context).isBlank())
                refreshDevice(expectedUserId, identity)
            val session = AccountSessionStore.read(context)
            if (auth in setOf("optional", "user") && session.loggedIn &&
                session.expiresAt <= System.currentTimeMillis() + 60_000L)
                refreshAccount(expectedUserId, identity)
            checkIdentity(expectedUserId, identity)
        }
    }

    private suspend fun refreshDevice(expectedUserId: String, identity: Long, failedMessageToken: String? = null) {
        configManager.refreshDeviceIdentitySingleFlight(
            context = context,
            failedMessageToken = failedMessageToken,
            expectedUserId = expectedUserId,
            expectedLibraryGeneration = identity,
        )
        checkIdentity(expectedUserId, identity)
    }

    private suspend fun refreshAccount(expectedUserId: String, identity: Long, failedToken: String? = null) {
        checkIdentity(expectedUserId, identity)
        val session = AccountSessionStore.read(context)
        check(session.loggedIn) { "登录已失效，请重新登录" }
        configManager.refreshAccountTokenSingleFlight(
            context = context,
            failedToken = failedToken,
            expectedUserId = expectedUserId,
            expectedLibraryGeneration = identity,
        )
        checkIdentity(expectedUserId, identity)
    }

    private fun isUnauthorized(result: SystemApiProxyResult): Boolean =
        result.httpStatus == 401 || runCatching { JSONObject(result.bodyJson.orEmpty()).optInt("code", -1) == 401 }.getOrDefault(false)

    companion object {
        private const val TAG = "WebHostSystemApiProxy"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
