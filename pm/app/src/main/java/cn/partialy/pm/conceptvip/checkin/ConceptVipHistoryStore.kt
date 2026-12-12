package cn.partialy.pm.conceptvip.checkin

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

internal data class ConceptVipDailyRecord(
    val userid: String,
    val day: String,
    val success: Boolean,
    val summary: String,
    val updatedAt: Long,
)

internal interface ConceptVipHistoryRepository {
    fun findDay(userid: String, day: String): ConceptVipDailyRecord?
    fun queryMonth(userid: String, month: YearMonth): List<ConceptVipDailyRecord>
    fun upsert(record: ConceptVipDailyRecord)
    fun insertIfMissing(record: ConceptVipDailyRecord): Boolean
    fun deleteFuture(today: String)
    fun deleteByUser(userid: String)
    fun firstDay(userid: String): String?
}

/**
 * 概念会员每日领取历史 SQLite 仓库（无凭据，独立存放在 noBackupFilesDir）。
 */
internal class ConceptVipHistoryStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    File(context.applicationContext.noBackupFilesDir, "concept-vip-records.db").absolutePath,
    null,
    1,
), ConceptVipHistoryRepository {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE checkin_records (
                userid TEXT NOT NULL,
                day TEXT NOT NULL,
                success INTEGER NOT NULL CHECK(success IN (0, 1)),
                summary TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY(userid, day)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_checkin_records_user_day ON checkin_records(userid, day)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("未知领取历史库版本")
    }

    private fun validateUid(userid: String) {
        require(userid.matches(Regex("[1-9][0-9]{0,29}"))) { "账号标识无效" }
    }

    private fun validateDay(day: String) {
        require(day.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}"))) { "日期格式无效" }
    }

    override fun findDay(userid: String, day: String): ConceptVipDailyRecord? {
        validateUid(userid)
        validateDay(day)
        return readableDatabase.query(
            "checkin_records",
            arrayOf("success", "summary", "updated_at"),
            "userid=? AND day=?",
            arrayOf(userid, day),
            null,
            null,
            null,
        ).use { c ->
            if (!c.moveToFirst()) null
            else ConceptVipDailyRecord(userid, day, c.getInt(0) == 1, c.getString(1), c.getLong(2))
        }
    }

    override fun queryMonth(userid: String, month: YearMonth): List<ConceptVipDailyRecord> {
        validateUid(userid)
        val from = month.atDay(1).toString()
        val to = month.atEndOfMonth().toString()
        val result = mutableListOf<ConceptVipDailyRecord>()
        readableDatabase.query(
            "checkin_records",
            arrayOf("day", "success", "summary", "updated_at"),
            "userid=? AND day>=? AND day<=?",
            arrayOf(userid, from, to),
            null,
            null,
            "day ASC",
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    ConceptVipDailyRecord(
                        userid = userid,
                        day = c.getString(0),
                        success = c.getInt(1) == 1,
                        summary = c.getString(2),
                        updatedAt = c.getLong(3),
                    )
                )
            }
        }
        return result
    }

    override fun upsert(record: ConceptVipDailyRecord) {
        validateUid(record.userid)
        validateDay(record.day)
        val values = ContentValues().apply {
            put("userid", record.userid)
            put("day", record.day)
            put("success", if (record.success) 1 else 0)
            put("summary", record.summary)
            put("updated_at", record.updatedAt)
        }
        writableDatabase.insertWithOnConflict("checkin_records", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun insertIfMissing(record: ConceptVipDailyRecord): Boolean {
        validateUid(record.userid)
        validateDay(record.day)
        val values = ContentValues().apply {
            put("userid", record.userid)
            put("day", record.day)
            put("success", if (record.success) 1 else 0)
            put("summary", record.summary)
            put("updated_at", record.updatedAt)
        }
        return writableDatabase.insertWithOnConflict("checkin_records", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    override fun deleteFuture(today: String) {
        validateDay(today)
        writableDatabase.delete("checkin_records", "day>?", arrayOf(today))
    }

    override fun deleteByUser(userid: String) {
        validateUid(userid)
        writableDatabase.delete("checkin_records", "userid=?", arrayOf(userid))
    }

    override fun firstDay(userid: String): String? {
        validateUid(userid)
        return readableDatabase.query(
            "checkin_records",
            arrayOf("day"),
            "userid=?",
            arrayOf(userid),
            null,
            null,
            "day ASC",
            "1",
        ).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }
}
