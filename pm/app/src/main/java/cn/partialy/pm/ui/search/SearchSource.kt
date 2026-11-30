package cn.partialy.pm.ui.search

import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.musicservice.MusicServiceSource

internal enum class SearchSource(val songType: SongType, val musicServiceSource: MusicServiceSource? = null) {
    KG(SongType.KG),
    WY(SongType.WY),
    KW(SongType.KW),
    KUWO_MUSIC_SERVICE(SongType.KW, MusicServiceSource.KUWO),
    QQ(SongType.QQ, MusicServiceSource.QQ),
    SODA(SongType.SODA, MusicServiceSource.SODA),
    MIGU(SongType.MIGU, MusicServiceSource.MIGU),
    QIANQIAN(SongType.QIANQIAN, MusicServiceSource.QIANQIAN),
    FIVESING(SongType.FIVESING, MusicServiceSource.FIVESING),
    BILIBILI(SongType.BILIBILI, MusicServiceSource.BILIBILI),
    APPLE(SongType.APPLE, MusicServiceSource.APPLE),
    JAMENDO(SongType.JAMENDO, MusicServiceSource.JAMENDO),
    JOOX(SongType.JOOX, MusicServiceSource.JOOX);

    val supportsPlaylistSearch: Boolean get() = if (this == KG || this == WY) MusicSourceRuntime.can(songType, MusicCapability.PLAYLIST)
        else musicServiceSource != null && MusicSourceRuntime.can(songType, MusicCapability.PLAYLIST_SEARCH) && MusicSourceRuntime.can(songType, MusicCapability.PLAYLIST_TRACKS)
    val showsMusicServiceKuwoLabel: Boolean get() = this == KUWO_MUSIC_SERVICE
}

internal enum class SearchPageFooterState {
    HIDDEN,
    READY,
    LOADING,
    RETRY,
}
