package cn.partialy.pm.ui.search

internal typealias SearchSource = cn.partialy.pm.network.search.SearchSource

internal enum class SearchPageFooterState {
    HIDDEN,
    READY,
    LOADING,
    RETRY,
}
