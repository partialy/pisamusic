package cn.partialy.pm.player

import cn.partialy.pm.customsource.model.ProviderMode
import cn.partialy.pm.customsource.model.ResourcePurpose
import cn.partialy.pm.customsource.resolver.*
import cn.partialy.pm.customsource.security.CustomPlaybackHandles
import cn.partialy.pm.player.source.NoAvailableSourceException
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import cn.partialy.pm.localmedia.OfflineSongFile
import cn.partialy.pm.localmedia.OfflineSongIndex
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.MusicQualityAccessPolicy
import cn.partialy.pm.model.MusicQualityAccessState
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.matchesSongType
import cn.partialy.pm.model.playbackQualityChoiceFromKey
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.personalcloud.isPersonalCloud
import cn.partialy.pm.network.personalcloud.personalCloudPlatform
import cn.partialy.pm.player.cache.PlaybackMediaCache
import cn.partialy.pm.player.cache.PlaybackCacheFirstSelector
import cn.partialy.pm.player.source.PlaybackSourceResolveRequest
import cn.partialy.pm.player.source.PlaybackSourceResolver
import cn.partialy.pm.player.source.PlaybackSourceStateStore
import cn.partialy.pm.player.source.PlaybackSourceStateStore.LoadingKind
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.SongCoverUrl
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * MediaItem 工厂：负责创建占位 / 本地 MediaItem，并把在线逻辑媒体项委托给缓存门面。
 * 纯工厂，不持有 ExoPlayer 引用。
 */
class MediaItemFactory(
    private val context: Context,
    private val playbackMediaCache: PlaybackMediaCache,
    private val playUrlGetter: PlayUrlGetter,
    private val playbackSourceResolver: PlaybackSourceResolver? = null,
    private val playbackSourceStateStore: PlaybackSourceStateStore = PlaybackSourceStateStore(),
    private val offlineSongs: OfflineSongIndex? = null,
) {

    private val selectedBuiltinRoutes=java.util.Collections.synchronizedMap(java.util.WeakHashMap<MediaItem,Long>())
    companion object {
        const val PLACEHOLDER_URI_PREFIX = "pm://placeholder/"
    }

    internal fun canReadLocalForHistory(song: SongInfo): Boolean =
        runCatching {
            val reference = if (song.id.startsWith("file://")) {
                requireNotNull(android.net.Uri.parse(song.id).path)
            } else song.id
            cn.partialy.pm.download.storage.DownloadReadAccess.openInput(context, reference).use { }
            true
        }.getOrDefault(false)

    internal fun reserveLocal(reference: String): java.io.Closeable? =
        cn.partialy.pm.download.storage.DownloadReferenceLeases.read(context, reference)

    /** 生成 type_id 唯一键 */
    fun keyOf(song: SongInfo): String = "${song.type}_${song.id}"

    /** 生成稳定缓存键，避免 URL 或播放音质变化导致缓存失配。 */
    fun cacheKeyOf(song: SongInfo): String =
        playbackMediaCache.cacheKeyOf(song, playbackQualityKeyOf(song))

    fun playbackQualityKeyOf(song: SongInfo): String {
        if (song.type == SongType.LOCAL) return "local"
        if (song.type == SongType.CLOUD) return "cloud:default"
        if (song.isPersonalCloud) return "personal_cloud:${song.personalCloudPlatform?.sourceKey ?: song.type.name}"
        val quality = savedPlaybackQualityChoice(song)?.toPlaybackQualityKey() ?: "auto"
        return playUrlGetter.cacheQualityKey(song, quality)
    }

    private fun savedPlaybackQualityChoice(song: SongInfo): DownloadQualityChoice? {
        val savedKey = SettingsPrefs.getPlaybackQualityKey(context, song.type)
        val savedChoice = playbackQualityChoiceFromKey(savedKey)
        if (song.type == SongType.KGL && savedChoice == null) {
            return null
        }
        val session = AccountSessionStore.read(context)
        val allowedChoice = MusicQualityAccessPolicy.allowedChoiceOrFallback(
            song.type,
            savedChoice,
            MusicQualityAccessState(session.loggedIn, session.vipActive),
        )
        return allowedChoice
    }

    /**
     * 构造可立即播放的媒体项。Cloud 每次调用都会重新向 server 签发临时地址，
     * 因此只能在真正准备播放或切换音质时使用。
     */
    internal suspend fun refreshPlaybackPolicy(force: Boolean = false) = playUrlGetter.refreshPlaybackPolicy(force)

    internal fun createEffectiveMediaItem(song: SongInfo, effectiveKey: String, resolvedUrl: String?): MediaItem {
        val choice = requireNotNull(playbackQualityChoiceFromKey(effectiveKey))
        require(playUrlGetter.isPlaybackChoiceAllowed(song.type, choice)) { "播放音质策略已变化" }
        val key = playUrlGetter.cacheQualityKey(song, effectiveKey)
        if (resolvedUrl != null) playbackMediaCache.bindResolvedOrigin(song, key, resolvedUrl)
        val requested = playbackQualityKeyOf(song)
        if (requested.substringBefore("|ms=") == "auto") {
            runCatching { playbackMediaCache.rememberPlaybackMapping(song, requested, song, key) }
        }
        return playbackMediaCache.mediaItem(song, key)
    }

    internal fun shouldUseSourceFallback(song: SongInfo): Boolean =
        playbackSourceResolver != null &&
            song.type != SongType.LOCAL &&
            song.type != SongType.CLOUD &&
            !song.isPersonalCloud &&
            !playbackSourceStateStore.isListenTogetherActive &&
            MusicSourceRuntime.playbackSourceFallback().isEnabledFor(song.type)

    internal fun isPlayableWithFallback(song: SongInfo): Boolean =
        song.availableForPlayback && (playUrlGetter.isSourceEnabled(song.type) || shouldUseSourceFallback(song) ||
            (allowsLocalCopy(song, false) && offlineSongs?.hasCopy(song) == true))

    private fun allowsLocalCopy(song: SongInfo, forceOriginal: Boolean): Boolean =
        song.availableForPlayback && song.type != SongType.LOCAL && !song.isPersonalCloud &&
            !forceOriginal && !playbackSourceStateStore.isListenTogetherActive

    internal fun hasLocalCopy(song: SongInfo, forceOriginal: Boolean = false): Boolean =
        allowsLocalCopy(song, forceOriginal) && offlineSongs?.hasCopy(song) == true

    internal suspend fun findLocalCopyMediaItem(song: SongInfo, forceOriginal: Boolean = false): MediaItem? {
        if (!allowsLocalCopy(song, forceOriginal)) return null
        val file = offlineSongs?.findPlayableCopy(song) ?: return null
        if (!allowsLocalCopy(song, forceOriginal)) return null
        return buildMediaItem(song, file.reference).buildUpon().setCustomCacheKey(file.mediaKey).build()
    }

    internal fun isLocalCopyMediaItem(item: MediaItem?): Boolean =
        item?.localConfiguration?.customCacheKey?.startsWith(OfflineSongFile.MEDIA_KEY_PREFIX) == true

    internal fun markLocalCopyFailed(item: MediaItem) {
        val configuration = item.localConfiguration ?: return
        val key = configuration.customCacheKey ?: return
        val reference = localCopyReference(item) ?: return
        offlineSongs?.markFailed(reference, key)
    }

    internal fun localCopyReference(item: MediaItem?): String? {
        if (!isLocalCopyMediaItem(item)) return null
        val uri = item?.localConfiguration?.uri ?: return null
        return if (uri.scheme == "content") uri.toString() else uri.path
    }

    suspend fun createMediaItem(
        song: SongInfo,
        allowNetwork: Boolean = true,
        excludedCandidates: Set<String> = emptySet(),
        triggerReason: String = "initial",
        forceOriginalSource: Boolean = false,
        allowLocalCopy: Boolean = true,
    ): MediaItem {
        currentCoroutineContext().ensureActive()
        return cn.partialy.pm.logging.trace.withPlaybackDiagnosticScope("prepare_media", song.type.name) {
            createMediaItemInternal(song, allowNetwork, excludedCandidates, triggerReason, forceOriginalSource, allowLocalCopy)
        }
    }

    private suspend inline fun <T> withSourceLoading(
        song: SongInfo,
        enabled: Boolean,
        mode: ProviderMode,
        resolve: (Long?) -> T,
    ): T {
        currentCoroutineContext().ensureActive()
        if (!enabled) return resolve(null)
        val loadingId = playbackSourceStateStore.beginLoading(keyOf(song), usesCustomSource = mode != ProviderMode.builtin)
        return try {
            resolve(loadingId)
        } finally {
            playbackSourceStateStore.endLoading(loadingId)
        }
    }

    private suspend fun createMediaItemInternal(
        song: SongInfo,
        allowNetwork: Boolean,
        excludedCandidates: Set<String>,
        triggerReason: String,
        forceOriginalSource: Boolean,
        allowLocalCopy: Boolean,
    ): MediaItem {
        if (allowLocalCopy && "${song.type.toCanonicalSource()}_${song.id}" !in excludedCandidates) {
            findLocalCopyMediaItem(song, forceOriginalSource)?.let { return it }
        }
        val cacheEligible = song.type != SongType.LOCAL && song.type != SongType.CLOUD && !song.isPersonalCloud
        if (cacheEligible && song.availableForPlayback) {
            findCachedMediaItem(song, excludedCandidates, forceOriginalSource)?.let { return it }
        }
        val routing=playUrlGetter.customRouting
        val mode=if(cacheEligible&&song.availableForPlayback&&playUrlGetter.isSourceEnabled(song.type)&&keyOf(song) !in excludedCandidates)
            routing.mode(song,ResourcePurpose.PLAY) else ProviderMode.builtin
        if(!allowNetwork&&mode!=ProviderMode.builtin)return createPlaceholderMediaItem(song)
        val useSourceFallback = !forceOriginalSource && shouldUseSourceFallback(song)
        suspend fun builtin(loadingId: Long?): MediaItem {
        val kind = if (useSourceFallback && song.type == SongType.KG) LoadingKind.KUGOU_FALLBACK else LoadingKind.SOURCE
        playbackSourceStateStore.updateLoadingKind(loadingId, kind)
        if (useSourceFallback) {
            require(song.availableForPlayback) { "song is disabled" }
            val resolver = requireNotNull(playbackSourceResolver)
            val resolved = resolver.resolve(
                PlaybackSourceResolveRequest(
                    song = song,
                    originalChoice = savedPlaybackQualityChoice(song),
                    accountGeneration = AccountSessionStore.libraryGeneration,
                    listenTogetherActive = playbackSourceStateStore.isListenTogetherActive,
                    excludedCandidates = excludedCandidates,
                    allowNetwork = allowNetwork,
                    triggerReason = triggerReason,
                ),
            )
            runCatching { playbackMediaCache.rememberPlaybackMapping(song, playbackQualityKeyOf(song), resolved.actualSong, resolved.actualQualityKey) }
            if (resolved.fromPhysicalCache) {
            }
            return playbackMediaCache.mediaItemForActualSource(
                displaySong = song,
                actualSong = resolved.actualSong,
                actualQualityKey = resolved.actualQualityKey,
                preResolvedUrl = resolved.url.takeIf { it.isNotBlank() },
                allowSameSourceFallback = !resolved.isSwitched,
                policyRevision = resolved.policyRevision,
                fromCache = resolved.fromPhysicalCache,
            )
        }
        if (playbackSourceResolver != null &&
            !forceOriginalSource &&
            song.type != SongType.LOCAL &&
            song.type != SongType.CLOUD &&
            !song.isPersonalCloud &&
            playbackSourceStateStore.isListenTogetherActive &&
            MusicSourceRuntime.playbackSourceFallback().isEnabledFor(song.type)
        ) {
            playbackSourceResolver.recordListenTogetherSkipped(
                song = song,
                originalChoice = savedPlaybackQualityChoice(song),
                triggerReason = triggerReason,
            )
        }
        require(song.availableForPlayback && playUrlGetter.isSourceEnabled(song.type)) {
            if (forceOriginalSource) "原音源暂不可用" else "song is disabled"
        }
        if (song.isPersonalCloud) {
            return buildCloudMediaItem(song, DownloadQualityChoice.CloudDefault)
        }
        val choice = savedPlaybackQualityChoice(song)
        val quality = choice?.toPlaybackQualityKey() ?: "auto"
        val qualityKey = playUrlGetter.cacheQualityKey(song, quality)
        return when (song.type) {
            SongType.LOCAL -> buildMediaItem(song, song.id)
            SongType.CLOUD -> buildCloudMediaItem(song, choice ?: DownloadQualityChoice.CloudDefault)
            SongType.KG, SongType.KGL, SongType.WY, SongType.KW, SongType.QQ, SongType.SODA, SongType.MIGU, SongType.QIANQIAN, SongType.FIVESING, SongType.BILIBILI, SongType.APPLE, SongType.JAMENDO, SongType.JOOX -> {
                if ((forceOriginalSource||mode==ProviderMode.builtin_first) && !playbackMediaCache.isPhysicalCacheReady(song,qualityKey)) {
                    val resolved = playUrlGetter.getUrl(song, choice, allowFallback = true)
                    if (!resolved.url.startsWith("http://") && !resolved.url.startsWith("https://")) {
                        val traceError = resolved.trace?.errorMessage?.takeIf { it.isNotBlank() }
                        if(mode==ProviderMode.builtin_first&&isExplicitNoMediaResponse(resolved.trace))throw NoAvailableSourceException()
                        throw IllegalStateException(traceError ?: "原音源播放地址获取失败")
                    }
                    val bindKey = resolved.effectiveQualityKey?.let { playUrlGetter.cacheQualityKey(song, it) } ?: qualityKey
                    playbackMediaCache.bindResolvedOrigin(song, bindKey, resolved.url)
                    runCatching { playbackMediaCache.rememberPlaybackMapping(song, qualityKey, song, bindKey) }
                    return playbackMediaCache.mediaItem(song, bindKey)
                }
                playbackMediaCache.mediaItem(song, qualityKey)
            }
        }
        }
        val localChoice=savedPlaybackQualityChoice(song)?:MusicQualityAccessPolicy.defaultChoice(song.type)?:cn.partialy.pm.model.playbackOptionsForSongType(song.type).firstOrNull{playUrlGetter.isPlaybackChoiceAllowed(song.type,it.choice)}?.choice
        val showLoading = allowNetwork && triggerReason != "restore" && triggerReason != "prewarm" &&
            (mode != ProviderMode.builtin || forceOriginalSource || useSourceFallback)
        val result = withSourceLoading(song, showLoading, mode) { loadingId ->
            executeProviderOrder(
                mode,
                local = {
                    localChoice?.let {
                        playbackSourceStateStore.updateLoadingKind(loadingId, LoadingKind.CUSTOM_SOURCE)
                        routing.local(song, it, ResourcePurpose.PLAY)
                    }
                },
                builtin = { builtin(loadingId) },
                canFallback = ::canFallbackFromServer,
            )
        }
        return when(result){
            is ProviderResult.Builtin->result.value.also{if(mode!=ProviderMode.builtin)selectedBuiltinRoutes[it]=routing.revision()}
            is ProviderResult.Local->buildMediaItem(song,CustomPlaybackHandles.register(song,requireNotNull(localChoice).toPlaybackQualityKey(),result.value))
        }
    }


    /** No search or URL resolution before this physical-cache lookup. */
    internal fun findCachedMediaItem(song: SongInfo, excluded: Set<String> = emptySet(), forceOriginal: Boolean = false): MediaItem? {
        if (song.type == SongType.LOCAL || song.type == SongType.CLOUD || song.isPersonalCloud || !song.availableForPlayback) return null
        val requested = playbackQualityKeyOf(song)
        val policy = MusicSourceRuntime.playbackSourceFallback()
        val allowSwitch = !forceOriginal && shouldUseSourceFallback(song)
        val hit = try {
            PlaybackCacheFirstSelector.select(
                origin = song, requestedKey = requested, excluded = excluded,
                targets = if (allowSwitch) policy.ruleFor(song.type)?.sources.orEmpty() else emptyList(),
                allowed = playUrlGetter::isPlaybackCacheKeyAllowed,
                ready = playbackMediaCache::isPhysicalCacheReady,
                mappings = { playbackMediaCache.cachedMappings(song,requested) },
                variants = { playbackMediaCache.cachedSongVariants(song) },
                onOriginalMiss = {
                },
            )
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            return null
        } ?: return null
        val actual=hit.song
        val key=hit.qualityKey
        val cacheKey=playbackMediaCache.cacheKeyOf(actual,key)
        if(hit.mapped) {
            runCatching { playbackMediaCache.rememberPlaybackMapping(song,requested,actual,key) }
        }
        return playbackMediaCache.mediaItemForActualSource(
            displaySong=song,actualSong=actual,actualQualityKey=key,
            allowSameSourceFallback=actual.type==song.type,policyRevision=if(allowSwitch) policy.revision else 0,fromCache=true,
        )
    }

    internal fun hasCurrentCacheRoute(
        song: SongInfo,
        item: MediaItem,
        forceOriginalSource: Boolean = false,
    ): Boolean {
        if (isLocalCopyMediaItem(item)) return allowsLocalCopy(song, forceOriginalSource)
        if (song.type == SongType.LOCAL || song.type == SongType.CLOUD || song.isPersonalCloud) return true
        if (isPlaceholderMediaItem(item)) return false
        val uri=item.localConfiguration?.uri
        if(uri?.scheme==CustomPlaybackHandles.SCHEME){
            val handle=CustomPlaybackHandles.find(uri)?:return false
            return handle.songId==song.id&&handle.source==song.type.name
        }
        val routing=playUrlGetter.customRouting
        if(routing.mode(song,ResourcePurpose.PLAY)!=ProviderMode.builtin&&selectedBuiltinRoutes[item]!=routing.revision()){
            val cached=playbackMediaCache.qualityKeyOf(song,item)?.let{playbackMediaCache.isPhysicalCacheReady(song,it)}==true
            if(!cached)return false
        }
        val switched = playbackMediaCache.switchedMediaInfoOf(item)
        if (!forceOriginalSource && shouldUseSourceFallback(song)) {
            if (switched == null) return false
            if (switched.policyRevision != MusicSourceRuntime.playbackSourceFallback().revision) return false
            return if (switched.isSwitched) {
                switched.actualSong?.let { playUrlGetter.isPlaybackCacheKeyAllowed(it, switched.qualityKey) } == true
            } else {
                playUrlGetter.isPlaybackCacheKeyAllowed(song, switched.qualityKey)
            }
        }
        if (switched?.isSwitched == true) return false
        val key = playbackMediaCache.qualityKeyOf(song, item) ?: return false
        return playUrlGetter.isPlaybackCacheKeyAllowed(song, key)
    }

    internal fun isSourceEnabled(song: SongInfo): Boolean = playUrlGetter.isSourceEnabled(song.type)

    /** 云盘、概念版、试运行音源和启用换源的歌曲先登记占位项，在实际播放时按需解析地址或复用缓存。 */
    suspend fun createQueueMediaItem(song: SongInfo): MediaItem {
        require(song.availableForPlayback) { "song is disabled" }
        return if (song.type == SongType.CLOUD || song.isPersonalCloud || song.type == SongType.KGL ||
            song.type.isPlaybackTrial || shouldUseSourceFallback(song) || !isSourceEnabled(song) ||
            (allowsLocalCopy(song, false) && offlineSongs?.hasCopy(song) == true) ||
            playUrlGetter.customRouting.mode(song,ResourcePurpose.PLAY)!=ProviderMode.builtin ||
            (song.type != SongType.LOCAL && playbackQualityKeyOf(song).substringBefore("|ms=") == "auto")
        ) {
            createPlaceholderMediaItem(song)
        } else if (song.type == SongType.LOCAL) {
            buildMediaItem(song,song.id)
        } else {
            // Queue construction only registers the logical item; actual activation checks cache.
            val qualityKey = playbackQualityKeyOf(song)
            if (playbackMediaCache.isPhysicalCacheReady(song, qualityKey)) {
                playbackMediaCache.mediaItemForActualSource(
                    displaySong = song,
                    actualSong = song,
                    actualQualityKey = qualityKey,
                    allowSameSourceFallback = true,
                    fromCache = true,
                )
            } else {
                playbackMediaCache.mediaItem(song, qualityKey)
            }
        }
    }

    suspend fun createMediaItemWithQuality(
        song: SongInfo,
        choice: DownloadQualityChoice,
    ): MediaItem {
        require(song.availableForPlayback && playUrlGetter.isSourceEnabled(song.type)) { "song is disabled" }
        require(MusicSourceRuntime.can(song.type, MusicCapability.QUALITY)) { "quality selection is disabled" }
        if (!choice.matchesSongType(song.type)) {
            throw IllegalArgumentException("quality does not match song type")
        }
        if (song.type == SongType.CLOUD) {
            return buildCloudMediaItem(song, choice)
        }
        val session = AccountSessionStore.read(context)
        val access = MusicQualityAccessState(session.loggedIn, session.vipActive)
        require(MusicQualityAccessPolicy.isPlaybackSelectionAllowed(song.type, choice, access)) { "当前音质仅下载" }
        val effectiveChoice = MusicQualityAccessPolicy.allowedChoiceOrFallback(song.type, choice, access) ?: choice
        val qualityKey = playUrlGetter.cacheQualityKey(song, effectiveChoice.toPlaybackQualityKey())
        if (playbackMediaCache.isPhysicalCacheReady(song,qualityKey)) {
            return playbackMediaCache.mediaItemForActualSource(song,song,qualityKey,fromCache=true,
                policyRevision=MusicSourceRuntime.playbackSourceFallback().revision)
        }
        val routing=playUrlGetter.customRouting
        val mode=routing.mode(song,ResourcePurpose.PLAY)
        val result = withSourceLoading(song, mode != ProviderMode.builtin, mode) { loadingId ->
            executeProviderOrder(
                mode,
                local = {
                    playbackSourceStateStore.updateLoadingKind(loadingId, LoadingKind.CUSTOM_SOURCE)
                    routing.local(song, effectiveChoice, ResourcePurpose.PLAY)
                },
                builtin = {
                    playbackSourceStateStore.updateLoadingKind(loadingId, LoadingKind.SOURCE)
                    if (mode == ProviderMode.builtin_first) {
                        val resolved = playUrlGetter.getUrl(song, effectiveChoice, allowFallback = false)
                        if (!resolved.url.startsWith("http://") && !resolved.url.startsWith("https://")) {
                            if (isExplicitNoMediaResponse(resolved.trace)) throw NoAvailableSourceException()
                            throw IllegalStateException("原音源播放地址获取失败")
                        }
                        playbackMediaCache.bindResolvedOrigin(song, qualityKey, resolved.url)
                    } else if (effectiveChoice is DownloadQualityChoice.MusicService || effectiveChoice is DownloadQualityChoice.KugouLite) {
                        playbackMediaCache.prepareOrigin(song, qualityKey)
                    }
                    playbackMediaCache.mediaItem(song, qualityKey)
                },
                canFallback = ::canFallbackFromServer,
            )
        }
        return when(result){
            is ProviderResult.Builtin->result.value.also{if(mode!=ProviderMode.builtin)selectedBuiltinRoutes[it]=routing.revision()}
            is ProviderResult.Local->buildMediaItem(song,CustomPlaybackHandles.register(song,effectiveChoice.toPlaybackQualityKey(),result.value))
        }
    }

    internal fun effectiveCacheKeyForSelection(song: SongInfo, choice: DownloadQualityChoice): String? {
        if (song.type == SongType.LOCAL) return "local"
        if (song.type == SongType.CLOUD || song.isPersonalCloud) return playbackQualityKeyOf(song)
        val session = AccountSessionStore.read(context)
        val access = MusicQualityAccessState(session.loggedIn, session.vipActive)
        val effectiveChoice = MusicQualityAccessPolicy.allowedChoiceOrFallback(song.type, choice, access) ?: return null
        return playUrlGetter.cacheQualityKey(song, effectiveChoice.toPlaybackQualityKey())
    }

    private suspend fun buildCloudMediaItem(
        song: SongInfo,
        choice: DownloadQualityChoice,
    ): MediaItem {
        val resolved = playUrlGetter.getUrl(song, choice, allowFallback = false)
        require(resolved.url.startsWith("http://") || resolved.url.startsWith("https://")) {
            "cloud play url resolution failed"
        }
        return buildMediaItem(song, resolved.url, mediaId = keyOf(song))
    }

    /** 创建占位 MediaItem（不请求 URL，切歌时再按需获取） */
    fun createPlaceholderMediaItem(song: SongInfo): MediaItem {
        val key = keyOf(song)
        return buildMediaItem(song, "$PLACEHOLDER_URI_PREFIX$key", mediaId = key)
    }

    /** 判断是否为尚未解析 URL 的占位项 */
    fun isPlaceholderMediaItem(mediaItem: MediaItem?): Boolean {
        val uri = mediaItem?.localConfiguration?.uri?.toString().orEmpty()
        return uri.startsWith(PLACEHOLDER_URI_PREFIX)
    }

    private fun buildMediaItem(
        song: SongInfo,
        uri: String,
        mediaId: String? = null,
    ): MediaItem {
        val coverUri = SongCoverUrl.getSongCover(song, SongCoverUrl.SIZE_XLARGE)
            .takeIf { it.isNotBlank() }
            ?.toUri()
        val meta = MediaMetadata.Builder()
            .setTitle(song.name)
            .setArtist(song.artist)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
        song.album?.takeIf(String::isNotBlank)?.let(meta::setAlbumTitle)
        if (coverUri != null) meta.setArtworkUri(coverUri)

        val builder = MediaItem.Builder()
            .setUri(uri)
            .setMediaMetadata(meta.build())
        builder.setMediaId(mediaId ?: keyOf(song))
        return builder.build()
    }
}
