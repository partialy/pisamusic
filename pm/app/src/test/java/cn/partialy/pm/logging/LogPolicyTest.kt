package cn.partialy.pm.logging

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
            uploadIntervalMinutes = 1,
            batchMaxEvents = 999,
            batchMaxBytes = 10 * 1024 * 1024,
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
        assertEquals(LogHardLimits.MIN_UPLOAD_INTERVAL_MINUTES, clamped.uploadIntervalMinutes)
        assertEquals(LogHardLimits.MAX_BATCH_EVENTS, clamped.batchMaxEvents)
        assertEquals(LogHardLimits.MAX_BATCH_BYTES, clamped.batchMaxBytes)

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
}
