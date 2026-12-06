package cn.partialy.pm.ui.local

import cn.partialy.pm.utils.LocalSongScanCandidate

enum class LocalScanResultFilter {
    ALL,
    IMPORTABLE,
    EXISTING,
}

data class LocalScanResultSummary(
    val totalCount: Int,
    val importableCount: Int,
    val existingCount: Int,
    val selectedCount: Int,
    val filteredShortCount: Int,
)

object LocalMusicScanRules {

    fun filterCandidates(
        candidates: List<LocalSongScanCandidate>,
        query: String,
        filter: LocalScanResultFilter,
    ): List<LocalSongScanCandidate> {
        val keyword = query.trim()
        return candidates.filter { candidate ->
            if (candidate.filteredOut) return@filter false
            val matchesFilter = when (filter) {
                LocalScanResultFilter.ALL -> true
                LocalScanResultFilter.IMPORTABLE -> !candidate.isExisting
                LocalScanResultFilter.EXISTING -> candidate.isExisting
            }
            if (!matchesFilter) return@filter false
            keyword.isEmpty() ||
                candidate.title.contains(keyword, ignoreCase = true) ||
                candidate.artist.contains(keyword, ignoreCase = true) ||
                candidate.displayName.contains(keyword, ignoreCase = true) ||
                candidate.folder?.name?.contains(keyword, ignoreCase = true) == true
        }
    }

    fun summarizeResults(
        candidates: List<LocalSongScanCandidate>,
        selectedKeys: Set<String>,
    ): LocalScanResultSummary {
        var total = 0
        var importable = 0
        var existing = 0
        var selected = 0
        var filteredShort = 0
        for (candidate in candidates) {
            if (candidate.filteredOut) {
                filteredShort++
                continue
            }
            total++
            if (candidate.isExisting) {
                existing++
            } else {
                importable++
                if (candidate.scanKey in selectedKeys) {
                    selected++
                }
            }
        }
        return LocalScanResultSummary(
            totalCount = total,
            importableCount = importable,
            existingCount = existing,
            selectedCount = selected,
            filteredShortCount = filteredShort,
        )
    }
}
