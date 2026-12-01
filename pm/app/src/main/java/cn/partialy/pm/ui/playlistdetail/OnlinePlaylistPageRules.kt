package cn.partialy.pm.ui.playlistdetail

internal enum class OnlinePlaylistPageOutcome { CONTINUE, COMPLETE, FAILED }

/** Declared totals are advisory; only actual pages determine completion. */
@Suppress("UNUSED_PARAMETER")
internal fun onlinePlaylistPageOutcome(
    total: Int,
    nextOffset: Int,
    rawSize: Int,
    pageSize: Int,
    totalIsAuthoritative: Boolean = false,
    repeatedPage: Boolean = false,
): OnlinePlaylistPageOutcome = when {
    repeatedPage || pageSize <= 0 || rawSize < 0 || rawSize > pageSize || nextOffset < rawSize -> OnlinePlaylistPageOutcome.FAILED
    rawSize < pageSize -> OnlinePlaylistPageOutcome.COMPLETE
    else -> OnlinePlaylistPageOutcome.CONTINUE
}
