package cn.partialy.pm.network

import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.cookie.MusicSessionSnapshot
import cn.partialy.pm.network.cookie.ThirdPartyCookiePolicy
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.kg.DfidHolder
import okhttp3.Call
import okhttp3.RequestBody

/**
 * 在每次请求中自动附加持久化 Cookie。
 *
 * 普通业务接口只允许读取 SQLite / 内存中的登录 Cookie，忽略响应 `Set-Cookie`，避免不同设备或账号
 * 被服务端响应头污染。登录态变更应由登录流程或 WebView 导入显式写入 [MusicCookieManager]。
 */
class CookieSessionHttp(
    private val source: String,
    private val cookieManager: MusicCookieManager,
    private val dfidHolder: DfidHolder? = null,
) {

    internal fun getBlocking(
        target: ConfigManager.RuntimeUrlTarget,
        params: Map<String, String?> = emptyMap(),
        session: MusicSessionSnapshot? = null,
        extraCookies: Map<String, String> = emptyMap(),
        extraHeaders: Map<String, String> = emptyMap(),
    ): CookieHttpResult {
        val current = prepareCookieHeader(session, extraCookies)
        val response = CookieRequest.getBlocking(
            url = target.url,
            params = attachDefaultParams(params),
            cookie = current,
            extraHeaders = extraHeaders,
            mergeResponseSetCookie = false,
            runtimeState = target.state,
        )
        verifySession(session)
        return response
    }

    internal fun postBlocking(
        target: ConfigManager.RuntimeUrlTarget,
        params: Map<String, String?> = emptyMap(),
        bodyBytes: ByteArray = ByteArray(0),
        contentType: String? = null,
        session: MusicSessionSnapshot? = null,
        extraCookies: Map<String, String> = emptyMap(),
        extraHeaders: Map<String, String> = emptyMap(),
    ): CookieHttpResult {
        val current = prepareCookieHeader(session, extraCookies)
        val response = CookieRequest.postBlocking(
            url = target.url,
            params = attachDefaultParams(params),
            bodyBytes = bodyBytes,
            contentType = contentType,
            cookie = current,
            extraHeaders = extraHeaders,
            mergeResponseSetCookie = false,
            runtimeState = target.state,
        )
        verifySession(session)
        return response
    }

    internal fun postBodyBlocking(
        target: ConfigManager.RuntimeUrlTarget,
        params: Map<String, String?> = emptyMap(),
        bodyFactory: (emitProgress: Boolean) -> RequestBody,
        session: MusicSessionSnapshot? = null,
        extraCookies: Map<String, String> = emptyMap(),
        extraHeaders: Map<String, String> = emptyMap(),
        onCallCreated: ((Call) -> Unit)? = null,
    ): CookieHttpResult {
        val current = prepareCookieHeader(session, extraCookies)
        val response = CookieRequest.postBodyBlocking(
            url = target.url,
            params = attachDefaultParams(params),
            bodyFactory = bodyFactory,
            cookie = current,
            extraHeaders = extraHeaders,
            mergeResponseSetCookie = false,
            runtimeState = target.state,
            onCallCreated = onCallCreated,
        )
        verifySession(session)
        return response
    }

    private fun attachDefaultParams(params: Map<String, String?>): Map<String, String?> {
        if (source != MusicCookieManager.SOURCE_KG) return params
        val dfid = dfidHolder?.dfid?.trim()
        if (dfid.isNullOrEmpty() || params.containsKey("dfid")) return params
        return LinkedHashMap(params).apply { put("dfid", dfid) }
    }

    private fun prepareCookieHeader(
        session: MusicSessionSnapshot?,
        extraCookies: Map<String, String>,
    ): String? {
        verifySession(session)
        val rawStored = (session?.cookie ?: cookieManager.getCookie(source).cookie).trim()
        val hasValidStored = rawStored.isNotEmpty() &&
            ThirdPartyCookiePolicy.hasValidSessionCredentials(source, rawStored)
        if (session != null && !hasValidStored) {
            error("第三方登录凭证无效，请重新登录")
        }
        val stored = if (hasValidStored) rawStored else ""
        return if (extraCookies.isEmpty()) {
            stored.takeIf { it.isNotEmpty() }
        } else {
            CookieRequest.parseCookieHeader(stored).apply { putAll(extraCookies) }
                .entries.joinToString("; ") { (key, value) -> "$key=$value" }
        }
    }

    private fun verifySession(session: MusicSessionSnapshot?) {
        if (session != null) {
            check(session.source == source && cookieManager.withCurrentSession(session) { true } == true) {
                "登录状态已变化"
            }
        }
    }
}
