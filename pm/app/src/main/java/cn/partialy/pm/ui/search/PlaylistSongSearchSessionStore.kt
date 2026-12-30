package cn.partialy.pm.ui.search

import androidx.annotation.StringRes
import cn.partialy.pm.R
import cn.partialy.pm.model.SongInfo
import java.util.UUID
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** 歌单 / 三方红心内搜索页的实时歌曲快照。 */
internal data class PlaylistSongSearchSnapshot(
    val songs: List<SongInfo>,
    @param:StringRes val emptyMessageRes: Int = R.string.playlist_detail_search_empty,
)

/**
 * 宿主内歌单歌曲搜索会话桥，避免把整份歌单列表序列化进 Fragment Arguments，
 * 同时支持列表追加分页与单曲红心/播放/更多操作的双向实时联动。
 */
internal class PlaylistSongSearchSession(
    var hint: CharSequence,
    initialSongs: List<SongInfo>,
    @StringRes initialEmptyMessageRes: Int = R.string.playlist_detail_search_empty,
    val isSongLiked: (SongInfo) -> Boolean,
    val onSongClick: (SongInfo) -> Unit,
    val onPlayAll: (List<SongInfo>) -> Unit,
    val onLoveClick: (SongInfo) -> Unit,
    val onMoreClick: (SongInfo) -> Unit,
) {
    val songsFlow = MutableStateFlow(PlaylistSongSearchSnapshot(initialSongs, initialEmptyMessageRes))
    val songChangedFlow = MutableSharedFlow<SongInfo>(extraBufferCapacity = 32)

    fun updateSongs(
        songs: List<SongInfo>,
        @StringRes emptyMessageRes: Int? = null,
    ) {
        val current = songsFlow.value
        songsFlow.value = PlaylistSongSearchSnapshot(
            songs = songs,
            emptyMessageRes = emptyMessageRes ?: current.emptyMessageRes,
        )
    }

    fun notifySongChanged(song: SongInfo) {
        songChangedFlow.tryEmit(song)
    }
}

/** 进程内轻量会话存储（带 LRU 上限），宿主销毁时主动移除避免持有过期回调。 */
internal object PlaylistSongSearchSessionStore {
    private const val MAX_SESSIONS = 12
    private val sessions = object : LinkedHashMap<String, PlaylistSongSearchSession>(MAX_SESSIONS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PlaylistSongSearchSession>?): Boolean {
            return size > MAX_SESSIONS
        }
    }

    @Synchronized
    fun put(session: PlaylistSongSearchSession): String {
        val token = UUID.randomUUID().toString()
        sessions[token] = session
        return token
    }

    @Synchronized
    fun get(token: String?): PlaylistSongSearchSession? {
        if (token.isNullOrBlank()) return null
        return sessions[token]
    }

    @Synchronized
    fun remove(token: String?) {
        if (token.isNullOrBlank()) return
        sessions.remove(token)
    }
}
