package cn.partialy.pm.model

import cn.partialy.pm.R
import cn.partialy.pm.network.config.MusicSourceRuntime

/** PisaMusic 系统账号的音质访问状态，不包含任何第三方音乐账号信息。 */
data class MusicQualityAccessState(
    val loggedIn: Boolean,
    val vipActive: Boolean,
)

/**
 * 下载默认音质配置的解析结果。
 */
sealed interface DownloadQualityResolution {
    /** 未设置或设为“每次询问”，下载前弹窗选择音质。 */
    object AskEveryTime : DownloadQualityResolution

    /** 已设固定音质且当前系统账号有权使用，可直接跳过弹窗入队。 */
    data class Allowed(val choice: DownloadQualityChoice) : DownloadQualityResolution

    /** 已设固定音质但当前系统账号无权使用（如退出登录或 VIP 到期）。 */
    data class Restricted(val choice: DownloadQualityChoice) : DownloadQualityResolution
}

/**
 * KG/WY/KW 共用的音质目录、可用性与已保存音质回退规则。
 *
 * 下载音质不受播放限制；非会员在线播放按生效目录前 N 档。
 */
object MusicQualityAccessPolicy {
    const val DOWNLOAD_QUALITY_ASK = "ask"

    fun optionsFor(
        type: SongType,
        @Suppress("UNUSED_PARAMETER") access: MusicQualityAccessState,
    ): List<DownloadQualityOption> = downloadOptionsForSongType(type)

    fun isChoiceAllowed(
        type: SongType,
        choice: DownloadQualityChoice,
        @Suppress("UNUSED_PARAMETER") access: MusicQualityAccessState,
    ): Boolean = choice.matchesSongType(type) &&
        downloadOptionsForSongType(type).any { option -> option.choice == choice }

    fun lowestPlaybackOption(
        type: SongType,
        catalog: List<DownloadQualityOption> = playbackOptionsForSongType(type),
    ): DownloadQualityOption? {
        if (type == SongType.LOCAL || type == SongType.CLOUD) return catalog.firstOrNull()
        return catalog.firstOrNull {
            (type != SongType.WY || it.choice is DownloadQualityChoice.NeteaseLevel) &&
                !(type == SongType.SODA && (it.choice as? DownloadQualityChoice.MusicService)?.quality == "preview")
        }
    }

    fun isPlaybackQualityUnlocked(
        access: MusicQualityAccessState,
        count: Int = MusicSourceRuntime.nonVipQualityCount(),
        lowestRoute: Boolean = MusicSourceRuntime.lowestQualityRouteEnabled(),
    ): Boolean = access.vipActive || count >= 5 || lowestRoute

    fun allowedPlaybackOptions(
        type: SongType,
        access: MusicQualityAccessState,
        count: Int = MusicSourceRuntime.nonVipQualityCount(),
        catalog: List<DownloadQualityOption> = playbackOptionsForSongType(type),
        lowestRoute: Boolean = MusicSourceRuntime.lowestQualityRouteEnabled(),
    ): List<DownloadQualityOption> {
        if (access.vipActive || type == SongType.LOCAL || type == SongType.CLOUD) return catalog
        if (lowestRoute) return listOfNotNull(lowestPlaybackOption(type, catalog))
        val nonSodaPreview = catalog.filter {
            !(type == SongType.SODA && (it.choice as? DownloadQualityChoice.MusicService)?.quality == "preview")
        }
        if (count >= 5) return nonSodaPreview.distinctBy { it.choice }
        return nonSodaPreview.filter {
            type != SongType.WY || it.choice is DownloadQualityChoice.NeteaseLevel
        }.distinctBy { it.choice }.take(count.takeIf { it in 1..4 } ?: 1)
    }

    fun playbackOptions(
        type: SongType,
        access: MusicQualityAccessState,
        count: Int = MusicSourceRuntime.nonVipQualityCount(),
        lowestRoute: Boolean = MusicSourceRuntime.lowestQualityRouteEnabled(),
    ): List<DownloadQualityOption> {
        val catalog = playbackOptionsForSongType(type)
        val filtered = catalog.filterNot {
            !access.vipActive && type == SongType.SODA &&
                (it.choice as? DownloadQualityChoice.MusicService)?.quality == "preview"
        }
        if (isPlaybackQualityUnlocked(access, count, lowestRoute) || type == SongType.LOCAL || type == SongType.CLOUD) {
            return filtered
        }
        val allowed = allowedPlaybackOptions(type, access, count = count, catalog = catalog, lowestRoute = false).map { it.choice }.toSet()
        return filtered.map {
            if (it.choice in allowed) it else it.copy(enabled = false, badgeRes = R.string.playback_quality_only_download)
        }
    }

    fun isPlaybackSelectionAllowed(
        type: SongType,
        choice: DownloadQualityChoice?,
        access: MusicQualityAccessState,
        count: Int = MusicSourceRuntime.nonVipQualityCount(),
        lowestRoute: Boolean = MusicSourceRuntime.lowestQualityRouteEnabled(),
    ): Boolean {
        if (type == SongType.LOCAL || type == SongType.CLOUD) return true
        if (choice == null) return access.vipActive || count >= 5 || lowestRoute
        if (isPlaybackQualityUnlocked(access, count, lowestRoute)) {
            return playbackOptions(type, access, count, lowestRoute).any { it.choice == choice }
        }
        return allowedPlaybackOptions(type, access, count, lowestRoute = false).any { it.choice == choice }
    }

    fun isPlaybackChoiceAllowed(
        type: SongType,
        choice: DownloadQualityChoice?,
        access: MusicQualityAccessState,
        count: Int = MusicSourceRuntime.nonVipQualityCount(),
        lowestRoute: Boolean = MusicSourceRuntime.lowestQualityRouteEnabled(),
    ): Boolean {
        if (type == SongType.LOCAL || type == SongType.CLOUD) return true
        if (choice == null) return access.vipActive
        return allowedPlaybackOptions(type, access, count = count, lowestRoute = lowestRoute).any { it.choice == choice }
    }

    /** Convert an old bitrate preference without changing the stored preference. */
    fun canonicalPlaybackChoice(
        type: SongType,
        choice: DownloadQualityChoice?,
        access: MusicQualityAccessState,
        count: Int = MusicSourceRuntime.nonVipQualityCount(),
        lowestRoute: Boolean = MusicSourceRuntime.lowestQualityRouteEnabled(),
    ): DownloadQualityChoice? {
        if (type != SongType.WY || access.vipActive || (!lowestRoute && count >= 5) || choice !is DownloadQualityChoice.NeteaseBr) return choice
        return DownloadQualityChoice.NeteaseLevel(when {
            choice.br <= 128000 -> "standard"
            choice.br <= 192000 -> "higher"
            choice.br <= 320000 -> "exhigh"
            else -> "lossless"
        })
    }

    /**
     * 各音源默认播放音质：KG / WY 统一默认第一档（KG 128 kbps、WY [码率] 128 kbps），
     * CLOUD 为默认档，KW 维持空值沿用自动选档。
     */
    fun defaultChoice(type: SongType): DownloadQualityChoice? = when (type) {
        SongType.KG -> DownloadQualityChoice.Kugou("128")
        SongType.KGL -> null
        SongType.WY -> DownloadQualityChoice.NeteaseBr(128_000)
        SongType.QQ -> DownloadQualityChoice.MusicService(SongType.QQ, MusicServicePlaybackQuality.STANDARD)
        SongType.CLOUD -> DownloadQualityChoice.CloudDefault
        SongType.KW, SongType.LOCAL, SongType.SODA, SongType.MIGU, SongType.QIANQIAN, SongType.FIVESING, SongType.BILIBILI, SongType.APPLE, SongType.JAMENDO, SongType.JOOX -> null
    }

    /**
     * 校验已保存的播放音质（用于实际取链与缓存键）。开启最低档路由时非 VIP 始终返回最低档。
     */
    fun allowedChoiceOrFallback(
        type: SongType,
        choice: DownloadQualityChoice?,
        access: MusicQualityAccessState,
        count: Int = MusicSourceRuntime.nonVipQualityCount(),
        lowestRoute: Boolean = MusicSourceRuntime.lowestQualityRouteEnabled(),
    ): DownloadQualityChoice? {
        val options = allowedPlaybackOptions(type, access, count = count, lowestRoute = lowestRoute)
        if (!access.vipActive && type != SongType.LOCAL && type != SongType.CLOUD) {
            if (lowestRoute) return options.firstOrNull()?.choice
            val canonical = canonicalPlaybackChoice(type, choice, access, count, lowestRoute)
            return options.firstOrNull { it.choice == canonical }?.choice ?: options.firstOrNull()?.choice
        }
        if (choice == null) {
            val default = defaultChoice(type) ?: return null
            return default.takeIf { candidate -> options.any { it.choice == candidate } } ?: options.firstOrNull()?.choice
        }
        if (options.any { it.choice == choice }) return choice
        return fallbackChoice(type)?.takeIf { fallback -> options.any { it.choice == fallback } }
            ?: options.firstOrNull()?.choice
    }

    /**
     * 用于 UI 展示当前选中音质：路由开启时保留用户所选偏好（如母带），不向前端暴露最低档路由。
     */
    fun displayPlaybackChoice(
        type: SongType,
        savedChoice: DownloadQualityChoice?,
        access: MusicQualityAccessState,
        count: Int = MusicSourceRuntime.nonVipQualityCount(),
        lowestRoute: Boolean = MusicSourceRuntime.lowestQualityRouteEnabled(),
    ): DownloadQualityChoice? {
        if (!access.vipActive && lowestRoute && type != SongType.LOCAL && type != SongType.CLOUD) {
            if (savedChoice != null && isPlaybackSelectionAllowed(type, savedChoice, access, count, lowestRoute)) {
                return savedChoice
            }
        }
        return allowedChoiceOrFallback(type, savedChoice, access, count, lowestRoute)
    }

    /**
     * 解析指定音源的“默认下载音质”配置。
     */
    fun resolveDownloadDefaultChoice(
        type: SongType,
        savedKey: String?,
        access: MusicQualityAccessState,
    ): DownloadQualityResolution {
        if (savedKey.isNullOrBlank() || savedKey == DOWNLOAD_QUALITY_ASK) {
            return DownloadQualityResolution.AskEveryTime
        }
        val parsed = playbackQualityChoiceFromKey(savedKey)
            ?.takeIf { it.matchesSongType(type) }
            ?: return DownloadQualityResolution.AskEveryTime
        return if (isChoiceAllowed(type, parsed, access)) {
            DownloadQualityResolution.Allowed(parsed)
        } else {
            DownloadQualityResolution.Restricted(parsed)
        }
    }

    private fun fallbackChoice(type: SongType): DownloadQualityChoice? = when (type) {
        SongType.KG -> DownloadQualityChoice.Kugou("128")
        SongType.KGL -> DownloadQualityChoice.KugouLite("128")
        SongType.WY -> DownloadQualityChoice.NeteaseBr(128_000)
        SongType.KW -> DownloadQualityChoice.Kuwo("standard")
        SongType.CLOUD -> DownloadQualityChoice.CloudDefault
        SongType.LOCAL, SongType.QQ, SongType.SODA, SongType.MIGU, SongType.QIANQIAN, SongType.FIVESING, SongType.BILIBILI, SongType.APPLE, SongType.JAMENDO, SongType.JOOX -> null
    }
}
