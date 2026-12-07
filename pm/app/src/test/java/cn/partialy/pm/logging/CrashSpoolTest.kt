package cn.partialy.pm.logging

import cn.partialy.pm.logging.crash.CrashSpool
import cn.partialy.pm.logging.crash.CrashSpoolRecord
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CrashSpoolTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `write read and idempotent delete work in order`() {
        val dir = tempFolder.newFolder("spool")
        val spool = CrashSpool(dir)

        assertTrue(
            spool.writeCrashSync(
                CrashSpoolRecord(
                    eventId = "crash-2",
                    occurredAt = 2000L,
                    elapsedMs = 200L,
                    errorType = "RuntimeException",
                    errorMessage = "boom 2",
                    stackTrace = "at Foo.bar",
                ),
            ),
        )
        assertTrue(
            spool.writeCrashSync(
                CrashSpoolRecord(
                    eventId = "crash-1",
                    occurredAt = 1000L,
                    elapsedMs = 100L,
                    errorType = "IllegalStateException",
                    errorMessage = "boom 1",
                    stackTrace = "at Foo.baz",
                ),
            ),
        )

        val pending = spool.readPending()
        assertEquals(listOf("crash-1", "crash-2"), pending.map { it.eventId })

        assertTrue(spool.delete("crash-1"))
        assertFalse(spool.delete("crash-1")) // 幂等
        assertEquals(listOf("crash-2"), spool.readPending().map { it.eventId })
    }

    @Test
    fun `oversized stack trace is trimmed to 16 KiB valid json`() {
        val dir = tempFolder.newFolder("spool_size")
        val spool = CrashSpool(dir)
        val hugeStack = "at cn.partialy.pm.Player.play(Player.kt:123)\n".repeat(1000)

        assertTrue(
            spool.writeCrashSync(
                CrashSpoolRecord(
                    eventId = "huge-1",
                    occurredAt = 3000L,
                    elapsedMs = 300L,
                    errorType = "OutOfMemoryError",
                    errorMessage = "oom",
                    stackTrace = hugeStack,
                ),
            ),
        )

        val files = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        assertEquals(1, files.size)
        assertTrue(files[0].length() <= CrashSpool.MAX_SINGLE_FILE_BYTES)
        val parsed = JsonParser.parseString(files[0].readText()).asJsonObject
        assertEquals("huge-1", parsed.get("eventId").asString)
    }

    @Test
    fun `keeps at most 20 files and ignores corrupted json`() {
        val dir = tempFolder.newFolder("spool_limit")
        val spool = CrashSpool(dir)

        for (i in 1..25) {
            assertTrue(
                spool.writeCrashSync(
                    CrashSpoolRecord(
                        eventId = "c-$i",
                        occurredAt = 10_000L + i,
                        elapsedMs = i.toLong(),
                        errorType = "Error",
                        errorMessage = "m-$i",
                        stackTrace = "s-$i",
                    ),
                ),
            )
        }

        // 写入一个损坏文件，readPending 应自动清理并不崩溃
        File(dir, "99999_corrupt.json").writeText("{broken json")

        val pending = spool.readPending()
        assertEquals(20, pending.size)
        assertEquals("c-6", pending.first().eventId)
        assertEquals("c-25", pending.last().eventId)
    }
}
