package cn.partialy.pm.download

import cn.partialy.pm.model.*
import cn.partialy.pm.network.config.MusicSourceRuntime

/** 只降级或切换同档接口，不使用播放器自动选档（自动选档可能升级）。 */
fun downloadQualityCandidates(
    type: SongType,
    requested: DownloadQualityChoice,
    access: MusicQualityAccessState,
): List<DownloadQualityChoice> {
    if (!MusicQualityAccessPolicy.isChoiceAllowed(type, requested, access)) return emptyList()
    val rank = downloadQualityRank(requested)
    val fallback = downloadOptionsForSongType(type).map { it.choice }
        .filter { downloadQualityRank(it) in 0..rank }
        .sortedByDescending(::downloadQualityRank)
    return (listOf(requested) + fallback).distinct()
        .filter { MusicQualityAccessPolicy.isChoiceAllowed(type, it, access) }
}

internal fun downloadQualityRank(choice: DownloadQualityChoice): Int {
    val rank = MusicSourceRuntime.qualityTier(choice.toPlaybackQualityKey())?.rank
    return rank ?: legacyQualityRank(choice)
}

private fun legacyQualityRank(choice: DownloadQualityChoice): Int = when (choice) {
    is DownloadQualityChoice.MusicService ->
        MusicServicePlaybackQuality.rank(choice.type, choice.quality)
    is DownloadQualityChoice.Kugou -> listOf(
        "128", "320", "flac", "high", "viper_atmos", "viper_clear",
        "viper_tape", "viper_hifi", "dolby", "multichannel", "acappella", "super",
    ).indexOf(choice.quality)
    is DownloadQualityChoice.KugouLite -> listOf(
        "128", "320", "flac", "high", "viper_atmos", "viper_clear",
        "viper_tape", "viper_hifi", "dolby", "multichannel", "acappella", "super",
    ).indexOf(choice.quality)
    is DownloadQualityChoice.NeteaseBr -> when {
        choice.br <= 128_000 -> 0
        choice.br <= 320_000 -> 2
        else -> 3
    }
    is DownloadQualityChoice.NeteaseLevel -> listOf("standard", "higher", "exhigh", "lossless", "hires", "jyeffect", "sky", "dolby", "jymaster", "vivid").indexOf(choice.level)
    is DownloadQualityChoice.Kuwo -> listOf("standard", "exhigh", "lossless").indexOf(choice.quality)
    DownloadQualityChoice.CloudDefault -> 0
}

/** br 只能可靠区分有损档位；FLAC 码率不能推断位深/采样率，更不能把 hires 记为 lossless。 */
internal fun reportedWyDownloadChoice(
    requested: DownloadQualityChoice,
    bitrate: Int,
    level: String?,
): DownloadQualityChoice {
    val requestedRank = downloadQualityRank(requested)
    // 后台补录的等级可能没有可比较的排序，按原请求保留该档。
    if (requestedRank < 0) {
        if (requested is DownloadQualityChoice.NeteaseLevel && !level.isNullOrBlank() &&
            !level.equals(requested.level, ignoreCase = true)
        ) throw DownloadResolutionException(DownloadFailureKind.UNAVAILABLE)
        return requested
    }
    val reportedLevel = level?.lowercase()?.let { DownloadQualityChoice.NeteaseLevel(it) }
        ?.takeIf { downloadQualityRank(it) >= 0 }
    if (reportedLevel != null) {
        if (downloadQualityRank(reportedLevel) > requestedRank) {
            throw DownloadResolutionException(DownloadFailureKind.UNAVAILABLE)
        }
        return if (downloadQualityRank(reportedLevel) == requestedRank) requested else reportedLevel
    }
    if (bitrate <= 0) return requested
    val rank = when { bitrate <= 128_000 -> 0; bitrate <= 192_000 -> 1; bitrate <= 320_000 -> 2; else -> 3 }
    if (rank > requestedRank) throw DownloadResolutionException(DownloadFailureKind.UNAVAILABLE)
    // 高档没有 level 时保留所请求的档位；不根据可变 FLAC 码率虚构降档。
    if (rank >= 3 || rank == requestedRank) return requested
    return if (requested is DownloadQualityChoice.NeteaseBr && rank != 1) {
        DownloadQualityChoice.NeteaseBr(if (rank == 0) 128_000 else 320_000)
    } else DownloadQualityChoice.NeteaseLevel(listOf("standard", "higher", "exhigh")[rank])
}

/** 酷我取链仅允许同档或已知更低档，补录档位未定义排序时只允许按原取值返回。 */
internal fun reportedKwDownloadChoice(
    requested: DownloadQualityChoice.Kuwo,
    reportedQuality: String?,
): DownloadQualityChoice.Kuwo {
    val normalized = reportedQuality?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return requested
    val requestedRank = downloadQualityRank(requested)
    if (requestedRank < 0) {
        if (!normalized.equals(requested.quality, ignoreCase = true)) {
            throw DownloadResolutionException(DownloadFailureKind.UNAVAILABLE)
        }
        return requested
    }
    val reported = DownloadQualityChoice.Kuwo(normalized)
    val reportedRank = downloadQualityRank(reported)
    if (reportedRank > requestedRank) {
        throw DownloadResolutionException(DownloadFailureKind.UNAVAILABLE)
    }
    return if (reportedRank in 0..requestedRank) reported else requested
}
