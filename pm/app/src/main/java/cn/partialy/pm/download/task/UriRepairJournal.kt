package cn.partialy.pm.download.task

import android.content.ContentValues
import android.content.Context
import cn.partialy.pm.download.storage.DownloadReferenceLeases

internal data class UriRepairRecord(
    val id: String,
    val reference: String,
    val backup: String,
    val stage: String,
    val originalHash: String,
    val repairedHash: String,
    val state: String,
    val updatesDownload: Boolean = true,
    val physicalKey: String? = null,
)

/** 写入中及待恢复的事务阻止播放和并发修改。 */
internal class UriRepairJournal(private val helper: DownloadTaskDbOpenHelper) {
    fun insert(record: UriRepairRecord) {
        require(record.state == "WRITING")
        helper.writableDatabase.insertOrThrow(TABLE, null, record.values())
    }

    fun unresolved(): List<UriRepairRecord> = helper.readableDatabase.query(
        TABLE, null, "state IN ('WRITING','RECOVERY')", null, null, null, null,
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                fun s(name: String) = c.getString(c.getColumnIndexOrThrow(name))
                add(UriRepairRecord(s("repair_id"), s("stable_ref"), s("original_backup"), s("repaired_stage"),
                    s("original_hash"), s("repaired_hash"), s("state"),
                    c.getInt(c.getColumnIndexOrThrow("updates_download")) != 0, s("physical_key")))
            }
        }
    }

    fun transition(record: UriRepairRecord, state: String) {
        require(state in setOf("RECOVERY", "VERIFIED", "RESTORED"))
        val values = ContentValues().apply {
            put("state", state)
            put("updated_at", System.currentTimeMillis())
        }
        check(helper.writableDatabase.update(TABLE, values, "repair_id=? AND state=?",
            arrayOf(record.id, record.state)) == 1) { "修复事务状态已变化" }
    }

    private fun UriRepairRecord.values() = ContentValues().apply {
        put("repair_id", id); put("stable_ref", reference)
        put("original_backup", backup); put("repaired_stage", stage)
        put("original_hash", originalHash); put("repaired_hash", repairedHash)
        put("state", state); put("updated_at", System.currentTimeMillis())
        put("updates_download", if (updatesDownload) 1 else 0)
        put("physical_key", physicalKey)
    }

    companion object {
        private const val TABLE = "download_repair_journal"
        @Volatile private var reader: DownloadTaskDbOpenHelper? = null
        private fun reader(context: Context): DownloadTaskDbOpenHelper = reader ?: synchronized(this) {
            reader ?: DownloadTaskDbOpenHelper(context.applicationContext).also { reader = it }
        }

        fun hasUnresolved(context: Context, reference: String): Boolean {
            return runCatching {
                UriRepairJournal(reader(context)).unresolved().any {
                    DownloadReferenceLeases.overlaps(context, it.reference, reference)
                }
            }.getOrDefault(true)
        }

        internal fun unresolvedReferenceKeys(context: Context): Set<String>? = runCatching {
            UriRepairJournal(reader(context)).unresolved().flatMapTo(hashSetOf()) {
                DownloadReferenceLeases.keys(context, it.reference)
            }
        }.getOrNull()
    }
}
