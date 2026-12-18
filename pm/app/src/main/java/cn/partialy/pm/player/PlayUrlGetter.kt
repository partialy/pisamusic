package cn.partialy.pm.player

import cn.partialy.pm.fault.PlaybackDiagnosticRequest
import cn.partialy.pm.fault.PlaybackFaultRecorder
import cn.partialy.pm.fault.PlaybackTraceInterceptor
import cn.partialy.pm.logging.trace.withPlaybackDiagnosticScope
import cn.partialy.pm.fault.PlaybackTraceRegistry
import cn.partialy.pm.fault.ResolvedPlayUrl
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.MusicServicePlaybackQuality
import cn.partialy.pm.model.playbackOptionsForSongType
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.kglPlaybackFields
import cn.partialy.pm.model.matchesSongType
import cn.partialy.pm.model.playbackQualityChoiceFromKey
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.model.pickKgStreamUrl
import cn.partialy.pm.network.kw.KwRepository
import cn.partialy.pm.network.kw.pickUrl
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.api.KgLitePlayLinkRequest
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.api.MusicLinkPlayRequest
import cn.partialy.pm.network.api.checkPlaybackHttp
import cn.partialy.pm.network.api.normalizePlaybackQualityKeyForCompare
import cn.partialy.pm.network.api.requirePlaybackBody
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import cn.partialy.pm.network.auth.DeviceBoundSystemRequest
import cn.partialy.pm.network.auth.GuestPlaybackQuotaException
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.personalcloud.PersonalCloudRepository
import cn.partialy.pm.network.personalcloud.isPersonalCloud
import cn.partialy.pm.network.personalcloud.personalCloudPlatform
import cn.partialy.pm.player.cache.MUSIC_SERVICE_CACHE_SEPARATOR
import java.security.MessageDigest
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlayUrlGetter @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val kwRepository: KwRepository,
    private val musicServiceRepository: MusicServiceRepository,
    private val traceRegistry: PlaybackTraceRegistry,
    private val faultRecorder: PlaybackFaultRecorder,
    private val systemApi: SystemApiService,
    private val deviceRequest: DeviceBoundSystemRequest,
    private val personalCloudRepository: PersonalCloudRepository,
    private val cookieManager: MusicCookieManager,
    internal val customRouting: cn.partialy.pm.customsource.resolver.BusinessResourceRouting,
) {
    internal fun originRouteIdentity(song: SongInfo): String? {
        if (song.isPersonalCloud) {
            val platform = song.personalCloudPlatform ?: return null
            return "personal-cloud-v1|${platform.sourceKey}|${cookieManager.snapshot(platform.sourceKey).fingerprint}"
        }
        val runtime = musicServiceRepository.currentRuntime()
        if (song.type == SongType.KGL) {
            val kgLiteUrl = MusicSourceRuntime.kgLiteServiceBaseUrl(runtime) ?: return null
            return listOf("kg-lite", kgLiteUrl, "server-managed-v1").joinToString("|")
        }
        val service = MusicServiceSource.forSongType(song.type)?.let { musicServiceRepository.runtimeFor(it) }
        val serviceUrl = service?.endpoints?.msBaseUrl
        if (runtime.musicSources == null) return serviceUrl
        val endpoints = runtime.endpoints
        return when (song.type) {
            SongType.KG -> listOf(endpoints.kgBaseUrl, "server-managed-v1").joinToString("|")
            SongType.WY -> listOf(endpoints.wyBaseUrl, "server-managed-v1").joinToString("|")
            else -> serviceUrl
        }
    }

    internal fun cacheQualityKey(song: SongInfo, qualityKey: String): String {
        val baseQuality = qualityKey.substringBefore(MUSIC_SERVICE_CACHE_SEPARATOR)
        val baseUrl = "playback-quality-v2|" + originRouteIdentity(song).orEmpty()
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(baseUrl.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return "$baseQuality$MUSIC_SERVICE_CACHE_SEPARATOR$fingerprint"
    }

    private fun access(): cn.partialy.pm.model.MusicQualityAccessState {
        val session = cn.partialy.pm.network.auth.AccountSessionStore.read(context)
        return cn.partialy.pm.model.MusicQualityAccessState(session.loggedIn, session.vipActive)
    }

    internal suspend fun refreshPlaybackPolicy(force: Boolean = false) = musicServiceRepository.refreshPlaybackPolicy(
        cn.partialy.pm.network.auth.AccountSessionStore.read(context).token.ifBlank { null }, force,
    )

    internal fun isPlaybackChoiceAllowed(type: SongType, choice: DownloadQualityChoice?): Boolean =
        cn.partialy.pm.model.MusicQualityAccessPolicy.isPlaybackChoiceAllowed(type, choice, access())

    internal fun isPlaybackCacheKeyAllowed(song: SongInfo, key: String): Boolean {
        if (key != cacheQualityKey(song, key) || !isSourceEnabled(song.type)) return false
        val rawQuality = key.substringBefore(MUSIC_SERVICE_CACHE_SEPARATOR)
        if (song.type == SongType.KGL && rawQuality == "auto") return true
        return isPlaybackChoiceAllowed(song.type, playbackQualityChoiceFromKey(rawQuality))
    }

    internal fun isSourceEnabled(type: SongType): Boolean =
        MusicSourceRuntime.can(type, MusicCapability.PLAY)

    suspend fun getUrl(
        songInfo: SongInfo,
        choice: DownloadQualityChoice? = null,
        allowFallback: Boolean = true,
    ): ResolvedPlayUrl = withPlaybackDiagnosticScope("url_resolve", songInfo.type.name, isFailure = { it.url == "error" }) {
        getUrlInternal(songInfo, choice, allowFallback)
    }

    private suspend fun getUrlInternal(songInfo: SongInfo, choice: DownloadQualityChoice?, allowFallback: Boolean): ResolvedPlayUrl {
        if (!songInfo.availableForPlayback || !isSourceEnabled(songInfo.type)) return ResolvedPlayUrl("error")
        if (songInfo.isPersonalCloud) return getPersonalCloudUrl(songInfo)
        val currentAccess = access()
        if (songInfo.type == SongType.KGL) {
            return resolveKgLiteUrl(songInfo, choice, allowFallback, currentAccess)
        }
        if (!currentAccess.vipActive && songInfo.type !in setOf(SongType.LOCAL, SongType.CLOUD)) {
            val effective = cn.partialy.pm.model.MusicQualityAccessPolicy.allowedChoiceOrFallback(songInfo.type, choice, currentAccess)
                ?: return ResolvedPlayUrl("error")
            if (choice != null && choice != effective) throw cn.partialy.pm.network.api.PlaybackQualityChangedException(
                effective.toPlaybackQualityKey(), songKey = "${songInfo.type}_${songInfo.id}", accountGeneration = cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration,
            )
            return resolveExplicitChoice(songInfo, effective, allowFallback)
        }
        if (choice != null && !choice.matchesSongType(songInfo.type)) {
            return if (allowFallback) getUrl(songInfo, choice = null, allowFallback = true) else ResolvedPlayUrl("error")
        }
        if (choice != null) {
            return resolveExplicitChoice(songInfo, choice, allowFallback)
        }
        return when (songInfo.type) {
            SongType.KG -> getKgUrl(songInfo)
            SongType.KGL -> resolveKgLiteUrl(songInfo, choice = null, allowFallback = true, currentAccess = currentAccess)
            SongType.WY -> getWyUrl(songInfo)
            SongType.KW -> getKwUrl(songInfo)
            SongType.QQ -> getQqUrl(songInfo)
            SongType.SODA, SongType.MIGU, SongType.QIANQIAN, SongType.FIVESING, SongType.BILIBILI, SongType.APPLE, SongType.JAMENDO, SongType.JOOX -> {
                val source = requireNotNull(MusicServiceSource.forSongType(songInfo.type))
                val runtime = musicServiceRepository.runtimeFor(source) ?: return ResolvedPlayUrl("error")
                if (source == MusicServiceSource.JAMENDO || source == MusicServiceSource.JOOX) {
                    val result = attempt(songInfo, "auto", "PlayUrlGetter.musicService.${source.name}") { diagnostic ->
                        musicServiceRepository.getUrl(source, songInfo.id, null, runtime, diagnostic, songInfo.musicServiceExtra)
                    }
                    if (isValidUrl(result.url)) return result
                }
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

    private suspend fun resolveExplicitChoice(
        song: SongInfo,
        choice: DownloadQualityChoice,
        allowFallback: Boolean,
    ): ResolvedPlayUrl {
        if (song.type == SongType.KGL) {
            return resolveKgLiteUrl(song, choice, allowFallback, access())
        }
        val selected = getUrlForChoice(song, choice)
        if (isValidUrl(selected.url) || !allowFallback || song.type in setOf(SongType.CLOUD, SongType.LOCAL)) return selected
        val currentAccess = access()
        val catalog = cn.partialy.pm.model.MusicQualityAccessPolicy.allowedPlaybackOptions(song.type, currentAccess)
            .map { it.choice }
        val preferred = if (!currentAccess.vipActive) catalog else when (song.type) {
            SongType.KG -> listOf("kg:320", "kg:128")
            SongType.WY -> listOf("wy-level:jymaster", "wy-level:hires", "wy-level:lossless", "wy-level:exhigh",
                "wy-level:standard", "wy-br:320000", "wy-br:128000")
            SongType.KW -> listOf("kw:exhigh", "kw:standard")
            else -> emptyList()
        }.mapNotNull { cn.partialy.pm.model.playbackQualityChoiceFromKey(it) }.filter { it in catalog }
        val generation = cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
        for (fallback in preferred.distinct().filter { it != choice }) {
            if (!isPlaybackChoiceAllowed(song.type, fallback)) continue
            val result = getUrlForChoice(song, fallback)
            if (isValidUrl(result.url)) {
                check(generation == cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration) { "账号状态已变更" }
                throw cn.partialy.pm.network.api.PlaybackQualityChangedException(fallback.toPlaybackQualityKey(),
                    result.url, "${song.type}_${song.id}", generation)
            }
        }
        return selected
    }

    private suspend fun getUrlForChoice(songInfo: SongInfo, choice: DownloadQualityChoice): ResolvedPlayUrl = when (choice) {
        is DownloadQualityChoice.Kugou -> attempt(songInfo, choice.quality, "PlayUrlGetter.getUrlForChoice.KG") { diagnostic ->
            resolveKgPlayUrl(songInfo, choice.quality, diagnostic)
        }
        is DownloadQualityChoice.KugouLite -> resolveKgLiteUrl(songInfo, choice, allowFallback = false, currentAccess = access())
        is DownloadQualityChoice.NeteaseBr -> attempt(songInfo, choice.br.toString(), "PlayUrlGetter.getUrlForChoice.WY.br") { diagnostic ->
            resolveWyPlayUrl(songInfo.id, diagnostic, bitrate = choice.br)
        }
        is DownloadQualityChoice.NeteaseLevel -> attempt(songInfo, choice.level, "PlayUrlGetter.getUrlForChoice.WY.level") { diagnostic ->
            resolveWyPlayUrl(songInfo.id, diagnostic, level = choice.level)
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
        val response = deviceRequest.execute { authorization, token ->
            systemApi.getKgPlaybackLink(playbackHeaders(authorization, token, diagnostic), songInfo.id, quality).checkPlaybackHttp()
        }
        val res = requirePlaybackBody(response, "kg:$quality") { body ->
            body.pickKgStreamUrl()?.takeIf(::isValidUrl)?.takeUnless { body.failProcess?.contains("buy") == true }
        }
        if (res.failProcess?.isNotEmpty() == true && res.failProcess.contains("buy")) {
            return "buy"
        }
        return res.pickKgStreamUrl().orEmpty()
    }

    /**
     * 酷狗概念版播放取链（V1 冻结契约）：
     * - 仅单次 POST `/api/music/v2/kg-lite/song/url?purpose=play`，禁止本地多档重试循环；
     * - 自动播放省略 quality 且 allowFallback=true；显式选档按调用方策略传 allowFallback；
     * - 实际生效档位严格以响应头 `x-pm-playback-quality` 为准。
     */
    internal suspend fun resolveKgLiteUrl(
        songInfo: SongInfo,
        choice: DownloadQualityChoice?,
        allowFallback: Boolean,
        currentAccess: cn.partialy.pm.model.MusicQualityAccessState,
    ): ResolvedPlayUrl {
        if (choice != null && !choice.matchesSongType(SongType.KGL)) {
            return if (allowFallback) resolveKgLiteUrl(songInfo, null, true, currentAccess) else ResolvedPlayUrl("error")
        }
        val requestedChoice: DownloadQualityChoice.KugouLite? = if (!currentAccess.vipActive) {
            if (choice == null) {
                null
            } else {
                val effective = cn.partialy.pm.model.MusicQualityAccessPolicy.allowedChoiceOrFallback(
                    SongType.KGL, choice, currentAccess,
                ) as? DownloadQualityChoice.KugouLite ?: return ResolvedPlayUrl("error")
                if (choice != effective) {
                    throw cn.partialy.pm.network.api.PlaybackQualityChangedException(
                        effectiveKey = effective.toPlaybackQualityKey(),
                        songKey = "${songInfo.type}_${songInfo.id}",
                        accountGeneration = cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration,
                    )
                }
                effective
            }
        } else {
            choice as? DownloadQualityChoice.KugouLite
        }

        val qualityLabel = requestedChoice?.quality ?: "auto"
        val diagnostic = PlaybackTraceInterceptor.request("PlayUrlGetter.resolveKgLiteUrl")
        val accountGeneration = cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
        var thrown: Throwable? = null
        var resolvedEffectiveKey: String? = null
        val url = try {
            val result = KgLiteSinglePostResolver.execute(
                songInfo = songInfo,
                requestedChoice = requestedChoice,
                allowFallback = allowFallback,
                accountGeneration = accountGeneration,
                isChoiceAllowed = { isPlaybackChoiceAllowed(SongType.KGL, it) },
                callApi = { request ->
                    deviceRequest.execute { authorization, token ->
                        systemApi.getKgLitePlaybackLink(
                            headers = playbackHeaders(authorization, token, diagnostic),
                            body = request,
                        )
                    }
                },
            )
            resolvedEffectiveKey = result.effectiveQualityKey
            result.url
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (error is cn.partialy.pm.network.api.PlaybackQualityChangedException) {
                traceRegistry.take(diagnostic.traceId)
                check(accountGeneration == cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration) { "账号状态已变更" }
                throw error
            }
            GuestPlaybackQuotaException.parse(error)?.let { traceRegistry.take(diagnostic.traceId); throw it }
            thrown = error
            "error"
        }
        val trace = traceRegistry.take(diagnostic.traceId)
        if (isValidUrl(url)) return ResolvedPlayUrl(url, trace, effectiveQualityKey = resolvedEffectiveKey)
        faultRecorder.recordResolutionFailure(songInfo, qualityLabel, url, trace, "PlayUrlGetter.resolveKgLiteUrl", thrown)
        return ResolvedPlayUrl(url.ifBlank { "error" }, trace, effectiveQualityKey = resolvedEffectiveKey)
    }

    private suspend fun getKwUrl(songInfo: SongInfo): ResolvedPlayUrl {
        val source = MusicServiceSource.KUWO
        val runtime = musicServiceRepository.runtimeFor(source) ?: return ResolvedPlayUrl("error")
        for (quality in listOf("exhigh", "standard")) {
            val result = getTrialUrl(songInfo, source, runtime, quality)
            if (isValidUrl(result.url)) return result
        }
        return ResolvedPlayUrl("error")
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
                resolveWyPlayUrl(songInfo.id, diagnostic, level = level)
            }
            if (isValidUrl(result.url)) return result
        }
        for (bitrate in listOf(320000, 128000)) {
            val result = attempt(songInfo, bitrate.toString(), "PlayUrlGetter.getWyUrl.bitrate") { diagnostic ->
                resolveWyPlayUrl(songInfo.id, diagnostic, bitrate = bitrate)
            }
            if (isValidUrl(result.url)) return result
        }
        return ResolvedPlayUrl("error")
    }

    private suspend fun resolveWyPlayUrl(
        id: String,
        diagnostic: PlaybackDiagnosticRequest,
        level: String? = null,
        bitrate: Int = 128000,
    ): String {
        val response = deviceRequest.execute { authorization, token ->
            val headers = playbackHeaders(authorization, token, diagnostic)
            if (level != null) systemApi.getWyLevelPlaybackLink(headers, id, level).checkPlaybackHttp()
            else systemApi.getWyPlaybackLink(headers, id, bitrate).checkPlaybackHttp()
        }
        val result = requirePlaybackBody(response, if (level != null) "wy-level:$level" else "wy-br:$bitrate") { body ->
            body.data?.asSequence()?.mapNotNull { it.url }?.firstOrNull(::isValidUrl)
        }
        return result.data?.asSequence()?.mapNotNull { it.url }?.firstOrNull(::isValidUrl).orEmpty()
    }

    private fun playbackHeaders(authorization: String?, token: String, diagnostic: PlaybackDiagnosticRequest) = buildMap {
        put("x-pm-device-token", token)
        if (authorization != null) put("Authorization", authorization)
        put("X-PM-Playback-Trace-Id", diagnostic.traceId)
        put("X-PM-Playback-Method", diagnostic.methodName)
    }

    /** 云盘失败不进入第三方播放故障链；临时地址只返回给当次媒体项。 */
    private suspend fun getCloudUrl(songInfo: SongInfo): ResolvedPlayUrl {
        val url = try {
            deviceRequest.execute { authorization, token ->
                val headers = buildMap {
                    put("x-pm-device-token", token)
                    if (authorization != null) put("Authorization", authorization)
                }
                systemApi.getCloudPlaybackLink(headers, MusicLinkPlayRequest(songInfo.id)).url
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            GuestPlaybackQuotaException.parse(error)?.let { throw it }
            "error"
        }
        return ResolvedPlayUrl(url.takeIf(::isValidUrl) ?: "error")
    }

    /** 个人云盘直连取链（不经过 server，使用自身 Cookie）。 */
    private suspend fun getPersonalCloudUrl(songInfo: SongInfo): ResolvedPlayUrl {
        val result = try {
            personalCloudRepository.resolvePlayUrl(songInfo).getOrNull()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            null
        }
        val url = result?.url?.takeIf(::isValidUrl)
            ?: result?.backupUrl?.takeIf(::isValidUrl)
            ?: "error"
        return ResolvedPlayUrl(url)
    }

    private suspend fun attempt(
        songInfo: SongInfo,
        quality: String,
        methodName: String,
        request: suspend (PlaybackDiagnosticRequest) -> String,
    ): ResolvedPlayUrl {
        val diagnostic = PlaybackTraceInterceptor.request(methodName)
        val accountGeneration = cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
        var thrown: Throwable? = null
        val url = try {
            request(diagnostic)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (error is cn.partialy.pm.network.api.PlaybackQualityChangedException) {
                traceRegistry.take(diagnostic.traceId)
                check(accountGeneration == cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration) { "账号状态已变更" }
                throw cn.partialy.pm.network.api.PlaybackQualityChangedException(
                    effectiveKey = error.effectiveKey,
                    resolvedUrl = error.resolvedUrl,
                    songKey = "${songInfo.type}_${songInfo.id}",
                    accountGeneration = accountGeneration,
                    shouldRefreshPolicy = error.shouldRefreshPolicy,
                )
            }
            GuestPlaybackQuotaException.parse(error)?.let { traceRegistry.take(diagnostic.traceId); throw it }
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
