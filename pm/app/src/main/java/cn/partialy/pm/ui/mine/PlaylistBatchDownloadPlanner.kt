package cn.partialy.pm.ui.mine

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType

/** 与 UI 无关的批量下载规划：先稳定去重、过滤，再按首次出现的音源分组。 */
data class PlaylistBatchDownloadPlan(
    val groups: List<List<SongInfo>>,
    val localSkipped: Int,
    val unavailableSkipped: Int,
) {
    val validCount: Int get() = groups.sumOf { it.size }
}

fun planPlaylistBatchDownload(
    songs: List<SongInfo>,
    canDownload: (SongType) -> Boolean = { !it.isPlaybackTrial },
): PlaylistBatchDownloadPlan {
    val distinct = songs.distinctBy { it.type to it.id }
    val locals = distinct.count { it.type == SongType.LOCAL }
    val online = distinct.filter { it.type != SongType.LOCAL }
    val downloadable = online.filter { canDownload(it.type) && it.id.isNotBlank() && it.playable }
    val unavailable = online.size - downloadable.size
    val bySource = linkedMapOf<SongType, MutableList<SongInfo>>()
    downloadable.forEach { song -> bySource.getOrPut(song.type) { mutableListOf() }.add(song) }
    return PlaylistBatchDownloadPlan(bySource.values.map { it.toList() }, locals, unavailable)
}
