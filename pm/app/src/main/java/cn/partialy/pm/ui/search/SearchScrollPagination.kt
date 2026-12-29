package cn.partialy.pm.ui.search

import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

internal fun RecyclerView.addSearchScrollPagination(
    isCurrent: () -> Boolean,
    dataCount: () -> Int,
    footerState: () -> SearchPageFooterState,
    pageKey: () -> Pair<Int, Int>,
    loadMore: () -> Unit,
) {
    addOnScrollListener(object : RecyclerView.OnScrollListener() {
        private var pending = false

        override fun onScrolled(view: RecyclerView, dx: Int, dy: Int) {
            if (dy <= 0 || pending || !isCurrent() || footerState() != SearchPageFooterState.READY) return

            val layoutManager = view.layoutManager as LinearLayoutManager
            val count = dataCount()
            if (count == 0 || layoutManager.findLastVisibleItemPosition() < count - 1) return

            val scheduledPage = pageKey()
            pending = true
            view.post {
                pending = false
                if (view.isAttachedToWindow && isCurrent() && scheduledPage == pageKey() &&
                    count == dataCount() && footerState() == SearchPageFooterState.READY
                ) {
                    loadMore()
                }
            }
        }
    })
}
