package cn.partialy.pm.ui.web

import android.content.Context
import android.webkit.WebView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.download.quota.SongDownloadQuotaDimension
import cn.partialy.pm.download.quota.SongDownloadQuotaRepository
import cn.partialy.pm.download.quota.SongDownloadQuotaSnapshot
import cn.partialy.pm.network.auth.AccountSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 为内嵌 H5 提供脱敏账号摘要、配额异步拉取及账号登录态变更事件同步，
 * 不向网页暴露原始 JWT 或完整明文手机/邮箱。
 */
object WebHostAccountQuotaBridge {

    fun authSnapshot(context: Context): Pair<Boolean, String> {
        val session = AccountSessionStore.read(context)
        return session.loggedIn to if (session.loggedIn) session.user.id else ""
    }

    fun buildUserProfileJson(context: Context): String {
        val session = AccountSessionStore.read(context)
        val loggedIn = session.loggedIn
        val user = session.user
        return JSONObject().apply {
            put("isLoggedIn", loggedIn)
            put("userId", if (loggedIn) user.id else "")
            put("username", if (loggedIn) user.username else "")
            put("maskedEmail", if (loggedIn) maskEmail(user.email) else "")
            put("maskedPhone", if (loggedIn) maskPhone(user.phone) else "")
            put("avatarUrl", if (loggedIn) user.avatarUrl.ifBlank { user.avatar } else "")
            put("vip", loggedIn && session.vipActive)
            if (loggedIn && user.vipExpiresAt != null) {
                put("vipExpiresAt", user.vipExpiresAt)
            } else {
                put("vipExpiresAt", JSONObject.NULL)
            }
        }.toString()
    }

    fun fetchQuotaAsync(
        activity: AppCompatActivity,
        webView: WebView,
        repository: SongDownloadQuotaRepository,
        callbackId: String?,
    ) {
        val cleanId = callbackId?.trim().orEmpty()
        if (cleanId.isEmpty()) return
        activity.lifecycleScope.launch {
            val payload = queryQuotaPayload(repository)

            if (activity.isFinishing || activity.isDestroyed) return@launch
            val js = "window.__pmBridgeCallback && window.__pmBridgeCallback(${JSONObject.quote(cleanId)}, ${JSONObject.quote(payload)});"
            webView.post {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    webView.evaluateJavascript(js, null)
                }
            }
        }
    }

    fun requestSystemApiAsync(
        activity: AppCompatActivity,
        webView: WebView,
        proxy: WebHostSystemApiProxy,
        callbackId: String?,
        method: String?,
        path: String?,
        bodyJson: String?,
    ) {
        val cleanId = callbackId?.trim().orEmpty()
        if (cleanId.isEmpty()) return
        activity.lifecycleScope.launch {
            val payload = requestSystemApiPayload(proxy, method, path, bodyJson)

            if (activity.isFinishing || activity.isDestroyed) return@launch
            val js = "window.__pmBridgeCallback && window.__pmBridgeCallback(${JSONObject.quote(cleanId)}, ${JSONObject.quote(payload)});"
            webView.post {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    webView.evaluateJavascript(js, null)
                }
            }
        }
    }

    internal suspend fun queryQuotaPayload(repository: SongDownloadQuotaRepository): String =
        try {
            val snapshot = repository.queryCurrentQuota()
            JSONObject().apply {
                put("ok", true)
                put("data", snapshot.toJsonObject())
            }.toString()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JSONObject().apply {
                put("ok", false)
                put("error", e.message?.takeIf { it.isNotBlank() } ?: "查询下载配额失败")
            }.toString()
        }

    internal suspend fun requestSystemApiPayload(
        proxy: WebHostSystemApiProxy,
        method: String?,
        path: String?,
        bodyJson: String?,
    ): String =
        try {
            val res = proxy.execute(method.orEmpty(), path.orEmpty(), bodyJson)
            val bodyObj = res.bodyJson?.let { raw -> runCatching { JSONObject(raw) }.getOrNull() }
            JSONObject().apply {
                put("ok", res.ok)
                put("httpStatus", res.httpStatus)
                if (bodyObj != null) {
                    put("body", bodyObj)
                } else if (res.bodyJson != null) {
                    put("body", res.bodyJson)
                }
                if (res.error != null) {
                    put("error", res.error)
                }
            }.toString()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JSONObject().apply {
                put("ok", false)
                put("httpStatus", 0)
                put("error", e.message?.takeIf { it.isNotBlank() } ?: "网络请求失败")
            }.toString()
        }

    fun dispatchAuthChanged(activity: AppCompatActivity, webView: WebView) {
        val (loggedIn, userId) = authSnapshot(activity)
        val detail = JSONObject().apply {
            put("isLoggedIn", loggedIn)
            put("userId", userId)
        }.toString()
        val js = "window.dispatchEvent(new CustomEvent('pmAuthChanged', { detail: $detail }));"
        webView.post {
            if (!activity.isFinishing && !activity.isDestroyed) {
                webView.evaluateJavascript(js, null)
            }
        }
    }

    fun maskEmail(raw: String?): String {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return ""
        val atIdx = clean.indexOf('@')
        if (atIdx <= 0 || atIdx >= clean.length - 1) return clean
        val local = clean.substring(0, atIdx)
        val domain = clean.substring(atIdx)
        val prefix = if (local.length <= 2) local.substring(0, 1) else local.substring(0, 2)
        return "$prefix***$domain"
    }

    fun maskPhone(raw: String?): String {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return ""
        if (clean.length >= 7) {
            return "${clean.substring(0, 3)}****${clean.substring(clean.length - 4)}"
        }
        if (clean.length >= 3) {
            return "${clean.first()}***${clean.last()}"
        }
        return "***"
    }

    private fun SongDownloadQuotaSnapshot.toJsonObject(): JSONObject = JSONObject().apply {
        put("subjectType", subjectType)
        put("subjectKey", subjectKey)
        put("isGuest", isGuest)
        put("overrideEnabled", overrideEnabled)
        put("extraRemaining", extraRemaining)
        put("daily", daily.toJsonObject())
        put("weekly", weekly.toJsonObject())
        put("monthly", monthly.toJsonObject())
        put("total", total.toJsonObject())
    }

    private fun SongDownloadQuotaDimension.toJsonObject(): JSONObject = JSONObject().apply {
        put("limit", limit ?: JSONObject.NULL)
        put("used", used)
        put("remaining", remaining ?: JSONObject.NULL)
    }
}
