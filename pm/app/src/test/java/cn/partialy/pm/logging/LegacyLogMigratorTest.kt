package cn.partialy.pm.logging

import cn.partialy.pm.logging.crash.CrashSpoolRecord
import cn.partialy.pm.logging.migration.LegacyLogMigrator.Companion.toLogEvent
import cn.partialy.pm.logging.migration.LegacyMigrationKeys
import cn.partialy.pm.logging.migration.LogMigrationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyLogMigratorTest {

    @Test
    fun `migration keys and status round trip cleanly`() {
        assertEquals(4, LegacyMigrationKeys.ALL.size)
        assertEquals(LogMigrationStatus.COMPLETED, LogMigrationStatus.fromWireName("COMPLETED"))
        assertEquals(LogMigrationStatus.PENDING, LogMigrationStatus.fromWireName("UNKNOWN"))
    }

    @Test
    fun `crash spool record maps to crash LogEvent with metadata and redacts credentials`() {
        val record = CrashSpoolRecord(
            eventId = "crash-evt-1",
            occurredAt = 1_700_000_000_000L,
            elapsedMs = 1234L,
            scene = "app_crash",
            errorType = "java.lang.IllegalStateException",
            errorMessage = "failed with password=super_secret_pw",
            stackTrace = "at cn.partialy.pm.Player.play(Player.kt:10) dfid=diag123 password=stack_pw",
            appVersion = "3.1.0",
            accountScope = "u_1234",
            eventName = "uncaught_main_crash",
            threadName = "main",
            isMainThread = true,
            methodName = "Player.play:10",
            traceId = "crash-evt-1",
        )
        val event = record.toLogEvent("3.1.0")
        assertEquals("crash-evt-1", event.eventId)
        assertEquals("crash-evt-1", event.traceId)
        assertEquals(LogCategory.CRASH, event.category)
        assertEquals(LogLevel.FATAL, event.level)
        assertEquals("uncaught_main_crash", event.eventName)
        assertEquals("u_1234", event.accountScope)
        assertFalse(event.message.contains("super_secret_pw"))
        assertTrue(event.payloadJson.contains("java.lang.IllegalStateException"))
        assertTrue(event.payloadJson.contains("Player.play:10"))
        assertFalse(event.payloadJson.contains("diag123"))
        assertFalse(event.payloadJson.contains("stack_pw"))
    }
}
