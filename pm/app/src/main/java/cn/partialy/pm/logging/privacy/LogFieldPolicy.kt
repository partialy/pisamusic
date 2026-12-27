package cn.partialy.pm.logging.privacy

/**
 * 日志字段保护策略与结构限额定义：
 * - 敏感凭据保留字段名并打码为 "[REDACTED]"；
 * - 保留排错必需的错误类名、业务码、完整调用堆栈与歌曲标识。
 */
object LogFieldPolicy {
    const val REDACTED = "[REDACTED]"
    const val REDACTED_EMAIL = "[REDACTED_EMAIL]"
    const val SIG_PLACEHOLDER = "<sig>"

    const val MAX_JSON_DEPTH = 10
    const val MAX_ARRAY_ITEMS = 64
    const val MAX_OBJECT_KEYS = 96
    const val MAX_STRING_VALUE_LEN = 12 * 1024
    const val MAX_PAYLOAD_BYTES = 32 * 1024

    /**
     * 敏感凭据键名（归一化：小写并移除 _、-、空格）。
     */
    val SENSITIVE_KEYS: Set<String> = setOf(
        "authorization",
        "proxyauthorization",
        "cookie",
        "setcookie",
        "musicu",
        "musica",
        "nmtid",
        "xpmdevicetoken",
        "devicetoken",
        "accesstoken",
        "refreshtoken",
        "idtoken",
        "authtoken",
        "token",
        "password",
        "passwd",
        "pwd",
        "passwordhash",
        "secret",
        "clientsecret",
        "privatekey",
        "apikey",
        "accesskey",
        "credential",
        "credentials",
        "csrf",
        "csrftoken",
        "encdata",
        "signature",
        "sign",
        "xpmrandom",
        "dfid",
    )

    private val NON_SENSITIVE_KEYS: Set<String> = setOf(
        "errorcode",
        "businesscode",
        "bizcode",
        "statuscode",
        "httpstatus",
        "eventname",
        "traceid",
        "spanid",
        "eventid",
        "sessionid",
        "songid",
        "playlistid",
        "albumid",
        "artistid",
        "filehash",
        "hash",
        "stacktrace",
        "errortype",
        "errormessage",
        "methodname",
        "thread",
    )

    private val SENSITIVE_SUFFIXES = listOf(
        "password",
        "passwd",
        "secret",
        "privatekey",
        "apikey",
        "accesskey",
        "authtoken",
        "accesstoken",
        "refreshtoken",
        "devicetoken",
        "cookie",
        "credential",
        "signature",
    )

    fun normalizeKey(key: String): String =
        buildString(key.length) {
            for (ch in key) {
                if (ch != '_' && ch != '-' && !ch.isWhitespace()) {
                    append(ch.lowercaseChar())
                }
            }
        }

    fun isSensitiveKey(key: String): Boolean {
        val normalized = normalizeKey(key)
        if (normalized.isEmpty() || normalized in NON_SENSITIVE_KEYS) return false
        if (normalized in SENSITIVE_KEYS) return true
        return SENSITIVE_SUFFIXES.any { normalized.endsWith(it) }
    }
}
