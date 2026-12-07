package cn.partialy.pm.logging

/**
 * 统一日志业务分类，使用稳定的小写线协议名称持久化与上报。
 */
enum class LogCategory(val wireName: String) {
    PLAYBACK("playback"),
    DOWNLOAD("download"),
    SEARCH("search"),
    NETWORK("network"),
    SOURCE_MATCH("source_match"),
    CRASH("crash"),
    SYSTEM("system"),
    WEBVIEW("webview");

    companion object {
        fun fromWireName(value: String?): LogCategory? {
            if (value.isNullOrBlank()) return null
            val normalized = value.trim().lowercase()
            return entries.firstOrNull { it.wireName == normalized }
        }
    }
}
