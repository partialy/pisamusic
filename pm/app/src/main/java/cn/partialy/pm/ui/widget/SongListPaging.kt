package cn.partialy.pm.ui.widget

internal object SongListPaging {
    const val PAGE_SIZE = 30
    private const val PREFETCH_ROWS = 10

    fun shouldLoadMore(lastVisible: Int, displayed: Int): Boolean =
        lastVisible >= 0 && displayed > 0 && displayed - 1 - lastVisible <= PREFETCH_ROWS
}
