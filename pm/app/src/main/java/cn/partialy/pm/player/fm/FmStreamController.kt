package cn.partialy.pm.player.fm

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.fm.FM_REQUEST_FAILED_MESSAGE
import cn.partialy.pm.network.fm.FM_SOURCE_PREFIX
import cn.partialy.pm.network.fm.FmFeedRepository
import cn.partialy.pm.network.fm.FmFetchSpec
import cn.partialy.pm.network.fm.FmSessionDescriptor
import cn.partialy.pm.network.fm.FmSource
import cn.partialy.pm.network.fm.FmStreamMode
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.PlaybackContextMode
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.player.songIdentityKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

sealed interface FmStartResult {
    data object Started : FmStartResult
    data object NeedsExitListenTogether : FmStartResult
    data class Failed(val message: String) : FmStartResult
}

internal interface FmPlaybackGateway {
    val currentSong: StateFlow<SongInfo?>
    val playList: StateFlow<List<SongInfo>>
    val currentIndex: StateFlow<Int>
    val playlistSourceId: StateFlow<String?>
    val isApplyingPlaylistReplacement: Boolean
    fun isInListenTogetherRoom(): Boolean
    suspend fun leaveListenTogetherRoom()
    fun isPlaylistSource(sourceId: String): Boolean
    fun replacePlaylist(
        songs: List<SongInfo>,
        startIndex: Int,
        sourceId: String,
        origin: QueueOriginMetadata,
        forceReplace: Boolean,
        archivePrevious: Boolean,
    )
    fun appendSongsIfSourceMatches(sourceId: String, songs: List<SongInfo>)
    fun setPlaybackContextMode(mode: PlaybackContextMode)
    fun setNextRequestInterceptor(interceptor: ((manual: Boolean) -> Boolean)?)
    fun setPreviousRequestInterceptor(interceptor: ((manual: Boolean) -> Boolean)?)
    fun setStreamSongEndedInterceptor(interceptor: (() -> Boolean)?)
    fun replayCurrentTrack()
}

@OptIn(UnstableApi::class)
private class DefaultFmPlaybackGateway(
    private val musicController: MusicController,
    private val listenTogetherManager: ListenTogetherManager,
) : FmPlaybackGateway {
    override val currentSong: StateFlow<SongInfo?> get() = musicController.currentSong
    override val playList: StateFlow<List<SongInfo>> get() = musicController.playList
    override val currentIndex: StateFlow<Int> get() = musicController.currentIndex
    override val playlistSourceId: StateFlow<String?> get() = musicController.playlistSourceId
    override val isApplyingPlaylistReplacement: Boolean get() = musicController.isApplyingPlaylistReplacement

    override fun isInListenTogetherRoom(): Boolean = listenTogetherManager.isInRoom

    override suspend fun leaveListenTogetherRoom() {
        listenTogetherManager.leaveRoomAndAwait()
    }

    override fun isPlaylistSource(sourceId: String): Boolean =
        musicController.isPlayListSource(sourceId)

    override fun replacePlaylist(
        songs: List<SongInfo>,
        startIndex: Int,
        sourceId: String,
        origin: QueueOriginMetadata,
        forceReplace: Boolean,
        archivePrevious: Boolean,
    ) {
        musicController.setPlayListLazy(
            songs = songs,
            startIndex = startIndex,
            sourceId = sourceId,
            origin = origin,
            forceReplace = forceReplace,
            archivePrevious = archivePrevious,
        )
    }

    override fun appendSongsIfSourceMatches(sourceId: String, songs: List<SongInfo>) {
        musicController.appendSongsIfSourceMatches(sourceId, songs)
    }

    override fun setPlaybackContextMode(mode: PlaybackContextMode) {
        musicController.setPlaybackContextMode(mode)
    }

    override fun setNextRequestInterceptor(interceptor: ((manual: Boolean) -> Boolean)?) {
        musicController.setNextRequestInterceptor(interceptor)
    }

    override fun setPreviousRequestInterceptor(interceptor: ((manual: Boolean) -> Boolean)?) {
        musicController.setPreviousRequestInterceptor(interceptor)
    }

    override fun setStreamSongEndedInterceptor(interceptor: (() -> Boolean)?) {
        musicController.setStreamSongEndedInterceptor(interceptor)
    }

    override fun replayCurrentTrack() {
        musicController.replayCurrent()
    }
}

/**
 * 首页 FM 流式播控引擎：
 * - `SINGLE_FETCH`（Y 私人 FM / 跑步 BPM）：每次仅维持 1 首，下一曲/不喜欢/播完自动拉新并保留历史；
 * - `BATCH_REFILL`（K 场景/频道、Y 场景）：剩余 <= 2 首后台静默续拉追加；
 * - `SIMILAR_SNOWBALL`（Q 相似漫游）：剩余 <= 2 首以当前播放曲目为新种子滚雪球续拉；
 * - `FIXED_BATCH`（Y 每日风格 30 首）：常规播放；
 * - 外部切换歌单时自动失活，绝不误拦正常播控。
 */
@Singleton
class FmStreamController internal constructor(
    private val feedRepository: FmFeedRepository,
    private val playbackGateway: FmPlaybackGateway,
    mainDispatcher: CoroutineDispatcher,
) {
    @Inject
    @OptIn(UnstableApi::class)
    constructor(
        feedRepository: FmFeedRepository,
        musicController: MusicController,
        listenTogetherManager: ListenTogetherManager,
    ) : this(
        feedRepository = feedRepository,
        playbackGateway = DefaultFmPlaybackGateway(musicController, listenTogetherManager),
        mainDispatcher = Dispatchers.Main.immediate,
    )

    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)

    private val _activeSession = MutableStateFlow<FmSessionDescriptor?>(null)
    val activeSession: StateFlow<FmSessionDescriptor?> = _activeSession.asStateFlow()

    private val _isFetchingNext = MutableStateFlow(false)
    val isFetchingNext: StateFlow<Boolean> = _isFetchingNext.asStateFlow()

    private val _canGoPrevious = MutableStateFlow(false)
    val canGoPrevious: StateFlow<Boolean> = _canGoPrevious.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private var activeSpec: FmFetchSpec? = null
    private var pendingStartSourceId: String? = null
    private var stationOffset: Int = 0
    private var sessionGeneration: Long = 0L
    private var refillInFlight = false
    private var fetchJob: Job? = null
    private var refillJob: Job? = null

    private val history = ArrayDeque<SongInfo>(MAX_HISTORY_SIZE)
    private val seenKeys = LinkedHashSet<String>()

    init {
        playbackGateway.setNextRequestInterceptor(::handleNextRequest)
        playbackGateway.setPreviousRequestInterceptor(::handlePreviousRequest)
        playbackGateway.setStreamSongEndedInterceptor(::handleSongEnded)
        scope.launch {
            playbackGateway.playlistSourceId.collect { sourceId ->
                val current = _activeSession.value ?: return@collect
                if (sourceId == pendingStartSourceId) {
                    pendingStartSourceId = null
                    return@collect
                }
                if (sourceId != current.sourceId && sourceId != null && !sourceId.startsWith(FM_SOURCE_PREFIX)) {
                    deactivateSession()
                } else if (sourceId != null && sourceId != current.sourceId) {
                    deactivateSession()
                }
            }
        }
        scope.launch {
            combine(
                playbackGateway.currentIndex,
                playbackGateway.playList,
                playbackGateway.playlistSourceId,
            ) { idx, list, sourceId ->
                Triple(idx, list, sourceId)
            }.collect { (idx, list, sourceId) ->
                val session = _activeSession.value ?: return@collect
                if (sourceId != session.sourceId || list.isEmpty()) return@collect
                if (session.mode == FmStreamMode.BATCH_REFILL || session.mode == FmStreamMode.SIMILAR_SNOWBALL) {
                    val remaining = (list.size - 1) - idx
                    if (remaining <= REFILL_THRESHOLD) {
                        triggerBackgroundRefill(session, list)
                    }
                }
            }
        }
    }

    fun isSessionActiveFor(sourceId: String?): Boolean {
        val current = _activeSession.value ?: return false
        return sourceId == current.sourceId
    }

    suspend fun startSession(
        spec: FmFetchSpec,
        initialSongs: List<SongInfo>? = null,
        startIndex: Int = 0,
        skipListenTogetherCheck: Boolean = false,
    ): FmStartResult {
        if (!skipListenTogetherCheck && playbackGateway.isInListenTogetherRoom()) {
            return FmStartResult.NeedsExitListenTogether
        }
        val descriptor = spec.toDescriptor()
        val generation = ++sessionGeneration
        fetchJob?.cancel()
        refillJob?.cancel()
        refillInFlight = false
        _lastError.value = null

        val wasExternalQueue = playbackGateway.playlistSourceId.value?.startsWith(FM_SOURCE_PREFIX) != true
        val songs = if (!initialSongs.isNullOrEmpty()) {
            initialSongs
        } else {
            _isFetchingNext.value = true
            val pageResult = try {
                feedRepository.fetchPage(spec, offset = 0)
            } finally {
                if (generation == sessionGeneration) _isFetchingNext.value = false
            }
            val page = pageResult.getOrElse { error ->
                if (error is CancellationException) throw error
                val msg = error.message?.takeIf(String::isNotBlank) ?: FM_REQUEST_FAILED_MESSAGE
                _lastError.value = msg
                return FmStartResult.Failed(msg)
            }
            if (generation != sessionGeneration) return FmStartResult.Failed("请求已过期")
            if (page.songs.isEmpty()) {
                val msg = "当前频道暂无可播放曲目"
                _lastError.value = msg
                return FmStartResult.Failed(msg)
            }
            stationOffset = page.nextOffset ?: page.songs.size
            page.songs
        }

        if (initialSongs != null && spec is FmFetchSpec.KgStation) {
            stationOffset = songs.size
        }

        history.clear()
        _canGoPrevious.value = false
        seenKeys.clear()
        songs.forEach { rememberSeen(it) }

        activeSpec = spec
        pendingStartSourceId = if (playbackGateway.playlistSourceId.value == descriptor.sourceId) null else descriptor.sourceId
        _activeSession.value = descriptor
        playbackGateway.setPlaybackContextMode(spec.source.toPlaybackContextMode())

        val safeSongs = if (spec.mode == FmStreamMode.SINGLE_FETCH) {
            listOf(songs[startIndex.coerceIn(0, songs.lastIndex)])
        } else {
            songs
        }
        val safeStartIndex = if (spec.mode == FmStreamMode.SINGLE_FETCH) {
            0
        } else {
            startIndex.coerceIn(0, safeSongs.lastIndex)
        }

        playbackGateway.replacePlaylist(
            songs = safeSongs,
            startIndex = safeStartIndex,
            sourceId = descriptor.sourceId,
            origin = QueueOriginMetadata(
                sourceId = descriptor.sourceId,
                title = descriptor.title,
                coverUrl = safeSongs[safeStartIndex].coverUrl,
            ),
            forceReplace = true,
            archivePrevious = wasExternalQueue,
        )
        return FmStartResult.Started
    }

    suspend fun confirmExitListenTogetherAndStart(
        spec: FmFetchSpec,
        initialSongs: List<SongInfo>? = null,
        startIndex: Int = 0,
    ): FmStartResult {
        playbackGateway.leaveListenTogetherRoom()
        return startSession(spec, initialSongs, startIndex, skipListenTogetherCheck = true)
    }

    /**
     * 单曲 FM 手动切下一曲 / 不喜欢。
     */
    fun skipToNextSingle(dislike: Boolean = false): Boolean {
        val session = _activeSession.value ?: return false
        val spec = activeSpec ?: return false
        if (session.mode != FmStreamMode.SINGLE_FETCH) return false
        if (!playbackGateway.isPlaylistSource(session.sourceId) && pendingStartSourceId != session.sourceId) {
            deactivateSession()
            return false
        }
        fetchNextSingleInternal(session, spec, pushHistory = !dislike)
        return true
    }

    /**
     * 单曲 FM 回听上一首历史。
     */
    fun previousInStream(): Boolean {
        val session = _activeSession.value ?: return false
        if (session.mode != FmStreamMode.SINGLE_FETCH) return false
        val prevSong = history.removeLastOrNull() ?: return false
        _canGoPrevious.value = history.isNotEmpty()
        pendingStartSourceId = if (playbackGateway.playlistSourceId.value == session.sourceId) null else session.sourceId
        playbackGateway.replacePlaylist(
            songs = listOf(prevSong),
            startIndex = 0,
            sourceId = session.sourceId,
            origin = QueueOriginMetadata(
                sourceId = session.sourceId,
                title = session.title,
                coverUrl = prevSong.coverUrl,
            ),
            forceReplace = true,
            archivePrevious = false,
        )
        return true
    }

    fun deactivateSession() {
        sessionGeneration++
        fetchJob?.cancel()
        fetchJob = null
        refillJob?.cancel()
        refillJob = null
        refillInFlight = false
        pendingStartSourceId = null
        activeSpec = null
        _activeSession.value = null
        _isFetchingNext.value = false
        playbackGateway.setPlaybackContextMode(PlaybackContextMode.NORMAL)
    }

    private fun handleNextRequest(manual: Boolean): Boolean {
        val session = _activeSession.value ?: return false
        val spec = activeSpec ?: return false
        if (!playbackGateway.isPlaylistSource(session.sourceId) && pendingStartSourceId != session.sourceId) {
            deactivateSession()
            return false
        }
        if (session.mode != FmStreamMode.SINGLE_FETCH) return false
        fetchNextSingleInternal(session, spec, pushHistory = true)
        return true
    }

    private fun handlePreviousRequest(manual: Boolean): Boolean {
        val session = _activeSession.value ?: return false
        if (!playbackGateway.isPlaylistSource(session.sourceId) && pendingStartSourceId != session.sourceId) {
            deactivateSession()
            return false
        }
        // 当前仅网易 FM 单曲流（SINGLE_FETCH）需要拦截上一曲：有历史回听，无历史从头重播当前曲目。
        if (session.source != FmSource.Y || session.mode != FmStreamMode.SINGLE_FETCH) return false
        if (!previousInStream()) {
            playbackGateway.replayCurrentTrack()
        }
        return true
    }

    private fun FmSource.toPlaybackContextMode(): PlaybackContextMode = when (this) {
        FmSource.K -> PlaybackContextMode.FM_KG
        FmSource.Y -> PlaybackContextMode.FM_WY
        FmSource.Q -> PlaybackContextMode.FM_QQ
    }

    private fun handleSongEnded(): Boolean {
        val session = _activeSession.value ?: return false
        val spec = activeSpec ?: return false
        // 队列替换（如 clearMediaItems）或空队列瞬间触发的 STATE_ENDED 绝不能误判为播完拉新
        if (playbackGateway.isApplyingPlaylistReplacement ||
            playbackGateway.playList.value.isEmpty() ||
            pendingStartSourceId != null
        ) {
            return false
        }
        if (!playbackGateway.isPlaylistSource(session.sourceId)) {
            deactivateSession()
            return false
        }
        if (session.mode != FmStreamMode.SINGLE_FETCH) return false
        fetchNextSingleInternal(session, spec, pushHistory = true)
        return true
    }

    private fun fetchNextSingleInternal(
        session: FmSessionDescriptor,
        spec: FmFetchSpec,
        pushHistory: Boolean,
    ) {
        if (fetchJob?.isActive == true) return
        val generation = sessionGeneration
        val current = playbackGateway.currentSong.value
        _isFetchingNext.value = true
        _lastError.value = null
        fetchJob = scope.launch {
            try {
                var picked: SongInfo? = null
                var fallback: SongInfo? = null
                var lastFailure: Throwable? = null
                for (attempt in 0..SINGLE_DEDUP_RETRIES) {
                    val pageResult = feedRepository.fetchPage(spec, offset = 0)
                    val page = pageResult.getOrElse { err ->
                        lastFailure = err
                        null
                    }
                    val candidate = page?.songs?.firstOrNull()
                    if (candidate != null) {
                        if (fallback == null) fallback = candidate
                        if (songIdentityKey(candidate) !in seenKeys) {
                            picked = candidate
                            break
                        }
                    }
                }
                val nextSong = picked ?: fallback
                if (generation != sessionGeneration) return@launch
                if (nextSong == null) {
                    _lastError.value = lastFailure?.message?.takeIf(String::isNotBlank)
                        ?: if (lastFailure != null) FM_REQUEST_FAILED_MESSAGE else "暂未拉取到下一首"
                    return@launch
                }
                if (pushHistory && current != null) {
                    pushHistorySong(current)
                }
                rememberSeen(nextSong)
                pendingStartSourceId = if (playbackGateway.playlistSourceId.value == session.sourceId) null else session.sourceId
                playbackGateway.replacePlaylist(
                    songs = listOf(nextSong),
                    startIndex = 0,
                    sourceId = session.sourceId,
                    origin = QueueOriginMetadata(
                        sourceId = session.sourceId,
                        title = session.title,
                        coverUrl = nextSong.coverUrl,
                    ),
                    forceReplace = true,
                    archivePrevious = false,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (generation == sessionGeneration) {
                    _lastError.value = error.message?.takeIf(String::isNotBlank) ?: FM_REQUEST_FAILED_MESSAGE
                }
            } finally {
                if (generation == sessionGeneration) {
                    _isFetchingNext.value = false
                }
            }
        }
    }

    private fun triggerBackgroundRefill(session: FmSessionDescriptor, currentList: List<SongInfo>) {
        if (refillInFlight) return
        val spec = activeSpec ?: return
        val generation = sessionGeneration
        refillInFlight = true
        refillJob = scope.launch {
            try {
                val targetSpec = if (session.mode == FmStreamMode.SIMILAR_SNOWBALL) {
                    val seed = playbackGateway.currentSong.value ?: currentList.lastOrNull() ?: return@launch
                    FmFetchSpec.QqSimilar(seed)
                } else {
                    spec
                }
                val page = feedRepository.fetchPage(
                    spec = targetSpec,
                    offset = if (spec is FmFetchSpec.KgStation) stationOffset else 0,
                ).getOrNull() ?: return@launch
                if (generation != sessionGeneration) return@launch
                if (spec is FmFetchSpec.KgStation && page.nextOffset != null) {
                    stationOffset = page.nextOffset
                }
                val fresh = page.songs.filterNot { songIdentityKey(it) in seenKeys }
                if (fresh.isNotEmpty() && playbackGateway.isPlaylistSource(session.sourceId)) {
                    fresh.forEach(::rememberSeen)
                    playbackGateway.appendSongsIfSourceMatches(session.sourceId, fresh)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                if (generation == sessionGeneration) {
                    refillInFlight = false
                }
            }
        }
    }

    private fun pushHistorySong(song: SongInfo) {
        val key = songIdentityKey(song)
        history.removeAll { songIdentityKey(it) == key }
        history.addLast(song)
        while (history.size > MAX_HISTORY_SIZE) {
            history.removeFirst()
        }
        _canGoPrevious.value = history.isNotEmpty()
    }

    private fun rememberSeen(song: SongInfo) {
        val key = songIdentityKey(song)
        seenKeys.add(key)
        while (seenKeys.size > MAX_SEEN_KEYS) {
            val first = seenKeys.firstOrNull() ?: break
            seenKeys.remove(first)
        }
    }

    companion object {
        const val MAX_HISTORY_SIZE = 30
        const val MAX_SEEN_KEYS = 240
        const val REFILL_THRESHOLD = 2
        const val SINGLE_DEDUP_RETRIES = 2
    }
}
