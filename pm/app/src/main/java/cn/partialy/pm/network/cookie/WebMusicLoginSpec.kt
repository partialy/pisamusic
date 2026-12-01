package cn.partialy.pm.network.cookie

import androidx.annotation.StringRes
import cn.partialy.pm.R
import java.net.URI

enum class WebMusicLoginSource(
    val sourceKey: String,
    @StringRes val titleRes: Int,
    @StringRes val platformNameRes: Int,
    val loginUrl: String,
    val cookieUrls: List<String>,
    val profileName: String,
    val desktopMode: Boolean = true,
) {
    QQ(
        sourceKey = "qq",
        titleRes = R.string.qq_web_login_title,
        platformNameRes = R.string.third_party_accounts_qq,
        loginUrl = QqWebLoginPolicy.LOGIN_URL,
        cookieUrls = listOf("https://y.qq.com/", "https://c.y.qq.com/", "https://u.y.qq.com/"),
        profileName = "pisa-qq-web-login",
        desktopMode = true,
    ),
    MIGU(
        sourceKey = "migu",
        titleRes = R.string.migu_web_login_title,
        platformNameRes = R.string.third_party_accounts_migu,
        loginUrl = "https://music.migu.cn/",
        cookieUrls = listOf("https://music.migu.cn/", "https://m.music.migu.cn/", "https://passport.migu.cn/"),
        profileName = "pisa-migu-web-login",
        desktopMode = true,
    ),
    FIVESING(
        sourceKey = "fivesing",
        titleRes = R.string.fivesing_web_login_title,
        platformNameRes = R.string.third_party_accounts_fivesing,
        loginUrl = "https://5sing.kugou.com/",
        cookieUrls = listOf("https://5sing.kugou.com/", "https://login.kugou.com/", "https://kugou.com/"),
        profileName = "pisa-fivesing-web-login",
        desktopMode = true,
    ),
    QIANQIAN(
        sourceKey = "qianqian",
        titleRes = R.string.qianqian_web_login_title,
        platformNameRes = R.string.third_party_accounts_qianqian,
        loginUrl = "https://music.91q.com/",
        cookieUrls = listOf(
            "https://music.91q.com/",
            "https://91q.com/",
            "https://passport.91q.com/",
            "https://taihe.com/",
            "https://music.taihe.com/",
        ),
        profileName = "pisa-qianqian-web-login",
        desktopMode = true,
    );

    companion object {
        fun fromKey(key: String?): WebMusicLoginSource? =
            entries.firstOrNull { it.sourceKey.equals(key?.trim(), ignoreCase = true) }
    }
}

internal class WebMusicSession(
    val source: WebMusicLoginSource,
    val cookie: String,
    val userId: String,
) {
    override fun toString(): String = "WebMusicSession(${source.sourceKey}, redacted)"
}

internal object WebMusicLoginPolicy {
    const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val cookieNameRegex = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
    private val tokenOctets = Regex("[\\x21\\x23-\\x2B\\x2D-\\x3A\\x3C-\\x5B\\x5D-\\x7E]+")

    private val sharedOAuthHosts = setOf(
        "open.weixin.qq.com",
        "graph.qq.com",
        "accounts.qq.com",
        "ptlogin2.qq.com",
        "api.weibo.com",
        "login.sina.com.cn",
    )

    fun isAllowedNavigation(source: WebMusicLoginSource, raw: String): Boolean {
        if (source == WebMusicLoginSource.QQ) return QqWebLoginPolicy.isAllowedNavigation(raw)
        return runCatching {
            val uri = URI(raw)
            val host = uri.host?.lowercase().orEmpty()
            if (uri.scheme != "https" || uri.userInfo != null || (uri.port != -1 && uri.port != 443)) {
                return@runCatching false
            }
            if (host in sharedOAuthHosts || host.endsWith(".ptlogin2.qq.com")) return@runCatching true
            when (source) {
                WebMusicLoginSource.MIGU -> host == "migu.cn" || host.endsWith(".migu.cn") ||
                    host.endsWith(".10086.cn") || host.endsWith(".cmvideo.cn")
                WebMusicLoginSource.FIVESING -> host == "kugou.com" || host.endsWith(".kugou.com")
                WebMusicLoginSource.QIANQIAN -> host == "91q.com" || host.endsWith(".91q.com") ||
                    host == "taihe.com" || host.endsWith(".taihe.com")
                WebMusicLoginSource.QQ -> true
            }
        }.getOrDefault(false)
    }

    fun isTargetOrigin(source: WebMusicLoginSource, raw: String): Boolean {
        val host = runCatching { URI(raw).host?.lowercase() }.getOrNull().orEmpty()
        return when (source) {
            WebMusicLoginSource.QQ -> host == "y.qq.com" || host.endsWith(".y.qq.com")
            WebMusicLoginSource.MIGU -> host == "migu.cn" || host.endsWith(".migu.cn")
            WebMusicLoginSource.FIVESING -> host == "5sing.kugou.com" || host.endsWith(".5sing.kugou.com") ||
                host == "kugou.com" || host.endsWith(".kugou.com")
            WebMusicLoginSource.QIANQIAN -> host == "91q.com" || host.endsWith(".91q.com") ||
                host == "taihe.com" || host.endsWith(".taihe.com")
        }
    }

    fun mergeFullCookies(chunks: List<String>, extraPairs: Map<String, String> = emptyMap()): String {
        val merged = linkedMapOf<String, String>()
        for (chunk in chunks) {
            for (part in chunk.split(';')) {
                val eq = part.indexOf('=')
                if (eq <= 0) continue
                val name = part.substring(0, eq).trim()
                val value = part.substring(eq + 1).trim()
                if (!cookieNameRegex.matches(name)) continue
                if (value.isNotEmpty() && value.length <= 16384 && tokenOctets.matches(value)) {
                    merged[name] = value
                }
            }
        }
        for ((k, v) in extraPairs) {
            val name = k.trim()
            val value = v.trim()
            if (cookieNameRegex.matches(name) && value.isNotEmpty() && value.length <= 16384 && tokenOctets.matches(value)) {
                merged.putIfAbsent(name, value)
            }
        }
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun parseSession(source: WebMusicLoginSource, rawCookie: String): WebMusicSession? {
        val clean = mergeFullCookies(listOf(rawCookie))
        if (clean.isBlank() || clean.length > 65536) return null
        val pairs = clean.split("; ").mapNotNull { segment ->
            val eq = segment.indexOf('=')
            if (eq > 0) segment.substring(0, eq) to segment.substring(eq + 1) else null
        }.toMap()
        return when (source) {
            WebMusicLoginSource.QQ -> {
                val qq = QqWebLoginPolicy.pick(clean) ?: return null
                WebMusicSession(source, qq.cookie, qq.userId)
            }
            WebMusicLoginSource.MIGU -> {
                val uid = listOf("migu_music_uid", "migu_uid", "userid", "uid")
                    .firstNotNullOfOrNull { pairs[it]?.takeIf { v -> v.isNotBlank() && v != "0" && v != "null" } }
                val hasLoginCookie = uid != null ||
                    pairs["migu_music_status"] == "1" ||
                    !pairs["migu_music_sid"].isNullOrBlank() ||
                    !pairs["SESSION"].isNullOrBlank()
                if (!hasLoginCookie) return null
                WebMusicSession(source, clean, uid.orEmpty())
            }
            WebMusicLoginSource.FIVESING -> {
                val auth = pairs["5sing_auth"]?.takeIf { it.isNotBlank() && it != "null" }
                val uid = listOf("userid", "5sing_uid", "uid")
                    .firstNotNullOfOrNull { pairs[it]?.takeIf { v -> v.isNotBlank() && v != "0" && v != "null" } }
                if (auth == null && uid == null) return null
                WebMusicSession(source, clean, uid.orEmpty())
            }
            WebMusicLoginSource.QIANQIAN -> {
                val token = listOf("access_token", "token", "BDUSS")
                    .firstNotNullOfOrNull { pairs[it]?.takeIf { v -> v.isNotBlank() && v != "null" } }
                val uid = listOf("uid", "userid", "passport_uid")
                    .firstNotNullOfOrNull { pairs[it]?.takeIf { v -> v.isNotBlank() && v != "0" && v != "null" } }
                if (token == null && uid == null) return null
                WebMusicSession(source, clean, uid.orEmpty())
            }
        }
    }
}
