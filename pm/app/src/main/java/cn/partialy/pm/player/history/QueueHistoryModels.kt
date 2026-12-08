package cn.partialy.pm.player.history

import cn.partialy.pm.player.PersistedSong
import cn.partialy.pm.player.toSongInfo
import cn.partialy.pm.model.SongInfo
import kotlinx.serialization.Serializable

@Serializable
data class QueueOriginMetadata(
    val sourceId: String? = null,
    val title: String? = null,
    val coverUrl: String? = null,
)

data class QueueHistorySummary(
    val id: String,
    val origin: QueueOriginMetadata,
    val songCount: Int,
    val currentSongKey: String?,
    val currentSongName: String?,
    val positionMs: Long,
    val playMode: String,
    val createdAt: Long,
    val updatedAt: Long,
)

data class QueueHistorySnapshot(
    val summary: QueueHistorySummary,
    val songs: List<PersistedSong>,
    val playNextKeys: List<String>,
) {
    fun restoreSongs(): List<SongInfo> = songs.map { it.toSongInfo() }
}

data class QueueRestoreOptions(
    val sessionId: String,
    val createdAt: Long,
    val positionMs: Long,
    val playNextKeys: List<String>,
)
