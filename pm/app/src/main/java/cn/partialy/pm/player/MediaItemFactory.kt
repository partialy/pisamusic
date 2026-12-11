package cn.partialy.pm.player

import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.MusicQualityAccessPolicy
import cn.partialy.pm.model.MusicQualityAccessState
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.matchesSongType
import cn.partialy.pm.model.playbackQualityChoiceFromKey
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.personalcloud.isPersonalCloud
import cn.partialy.pm.network.personalcloud.personalCloudPlatform
import cn.partialy.pm.player.cache.PlaybackMediaCache
import cn.partialy.pm.player.source.PlaybackSourceResolveRequest
import cn.partialy.pm.player.source.PlaybackSourceResolver
import cn.partialy.pm.player.source.PlaybackSourceStateStore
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
) {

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
        song.availableForPlayback && (playUrlGetter.isSourceEnabled(song.type) || shouldUseSourceFallback(song))

    suspend fun createMediaItem(
        song: SongInfo,
        allowNetwork: Boolean = true,
        excludedCandidates: Set<String> = emptySet(),
        triggerReason: String = "initial",
        forceOriginalSource: Boolean = false,
    ): MediaItem {
        // Only actual playback resolution; queue placeholders and offline restoration never show UI.
        val showLoading = allowNetwork && triggerReason != "restore" &&
            (forceOriginalSource || shouldUseSourceFallback(song))
        currentCoroutineContext().ensureActive()
        val loadingId = if (showLoading) playbackSourceStateStore.beginLoading(keyOf(song)) else null
        return try {
            createMediaItemInternal(song, allowNetwork, excludedCandidates, triggerReason, forceOriginalSource)
        } finally {
            loadingId?.let(playbackSourceStateStore::endLoading)
        }
    }

    private suspend fun createMediaItemInternal(
        song: SongInfo,
        allowNetwork: Boolean,
        excludedCandidates: Set<String>,
        triggerReason: String,
        forceOriginalSource: Boolean,
    ): MediaItem {
        if (!forceOriginalSource && shouldUseSourceFallback(song)) {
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
                if (forceOriginalSource && !playbackMediaCache.isPhysicalCacheReady(song, qualityKey)) {
                    val resolved = playUrlGetter.getUrl(song, choice, allowFallback = true)
                    if (!resolved.url.startsWith("http://") && !resolved.url.startsWith("https://")) {
                        val traceError = resolved.trace?.errorMessage?.takeIf { it.isNotBlank() }
                        throw IllegalStateException(traceError ?: "原音源播放地址获取失败")
                    }
                    val bindKey = resolved.effectiveQualityKey?.let { playUrlGetter.cacheQualityKey(song, it) } ?: qualityKey
                    playbackMediaCache.bindResolvedOrigin(song, bindKey, resolved.url)
                    return playbackMediaCache.mediaItem(song, bindKey)
                }
                playbackMediaCache.mediaItem(song, qualityKey)
            }
        }
    }

    internal fun hasCurrentCacheRoute(
        song: SongInfo,
        item: MediaItem,
        forceOriginalSource: Boolean = false,
    ): Boolean {
        if (song.type == SongType.LOCAL || song.type == SongType.CLOUD || song.isPersonalCloud) return true
        if (isPlaceholderMediaItem(item)) return false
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
            song.type.isPlaybackTrial || shouldUseSourceFallback(song) || !isSourceEnabled(song)
        ) {
            createPlaceholderMediaItem(song)
        } else {
            createMediaItem(song)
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
        if (effectiveChoice is DownloadQualityChoice.MusicService || effectiveChoice is DownloadQualityChoice.KugouLite) {
            playbackMediaCache.prepareOrigin(song, qualityKey)
        }
        return playbackMediaCache.mediaItem(song, qualityKey)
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
        if (coverUri != null) meta.setArtworkUri(coverUri)

        val builder = MediaItem.Builder()
            .setUri(uri)
            .setMediaMetadata(meta.build())
        builder.setMediaId(mediaId ?: keyOf(song))
        return builder.build()
    }
}
