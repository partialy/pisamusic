package cn.partialy.pm.logging.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/**
 * 区分真实文件大小与 SQLite 页统计。
 */
data class LogStorageStats(
    val dbBytes: Long,
    val walBytes: Long,
    val shmBytes: Long,
    val pageCount: Long,
    val pageSize: Long,
    val freelistCount: Long,
) {
    val totalFileBytes: Long
        get() = dbBytes + walBytes + shmBytes
}

/**
 * 独立日志数据库 `pm_logs.db` OpenHelper。
 */
class LogDbOpenHelper(context: Context) :
    SQLiteOpenHelper(context.applicationContext, LogSchema.DB_NAME, null, LogSchema.DB_VERSION) {

    private val appContext = context.applicationContext

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        LegacyLogSchema.createAll(db)
        LogSchema.createAll(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // V1 初始版本，后续版本在此按 oldVersion 增量升级。
    }

    fun readStorageStats(): LogStorageStats {
        val dbFile = appContext.getDatabasePath(LogSchema.DB_NAME)
        val walFile = File("${dbFile.path}-wal")
        val shmFile = File("${dbFile.path}-shm")
        val dbBytes = if (dbFile.isFile) dbFile.length() else 0L
        val walBytes = if (walFile.isFile) walFile.length() else 0L
        val shmBytes = if (shmFile.isFile) shmFile.length() else 0L

        var pageCount = 0L
        var pageSize = 0L
        var freelistCount = 0L
        runCatching {
            val db = readableDatabase
            pageCount = queryPragmaLong(db, "PRAGMA page_count")
            pageSize = queryPragmaLong(db, "PRAGMA page_size")
            freelistCount = queryPragmaLong(db, "PRAGMA freelist_count")
        }
        return LogStorageStats(
            dbBytes = dbBytes,
            walBytes = walBytes,
            shmBytes = shmBytes,
            pageCount = pageCount,
            pageSize = pageSize,
            freelistCount = freelistCount,
        )
    }

    private fun queryPragmaLong(db: SQLiteDatabase, pragma: String): Long {
        db.rawQuery(pragma, null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        }
    }
}
