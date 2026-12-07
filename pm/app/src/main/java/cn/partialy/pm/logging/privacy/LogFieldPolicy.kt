package cn.partialy.pm.logging.privacy

/**
 * 零隐私字段策略与结构限额定义。
 */
object LogFieldPolicy {
    const val REDACTED = "[REDACTED]"
    const val SIG_PLACEHOLDER = "<sig>"

    const val MAX_JSON_DEPTH = 6
    const val MAX_ARRAY_ITEMS = 32
    const val MAX_OBJECT_KEYS = 48
    const val MAX_STRING_VALUE_LEN = 512
    const val MAX_PAYLOAD_BYTES = 8 * 1024

    /**
     * 敏感键归一化集合（小写且移除 `_`、`-`、空格后匹配）。
     */
    val SENSITIVE_KEYS: Set<String> = setOf(
        "authorization",
        "bearer",
        "cookie",
        "setcookie",
        "token",
        "accesstoken",
        "refreshtoken",
        "devicetoken",
        "password",
        "passwd",
        "pwd",
        "verifycode",
        "smscode",
        "captcha",
        "signature",
        "sign",
        "s",
        "n",
        "t",
        "secret",
        "dfid",
        "xpmrandom",
        "keyword",
        "searchword",
        "searchquery",
        "q",
        "lyrics",
        "lyric",
        "playurl",
        "downloadurl",
        "resolvedurl",
        "filepath",
        "absolutepath",
        "localpath",
    )

    /**
     * URL query 参数白名单（仅允许极小技术诊断参数）。
     */
    val ALLOWED_QUERY_KEYS: Set<String> = setOf(
        "id",
        "page",
        "pagesize",
        "limit",
        "offset",
        "type",
        "source",
        "quality",
        "version",
        "platform",
    )

    fun normalizeKey(key: String): String =
        buildString(key.length) {
            for (ch in key) {
                if (ch != '_' && ch != '-' && !ch.isWhitespace()) {
                    append(ch.lowercaseChar())
                }
            }
        }

    fun isSensitiveKey(key: String): Boolean =
        normalizeKey(key) in SENSITIVE_KEYS
}
