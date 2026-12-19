package cn.partialy.pm.lanlink

import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import java.net.URI
import java.net.URLDecoder

data class LanLinkQrTarget(
    val hostIp: String,
    val wsPort: Int,
    val hostId: String?,
    val pin: String?,
)

/** 解析局域网直连二维码 URI：`pisamusic://lan-link?v=1&ip=...&port=...&hostId=...&pin=...` */
object LanLinkScanLink {
    fun parse(raw: String?): LanLinkQrTarget? {
        val text = raw?.trim().orEmpty()
        if (!text.startsWith(LanLinkProtocol.QR_SCHEME, ignoreCase = true)) return null
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        val params = parseQuery(uri.rawQuery.orEmpty())
        val ip = params["ip"]?.trim().orEmpty()
        if (!isValidIpv4(ip)) return null
        val port = params["port"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: LanLinkProtocol.DEFAULT_WS_PORT
        val hostId = params["hostId"]?.trim()?.takeIf { it.isNotEmpty() }
        val pin = params["pin"]?.trim()?.takeIf { it.matches(Regex("^\\d{4}$")) }
        return LanLinkQrTarget(hostIp = ip, wsPort = port, hostId = hostId, pin = pin)
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val out = linkedMapOf<String, String>()
        for (pair in query.split('&')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val k = pair.substring(0, idx)
            val v = pair.substring(idx + 1)
            out[k] = runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
        }
        return out
    }

    private fun isValidIpv4(ip: String): Boolean {
        val parts = ip.split('.')
        if (parts.size != 4) return false
        return parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
    }
}
