package cn.partialy.pm.ui.search

import cn.partialy.pm.model.SongType

internal enum class SearchSource(val songType: SongType) {
    KG(SongType.KG),
    WY(SongType.WY),
    KW(SongType.KW),
    KUWO_MUSIC_SERVICE(SongType.KW),
    QQ(SongType.QQ);

    val supportsPlaylistSearch: Boolean get() = this == KG || this == WY
    val showsMusicServiceKuwoLabel: Boolean get() = this == KUWO_MUSIC_SERVICE
}

internal enum class SearchPageFooterState {
    HIDDEN,
    READY,
    LOADING,
    RETRY,
}
