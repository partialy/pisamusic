package cn.partialy.pm.network.cookie

/**
 * 第三方音乐账号 Cookie 净化与强凭证校验策略：
 * - 剔除 Set-Cookie 属性键与空值，避免属性污染请求头；
 * - 网易云必须携带有效 `MUSIC_U`，酷狗必须同时携带有效 `token` 与 `userid`，
 *   杜绝游客/空凭证请求穿透到上游网关默认账号。
 */
internal object ThirdPartyCookiePolicy {

    val NO_CACHE_HEADERS: Map<String, String> = mapOf("x-apicache-bypass" to "1")

    fun withTimestamp(params: Map<String, String?> = emptyMap()): Map<String, String?> =
        buildMap(params.size + 1) {
            putAll(params)
            put("timestamp", System.currentTimeMillis().toString())
        }

    private val setCookieAttributeNames = setOf(
        "path",
        "domain",
        "expires",
        "max-age",
        "httponly",
        "secure",
        "samesite",
        "priority",
        "partitioned",
        "version",
        "comment",
    )

    private val kgAllowedCookieKeys = setOf(
        "KUGOU_API_PLATFORM",
        "token",
        "userid",
        "vip_type",
        "vip_token",
        "dfid",
        "t",
        "mid",
        "uuid",
        "KUGOU_API_MID",
        "KUGOU_API_GUID",
        "kg_mid",
        "kg_dfid",
    )

    fun sanitizeCookiePairs(rawCookie: String): LinkedHashMap<String, String> {
        val map = LinkedHashMap<String, String>()
        if (rawCookie.isBlank()) return map
        for (part in rawCookie.split(';')) {
            val trimmed = part.trim()
            if (trimmed.isEmpty()) continue
            val eq = trimmed.indexOf('=')
            if (eq <= 0) continue
            val name = trimmed.substring(0, eq).trim()
            val value = trimmed.substring(eq + 1).trim()
            if (name.isEmpty() || name.lowercase() in setCookieAttributeNames) continue
            if (!isMeaningfulCredentialValue(value)) continue
            map[name] = value
        }
        return map
    }

    fun extractValidWyMusicU(rawCookie: String): String? {
        val musicU = sanitizeCookiePairs(rawCookie)["MUSIC_U"]?.trim().orEmpty()
        return musicU.takeIf { isMeaningfulCredentialValue(it) }
    }

    fun buildSanitizedWyCookie(rawCookie: String): String? {
        val pairs = sanitizeCookiePairs(rawCookie)
        val musicU = pairs["MUSIC_U"]?.trim().orEmpty()
        if (!isMeaningfulCredentialValue(musicU)) return null
        return pairs.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun extractValidKgCredentials(rawCookie: String): Pair<String, String>? {
        val pairs = sanitizeCookiePairs(rawCookie)
        val token = pairs["token"]?.trim().orEmpty()
        val userid = pairs["userid"]?.trim().orEmpty()
        if (!isMeaningfulCredentialValue(token) || !isMeaningfulCredentialValue(userid) || userid == "0") {
            return null
        }
        return token to userid
    }

    fun buildSanitizedKgCookie(
        rawCookie: String,
        token: String,
        userid: String,
        vipType: String,
        vipToken: String,
    ): String {
        val pairs = sanitizeCookiePairs(rawCookie)
        val filtered = LinkedHashMap<String, String>()
        for ((k, v) in pairs) {
            if (k in kgAllowedCookieKeys) {
                filtered[k] = v
            }
        }
        filtered["KUGOU_API_PLATFORM"] = "undefined"
        filtered["token"] = token.trim()
        filtered["userid"] = userid.trim()
        filtered["vip_type"] = vipType.trim().ifBlank { "0" }
        val cleanVipToken = vipToken.trim()
        if (isMeaningfulCredentialValue(cleanVipToken)) {
            filtered["vip_token"] = cleanVipToken
        } else {
            filtered.remove("vip_token")
        }
        return filtered.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun hasValidSessionCredentials(source: String, rawCookie: String): Boolean =
        when (source.trim().lowercase()) {
            MusicCookieManager.SOURCE_WY -> extractValidWyMusicU(rawCookie) != null
            MusicCookieManager.SOURCE_KG -> extractValidKgCredentials(rawCookie) != null
            else -> rawCookie.isNotBlank()
        }

    private fun isMeaningfulCredentialValue(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return false
        return !trimmed.equals("null", ignoreCase = true) &&
            !trimmed.equals("undefined", ignoreCase = true)
    }
}
