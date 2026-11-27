package cn.partialy.pm.player

import cn.partialy.pm.fault.PlaybackDiagnosticRequest
import cn.partialy.pm.fault.PlaybackFaultRecorder
import cn.partialy.pm.fault.PlaybackTraceInterceptor
import cn.partialy.pm.fault.PlaybackTraceRegistry
import cn.partialy.pm.fault.ResolvedPlayUrl
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.MusicServicePlaybackQuality
import cn.partialy.pm.model.playbackOptionsForSongType
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.matchesSongType
import cn.partialy.pm.model.pickKgStreamUrl
import cn.partialy.pm.network.kw.KwRepository
import cn.partialy.pm.network.kw.pickUrl
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.musicservice.canFallbackFromMusicService
import cn.partialy.pm.network.musicservice.forMusicService
import cn.partialy.pm.network.cloudmusic.CloudMusicRepository
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.network.wy.WyRepository
import cn.partialy.pm.player.cache.MUSIC_SERVICE_CACHE_SEPARATOR
import java.security.MessageDigest
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlayUrlGetter @Inject constructor(
    private val kgRepository: KgRepository,
    private val wyRepository: WyRepository,
    private val kwRepository: KwRepository,
    private val musicServiceRepository: MusicServiceRepository,
    private val cloudMusicRepository: CloudMusicRepository,
    private val traceRegistry: PlaybackTraceRegistry,
    private val faultRecorder: PlaybackFaultRecorder,
) {
    internal fun originRouteIdentity(song: SongInfo): String? {
        val runtime = musicServiceRepository.currentRuntime()
        val service = MusicServiceSource.forSongType(song.type)?.let { musicServiceRepository.runtimeFor(it) }
        val serviceUrl = service?.endpoints?.msBaseUrl
        if (runtime.musicSources == null) return serviceUrl
        val endpoints = runtime.endpoints
        return when (song.type) {
            SongType.KG -> listOf(endpoints.kgBaseUrl, endpoints.kgSongUrl).joinToString("|")
            SongType.WY -> listOf(endpoints.wyBaseUrl, endpoints.wySongUrl, endpoints.wySongUrlV1).joinToString("|")
            SongType.KW -> listOf(MusicSourceRuntime.kuwoPlaybackRoute(runtime), endpoints.kwBaseUrl, serviceUrl.orEmpty()).joinToString("|")
            else -> serviceUrl
        }
    }

    internal fun cacheQualityKey(song: SongInfo, qualityKey: String): String {
        val baseQuality = qualityKey.substringBefore(MUSIC_SERVICE_CACHE_SEPARATOR)
        val baseUrl = originRouteIdentity(song) ?: return baseQuality
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(baseUrl.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return "$baseQuality$MUSIC_SERVICE_CACHE_SEPARATOR$fingerprint"
    }

    internal fun isSourceEnabled(type: SongType): Boolean =
        MusicSourceRuntime.can(type, MusicCapability.PLAY)

    suspend fun getUrl(
        songInfo: SongInfo,
        choice: DownloadQualityChoice? = null,
        allowFallback: Boolean = true,
    ): ResolvedPlayUrl {
        if (!songInfo.availableForPlayback || !isSourceEnabled(songInfo.type)) return ResolvedPlayUrl("error")
        if (choice != null && !choice.matchesSongType(songInfo.type)) {
            return if (allowFallback) getUrl(songInfo, choice = null, allowFallback = true) else ResolvedPlayUrl("error")
        }
        if (choice != null) {
            val selected = getUrlForChoice(songInfo, choice)
            if (isValidUrl(selected.url)) return selected
            if (!allowFallback) return selected
        }
        return when (songInfo.type) {
            SongType.KG -> getKgUrl(songInfo)
            SongType.WY -> getWyUrl(songInfo)
            SongType.KW -> getKwUrl(songInfo)
            SongType.QQ -> getQqUrl(songInfo)
            SongType.SODA, SongType.MIGU, SongType.QIANQIAN, SongType.FIVESING, SongType.BILIBILI, SongType.APPLE -> {
                val source = requireNotNull(MusicServiceSource.forSongType(songInfo.type))
                val runtime = musicServiceRepository.runtimeFor(source) ?: return ResolvedPlayUrl("error")
                for (quality in MusicServicePlaybackQuality.autoOrder(songInfo.type)) {
                    val result = getTrialUrl(songInfo, source, runtime, quality.wireValue)
                    if (isValidUrl(result.url)) return result
                }
                ResolvedPlayUrl("error")
            }
            SongType.CLOUD -> getCloudUrl(songInfo)
            SongType.LOCAL -> ResolvedPlayUrl(songInfo.id)
        }
    }

    private suspend fun getUrlForChoice(songInfo: SongInfo, choice: DownloadQualityChoice): ResolvedPlayUrl = when (choice) {
        is DownloadQualityChoice.Kugou -> attempt(songInfo, choice.quality, "PlayUrlGetter.getUrlForChoice.KG") { diagnostic ->
            resolveKgPlayUrl(songInfo, choice.quality, diagnostic)
        }
        is DownloadQualityChoice.NeteaseBr -> attempt(songInfo, choice.br.toString(), "PlayUrlGetter.getUrlForChoice.WY.br") { diagnostic ->
            wyRepository.getSongUrl(songInfo.id, choice.br, diagnostic).getOrThrow().data
                ?.asSequence()?.mapNotNull { it.url }?.firstOrNull(::isValidUrl).orEmpty()
        }
        is DownloadQualityChoice.NeteaseLevel -> attempt(songInfo, choice.level, "PlayUrlGetter.getUrlForChoice.WY.level") { diagnostic ->
            wyRepository.getSongUrlV1(songInfo.id, choice.level, diagnostic).getOrThrow().data
                ?.asSequence()?.mapNotNull { it.url }?.firstOrNull(::isValidUrl).orEmpty()
        }
        is DownloadQualityChoice.Kuwo -> attempt(songInfo, choice.quality, "PlayUrlGetter.getUrlForChoice.KW") { diagnostic ->
            kwRepository.getTrackUrl(songInfo.id, choice.quality, diagnostic).pickUrl().orEmpty()
        }
        is DownloadQualityChoice.MusicService -> {
            val source = requireNotNull(MusicServiceSource.forSongType(choice.type))
            val runtime = musicServiceRepository.runtimeFor(source)
            if (runtime == null) ResolvedPlayUrl("error") else getTrialUrl(songInfo, source, runtime, choice.quality)
        }
        DownloadQualityChoice.CloudDefault -> getCloudUrl(songInfo)
    }

    private suspend fun getKgUrl(songInfo: SongInfo): ResolvedPlayUrl {
        for (quality in listOf("320", "128")) {
            val result = attempt(songInfo, quality, "PlayUrlGetter.getKgUrl") { diagnostic ->
                resolveKgPlayUrl(songInfo, quality, diagnostic)
            }
            if (isValidUrl(result.url)) return result
        }
        return ResolvedPlayUrl("error")
    }

    private suspend fun resolveKgPlayUrl(
        songInfo: SongInfo,
        quality: String,
        diagnostic: PlaybackDiagnosticRequest,
    ): String {
        val res = kgRepository.getSongUrl(songInfo.id, quality, diagnostic).getOrThrow()
        if (res.failProcess?.isNotEmpty() == true && res.failProcess.contains("buy")) {
            return "buy"
        }
        return res.pickKgStreamUrl().orEmpty()
    }

    private suspend fun getKwUrl(songInfo: SongInfo): ResolvedPlayUrl {
        val snapshot = musicServiceRepository.currentRuntime()
        val route = MusicSourceRuntime.kuwoPlaybackRoute(snapshot)
        val runtime = snapshot.forMusicService(MusicServiceSource.KUWO, MusicCapability.PLAY)
        if (runtime != null) {
            var fallbackToLegacy = false
            for (quality in listOf("high", "standard")) {
                val result = attempt(songInfo, quality, "PlayUrlGetter.musicService.KW") { diagnostic ->
                    try {
                        musicServiceRepository.getUrl(MusicServiceSource.KUWO, songInfo.id, quality, runtime, diagnostic)
                    } catch (error: Exception) {
                        fallbackToLegacy = error.canFallbackFromMusicService()
                        throw error
                    }
                }
                if (isValidUrl(result.url)) return result
                if (fallbackToLegacy) break
            }
            if (!fallbackToLegacy || route != "prefer-music-service") return ResolvedPlayUrl("error")
        }
        if (route == "music-service") return ResolvedPlayUrl("error")

        for (quality in listOf("exhigh", "standard")) {
            val result = attempt(songInfo, quality, "PlayUrlGetter.getKwUrl") { diagnostic ->
                getLegacyKwUrl(songInfo, quality, diagnostic, snapshot)
            }
            if (isValidUrl(result.url)) return result
        }
        return ResolvedPlayUrl("error")
    }

    private suspend fun getLegacyKwUrl(
        songInfo: SongInfo,
        quality: String,
        diagnostic: PlaybackDiagnosticRequest,
        runtime: ConfigManager.RuntimeBootstrapState,
    ): String {
        val id = songInfo.id.toLongOrNull() ?: return ""
        return kwRepository.getPlayUrl(id, quality, diagnostic, runtime).getOrThrow().pickUrl().orEmpty()
    }

    private suspend fun getTrialUrl(
        song: SongInfo,
        source: MusicServiceSource,
        runtime: ConfigManager.RuntimeBootstrapState,
        quality: String,
    ): ResolvedPlayUrl = attempt(song, quality, "PlayUrlGetter.musicService.${source.name}") { diagnostic ->
        musicServiceRepository.getUrl(source, song.id, quality, runtime, diagnostic, song.musicServiceExtra)
    }

    private suspend fun getQqUrl(songInfo: SongInfo): ResolvedPlayUrl {
        val runtime = musicServiceRepository.runtimeFor(MusicServiceSource.QQ) ?: return ResolvedPlayUrl("error")
        val choice = playbackOptionsForSongType(SongType.QQ).firstOrNull()?.choice
            as? DownloadQualityChoice.MusicService ?: return ResolvedPlayUrl("error")
        return getTrialUrl(songInfo, MusicServiceSource.QQ, runtime, choice.quality)
    }

    private suspend fun getWyUrl(songInfo: SongInfo): ResolvedPlayUrl {
        for (level in listOf("jymaster", "hires", "lossless", "exhigh", "standard")) {
            val result = attempt(songInfo, level, "PlayUrlGetter.getWyUrl.level") { diagnostic ->
                wyRepository.getSongUrlV1(songInfo.id, level, diagnostic).getOrThrow().data
                    ?.asSequence()?.mapNotNull { it.url }?.firstOrNull(::isValidUrl).orEmpty()
            }
            if (isValidUrl(result.url)) return result
        }
        for (bitrate in listOf(320000, 128000)) {
            val result = attempt(songInfo, bitrate.toString(), "PlayUrlGetter.getWyUrl.bitrate") { diagnostic ->
                wyRepository.getSongUrl(songInfo.id, bitrate, diagnostic).getOrThrow().data
                    ?.asSequence()?.mapNotNull { it.url }?.firstOrNull(::isValidUrl).orEmpty()
            }
            if (isValidUrl(result.url)) return result
        }
        return ResolvedPlayUrl("error")
    }

    /** 云盘失败不进入第三方播放故障链；临时地址只返回给当次媒体项。 */
    private suspend fun getCloudUrl(songInfo: SongInfo): ResolvedPlayUrl {
        val url = try {
            cloudMusicRepository.getPlayResource(songInfo.id).url
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            "error"
        }
        return ResolvedPlayUrl(url.takeIf(::isValidUrl) ?: "error")
    }

    private suspend fun attempt(
        songInfo: SongInfo,
        quality: String,
        methodName: String,
        request: suspend (PlaybackDiagnosticRequest) -> String,
    ): ResolvedPlayUrl {
        val diagnostic = PlaybackTraceInterceptor.request(methodName)
        var thrown: Throwable? = null
        val url = try {
            request(diagnostic)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            thrown = error
            "error"
        }
        val trace = traceRegistry.take(diagnostic.traceId)
        if (isValidUrl(url)) return ResolvedPlayUrl(url, trace)
        faultRecorder.recordResolutionFailure(songInfo, quality, url, trace, methodName, thrown)
        return ResolvedPlayUrl(url.ifBlank { "error" }, trace)
    }

    private fun isValidUrl(value: String?): Boolean {
        val url = value?.toHttpUrlOrNull() ?: return false
        return url.scheme == "https" || url.scheme == "http"
    }
}
