package cn.partialy.pm.network.config

import cn.partialy.pm.model.BootstrapMusicQuality
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.player.source.PlaybackSourcePolicySnapshot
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

    private val coreSongCapabilities = setOf(
        MusicCapability.SEARCH, MusicCapability.PLAY, MusicCapability.QUALITY, MusicCapability.DOWNLOAD,
        MusicCapability.LYRICS, MusicCapability.FAVORITE, MusicCapability.PLAYLIST, MusicCapability.SHARE,
    )
    private val kgWyCapabilities = coreSongCapabilities + setOf(MusicCapability.PLAYLIST_CATEGORIES, MusicCapability.PLAYLIST_CATEGORY)
    private val kglFileHash = Regex("[0-9a-fA-F]{32}")
    private val kwCapabilities = setOf(
        MusicCapability.SEARCH, MusicCapability.PLAY, MusicCapability.QUALITY, MusicCapability.DOWNLOAD,
        MusicCapability.LYRICS, MusicCapability.FAVORITE, MusicCapability.PLAYLIST, MusicCapability.SHARE,
        MusicCapability.PLAYLIST_SEARCH, MusicCapability.PLAYLIST_TRACKS, MusicCapability.PLAYLIST_PARSE,
        MusicCapability.PLAYLIST_RECOMMENDED,
    )
    private val qqCapabilities = setOf(
        MusicCapability.SEARCH, MusicCapability.PLAY, MusicCapability.QUALITY, MusicCapability.DOWNLOAD,
        MusicCapability.LYRICS, MusicCapability.FAVORITE, MusicCapability.PLAYLIST, MusicCapability.SHARE,
        MusicCapability.PLAYLIST_SEARCH, MusicCapability.PLAYLIST_TRACKS, MusicCapability.PLAYLIST_PARSE,
        MusicCapability.PLAYLIST_RECOMMENDED, MusicCapability.PLAYLIST_CATEGORIES, MusicCapability.PLAYLIST_CATEGORY,
        MusicCapability.ACCOUNT_LOGIN,
    )
    private val sodaMiguBilibiliCapabilities = setOf(
        MusicCapability.SEARCH, MusicCapability.PLAY, MusicCapability.QUALITY, MusicCapability.DOWNLOAD,
        MusicCapability.LYRICS, MusicCapability.FAVORITE, MusicCapability.PLAYLIST, MusicCapability.SHARE,
        MusicCapability.PLAYLIST_SEARCH, MusicCapability.PLAYLIST_TRACKS, MusicCapability.PLAYLIST_PARSE,
    )
    private val bilibiliCapabilities = sodaMiguBilibiliCapabilities - MusicCapability.LYRICS
    private val qianqianJamendoCapabilities = setOf(
        MusicCapability.SEARCH, MusicCapability.PLAY, MusicCapability.QUALITY, MusicCapability.DOWNLOAD,
        MusicCapability.FAVORITE, MusicCapability.PLAYLIST, MusicCapability.SHARE,
        MusicCapability.PLAYLIST_TRACKS, MusicCapability.PLAYLIST_PARSE,
    )
    private val fivesingCapabilities = setOf(
        MusicCapability.SEARCH, MusicCapability.PLAY, MusicCapability.QUALITY, MusicCapability.DOWNLOAD,
        MusicCapability.LYRICS, MusicCapability.FAVORITE, MusicCapability.PLAYLIST, MusicCapability.PLAYLIST_PARSE,
    )
    private val appleCapabilities = setOf(
        MusicCapability.SEARCH, MusicCapability.PLAY, MusicCapability.QUALITY,
        MusicCapability.FAVORITE, MusicCapability.PLAYLIST, MusicCapability.SHARE,
        MusicCapability.PLAYLIST_SEARCH, MusicCapability.PLAYLIST_TRACKS, MusicCapability.PLAYLIST_PARSE,
    )
    private val jooxCapabilities = setOf(
        MusicCapability.SEARCH, MusicCapability.PLAY, MusicCapability.QUALITY, MusicCapability.DOWNLOAD,
        MusicCapability.LYRICS, MusicCapability.FAVORITE, MusicCapability.PLAYLIST,
    )
    private val kwRequiresServiceBaseUrl = setOf(
        MusicCapability.PLAY, MusicCapability.QUALITY, MusicCapability.DOWNLOAD, MusicCapability.LYRICS,
        MusicCapability.PLAYLIST_SEARCH, MusicCapability.PLAYLIST_TRACKS, MusicCapability.PLAYLIST_PARSE,
        MusicCapability.PLAYLIST_RECOMMENDED,
    )

    internal fun builtInCapabilities(type: SongType): Set<MusicCapability> = when (type) {
        SongType.LOCAL -> setOf(MusicCapability.PLAY, MusicCapability.FAVORITE, MusicCapability.PLAYLIST)
        SongType.CLOUD -> setOf(MusicCapability.PLAY, MusicCapability.DOWNLOAD, MusicCapability.FAVORITE, MusicCapability.PLAYLIST, MusicCapability.LYRICS)
        SongType.KG, SongType.WY -> kgWyCapabilities
        SongType.KGL -> coreSongCapabilities
        SongType.KW -> kwCapabilities
        SongType.QQ -> qqCapabilities
        SongType.SODA, SongType.MIGU -> sodaMiguBilibiliCapabilities
        SongType.BILIBILI -> bilibiliCapabilities
        SongType.QIANQIAN, SongType.JAMENDO -> qianqianJamendoCapabilities
        SongType.FIVESING -> fivesingCapabilities
        SongType.APPLE -> appleCapabilities
        SongType.JOOX -> jooxCapabilities
    }

    internal fun bind(provider: () -> ConfigManager.RuntimeBootstrapState, localMode: () -> Boolean) {
        stateProvider = provider
        localProvider = localMode
    }

    fun isLocalMode(): Boolean = localProvider?.invoke() == true

    const val PERMISSION_DENIED_MESSAGE = "该功能暂未开放"

    fun isPlayEnabled(): Boolean = stateProvider?.invoke()?.userPermissions?.isPlayEnabled() != false

    fun isModuleEnabled(
        key: String,
        state: ConfigManager.RuntimeBootstrapState? = stateProvider?.invoke(),
    ): Boolean = state?.userPermissions?.isModuleEnabled(key) != false

    fun guardModule(activity: android.app.Activity, key: String): Boolean {
        if (isModuleEnabled(key)) return true
        cn.partialy.pm.ui.message.PmMessage.warning(activity, PERMISSION_DENIED_MESSAGE)
        return false
    }

    fun can(type: SongType, capability: MusicCapability): Boolean =
        can(type, capability, stateProvider?.invoke(), localProvider?.invoke() == true)

    internal fun can(
        type: SongType,
        capability: MusicCapability,
        state: ConfigManager.RuntimeBootstrapState?,
        localMode: Boolean = false,
    ): Boolean {
        if (type == SongType.LOCAL) return capability in builtInCapabilities(SongType.LOCAL)
        if (localMode && capability !in setOf(MusicCapability.FAVORITE, MusicCapability.PLAYLIST)) return false
        if (capability == MusicCapability.PLAY && state?.userPermissions?.isPlayEnabled() == false) return false
        if (capability == MusicCapability.DOWNLOAD && state?.userPermissions?.downloadEnabled == false) return false
        if (type == SongType.CLOUD) {
            if (capability != MusicCapability.DOWNLOAD) return true
            val source = state?.musicSources?.sources?.get("cloud") ?: return true
            return source.capabilities.orEmpty().contains(MusicCapability.DOWNLOAD.key)
        }
        if (capability !in builtInCapabilities(type)) return false
        val box = state?.musicSources
        val id = type.toCanonicalSource()
        if (type == SongType.KGL) {
            val source = box?.sources?.get(id) ?: return false
            if (!source.enabled) return false
            if (capability in setOf(MusicCapability.PLAY, MusicCapability.DOWNLOAD) && kgLiteServiceBaseUrl(state) == null) {
                return false
            }
            return source.capabilities.orEmpty().contains(capability.key)
        }
        if (type == SongType.KW && capability in kwRequiresServiceBaseUrl &&
            serviceBaseUrl(box?.sources?.get(id)?.serviceBaseUrl) == null &&
            serviceBaseUrl(state?.endpoints?.msBaseUrl) == null
        ) return false
        if (box != null) {
            val source = box.sources?.get(id) ?: return false
            if (!source.enabled) return false
            return if (capability == MusicCapability.DOWNLOAD) {
                source.capabilities.orEmpty().contains(MusicCapability.DOWNLOAD.key)
            } else {
                true
            }
        }
        return when (type) {
            SongType.KW -> capability != MusicCapability.LYRICS &&
                !(capability.key.startsWith("playlist") && capability != MusicCapability.PLAYLIST)
            SongType.KGL, SongType.QIANQIAN, SongType.FIVESING, SongType.BILIBILI, SongType.APPLE, SongType.JAMENDO, SongType.JOOX -> false
            SongType.QQ, SongType.SODA, SongType.MIGU -> id in state?.musicServiceSources.orEmpty() && (
                capability == MusicCapability.SEARCH || capability == MusicCapability.PLAY ||
                    (capability == MusicCapability.QUALITY && type != SongType.QQ)
                )
            else -> true
        }
    }

    /** 歌曲分享沿用已支持音源，酷狗概念版通过服务端能力开关启用。 */
    fun canShareSong(type: SongType, id: String): Boolean =
        canShareSong(type, id, stateProvider?.invoke(), localProvider?.invoke() == true)

    internal fun canShareSong(type: SongType, id: String, state: ConfigManager.RuntimeBootstrapState?, localMode: Boolean = false): Boolean {
        if (type == SongType.LOCAL || id.isBlank() || localMode) return false
        if (type == SongType.KGL) return kglFileHash.matches(id) && can(type, MusicCapability.SHARE, state, localMode)
        if (type == SongType.CLOUD) return true
        val matrix = state?.musicSources
        if (matrix != null) return matrix.sources?.get(type.toCanonicalSource())?.enabled == true
        return can(type, MusicCapability.PLAY, state, localMode)
    }

    /** 仅读取 bootstrap.musicSources.sources["kg-lite"].serviceBaseUrl，严禁回退 msBaseUrl 或 kgBaseUrl。 */
    internal fun kgLiteServiceBaseUrl(state: ConfigManager.RuntimeBootstrapState? = stateProvider?.invoke()): String? =
        serviceBaseUrl(state?.musicSources?.sources?.get(SongType.KGL.toCanonicalSource())?.serviceBaseUrl)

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

    fun downloadProtocolVersion(): Int = stateProvider?.invoke()?.downloadProtocolVersion ?: 2

    fun playbackSourceFallback(): PlaybackSourcePolicySnapshot =
        stateProvider?.invoke()?.playbackSourceFallback ?: PlaybackSourcePolicySnapshot.DISABLED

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
