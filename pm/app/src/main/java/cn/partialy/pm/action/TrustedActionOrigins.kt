package cn.partialy.pm.action

import java.net.URI

object TrustedActionOrigins {
    val builtin = setOf("https://pisamusic.partialy.cn", "https://pm.hs.partialy.cn")
    private val originPattern = Regex("^https://(?:[a-z0-9-]+\\.)+[a-z0-9-]+(?::[0-9]{1,5})?/?$", RegexOption.IGNORE_CASE)
    private val dnsLabel = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
    fun normalizeOrigin(raw: String): String? {
        if (raw.length > 512 || !originPattern.matches(raw)) return null
        return documentOrigin(raw)
    }
    fun documentOrigin(raw: String): String? = runCatching {
        if (raw.any { it == '\\' || it.code <= 32 || it.code == 127 }) return null
        val uri = URI(raw)
        val host = uri.host?.lowercase() ?: return null
        if (!uri.scheme.equals("https",true) || uri.rawUserInfo != null || !host.contains('.') ||
            host.split('.').any { !dnsLabel.matches(it) } || Regex("\\d+\\.\\d+\\.\\d+\\.\\d+").matches(host) ||
            uri.port !in -1..65535 || uri.port == 0) return null
        "https://$host" + if (uri.port == -1 || uri.port == 443) "" else ":${uri.port}"
    }.getOrNull()
    fun normalizeList(raw: List<String>): Set<String> {
        require(raw.size <= 32)
        return raw.map { requireNotNull(normalizeOrigin(it)) }.toSet()
    }
    fun allows(url: String, dynamic: Set<String>): Boolean =
        documentOrigin(url)?.let { it in builtin || it in dynamic } == true
}
