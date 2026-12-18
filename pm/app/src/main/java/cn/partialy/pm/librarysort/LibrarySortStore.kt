package cn.partialy.pm.librarysort

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import cn.partialy.pm.model.SyncChange
import cn.partialy.pm.sync.LibraryAccountScope
import cn.partialy.pm.sync.LocalSyncTrackStore
import cn.partialy.pm.sync.SyncOutboxStore
import cn.partialy.pm.sync.SyncPayloads
import cn.partialy.pm.sync.SyncWorkRunner
import cn.partialy.pm.utils.localdata.LocalMusicDbOpenHelper
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** 排序只改变视图，不改收藏时间、歌单曲目关系和同步原序。 */
internal class LibrarySortStore(context: Context) {
    private val app = context.applicationContext
    private val helper = LocalMusicDbOpenHelper.shared(app)
    private val account = LibraryAccountScope(app)
    private val outbox = SyncOutboxStore(app)

    fun scope(playlistId: String? = null) =
        SortScope(account.current(), playlistId?.let { "local:$it" } ?: SortScope.FAVORITES)

    // 列表关系删除会在业务事务内清理位置，关系或排序任一变化都重读当前账号。
    fun <T> watch(source: Flow<T>, playlistId: String? = null) =
        combine(source, revisions.map { it[scope(playlistId)] }.distinctUntilChanged()) { items, _ ->
            items to read(scope(playlistId))
        }

    fun observe(scope: SortScope) = revisions.map { it[scope] }.distinctUntilChanged()
        .map { read(scope) }.flowOn(Dispatchers.IO)

    suspend fun read(scope: SortScope) = withContext(Dispatchers.IO) {
        read(helper.readableDatabase, scope)
    }

    private fun read(db: SQLiteDatabase, scope: SortScope): LibrarySort {
        val positions = linkedMapOf<String, Int>()
        var mode = LibrarySortMode.DEFAULT
        var revision = 0L
        db.rawQuery(
            """SELECT p.mode,p.revision,i.song_key,i.position FROM library_sort_preferences p
            LEFT JOIN library_sort_items i ON p.account_id=i.account_id AND p.scope=i.scope
            WHERE p.account_id=? AND p.scope=? ORDER BY i.position""", scope.args(),
        ).use { c ->
            while (c.moveToNext()) {
                if (c.isFirst) {
                    mode = LibrarySortMode.parse(c.getString(0))
                    revision = c.getLong(1)
                }
                if (!c.isNull(2)) positions[c.getString(2)] = c.getInt(3)
            }
        }
        return LibrarySort(scope, mode, revision, positions)
    }

    suspend fun save(expected: LibrarySort, mode: LibrarySortMode, keys: List<String>? = null) =
        withContext(Dispatchers.IO) {
            val scope = expected.scope
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                if (scope.key == SortScope.FAVORITES || scope.key.startsWith("local:")) {
                    check(scope.account == account.current())
                }
                val current = read(db, scope)
                check(current == expected)
                write(db, scope, mode, keys)
                if (scope.synced) {
                    val payload = mutableMapOf<String, Any>("mode" to mode.wire)
                    // 合并未上传的拖动和后续模式切换，离线编辑不会丢失顺序。
                    if (keys != null || (current.positions.isNotEmpty() && outbox.hasPending(scope.account, TYPE, scope.key))) {
                        val safe = (keys ?: current.positions.keys).filter { key ->
                            key.length <= 256 && key.matches(publicKey) && (!key.startsWith("local:") ||
                                (scope.key != SortScope.FAVORITES && LocalSyncTrackStore.isSyncId(key.removePrefix("local:"))))
                        }
                        check(safe.size <= 100_000 && Gson().toJson(safe).toByteArray().size <= 1_572_864)
                        payload["orderedKeys"] = safe
                    }
                    outbox.enqueueInTransaction(db, scope.account, TYPE, scope.key, SyncPayloads.ACTION_UPSERT, Gson().toJson(payload))
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            changed(scope)
            if (scope.synced) runCatching { SyncWorkRunner.request(app) }
            Unit
        }

    private fun write(db: SQLiteDatabase, scope: SortScope, mode: LibrarySortMode, keys: List<String>?) {
        db.execSQL("INSERT OR IGNORE INTO library_sort_preferences(account_id,scope) VALUES(?,?)", scope.args())
        db.execSQL("UPDATE library_sort_preferences SET mode=?,revision=revision+1 WHERE account_id=? AND scope=?",
            arrayOf(mode.wire, scope.account, scope.key))
        if (keys == null) return
        db.delete("library_sort_items", WHERE, scope.args())
        keys.forEachIndexed { position, key ->
            db.execSQL("INSERT INTO library_sort_items(account_id,scope,song_key,position) VALUES(?,?,?,?)",
                arrayOf<Any>(scope.account, scope.key, key, position))
        }
    }

    fun applyRemote(accountId: String, change: SyncChange) {
        val scope = SortScope(accountId, change.itemKey)
        if (!scope.synced) return
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            if (outbox.hasPending(accountId, TYPE, scope.key)) return
            if (change.action == SyncPayloads.ACTION_DELETE) {
                remove(db, scope)
            } else {
                val data = change.payload as? Map<*, *> ?: return
                val mode = LibrarySortMode.parse(data["mode"] as? String)
                val keys = (data["orderedKeys"] as? List<*>)?.filterIsInstance<String>()?.distinct()?.toMutableList()
                val current = read(db, scope)
                if (scope.key == SortScope.FAVORITES && keys != null) {
                    keys.removeAll { it.startsWith("local:") }
                    current.positions.forEach { (key, position) ->
                        if (key.startsWith("local:")) keys.add(position.coerceAtMost(keys.size), key)
                    }
                }
                if (current.mode == mode && (keys == null || current.positions.keys.toList() == keys)) return
                write(db, scope, mode, keys)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        changed(scope)
    }

    fun reconcile(accountId: String, keys: Set<String>) {
        val db = helper.writableDatabase
        val removed = mutableListOf<SortScope>()
        db.beginTransaction()
        try {
            db.rawQuery("SELECT scope FROM library_sort_preferences WHERE account_id=?", arrayOf(accountId)).use { c ->
                while (c.moveToNext()) {
                    val key = c.getString(0)
                    if (key !in keys && !outbox.hasPending(accountId, TYPE, key)) removed.add(SortScope(accountId, key))
                }
            }
            removed.forEach { remove(db, it) }
            db.execSQL("INSERT OR IGNORE INTO library_sort_bootstrap(account_id) VALUES(?)", arrayOf(accountId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        removed.forEach(::changed)
    }

    fun clearLocal(accountId: String) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            for (table in listOf("library_sort_preferences", "library_sort_items", "library_sort_bootstrap")) {
                db.delete(table, "account_id=? OR account_id=''", arrayOf(accountId))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        revisions.update { old -> old.mapValues { it.value + 1L } }
    }

    fun bootstrapped(accountId: String) = helper.readableDatabase.rawQuery(
        "SELECT 1 FROM library_sort_bootstrap WHERE account_id=?", arrayOf(accountId),
    ).use { it.moveToFirst() }

    companion object {
        const val TYPE = "library_sort"
        private val publicKey = Regex("""[a-z0-9_-]+:[^/\\?#\s\p{Cntrl}]+""")
        private const val WHERE = "account_id=? AND scope=?"
        private val revisions = MutableStateFlow<Map<SortScope, Long>>(emptyMap())
        private fun changed(scope: SortScope) = revisions.update { it + (scope to ((it[scope] ?: 0) + 1L)) }
        private fun SortScope.args() = arrayOf(account, key)
        fun dropSong(db: SQLiteDatabase, scope: SortScope, song: cn.partialy.pm.model.SongInfo) {
            db.delete("library_sort_items", "$WHERE AND song_key=?",
                arrayOf(scope.account, scope.key, scope.songKey(song)))
        }

        fun remove(db: SQLiteDatabase, scope: SortScope) {
            db.delete("library_sort_preferences", WHERE, scope.args())
            db.delete("library_sort_items", WHERE, scope.args())
        }

        fun removePlaylist(db: SQLiteDatabase, account: String, id: String) {
            val scope = SortScope(account, "local:$id")
            remove(db, scope)
            db.delete("sync_outbox", "account_id=? AND item_type=? AND item_key=?", arrayOf(account, TYPE, scope.key))
        }

        fun createSchema(db: SQLiteDatabase) {
            db.execSQL("""CREATE TABLE IF NOT EXISTS library_sort_preferences(
                account_id TEXT NOT NULL,scope TEXT NOT NULL,mode TEXT NOT NULL DEFAULT 'default',
                revision INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(account_id,scope))""")
            db.execSQL("""CREATE TABLE IF NOT EXISTS library_sort_items(
                account_id TEXT NOT NULL,scope TEXT NOT NULL,song_key TEXT NOT NULL,position INTEGER NOT NULL,
                PRIMARY KEY(account_id,scope,song_key))""")
            db.execSQL("CREATE TABLE IF NOT EXISTS library_sort_bootstrap(account_id TEXT PRIMARY KEY)")
        }
    }
}
