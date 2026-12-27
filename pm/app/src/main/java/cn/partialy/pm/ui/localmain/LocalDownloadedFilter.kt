package cn.partialy.pm.ui.localmain

import cn.partialy.pm.download.task.DownloadTask

internal enum class LocalDownloadedSortMode {
    DEFAULT,
    TITLE_ASC,
    TITLE_DESC,
    ARTIST_ASC,
    ARTIST_DESC,
}

/**
 * 纯本地模式「已下载」列表筛选与排序（纯 Kotlin 逻辑，便于单测）。
 */
internal object LocalDownloadedFilter {

    fun filterAndSort(
        tasks: List<DownloadTask>,
        query: String,
        sort: LocalDownloadedSortMode,
    ): List<DownloadTask> {
        val trimmed = query.trim()
        val filtered = if (trimmed.isEmpty()) {
            tasks
        } else {
            tasks.filter { task ->
                task.title.contains(trimmed, ignoreCase = true) ||
                    task.artist.contains(trimmed, ignoreCase = true) ||
                    task.fileName?.contains(trimmed, ignoreCase = true) == true
            }
        }
        return when (sort) {
            LocalDownloadedSortMode.DEFAULT -> filtered
            LocalDownloadedSortMode.TITLE_ASC -> filtered.sortedWith(
                compareBy(String.CASE_INSENSITIVE_ORDER) { it.title.ifBlank { it.fileName.orEmpty() } },
            )
            LocalDownloadedSortMode.TITLE_DESC -> filtered.sortedWith(
                compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.title.ifBlank { it.fileName.orEmpty() } },
            )
            LocalDownloadedSortMode.ARTIST_ASC -> filtered.sortedWith(
                compareBy(String.CASE_INSENSITIVE_ORDER) { it.artist },
            )
            LocalDownloadedSortMode.ARTIST_DESC -> filtered.sortedWith(
                compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.artist },
            )
        }
    }
}
