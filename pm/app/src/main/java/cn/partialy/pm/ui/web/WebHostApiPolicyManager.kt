package cn.partialy.pm.ui.web

import android.os.SystemClock
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.network.discovery.SystemServiceEndpointInterceptor
import cn.partialy.pm.network.discovery.ServiceDiscoveryManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

@Singleton
class WebHostApiPolicyManager @Inject constructor(
    @Named("h5_system_okhttp") private val client: OkHttpClient,
    private val discovery: ServiceDiscoveryManager,
) {
    private data class Cache(val policy: WebHostApiPolicy, val at: Long)
    private val mutex = Mutex()
    @Volatile private var cache: Cache? = null
    private var lastAttempt: Long? = null

    internal suspend fun read(force: Boolean = false): WebHostApiPolicy = mutex.withLock {
        val now = SystemClock.elapsedRealtime()
        fun usable(): WebHostApiPolicy? = cache?.takeIf { SystemClock.elapsedRealtime() - it.at < 300_000L }?.policy
        if (!force && cache?.let { now - it.at < 60_000L } == true) return@withLock cache!!.policy
        if (lastAttempt?.let { now - it < 5_000L } == true) return@withLock usable()
            ?: throw WebHostPolicyException("POLICY_UNAVAILABLE", "请求权限配置暂不可用")
        lastAttempt = now
        try {
            val req = Request.Builder().url(SystemServiceEndpointInterceptor.PLACEHOLDER_BASE_URL + "api/config/h5-api-proxy")
                .header("Accept", "application/json").get().build()
            val call = client.newCall(req)
            call.timeout().timeout(5, java.util.concurrent.TimeUnit.SECONDS)
            val policy = call.awaitWebHostResponse { resp ->
                check(resp.isSuccessful)
                val body = JSONObject(resp.body?.string().orEmpty())
                check(body.optBoolean("success") && body.optInt("code", -1) == 0)
                WebHostApiRules.parse(body.getJSONObject("data"))
            }
            cache = Cache(policy, SystemClock.elapsedRealtime())
            policy
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            usable() ?: throw WebHostPolicyException("POLICY_UNAVAILABLE", "请求权限配置暂不可用")
        }
    }

    internal suspend fun authorize(origin: String, method: String, path: String): WebHostAuthorizedRequest {
        val policy = read()
        return try { WebHostApiRules.authorize(policy, origin, method, path) }
        catch (e: WebHostPolicyException) {
            if (e.code == "INVALID_PARAMS" || e.code == "METHOD_NOT_ALLOWED") throw e
            WebHostApiRules.authorize(read(force = true), origin, method, path)
        }
    }

    /** 账号资料权限独立于代理白名单，正式版仅限 HTTPS 既有业务页面来源，开发版兼容已配置/授权的 HTTP 源。 */
    internal suspend fun allowsLegacyProfile(url: String): Boolean {
        val allowHttp = BuildConfig.DEBUG
        val origin = WebHostApiRules.documentOrigin(url, allowHttp = allowHttp) ?: return false
        val path = url.toHttpUrlOrNull()?.encodedPath ?: return false
        if (path != "/h5" && !path.startsWith("/h5/")) return false
        if (origin in setOf("https://pisamusic.partialy.cn", "https://pm.hs.partialy.cn")) return true
        if (discovery.currentSnapshot().document.desktop.serviceOrigins.any {
                WebHostApiRules.documentOrigin(it.apiBaseUrl, allowHttp = allowHttp) == origin
            }) return true
        return try {
            val current = read()
            if (current.businessOrigin == origin) return true
            allowHttp && current.enabled && current.rules.any { it.enabled && it.origin == origin }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }
}
