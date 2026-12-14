package cn.partialy.pm.logging

import java.util.concurrent.atomic.AtomicReference
import javax.inject.Singleton

/**
 * 客户端编译期硬上限，服务端下发策略不得突破以下边界。
 */
object LogHardLimits {
    const val MAX_SOFT_LIMIT_MIB = 50
    const val HARD_LIMIT_MIB = 80
    const val MIN_SOFT_LIMIT_MIB = 10

    const val MAX_EVENT_PAYLOAD_BYTES = 16 * 1024
    const val MAX_MESSAGE_LENGTH = 1024

    const val QUEUE_CAPACITY = 2048
    const val HIGH_PRIORITY_RESERVE = 256
    const val NORMAL_QUEUE_LIMIT = QUEUE_CAPACITY - HIGH_PRIORITY_RESERVE

    const val BATCH_SIZE = 50
    const val BATCH_FLUSH_INTERVAL_MS = 1000L

    const val MIN_UPLOAD_INTERVAL_MINUTES = 15
    const val MAX_UPLOAD_INTERVAL_MINUTES = 1440
    const val MAX_BATCH_EVENTS = 100
    const val MAX_BATCH_BYTES = 512 * 1024
    const val MIN_DAILY_MAX_EVENTS = 10
    const val MAX_DAILY_MAX_EVENTS = 5000
    const val MIN_DAILY_MAX_BYTES = 16 * 1024
    const val MAX_DAILY_MAX_BYTES = 20 * 1024 * 1024

    const val MAX_LOCAL_RETENTION_DAYS = 90
    const val MIN_LOCAL_RETENTION_DAYS = 1
    const val MAX_DEBUG_RETENTION_HOURS = 48
}

/**
 * 单模块日志采集与上报策略。
 */
data class ModuleLogPolicy(
    val enabled: Boolean = true,
    val captureMinLevel: LogLevel = LogLevel.ERROR,
    val manualUploadEnabled: Boolean = true,
    val autoUploadEnabled: Boolean = false,
    val autoUploadMinLevel: LogLevel = LogLevel.ERROR,
    val trigger: String = "error_and_periodic",
    val localRetentionDays: Int = 7,
    val sampleRate: Double = 1.0,
    val includeRelatedContext: Boolean = false,
    val networkDetail: String = "summary",
) {
    fun clamp(): ModuleLogPolicy {
        val clampedCapture = captureMinLevel
        val clampedAuto = if (autoUploadMinLevel.priority < clampedCapture.priority) {
            clampedCapture
        } else {
            autoUploadMinLevel
        }
        return copy(
            captureMinLevel = clampedCapture,
            autoUploadMinLevel = clampedAuto,
            localRetentionDays = localRetentionDays.coerceIn(
                LogHardLimits.MIN_LOCAL_RETENTION_DAYS,
                LogHardLimits.MAX_LOCAL_RETENTION_DAYS,
            ),
            sampleRate = sampleRate.coerceIn(0.0, 1.0),
        )
    }
}

/**
 * 客户端生效的日志策略快照（不可变）。
 */
data class LogPolicySnapshot(
    val schemaVersion: Int = 1,
    val revision: Long = 0L,
    val issuedAt: Long = 0L,
    val expiresAt: Long = 0L,
    val enabled: Boolean = true,
    val manualUploadEnabled: Boolean = true,
    val autoUploadEnabled: Boolean = false,
    val softLimitMiB: Int = LogHardLimits.MAX_SOFT_LIMIT_MIB,
    val infoRetentionDays: Int = 7,
    val errorRetentionDays: Int = 30,
    val debugRetentionHours: Int = 24,
    val persistDebugInRelease: Boolean = false,
    val uploadMode: String = "error_and_periodic",
    val uploadIntervalMinutes: Int = 60,
    val uploadNetwork: String = "wifi_only",
    val requireBatteryNotLow: Boolean = true,
    val batchMaxEvents: Int = LogHardLimits.MAX_BATCH_EVENTS,
    val batchMaxBytes: Int = LogHardLimits.MAX_BATCH_BYTES,
    val dailyMaxEvents: Int = 500,
    val dailyMaxBytes: Int = 2 * 1024 * 1024,
    val modules: Map<LogCategory, ModuleLogPolicy> = defaultModules(),
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean =
        expiresAt > 0L && nowMs >= expiresAt

    fun isAutoUploadEffective(nowMs: Long = System.currentTimeMillis()): Boolean =
        enabled && autoUploadEnabled && !isExpired(nowMs)

    fun clampToHardLimits(): LogPolicySnapshot {
        val clampedModules = buildMap {
            for (category in LogCategory.entries) {
                val raw = modules[category] ?: defaultModuleFor(category)
                put(category, raw.clamp())
            }
        }
        val safeMode = when (uploadMode) {
            "error_and_periodic", "error_only", "periodic" -> uploadMode
            else -> "error_and_periodic"
        }
        val safeNetwork = if (uploadNetwork == "any") "any" else "wifi_only"
        return copy(
            softLimitMiB = softLimitMiB.coerceIn(
                LogHardLimits.MIN_SOFT_LIMIT_MIB,
                LogHardLimits.MAX_SOFT_LIMIT_MIB,
            ),
            infoRetentionDays = infoRetentionDays.coerceIn(
                LogHardLimits.MIN_LOCAL_RETENTION_DAYS,
                LogHardLimits.MAX_LOCAL_RETENTION_DAYS,
            ),
            errorRetentionDays = errorRetentionDays.coerceIn(
                LogHardLimits.MIN_LOCAL_RETENTION_DAYS,
                LogHardLimits.MAX_LOCAL_RETENTION_DAYS,
            ),
            debugRetentionHours = debugRetentionHours.coerceIn(1, LogHardLimits.MAX_DEBUG_RETENTION_HOURS),
            // 正式构建强制不持久 DEBUG，避免服务端下发误放宽。
            persistDebugInRelease = false,
            uploadMode = safeMode,
            uploadIntervalMinutes = uploadIntervalMinutes.coerceIn(
                LogHardLimits.MIN_UPLOAD_INTERVAL_MINUTES,
                LogHardLimits.MAX_UPLOAD_INTERVAL_MINUTES,
            ),
            uploadNetwork = safeNetwork,
            batchMaxEvents = batchMaxEvents.coerceIn(1, LogHardLimits.MAX_BATCH_EVENTS),
            batchMaxBytes = batchMaxBytes.coerceIn(4 * 1024, LogHardLimits.MAX_BATCH_BYTES),
            dailyMaxEvents = dailyMaxEvents.coerceIn(
                LogHardLimits.MIN_DAILY_MAX_EVENTS,
                LogHardLimits.MAX_DAILY_MAX_EVENTS,
            ),
            dailyMaxBytes = dailyMaxBytes.coerceIn(
                LogHardLimits.MIN_DAILY_MAX_BYTES,
                LogHardLimits.MAX_DAILY_MAX_BYTES,
            ),
            modules = clampedModules,
        )
    }

    fun policyFor(category: LogCategory): ModuleLogPolicy =
        modules[category] ?: defaultModuleFor(category)

    companion object {
        fun defaultModuleFor(category: LogCategory): ModuleLogPolicy = when (category) {
            LogCategory.PLAYBACK,
            LogCategory.DOWNLOAD,
            LogCategory.SEARCH,
            -> ModuleLogPolicy(
                enabled = true,
                captureMinLevel = LogLevel.ERROR,
                manualUploadEnabled = true,
                autoUploadEnabled = true,
                autoUploadMinLevel = LogLevel.ERROR,
                trigger = "error_and_periodic",
                localRetentionDays = 7,
            )

            LogCategory.NETWORK -> ModuleLogPolicy(
                enabled = true,
                captureMinLevel = LogLevel.ERROR,
                manualUploadEnabled = true,
                autoUploadEnabled = false,
                autoUploadMinLevel = LogLevel.ERROR,
                trigger = "periodic",
                localRetentionDays = 7,
            )

            LogCategory.SOURCE_MATCH -> ModuleLogPolicy(
                enabled = true,
                captureMinLevel = LogLevel.ERROR,
                manualUploadEnabled = true,
                autoUploadEnabled = true,
                autoUploadMinLevel = LogLevel.ERROR,
                trigger = "periodic",
                localRetentionDays = 7,
            )

            LogCategory.CRASH -> ModuleLogPolicy(
                enabled = true,
                captureMinLevel = LogLevel.ERROR,
                manualUploadEnabled = true,
                autoUploadEnabled = true,
                autoUploadMinLevel = LogLevel.ERROR,
                trigger = "next_launch_and_periodic",
                localRetentionDays = 30,
            )

            LogCategory.SYSTEM,
            LogCategory.WEBVIEW,
            -> ModuleLogPolicy(
                enabled = true,
                captureMinLevel = LogLevel.WARN,
                manualUploadEnabled = true,
                autoUploadEnabled = false,
                autoUploadMinLevel = LogLevel.ERROR,
                trigger = "periodic",
                localRetentionDays = 7,
            )
        }

        fun defaultModules(): Map<LogCategory, ModuleLogPolicy> =
            LogCategory.entries.associateWith { defaultModuleFor(it) }
    }
}

/**
 * 线程安全策略快照持有器，不依赖网络或 ConfigManager，避免 Hilt 循环依赖。
 */
@Singleton
class LogPolicyStore(initial: LogPolicySnapshot = LogPolicySnapshot()) {
    private val ref = AtomicReference(initial.clampToHardLimits())

    fun current(): LogPolicySnapshot = ref.get()

    fun update(snapshot: LogPolicySnapshot) {
        ref.set(snapshot.clampToHardLimits())
    }

    fun shouldPersist(category: LogCategory, level: LogLevel, isDebugBuild: Boolean): Boolean {
        val snapshot = ref.get()
        if (!snapshot.enabled) return false
        if (level == LogLevel.DEBUG && !isDebugBuild && !snapshot.persistDebugInRelease) {
            return false
        }
        val module = snapshot.policyFor(category)
        if (!module.enabled) return false
        return level.priority >= module.captureMinLevel.priority
    }
}
