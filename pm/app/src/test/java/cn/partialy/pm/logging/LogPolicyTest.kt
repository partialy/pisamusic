package cn.partialy.pm.logging

import cn.partialy.pm.model.BootstrapLoggingLocalStorageDto
import cn.partialy.pm.model.BootstrapLoggingModuleDto
import cn.partialy.pm.model.BootstrapLoggingPolicyDto
import cn.partialy.pm.model.BootstrapLoggingUploadDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogPolicyTest {

    @Test
    fun `clampToHardLimits enforces ceiling and auto upload level invariant`() {
        val raw = LogPolicySnapshot(
            softLimitMiB = 500,
            infoRetentionDays = 999,
            errorRetentionDays = 0,
            debugRetentionHours = 999,
            persistDebugInRelease = true,
            uploadMode = "invalid_mode",
            uploadIntervalMinutes = 1,
            uploadNetwork = "cellular_only",
            batchMaxEvents = 999,
            batchMaxBytes = 10 * 1024 * 1024,
            dailyMaxEvents = 99999,
            dailyMaxBytes = 100 * 1024 * 1024,
            modules = mapOf(
                LogCategory.SEARCH to ModuleLogPolicy(
                    enabled = true,
                    captureMinLevel = LogLevel.WARN,
                    autoUploadEnabled = true,
                    autoUploadMinLevel = LogLevel.DEBUG, // 低于采集等级，必须被钳制到 WARN
                    localRetentionDays = 365,
                ),
            ),
        )

        val clamped = raw.clampToHardLimits()
        assertEquals(LogHardLimits.MAX_SOFT_LIMIT_MIB, clamped.softLimitMiB)
        assertEquals(LogHardLimits.MAX_LOCAL_RETENTION_DAYS, clamped.infoRetentionDays)
        assertEquals(LogHardLimits.MIN_LOCAL_RETENTION_DAYS, clamped.errorRetentionDays)
        assertEquals(LogHardLimits.MAX_DEBUG_RETENTION_HOURS, clamped.debugRetentionHours)
        assertFalse(clamped.persistDebugInRelease)
        assertEquals("error_and_periodic", clamped.uploadMode)
        assertEquals(LogHardLimits.MIN_UPLOAD_INTERVAL_MINUTES, clamped.uploadIntervalMinutes)
        assertEquals("wifi_only", clamped.uploadNetwork)
        assertEquals(LogHardLimits.MAX_BATCH_EVENTS, clamped.batchMaxEvents)
        assertEquals(LogHardLimits.MAX_BATCH_BYTES, clamped.batchMaxBytes)
        assertEquals(LogHardLimits.MAX_DAILY_MAX_EVENTS, clamped.dailyMaxEvents)
        assertEquals(LogHardLimits.MAX_DAILY_MAX_BYTES, clamped.dailyMaxBytes)

        val searchPolicy = clamped.policyFor(LogCategory.SEARCH)
        assertEquals(LogLevel.WARN, searchPolicy.autoUploadMinLevel)
        assertEquals(LogHardLimits.MAX_LOCAL_RETENTION_DAYS, searchPolicy.localRetentionDays)
    }

    @Test
    fun `release build does not persist debug logs by default`() {
        val store = LogPolicyStore(
            LogPolicySnapshot(
                modules = mapOf(
                    LogCategory.SEARCH to ModuleLogPolicy(
                        enabled = true,
                        captureMinLevel = LogLevel.DEBUG,
                    ),
                ),
            ),
        )
        assertFalse(store.current().autoUploadEnabled)
        assertFalse(store.shouldPersist(LogCategory.SEARCH, LogLevel.DEBUG, isDebugBuild = false))
        assertTrue(store.shouldPersist(LogCategory.SEARCH, LogLevel.DEBUG, isDebugBuild = true))
        assertTrue(store.shouldPersist(LogCategory.SEARCH, LogLevel.INFO, isDebugBuild = false))
    }

    @Test
    fun `mapper clamps server dto and honors expiration`() {
        val dto = BootstrapLoggingPolicyDto(
            schemaVersion = 1,
            revision = 12L,
            issuedAt = 1_000L,
            expiresAt = 2_000L,
            enabled = true,
            manualUploadEnabled = true,
            autoUploadEnabled = true,
            localStorage = BootstrapLoggingLocalStorageDto(softLimitMiB = 200, errorRetentionDays = 60),
            upload = BootstrapLoggingUploadDto(
                mode = "periodic",
                intervalMinutes = 5,
                network = "any",
                requireBatteryNotLow = false,
                batchMaxEvents = 250,
                batchMaxBytes = 1024 * 1024,
                dailyMaxEvents = 600,
                dailyMaxBytes = 3 * 1024 * 1024,
            ),
            modules = mapOf(
                "search" to BootstrapLoggingModuleDto(
                    enabled = true,
                    captureMinLevel = "WARN",
                    manualUploadEnabled = true,
                    autoUploadEnabled = true,
                    autoUploadMinLevel = "INFO",
                    trigger = "periodic",
                    localRetentionDays = 14,
                    sampleRate = 0.5,
                    includeRelatedContext = false,
                ),
                "network" to BootstrapLoggingModuleDto(
                    enabled = true,
                    captureMinLevel = "INFO",
                    manualUploadEnabled = true,
                    autoUploadEnabled = false,
                    autoUploadMinLevel = "ERROR",
                    detail = "headers_only",
                ),
            ),
        )

        val mapped = LogPolicyMapper.fromDto(dto)
        assertEquals(12L, mapped.revision)
        assertEquals(LogHardLimits.MAX_SOFT_LIMIT_MIB, mapped.softLimitMiB)
        assertEquals(LogHardLimits.MIN_UPLOAD_INTERVAL_MINUTES, mapped.uploadIntervalMinutes)
        assertEquals("periodic", mapped.uploadMode)
        assertEquals("any", mapped.uploadNetwork)
        assertFalse(mapped.requireBatteryNotLow)
        assertEquals(LogHardLimits.MAX_BATCH_EVENTS, mapped.batchMaxEvents)
        assertEquals(LogHardLimits.MAX_BATCH_BYTES, mapped.batchMaxBytes)
        assertEquals(600, mapped.dailyMaxEvents)
        assertEquals(3 * 1024 * 1024, mapped.dailyMaxBytes)
        assertEquals(LogLevel.WARN, mapped.policyFor(LogCategory.SEARCH).autoUploadMinLevel)
        assertEquals("headers_only", mapped.policyFor(LogCategory.NETWORK).networkDetail)

        assertTrue(mapped.isAutoUploadEffective(nowMs = 1_500L))
        assertTrue(mapped.isExpired(nowMs = 2_000L))
        assertFalse(mapped.isAutoUploadEffective(nowMs = 2_000L))
    }

    @Test
    fun `mapper returns safe defaults when dto is null`() {
        val mapped = LogPolicyMapper.fromDto(null)
        assertTrue(mapped.enabled)
        assertTrue(mapped.manualUploadEnabled)
        assertFalse(mapped.autoUploadEnabled)
        assertFalse(mapped.isAutoUploadEffective())
        assertEquals(LogLevel.ERROR, mapped.policyFor(LogCategory.SEARCH).captureMinLevel)
        assertEquals(LogLevel.ERROR, mapped.policyFor(LogCategory.NETWORK).captureMinLevel)
        assertEquals(LogLevel.WARN, mapped.policyFor(LogCategory.SYSTEM).captureMinLevel)
        assertEquals(LogLevel.WARN, mapped.policyFor(LogCategory.WEBVIEW).captureMinLevel)
    }
}
