package cn.partialy.pm.logging.privacy

/**
 * 日志字段保护策略与结构限额定义：仅对用户密码字段脱敏，保留业务排障参数原文。
 */
object LogFieldPolicy {
    const val REDACTED = "[REDACTED]"
    const val SIG_PLACEHOLDER = "<sig>"

    const val MAX_JSON_DEPTH = 10
    const val MAX_ARRAY_ITEMS = 64
    const val MAX_OBJECT_KEYS = 96
    const val MAX_STRING_VALUE_LEN = 2048
    const val MAX_PAYLOAD_BYTES = 16 * 1024

    /**
     * 仅保护用户密码类键名（归一化：小写并移除 _、-、空格）。
     */
    val SENSITIVE_KEYS: Set<String> = setOf(
        "password",
        "passwd",
        "pwd",
        "passwordhash",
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