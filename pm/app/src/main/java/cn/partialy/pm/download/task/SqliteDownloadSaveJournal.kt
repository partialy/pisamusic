package cn.partialy.pm.download.task

import android.content.ContentValues
import android.database.Cursor
import cn.partialy.pm.download.storage.DownloadArtifactRef
import cn.partialy.pm.download.storage.DownloadDestination
import cn.partialy.pm.download.storage.DownloadPublishEntry
import cn.partialy.pm.download.storage.DownloadPublishState
import cn.partialy.pm.download.storage.DownloadPublishTransitions
import cn.partialy.pm.download.storage.DownloadSaveJournal

/** Storage journal writes are synchronous, never routed through async progress persistence. */
internal class SqliteDownloadSaveJournal(private val helper: DownloadTaskDbOpenHelper) : DownloadSaveJournal {
    override fun entries(taskId: String, generation: Long): List<DownloadPublishEntry> =
        helper.readableDatabase.query(TABLE, null, "task_id=? AND generation=?",
            arrayOf(taskId, generation.toString()), null, null, "artifact_id").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.toEntry()) }
        }

    fun uncommittedEntries(): List<DownloadPublishEntry> = helper.readableDatabase.query(TABLE, null,
        "state NOT IN ('COMMITTED','CLEANED','DISCARDED','DELETED')", null, null, null, null).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.toEntry()) }
    }

    override fun insertIntent(entry: DownloadPublishEntry) {
        require(entry.state == DownloadPublishState.INTENT && entry.ref == null)
        helper.writableDatabase.insertOrThrow(TABLE, null, entry.values())
    }

    override fun transition(previous: DownloadPublishEntry, next: DownloadPublishEntry) {
        require(previous.taskId == next.taskId && previous.generation == next.generation &&
            previous.artifactId == next.artifactId && previous.destination == next.destination &&
            previous.temporaryName == next.temporaryName && previous.expectedName == next.expectedName &&
            previous.expectedSize == next.expectedSize && previous.sha256 == next.sha256)
        require(DownloadPublishTransitions.allows(previous.state, next.state))
        if (next.state !in setOf(DownloadPublishState.INTENT, DownloadPublishState.UNKNOWN, DownloadPublishState.DISCARDED)) require(next.ref != null)
        val changed = helper.writableDatabase.update(TABLE, next.values(),
            "task_id=? AND generation=? AND artifact_id=? AND state=?",
            arrayOf(previous.taskId, previous.generation.toString(), previous.artifactId, previous.state.name))
        check(changed == 1) { "保存事务状态已变化" }
    }

    private fun DownloadPublishEntry.values() = ContentValues().apply {
        put("task_id", taskId)
        put("generation", generation)
        put("artifact_id", artifactId)
        put("destination_json", destination.encode())
        put("state", state.name)
        put("ref_json", ref?.encode())
        put("temporary_name", temporaryName)
        put("expected_name", expectedName)
        put("expected_size", expectedSize)
        put("sha256", sha256)
        put("cleanup_pending", if (cleanupPending) 1 else 0)
        put("updated_at", System.currentTimeMillis())
    }

    private fun Cursor.toEntry(): DownloadPublishEntry {
        fun string(name: String): String = getString(getColumnIndexOrThrow(name))
        fun nullable(name: String): String? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getString(it) }
        fun number(name: String): Long = getLong(getColumnIndexOrThrow(name))
        return DownloadPublishEntry(
            string("task_id"), number("generation"), string("artifact_id"),
            DownloadDestination.decode(string("destination_json")), DownloadPublishState.valueOf(string("state")),
            string("temporary_name"), string("expected_name"), number("expected_size"), string("sha256"),
            nullable("ref_json")?.let { DownloadArtifactRef.decode(it) }, number("cleanup_pending") != 0L,
        )
    }

    private companion object { const val TABLE = "download_artifact_journal" }
}
