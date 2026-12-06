package cn.partialy.pm.ui.web

import android.content.Context
import cn.partialy.pm.network.auth.AccountSessionStore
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
            put("nickname", if (loggedIn) user.nickname else "")
            put("displayName", if (loggedIn) user.displayName else "")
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

    internal fun systemApiPayload(result: SystemApiProxyResult): String = JSONObject().apply {
        put("ok", result.ok)
        put("httpStatus", result.httpStatus)
        val body = result.bodyJson?.let { raw -> runCatching { JSONObject(raw) }.getOrNull() }
        put("body", body ?: result.bodyJson ?: JSONObject.NULL)
        put("error", result.error ?: JSONObject.NULL)
        result.errorCode?.let { put("errorCode", it) }
    }.toString()

    internal fun quotaPayload(result: SystemApiProxyResult): String = JSONObject().apply {
        val data = result.bodyJson?.let { runCatching { JSONObject(it).optJSONObject("data") }.getOrNull() }
        put("ok", result.ok && data != null)
        if (result.ok && data != null) put("data", data)
        else put("error", result.error ?: "查询下载配额失败")
        result.errorCode?.let { put("errorCode", it) }
    }.toString()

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
}
