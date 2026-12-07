package cn.partialy.pm.logging

/**
 * 统一日志等级，数值与数据库 `level` 字段对齐。
 */
enum class LogLevel(val priority: Int, val wireName: String) {
    DEBUG(10, "DEBUG"),
    INFO(20, "INFO"),
    WARN(30, "WARN"),
    ERROR(40, "ERROR"),
    FATAL(50, "FATAL");

    companion object {
        fun fromPriority(priority: Int): LogLevel =
            entries.firstOrNull { it.priority == priority } ?: INFO

        fun fromName(name: String?): LogLevel? {
            if (name.isNullOrBlank()) return null
            val normalized = name.trim().uppercase()
            return entries.firstOrNull { it.wireName == normalized }
        }
    }
}
