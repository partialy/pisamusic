package cn.partialy.pm.logging.migration

/**
 * 旧日志表迁移状态与 Key 定义。
 */
enum class LogMigrationStatus(val wireName: String) {
    PENDING("PENDING"),
    IN_PROGRESS("IN_PROGRESS"),
    COMPLETED("COMPLETED"),
    FAILED("FAILED");

    companion object {
        fun fromWireName(value: String?): LogMigrationStatus =
            entries.firstOrNull { it.wireName == value } ?: PENDING
    }
}

object LegacyMigrationKeys {
    const val PLAYBACK_FAULT_LOGS = "v1:playback_fault_logs"
    const val PLAYBACK_FAULT_STATE = "v1:playback_fault_state"
    const val PLAYBACK_DIAGNOSTIC_EVENTS = "v1:playback_diagnostic_events"
    const val PLAYBACK_SOURCE_TRACES = "v1:playback_source_traces"

    val ALL: List<String> = listOf(
        PLAYBACK_FAULT_LOGS,
        PLAYBACK_FAULT_STATE,
        PLAYBACK_DIAGNOSTIC_EVENTS,
        PLAYBACK_SOURCE_TRACES,
    )
}
