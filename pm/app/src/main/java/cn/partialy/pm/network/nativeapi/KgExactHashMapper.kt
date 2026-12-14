package cn.partialy.pm.network.nativeapi

import cn.partialy.pm.model.SearchSongInfo
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.search.toKgLiteSearchTrackRow
import cn.partialy.pm.network.search.toSearchTrackRow

internal object KgExactHashMapper {
    fun resolve(type: SongType, hash: String, rows: List<SearchSongInfo>, durationMs: Long?): SongInfo {
        require(type == SongType.KG || type == SongType.KGL)
        val exact = rows.filter { row ->
            listOf(row.fileHash, row.hqFileHash, row.sqFileHash, row.resFileHash, row.superFileHash)
                .any { it.equals(hash, ignoreCase = true) }
        }.filter { it.songName.isNotBlank() && it.singerName.isNotBlank() }
        // 同一音频可能归属多个专辑；不猜测 MixSongID。优先标准 Hash，
        // 若仍有多个不同实体则明确失败，而不是返回任意候选。
        val standard = exact.filter { it.fileHash.equals(hash, true) }
        val matches = standard.ifEmpty { exact }.distinctBy {
            listOf(it.mixSongId, it.albumId, it.songName, it.singerName)
        }
        val row = matches.singleOrNull() ?: error("歌曲Hash未匹配或存在多个实体")
        val song = (if (type == SongType.KGL) row.toKgLiteSearchTrackRow() else row.toSearchTrackRow())
            ?.toSongInfo() ?: error("歌曲信息不完整")
        return song.copy(id = hash, durationMs = durationMs ?: song.durationMs,
            duration = durationMs?.let { (it / 1000).toInt() } ?: song.duration)
    }
}
