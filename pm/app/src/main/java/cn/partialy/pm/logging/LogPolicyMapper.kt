package cn.partialy.pm.logging

import cn.partialy.pm.model.BootstrapLoggingPolicyDto

/**
 * 将服务端 bootstrap 下发的 `loggingPolicy` DTO 安全映射为客户端策略快照并钳制硬上限。
 */
object LogPolicyMapper {
    fun fromDto(dto: BootstrapLoggingPolicyDto?): LogPolicySnapshot {
        if (dto == null) return LogPolicySnapshot()
        val defaults = LogPolicySnapshot()
        val modules = buildMap {
            for (cat in LogCategory.entries) {
                val rawMod = dto.modules?.get(cat.wireName)
                val base = LogPolicySnapshot.defaultModuleFor(cat)
                if (rawMod == null) {
                    put(cat, base)
                } else {
                    put(
                        cat,
                        ModuleLogPolicy(
                            enabled = rawMod.enabled ?: base.enabled,
                            captureMinLevel = LogLevel.fromName(rawMod.captureMinLevel) ?: base.captureMinLevel,
                            manualUploadEnabled = rawMod.manualUploadEnabled ?: base.manualUploadEnabled,
                            autoUploadEnabled = rawMod.autoUploadEnabled ?: base.autoUploadEnabled,
                            autoUploadMinLevel = LogLevel.fromName(rawMod.autoUploadMinLevel) ?: base.autoUploadMinLevel,
                            trigger = rawMod.trigger ?: base.trigger,
                            localRetentionDays = rawMod.localRetentionDays ?: base.localRetentionDays,
                            sampleRate = rawMod.sampleRate ?: base.sampleRate,
                            includeRelatedContext = rawMod.includeRelatedContext ?: base.includeRelatedContext,
                            networkDetail = rawMod.detail ?: base.networkDetail,
                        ),
                    )
                }
            }
        }
        return LogPolicySnapshot(
            schemaVersion = dto.schemaVersion ?: defaults.schemaVersion,
            revision = dto.revision ?: defaults.revision,
            issuedAt = dto.issuedAt ?: defaults.issuedAt,
            expiresAt = dto.expiresAt ?: defaults.expiresAt,
            enabled = dto.enabled ?: defaults.enabled,
            manualUploadEnabled = dto.manualUploadEnabled ?: defaults.manualUploadEnabled,
            autoUploadEnabled = dto.autoUploadEnabled ?: defaults.autoUploadEnabled,
            softLimitMiB = dto.localStorage?.softLimitMiB ?: defaults.softLimitMiB,
            errorRetentionDays = dto.localStorage?.errorRetentionDays ?: defaults.errorRetentionDays,
            uploadMode = dto.upload?.mode ?: defaults.uploadMode,
            uploadIntervalMinutes = dto.upload?.intervalMinutes ?: defaults.uploadIntervalMinutes,
            uploadNetwork = dto.upload?.network ?: defaults.uploadNetwork,
            requireBatteryNotLow = dto.upload?.requireBatteryNotLow ?: defaults.requireBatteryNotLow,
            batchMaxEvents = dto.upload?.batchMaxEvents ?: defaults.batchMaxEvents,
            batchMaxBytes = dto.upload?.batchMaxBytes ?: defaults.batchMaxBytes,
            dailyMaxEvents = dto.upload?.dailyMaxEvents ?: defaults.dailyMaxEvents,
            dailyMaxBytes = dto.upload?.dailyMaxBytes ?: defaults.dailyMaxBytes,
            modules = modules,
        ).clampToHardLimits()
    }
}
