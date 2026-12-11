package cn.partialy.pm.player.history

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.kglPlaybackFields
import cn.partialy.pm.model.miguPlaybackFields
import cn.partialy.pm.network.qq.qqPlaybackFields
import cn.partialy.pm.network.personalcloud.personalCloudPlaybackFields
import cn.partialy.pm.player.PersistedSong
import cn.partialy.pm.player.toPersistedSong

internal fun SongInfo.toHistorySong(): PersistedSong = toPersistedSong().copy(
    coverUrl = safeQueueCover(coverUrl).orEmpty(),
    musicServiceExtra = when (type) {
        SongType.KGL -> musicServiceExtra?.kglPlaybackFields()
        SongType.QQ -> musicServiceExtra?.qqPlaybackFields()
        SongType.MIGU -> musicServiceExtra?.miguPlaybackFields()
        SongType.KG, SongType.WY -> musicServiceExtra?.personalCloudPlaybackFields()
        SongType.FIVESING -> musicServiceExtra?.filterKeys { it in setOf("songid", "songtype") }
        SongType.BILIBILI -> musicServiceExtra?.filterKeys { it in setOf("bvid", "cid") }
        else -> null
    },
)

// Keep public cover paths only; query parameters may carry signed credentials.
internal fun safeQueueCover(value: String?): String? = value?.trim()
    ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    ?.substringBefore('?')?.substringBefore('#')?.take(2048)
