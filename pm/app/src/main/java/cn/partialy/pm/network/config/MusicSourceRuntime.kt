package cn.partialy.pm.network.config

import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class MusicCapability(val key: String) {
    SEARCH("search"), PLAY("play"), QUALITY("quality"), DOWNLOAD("download"),
    LYRICS("lyrics"), FAVORITE("favorite"), PLAYLIST("playlist"), SHARE("share"),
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
        if (type == SongType.LOCAL) return capability in setOf(MusicCapability.PLAY, MusicCapability.FAVORITE, MusicCapability.PLAYLIST)
        if (type == SongType.CLOUD) return true
        if (localMode && capability !in setOf(MusicCapability.FAVORITE, MusicCapability.PLAYLIST)) return false
        val box = state?.musicSources
        val id = type.toCanonicalSource()
        if (box != null) {
            val source = box.sources?.get(id) ?: return false
            return source.enabled && source.capabilities.orEmpty().contains(capability.key)
        }
        return when (type) {
            SongType.KW -> capability != MusicCapability.LYRICS
            SongType.QIANQIAN, SongType.FIVESING, SongType.BILIBILI, SongType.APPLE -> false
            SongType.QQ, SongType.SODA, SongType.MIGU -> id in state?.musicServiceSources.orEmpty() && (
                capability == MusicCapability.SEARCH || capability == MusicCapability.PLAY ||
                    (capability == MusicCapability.QUALITY && type != SongType.QQ)
                )
            else -> true
        }
    }

    fun isTrial(type: SongType): Boolean {
        val state = stateProvider?.invoke()
        val source = state?.musicSources?.sources?.get(type.toCanonicalSource())
        return source?.trial ?: (type.isPlaybackTrial && state?.musicSources == null)
    }

    internal fun serviceBaseUrl(raw: String?): String? {
        val url = raw?.trim()?.toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.query != null || url.fragment != null || url.host.endsWith(".invalid")
        ) return null
        return url.newBuilder().encodedPath(url.encodedPath.trimEnd('/') + "/").build().toString()
    }

    internal fun kuwoPlaybackRoute(state: ConfigManager.RuntimeBootstrapState): String =
        state.musicSources?.kuwo?.playbackRoute ?:
            if ("kw" in state.musicServiceSources) "prefer-music-service" else "legacy"
}
