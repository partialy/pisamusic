package cn.partialy.pm.logging.cleanup

import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.LogPolicyStore
import cn.partialy.pm.logging.crash.CrashSpool
import cn.partialy.pm.logging.db.LogDbOpenHelper
import cn.partialy.pm.logging.db.LogEventDao
import cn.partialy.pm.logging.db.LogStorageStats
import cn.partialy.pm.logging.writer.LogDispatcher
import java.io.File

/**
 * 统一容量统计与保留维护管理器（绝不执行全库 VACUUM）。
 */
data class LogStorageOverview(
    val dbStats: LogStorageStats,
    val crashSpoolBytes: Long,
    val exportTempBytes: Long,
) {
    val totalBytes: Long
        get() = dbStats.totalFileBytes + crashSpoolBytes + exportTempBytes
}

class LogRetentionManager(
    private val dbHelper: LogDbOpenHelper,
    private val dao: LogEventDao,
    private val policyStore: LogPolicyStore,
    private val crashSpool: CrashSpool,
    private val exportTempDir: File,
    private val dispatcher: LogDispatcher,
) {
    fun readOverview(): LogStorageOverview {
        val dbStats = dbHelper.readStorageStats()
        val exportBytes = if (exportTempDir.isDirectory) {
            exportTempDir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        } else {
            0L
        }
        return LogStorageOverview(
            dbStats = dbStats,
            crashSpoolBytes = crashSpool.totalBytes(),
            exportTempBytes = exportBytes,
        )
    }

    fun scheduleMaintenance() {
        dispatcher.enqueueMaintenance("retention_cleanup") {
            runMaintenanceSync()
        }
    }

    /**
     * 仅应由单 writer 线程串行调用。
     */
    fun runMaintenanceSync(nowMs: Long = System.currentTimeMillis()) {
        runCatching {
            val policy = policyStore.current()
            val db = dbHelper.writableDatabase

            // 1. 按分级 TTL 分批清理过期记录（保留活跃上传批次）。
            val debugCutoff = nowMs - policy.debugRetentionHours * 3_600_000L
            dao.deleteExpiredBatch(db, maxLevel = LogLevel.DEBUG, olderThanMs = debugCutoff)

            val infoCutoff = nowMs - policy.infoRetentionDays * 86_400_000L
            dao.deleteExpiredBatch(db, maxLevel = LogLevel.WARN, olderThanMs = infoCutoff)

            val errorCutoff = nowMs - policy.errorRetentionDays * 86_400_000L
            dao.deleteExpiredBatch(db, maxLevel = LogLevel.FATAL, olderThanMs = errorCutoff)

            // 2. 超出软上限时按低等级优先分批淘汰。
            val softLimitBytes = policy.softLimitMiB * 1024L * 1024L
            var currentBytes = readOverview().totalBytes
            var rounds = 0
            while (currentBytes > softLimitBytes && rounds < 10) {
                val deletedNormal = dao.deleteOldestUnpinnedBatch(db, maxLevel = LogLevel.WARN, batchLimit = 500)
                val deletedAny = if (deletedNormal == 0) {
                    dao.deleteOldestUnpinnedBatch(db, maxLevel = null, batchLimit = 500)
                } else {
                    deletedNormal
                }
                if (deletedAny == 0) break
                rounds++
                currentBytes = readOverview().totalBytes
            }

            // 3. 被动 WAL checkpoint，禁止全库 VACUUM。
            db.rawQuery("PRAGMA wal_checkpoint(PASSIVE)", null).use { it.moveToFirst() }
        }
    }
}
