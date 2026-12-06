package cn.partialy.pm.network.cookie

import java.net.URI
import java.net.URLDecoder

internal class QqMusicSession(val cookie: String, val userId: String, val encryptedUserId: String?) {
    override fun toString(): String = "QqMusicSession(redacted)"
}

internal object QqWebLoginPolicy {
    const val LOGIN_URL = "https://y.qq.com/"
    private val hosts = setOf("y.qq.com", "c.y.qq.com", "u.y.qq.com", "i.y.qq.com", "graph.qq.com",
        "open.weixin.qq.com", "accounts.qq.com", "ptlogin2.qq.com")
    private val tokenOctets = Regex("[\\x21\\x23-\\x2B\\x2D-\\x3A\\x3C-\\x5B\\x5D-\\x7E]+")
    private val cookieNameRegex = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")

    fun isAllowedNavigation(raw: String): Boolean = runCatching {
        val uri = URI(raw)
        val host = uri.host?.lowercase().orEmpty()
        uri.scheme == "https" && uri.userInfo == null && (uri.port == -1 || uri.port == 443) &&
            (host in hosts || host.endsWith(".ptlogin2.qq.com") || host.endsWith(".y.qq.com"))
    }.getOrDefault(false)

    fun pick(header: String): QqMusicSession? {
        val picked = cookiePairs(header)
        val rawId = when (picked["login_type"]) {
            "2" -> picked["wxuin"]
            null -> picked["uin"] ?: picked["wxuin"]
            else -> picked["uin"]
        }
        val id = normalizeId(picked["musicid"] ?: rawId ?: picked["userid"]) ?: return null
        if (rawId != null && normalizeId(rawId) != id) return null
        if (listOf("qm_keyst", "qqmusic_key", "musickey", "music_key").none { !picked[it].isNullOrBlank() }) return null
        val encryptedId = listOf("euin", "encuin", "encryptUin", "encrypt_uin")
            .firstNotNullOfOrNull { key -> decodeEncryptedId(picked[key]) }
        val cookie = picked.entries.joinToString("; ") { "${it.key}=${it.value}" }
        return if (cookie.length <= 65536) QqMusicSession(cookie, id, encryptedId) else null
    }

    internal fun normalizeId(value: String?): String? = value
        ?.replace(Regex("^o?0*", RegexOption.IGNORE_CASE), "")
        ?.takeIf { it.matches(Regex("\\d{1,30}")) }

    internal fun decodeEncryptedId(value: String?): String? = value
        ?.let { runCatching { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrNull() }
        ?.takeIf { it.matches(Regex("[A-Za-z0-9_+*/=\\-]{1,128}")) }

    internal fun cookiePairs(header: String): LinkedHashMap<String, String> {
        val picked = linkedMapOf<String, String>()
        for (part in header.split(';')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val name = part.substring(0, eq).trim()
            val value = part.substring(eq + 1).trim()
            if (!cookieNameRegex.matches(name)) continue
            if (value.isNotEmpty() && value.length <= 16384 && tokenOctets.matches(value)) {
                picked[name] = value
            }
        }
        return picked
    }
}
