package cn.partialy.pm.ui.web

import cn.partialy.pm.BuildConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

internal data class WebHostApiEndpoint(
    val method: String,
    val path: String,
    val auth: String,
    val enabled: Boolean,
    val query: Map<String, Set<String>>?,
)
internal data class WebHostApiOrigin(val origin: String, val enabled: Boolean, val endpoints: List<WebHostApiEndpoint>)
internal data class WebHostApiPolicy(
    val enabled: Boolean,
    val version: Long,
    val rules: List<WebHostApiOrigin>,
    val businessOrigin: String?,
)
internal data class WebHostAuthorizedRequest(val method: String, val path: String, val auth: String)

internal class WebHostPolicyException(val code: String, message: String) : Exception(message)

internal object WebHostApiRules {
    private val pathPattern = Regex("^/api/[A-Za-z0-9_-]+(?:/[A-Za-z0-9_-]+)*$")
    private val queryKey = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val denied = listOf("/api/admin", "/api/auth", "/api/device", "/api/setup", "/api/config/startup",
        "/api/config/desktop-startup", "/api/config/bootstrap", "/api/config/v2/startup",
        "/api/config/v2/desktop-startup", "/api/config/v2/bootstrap", "/api/config/h5-api-proxy")

    fun documentOrigin(raw: String, allowHttp: Boolean = BuildConfig.DEBUG): String? {
        if (raw.any { it.code <= 32 || it.code == 127 || it == '\\' }) return null
        val url = raw.toHttpUrlOrNull() ?: return null
        if ((!url.isHttps && !allowHttp) || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        return url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().removeSuffix("/")
    }

    private fun validPath(path: String): Boolean {
        val lower = path.lowercase(java.util.Locale.ROOT)
        return path.length <= 300 && pathPattern.matches(path) &&
            denied.none { lower == it || lower.startsWith("$it/") }
    }
    private fun boolean(raw: JSONObject, key: String): Boolean =
        raw.get(key) as? Boolean ?: error("权限配置无效")
    private fun string(raw: JSONObject, key: String): String =
        raw.get(key) as? String ?: error("权限配置无效")
    private fun number(raw: JSONObject, key: String): Long {
        val value = raw.get(key) as? Number ?: error("权限配置无效")
        val long = value.toLong()
        require(long >= 0 && long <= 9007199254740991L && value.toDouble() == long.toDouble())
        return long
    }

    fun parse(raw: JSONObject, allowHttp: Boolean = BuildConfig.DEBUG): WebHostApiPolicy {
        val version = number(raw, "version")
        number(raw, "updatedAt")
        val rules = raw.getJSONArray("rules")
        require(rules.length() <= 32)
        val origins = mutableSetOf<String>()
        val parsed = (0 until rules.length()).map { index ->
            val rule = rules.getJSONObject(index)
            val origin = string(rule, "origin")
            require(documentOrigin(origin, allowHttp = true) == origin && origins.add(origin))
            val endpoints = rule.getJSONArray("endpoints")
            require(endpoints.length() <= 100)
            val seen = mutableSetOf<String>()
            val parsedEndpoints = (0 until endpoints.length()).map { i ->
                val endpoint = endpoints.getJSONObject(i)
                val method = string(endpoint, "method")
                val path = string(endpoint, "path")
                val auth = string(endpoint, "auth")
                require(method in setOf("GET", "POST") && validPath(path) && seen.add("$method $path"))
                require(auth in setOf("none", "device", "optional", "user"))
                val query = if (!endpoint.has("query")) null else {
                    val q = endpoint.getJSONObject("query")
                    require(q.length() in 1..16)
                    q.keys().asSequence().associateWith { key ->
                        require(queryKey.matches(key))
                        val values = q.getJSONArray(key)
                        require(values.length() in 1..64)
                        (0 until values.length()).map { j ->
                            (values.get(j) as? String ?: error("权限配置无效")).also {
                                require(it.isNotEmpty() && it.length <= 256)
                            }
                        }.toSet()
                    }
                }
                if (path.equals("/api/config/get", ignoreCase = true)) require(query?.keys == setOf("id"))
                WebHostApiEndpoint(method, path, auth, boolean(endpoint, "enabled"), query)
            }
            WebHostApiOrigin(origin, boolean(rule, "enabled"), parsedEndpoints)
        }
        val businessOrigin = raw.optString("businessOrigin").takeIf { it.isNotEmpty() && documentOrigin(it, allowHttp = allowHttp) == it }
        return WebHostApiPolicy(boolean(raw, "enabled"), version, parsed.filter { allowHttp || it.origin.startsWith("https://") }, businessOrigin)
    }

    fun authorize(policy: WebHostApiPolicy, origin: String, rawMethod: String, rawPath: String): WebHostAuthorizedRequest {
        fun deny(code: String, message: String): Nothing = throw WebHostPolicyException(code, message)
        if (!policy.enabled) deny("PROXY_DISABLED", "宿主请求代理未启用")
        val source = policy.rules.firstOrNull { it.enabled && it.origin == origin }
            ?: deny("ORIGIN_NOT_ALLOWED", "当前业务域名未授权")
        val method = rawMethod.trim().uppercase(java.util.Locale.ROOT)
        if (method != "GET" && method != "POST") deny("METHOD_NOT_ALLOWED", "不支持该请求方法")
        if (rawPath.length > 4096 || rawPath.any { it.code <= 32 || it.code == 127 || it == '#' || it == '\\' }) {
            deny("INVALID_PARAMS", "请求路径无效")
        }
        val path = rawPath.substringBefore('?')
        if (!validPath(path)) deny("PATH_NOT_ALLOWED", "当前接口未授权")
        val rule = source.endpoints.firstOrNull { it.enabled && it.method == method && it.path == path }
            ?: deny("PATH_NOT_ALLOWED", "当前接口未授权")
        val url = ("https://system.runtime.invalid" + rawPath).toHttpUrlOrNull()
            ?: deny("INVALID_PARAMS", "请求路径无效")
        if (url.encodedPath != path) deny("INVALID_PARAMS", "请求路径无效")
        val seen = mutableSetOf<String>()
        val normalized = url.newBuilder().query(null)
        for (i in 0 until url.querySize) {
            val key = url.queryParameterName(i)
            val value = url.queryParameterValue(i).orEmpty()
            if (!queryKey.matches(key) || !seen.add(key) || value.length > 2048 ||
                value.any { it.code < 32 || it.code == 127 } ||
                (rule.query != null && rule.query[key]?.contains(value) != true)) {
                deny("INVALID_PARAMS", "查询参数不在允许范围内")
            }
            normalized.addQueryParameter(key, value)
        }
        if (rule.query != null && !seen.containsAll(rule.query.keys)) deny("INVALID_PARAMS", "缺少受控查询参数")
        val query = normalized.build().encodedQuery
        return WebHostAuthorizedRequest(method, if (query.isNullOrEmpty()) path else "$path?$query", rule.auth)
    }
}
