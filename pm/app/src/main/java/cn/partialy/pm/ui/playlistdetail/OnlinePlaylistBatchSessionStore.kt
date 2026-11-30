package cn.partialy.pm.ui.playlistdetail

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.auth.AccountSessionStore
import java.util.UUID

/** 仅用于首屏加速；进程回收后仍通过歌单 ID 重新加载。 */
object OnlinePlaylistBatchSessionStore {
    private data class Entry(val songs: List<SongInfo>, val createdAt: Long, val source: SongType?, val playlistId: String?, val generation: Long)
    private val entries = linkedMapOf<String, Entry>()

    @Synchronized
    fun put(songs: List<SongInfo>, source: SongType? = null, playlistId: String? = null): String {
        require((source == null) == (playlistId == null))
        val now = System.currentTimeMillis()
        entries.entries.removeAll { now - it.value.createdAt > 10 * 60_000L }
        while (entries.size >= 4) entries.remove(entries.keys.first())
        return UUID.randomUUID().toString().also { entries[it] = Entry(songs.toList(), now, source, playlistId, AccountSessionStore.libraryGeneration) }
    }

    @Synchronized
    fun get(token: String?): List<SongInfo> = entries[token]?.takeIf {
        it.source == null && it.generation == AccountSessionStore.libraryGeneration &&
            System.currentTimeMillis() - it.createdAt <= 10 * 60_000L
    }?.songs.orEmpty()

    @Synchronized
    fun getComplete(token: String?, source: SongType, playlistId: String): List<SongInfo>? = entries[token]?.takeIf {
        it.source == source && it.playlistId == playlistId && it.generation == AccountSessionStore.libraryGeneration &&
            System.currentTimeMillis() - it.createdAt <= 10 * 60_000L
    }?.songs
}
