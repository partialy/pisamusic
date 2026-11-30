package cn.partialy.pm.network.cookie

import java.net.URI

internal class QqMusicSession(val cookie: String, val userId: String) {
    override fun toString(): String = "QqMusicSession(redacted)"
}

internal object QqWebLoginPolicy {
    const val LOGIN_URL = "https://y.qq.com/"
    private val hosts = setOf("y.qq.com", "c.y.qq.com", "u.y.qq.com", "i.y.qq.com", "graph.qq.com",
        "open.weixin.qq.com", "accounts.qq.com", "ptlogin2.qq.com")
    private val names = setOf("uin", "wxuin", "euin", "musicid", "userid", "qqmusic_key", "qm_keyst",
        "musickey", "music_key", "login_type", "loginType", "tmeLoginType", "psrf_qqopenid",
        "psrf_qqaccess_token", "psrf_qqrefresh_token", "psrf_qqunionid", "psrf_access_token_expiresAt",
        "psrf_musickey_createtime", "psrf_musickey_refresh")
    private val octets = Regex("[\\x21\\x23-\\x2B\\x2D-\\x3A\\x3C-\\x5B\\x5D-\\x7E]+")

    fun isAllowedNavigation(raw: String): Boolean = runCatching {
        val uri = URI(raw)
        val host = uri.host?.lowercase().orEmpty()
        uri.scheme == "https" && uri.userInfo == null && (uri.port == -1 || uri.port == 443) &&
            (host in hosts || host.endsWith(".ptlogin2.qq.com") || host.endsWith(".y.qq.com"))
    }.getOrDefault(false)

    fun pick(header: String): QqMusicSession? {
        val picked = linkedMapOf<String, String>()
        for (part in header.split(';')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val name = part.substring(0, eq).trim()
            val value = part.substring(eq + 1).trim()
            if (name in names && value.length in 1..8192 && octets.matches(value)) picked.putIfAbsent(name, value)
        }
        val id = listOf("wxuin", "uin", "musicid", "userid").map { picked[it].orEmpty().replace(Regex("^o?0*", RegexOption.IGNORE_CASE), "") }
            .firstOrNull { it.matches(Regex("\\d{1,30}")) } ?: return null
        if (listOf("qm_keyst", "qqmusic_key", "musickey", "music_key").none { !picked[it].isNullOrBlank() }) return null
        val cookie = picked.entries.joinToString("; ") { it.key + "=" + it.value }
        return if (cookie.length <= 16384) QqMusicSession(cookie, id) else null
    }
}
