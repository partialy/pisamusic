package cn.partialy.pm.player.source

import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.DownloadQualityOption
import cn.partialy.pm.model.MusicQualityAccessPolicy
import cn.partialy.pm.model.MusicQualityAccessState
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.playbackOptionsForSongType
import cn.partialy.pm.network.config.MusicSourceRuntime

object PlaybackSourceQualitySelector {
    fun selectLowestAllowedQuality(
        type: SongType,
        access: MusicQualityAccessState,
        catalog: List<DownloadQualityOption> = playbackOptionsForSongType(type),
        nonVipCount: Int = MusicSourceRuntime.nonVipQualityCount(),
        lowestRoute: Boolean = MusicSourceRuntime.lowestQualityRouteEnabled(),
    ): DownloadQualityChoice? {
        val lowest = MusicQualityAccessPolicy.lowestPlaybackOption(type, catalog)?.choice ?: return null
        val allowed = MusicQualityAccessPolicy.allowedPlaybackOptions(
            type = type,
            access = access,
            count = nonVipCount,
            catalog = catalog,
            lowestRoute = lowestRoute,
        )
        return lowest.takeIf { candidate -> allowed.any { it.choice == candidate } }
            ?: allowed.firstOrNull()?.choice
    }
}
