package cn.partialy.pm.network.config

import cn.partialy.pm.model.BootstrapMusicQuality
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class MusicCapability(val key: String) {
    SEARCH("search"), PLAY("play"), QUALITY("quality"), DOWNLOAD("download"),
    LYRICS("lyrics"), FAVORITE("favorite"), PLAYLIST("playlist"), SHARE("share"),
    PLAYLIST_SEARCH("playlistSearch"), PLAYLIST_TRACKS("playlistTracks"), PLAYLIST_PARSE("playlistParse"),
    PLAYLIST_RECOMMENDED("playlistRecommended"), PLAYLIST_CATEGORIES("playlistCategories"), PLAYLIST_CATEGORY("playlistCategory"),
    ACCOUNT_LOGIN("accountLogin"),
}

/** 列表和菜单与网络入口读取同一份 Bootstrap 快照。 */
object MusicSourceRuntime {
    @Volatile private var stateProvider: (() -> ConfigManager.RuntimeBootstrapState)? = null
    @Volatile private var localProvider: (() -> Boolean)? = null

    internal fun bind(provider: () -> ConfigManager.RuntimeBootstrapState, localMode: () -> Boolean) {
        stateProvider = provider
        localProvider = localMode
    }

    fun can(type: SongType, capability: MusicCapability): Boolean =
        can(type, capability, stateProvider?.invoke(), localProvider?.invoke() == true)

    internal fun can(
        type: SongType,
        capability: MusicCapability,
        state: ConfigManager.RuntimeBootstrapState?,
        localMode: Boolean = false,
    ): Boolean {
        if (capability == MusicCapability.ACCOUNT_LOGIN) {
            if (localMode || type != SongType.QQ) return false
            val source = state?.musicSources?.sources?.get("qq") ?: return false
            return source.enabled && source.capabilities.orEmpty().contains(capability.key)
        }
        if (capability.key.startsWith("playlist") && capability != MusicCapability.PLAYLIST) {
            if (capability == MusicCapability.PLAYLIST_CATEGORIES || capability == MusicCapability.PLAYLIST_CATEGORY) {
                if (localMode || type !in setOf(SongType.KG, SongType.WY, SongType.QQ)) return false
                if (state?.musicSources == null && type in setOf(SongType.KG, SongType.WY)) return true
            } else if (localMode || type in setOf(SongType.LOCAL, SongType.CLOUD, SongType.KG, SongType.WY)) return false
            val source = state?.musicSources?.sources?.get(type.toCanonicalSource()) ?: return false
            return source.enabled && source.capabilities.orEmpty().contains(capability.key)
        }
        if (type == SongType.LOCAL) return capability in setOf(MusicCapability.PLAY, MusicCapability.FAVORITE, MusicCapability.PLAYLIST)
        if (capability == MusicCapability.DOWNLOAD && state?.userPermissions?.downloadEnabled == false) return false
        if (type == SongType.CLOUD) {
            if (capability != MusicCapability.PLAY && capability != MusicCapability.DOWNLOAD) return true
            val source = state?.musicSources?.sources?.get("cloud") ?: return true
            return source.capabilities.orEmpty().contains(capability.key)
        }
        if (localMode && capability !in setOf(MusicCapability.FAVORITE, MusicCapability.PLAYLIST)) return false
        val box = state?.musicSources
        val id = type.toCanonicalSource()
        if (type == SongType.KW && capability in setOf(MusicCapability.PLAY, MusicCapability.QUALITY, MusicCapability.DOWNLOAD) &&
            serviceBaseUrl(box?.sources?.get(id)?.serviceBaseUrl) == null &&
            serviceBaseUrl(state?.endpoints?.msBaseUrl) == null
        ) return false
        if (box != null) {
            val source = box.sources?.get(id) ?: return false
            return source.enabled && source.capabilities.orEmpty().contains(capability.key)
        }
        return when (type) {
            SongType.KW -> capability != MusicCapability.LYRICS
            SongType.QIANQIAN, SongType.FIVESING, SongType.BILIBILI, SongType.APPLE, SongType.JAMENDO, SongType.JOOX -> false
            SongType.QQ, SongType.SODA, SongType.MIGU -> id in state?.musicServiceSources.orEmpty() && (
                capability == MusicCapability.SEARCH || capability == MusicCapability.PLAY ||
                    (capability == MusicCapability.QUALITY && type != SongType.QQ)
                )
            else -> true
        }
    }

    /** Song sharing is implemented locally; the old SHARE flag still belongs to playlist sharing. */
    fun canShareSong(type: SongType, id: String): Boolean =
        canShareSong(type, id, stateProvider?.invoke(), localProvider?.invoke() == true)

    internal fun canShareSong(type: SongType, id: String, state: ConfigManager.RuntimeBootstrapState?, localMode: Boolean = false): Boolean {
        if (type == SongType.LOCAL || id.isBlank() || localMode) return false
        if (type == SongType.CLOUD) return true
        val matrix = state?.musicSources
        if (matrix != null) return matrix.sources?.get(type.toCanonicalSource())?.enabled == true
        return can(type, MusicCapability.PLAY, state, localMode)
    }

    fun trialLabel(type: SongType, defaultLabel: String): String? =
        trialLabel(type, defaultLabel, stateProvider?.invoke())

    internal fun trialLabel(type: SongType, defaultLabel: String, state: ConfigManager.RuntimeBootstrapState?): String? {
        val matrix = state?.musicSources
        val source = matrix?.sources?.get(type.toCanonicalSource())
        val enabled = source?.trial ?: (type.isPlaybackTrial && matrix == null)
        return if (enabled) source?.trialLabel?.trim()?.takeIf { it.isNotEmpty() } ?: defaultLabel else null
    }

    fun nonVipQualityCount(): Int = stateProvider?.invoke()?.nonVipQualityCount ?: 1

    fun lowestQualityRouteEnabled(): Boolean = stateProvider?.invoke()?.lowestQualityRouteEnabled ?: false

    fun wyRealIp(): String = stateProvider?.invoke()?.wyRealIp
        ?: cn.partialy.pm.network.cookie.WyCookieRepository.WY_LOGIN_REAL_IP

    internal fun qualityTiers(type: SongType): List<BootstrapMusicQuality>? =
        stateProvider?.invoke()?.musicSources?.qualities?.get(type.toCanonicalSource())

    internal fun qualityTier(key: String): BootstrapMusicQuality? {
        val source = when (val prefix = key.substringBefore(':')) {
            "wy-br", "wy-level" -> "wy"
            else -> prefix
        }
        return stateProvider?.invoke()?.musicSources?.qualities?.get(source)?.firstOrNull { it.key == key }
    }

    internal fun serviceBaseUrl(raw: String?): String? {
        val url = raw?.trim()?.toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.query != null || url.fragment != null || url.host.endsWith(".invalid")
        ) return null
        return url.newBuilder().encodedPath(url.encodedPath.trimEnd('/') + "/").build().toString()
    }
}
