package cn.partialy.pm.ui.settings

/** Use real decorated item geometry instead of RecyclerView's estimated scrollbar offset at the start. */
internal object SettingsScrollPosition {
    fun fitsViewport(contentHeight: Int?, available: Int): Boolean =
        contentHeight != null && available > 0 && contentHeight in 0..available

    fun offsetAtFirstItem(paddingTop: Int, decoratedTop: Int, fitsViewport: Boolean): Int =
        if (fitsViewport) 0 else (paddingTop - decoratedTop).coerceAtLeast(0)
}
