package cn.partialy.pm.player

import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import android.content.Context
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import cn.partialy.pm.lyric.PlaybackLyricParser
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import cn.partialy.pm.audioeffect.AudioEffectsManager
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.player.diagnostic.PlaybackControlSource
import cn.partialy.pm.player.cache.PlaybackMediaCache
import cn.partialy.pm.player.source.ActivePlaybackSourceState
import cn.partialy.pm.player.source.NoAvailableSourceException
import cn.partialy.pm.player.source.PlaybackSourceResolver
import cn.partialy.pm.player.source.PlaybackSourceStateStore
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.player.history.QueueHistoryRepository
import cn.partialy.pm.player.history.QueueHistorySummary
import cn.partialy.pm.player.history.QueueHistorySnapshot
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.player.history.QueueRestoreOptions
import cn.partialy.pm.player.history.toHistorySong
import cn.partialy.pm.player.history.safeQueueCover
import cn.partialy.pm.player.queue.QueueMoveResult
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.fault.PlaybackFaultRecorder
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

sealed class PlaybackUiEvent {
    data class NetworkPoorPaused(val summary: PlaybackErrorSummary? = null) : PlaybackUiEvent()
    data class AutoSwitched(val mode: SettingsPrefs.AutoSwitchListMode) : PlaybackUiEvent()
    data class NoAvailableSource(val message: String) : PlaybackUiEvent()
}

data class PlaybackErrorSummary(
    val songType: String,
    val uriScheme: String,
    val errorCodeName: String,
    val cause: String,
) {
    fun toDebugString(): String =
        "songType=$songType, uriScheme=$uriScheme, errorCodeName=$errorCodeName, cause=$cause"
}

/**
 * 统一播放控制入口（薄 Facade）。
 * 所有 UI / Service 层通过此类操作播放器，内部委托给 PlaylistManager 和 PlayerEngine。
 */
@UnstableApi
@Singleton
class MusicController @Inject constructor(
    @ApplicationContext private val context: Context,
    playbackMediaCache: PlaybackMediaCache,
    playUrlGetter: PlayUrlGetter,
    playbackFallbackProvider: PlaybackFallbackProvider,
    playbackFaultRecorder: PlaybackFaultRecorder,
    audioEffectsManager: AudioEffectsManager,
    val audioAnalysisManager: cn.partialy.pm.audioanalysis.AudioAnalysisManager,
    loveManager: LoveManager,
    private val serviceCoordinator: PlaybackServiceCoordinator,
    playbackSourceResolver: PlaybackSourceResolver,
    private val playbackSourceStateStore: PlaybackSourceStateStore,
    localMediaCovers: cn.partialy.pm.localmedia.LocalMediaCoverRepository,
    private val offlineSongs: cn.partialy.pm.localmedia.OfflineSongIndex,
) {
    private val factory = MediaItemFactory(
        context = context,
        playbackMediaCache = playbackMediaCache,
        playUrlGetter = playUrlGetter,
        playbackSourceResolver = playbackSourceResolver,
        playbackSourceStateStore = playbackSourceStateStore,
        offlineSongs = offlineSongs,
    )
    private val playlistManager = PlaylistManager(factory)
    private val engine: PlayerEngine
    private val playbackScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val playRequestGate = LatestRequestGate()
    private val nfcResolutionGate = LatestRequestGate()

    internal fun beginNfcResolution(): Long = nfcResolutionGate.next()
    internal fun isNfcResolutionCurrent(token: Long): Boolean = !roomActive && nfcResolutionGate.isLatest(token)
    private val playJobLock = Any()
    private val _playbackEvents = MutableSharedFlow<PlaybackUiEvent>(extraBufferCapacity = 1)
    private val _playerEvents = MutableSharedFlow<ExoPlayer>(extraBufferCapacity = 1)
    private var songEndedInterceptor: (() -> Boolean)? = null
    private var streamSongEndedInterceptor: (() -> Boolean)? = null
    private var playJob: Job? = null
    private var replacementGeneration = 0L
    private var replacementPending = false

    val currentLocalPlaybackReference: String?
        get() = engine.currentOfflineFileReference ?: currentSong.value?.takeIf { it.type == SongType.LOCAL }?.id
    private var roomActive = false
    private val historyRepository = QueueHistoryRepository(context)
    private val historyRestoreGate = LatestRequestGate()
    val queueHistoryRevision get() = historyRepository.revision
    private val historyScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var voiceRestoreBlocked: () -> Boolean = { false }
    internal val lyricPlaybackRound get() = playlistManager.lyricPlaybackRound
    private var lyricParserOverride: Pair<Long, PlaybackLyricParser>? = null

    internal fun lyricParserFor(round: Long): PlaybackLyricParser =
        lyricParserOverride?.takeIf { it.first == round }?.second ?: PlaybackLyricParser.DEFAULT

    internal fun selectLyricParser(round: Long, parser: PlaybackLyricParser) {
        if (round == lyricPlaybackRound.value) {
            lyricParserOverride = if (parser == PlaybackLyricParser.DEFAULT) null else round to parser
        }
    }

    internal val isVoiceTakeoverActive get() = engine.isVoiceTakeoverActive
    internal fun setVoiceRestoreGuard(guard: () -> Boolean) { voiceRestoreBlocked = guard }
    internal fun beginVoiceTakeover(cancel: () -> Unit): CommentVoiceTakeover.Token? =
        engine.beginCommentVoice(replacementPending || synchronized(playJobLock) { playJob?.isActive == true }, cancel)
    internal fun endVoiceTakeover(token: CommentVoiceTakeover.Token, restore: Boolean) =
        engine.endCommentVoice(token, restore && !voiceRestoreBlocked())

    init {
        engine = PlayerEngine(
            context = context,
            playlistManager = playlistManager,
            factory = factory,
            fallbackProvider = playbackFallbackProvider,
            playbackMediaCache = playbackMediaCache,
            playbackFaultRecorder = playbackFaultRecorder,
            audioEffectsManager = audioEffectsManager,
            audioAnalysisManager = audioAnalysisManager,
            onNext = { next() },
            onPrevious = { previous() },
            onManualTrackChange = ::cancelDirectPlayRequest,
            onHardPauseObserved = ::cancelPendingDirectPlay,
            onPlaybackEvent = { event -> _playbackEvents.tryEmit(event) },
            onPlayerChanged = { player -> _playerEvents.tryEmit(player) },
            onPlaybackRequested = { serviceCoordinator.ensureStarted("playback") },
            onManualControl = { source -> if (source != PlaybackControlSource.NFC) nfcResolutionGate.invalidate() },
            onSongEnded = {
                songEndedInterceptor?.invoke() == true || streamSongEndedInterceptor?.invoke() == true
            },
            isSongFavorite = { song -> loveManager.isSongInLoveList(song) },
            toggleSongFavorite = { song -> loveManager.toggleLikeStatus(song) },
            playbackSourceStateStore = playbackSourceStateStore,
            localMediaCovers = localMediaCovers,
        )
        engine.init()
        playlistManager.onQueueChanged = {
            if (playlistManager.playList.value.isEmpty()) engine.getStateStore().clear()
            else engine.persistState(force = true)
        }
        playlistManager.captureArchive = ::captureQueueArchive
        playbackScope.launch {
            loveManager.loveListFlow.collect { engine.onFavoriteListChanged() }
        }
        // Service 内部心跳无法发现自身已被销毁；进程仍在实际播放时检查服务令牌。
        playbackScope.launch {
            engine.isPlaying.collectLatest { playing ->
                if (!playing) return@collectLatest
                while (isActive) {
                    delay(30_000L)
                    serviceCoordinator.ensureStarted("playing_health_check")
                }
            }
        }
    }

    /** 供播放页、一起听和播放确认读取当前播放器；MediaSession 由 MusicService 托管 */
    val exoPlayer: ExoPlayer? get() = engine.exoPlayer
    val externalControlPlayer: Player? get() = engine.externalControlPlayer
    val mediaSession: MediaLibrarySession? get() = engine.mediaSession
    internal fun updateBluetoothLyricOutput(output: cn.partialy.pm.bluetoothlyric.BluetoothLyricOutput?): Boolean =
        engine.updateBluetoothLyricOutput(output)

    internal fun restoreOriginalMediaMetadata(forceInvalidate: Boolean = true) =
        engine.restoreOriginalMediaMetadata(forceInvalidate)

    // ==================== 状态（直接转发） ====================

    val currentSong: StateFlow<SongInfo?> get() = playlistManager.currentSong
    val isPlaying: StateFlow<Boolean> get() = engine.isPlaying
    /** 缓冲期间也保留真实播放意图，不能用 isPlaying 推断用户是否暂停。 */
    val playWhenReady: Boolean get() = engine.exoPlayer?.playWhenReady == true
    val playWhenReadyFlow: StateFlow<Boolean> get() = engine.playWhenReadyFlow
    val playList: StateFlow<List<SongInfo>> get() = playlistManager.playList
    val currentIndex: StateFlow<Int> get() = playlistManager.currentIndex
    /** 低频校准快照，绘制端可按当前单调时间读取连续进度。 */
    val playbackClockSnapshot: StateFlow<PlaybackClockSnapshot> get() = engine.playbackClockSnapshot
    val currentPosition: StateFlow<Long> get() = engine.currentPosition
    val duration: StateFlow<Long> get() = engine.duration
    val playbackState: StateFlow<Int> get() = engine.playbackState
    val playNextQueue: StateFlow<List<SongInfo>> get() = playlistManager.playNextQueue
    val playbackEvents: SharedFlow<PlaybackUiEvent> get() = _playbackEvents
    val playerEvents: SharedFlow<ExoPlayer> get() = _playerEvents
    val playbackSourceLoading get() = playbackSourceStateStore.loading
    val activePlaybackSource: StateFlow<ActivePlaybackSourceState?> get() = playbackSourceStateStore.activeSource

    val playbackTuningState get() = engine.playbackTuning.state

    fun setPlaybackTuningEnabled(enabled: Boolean) = engine.playbackTuning.setEnabled(enabled)
    fun setPlaybackSpeedStep(step: Int) = engine.playbackTuning.setSpeedStep(step)
    fun setPlaybackPitchSemitones(semitones: Int) = engine.playbackTuning.setPitchSemitones(semitones)

    fun setListenTogetherActive(active: Boolean) {
        engine.playbackTuning.setRoomActive(active)
        if (roomActive != active) {
            historyRestoreGate.invalidate()
            nfcResolutionGate.invalidate()
        }
        playlistManager.roomActive = active
        roomActive = active
        playbackSourceStateStore.setListenTogetherActive(active)
    }

    // ==================== 播放控制 ====================

    fun ensurePlaybackService(reason: String = "app_foreground") {
        engine.restoreIfPossible()
        serviceCoordinator.ensureStarted(reason)
    }

    /** App 启动或回到前台时立即恢复队列、拉起媒体服务并复位暂停通知的手划抑制。 */
    fun onAppForeground(isColdLaunch: Boolean = false) {
        if (!isColdLaunch) offlineSongs.refreshAvailability()
        engine.restoreIfPossible()
        serviceCoordinator.ensureStarted(if (isColdLaunch) "app_startup" else "app_foreground")
        serviceCoordinator.notifyAppForeground()
    }

    fun isPlayListSource(sourceId: String): Boolean = playlistManager.sourceId == sourceId

    val playlistSourceId: StateFlow<String?> get() = playlistManager.sourceIdFlow

    val isApplyingPlaylistReplacement: Boolean get() = playlistManager.isApplyingPlaylistReplacement

    /** 一起听只订阅成功整列表替换，避免把普通单曲追加误认为切换歌单。 */
    fun setPlaylistReplacementListener(listener: (PlaylistSetResult.Applied) -> Unit) {
        playlistManager.onPlaylistReplaced = listener
    }

    fun togglePlayPause(source: PlaybackControlSource = PlaybackControlSource.APP_UI) {
        historyRestoreGate.invalidate()
        engine.togglePlayPause(source)
    }

    fun playCurrent(source: PlaybackControlSource = PlaybackControlSource.APP_UI) {
        historyRestoreGate.invalidate()
        engine.playCurrent(source)
    }

    fun pauseCurrent(source: PlaybackControlSource = PlaybackControlSource.APP_UI) {
        historyRestoreGate.invalidate()
        engine.pauseCurrent(source)
    }

    /** 本机一起听操作只发送远端命令时，先保留当前设备的手动播放优先级。 */
    fun onLocalManualPlayRequested() = engine.onManualPlayRequested(PlaybackControlSource.APP_UI)

    fun setSongEndedInterceptor(interceptor: (() -> Boolean)?) {
        songEndedInterceptor = interceptor
    }

    /** 供 FM 流式播控使用，与定时关闭 [songEndedInterceptor] 独立共存，避免互相覆盖。 */
    fun setStreamSongEndedInterceptor(interceptor: (() -> Boolean)?) {
        streamSongEndedInterceptor = interceptor
    }

    val playbackContextMode: StateFlow<PlaybackContextMode> get() = engine.playbackContextMode

    fun setPlaybackContextMode(mode: PlaybackContextMode) {
        engine.setPlaybackContextMode(mode)
    }

    fun setNextRequestInterceptor(interceptor: ((manual: Boolean) -> Boolean)?) {
        engine.setNextRequestInterceptor(interceptor)
    }

    fun setPreviousRequestInterceptor(interceptor: ((manual: Boolean) -> Boolean)?) {
        engine.setPreviousRequestInterceptor(interceptor)
    }

    fun replayCurrent() {
        historyRestoreGate.invalidate()
        engine.replayCurrent()
    }

    @Suppress("UNUSED_PARAMETER")
    fun next(auto: Boolean = true) {
        historyRestoreGate.invalidate()
        engine.next(manual = !auto)
    }

    @Suppress("UNUSED_PARAMETER")
    fun previous(auto: Boolean = true) {
        historyRestoreGate.invalidate()
        engine.previous(manual = !auto)
    }

    // ==================== 播放模式 ====================

    fun getPlayMode(): SettingsPrefs.PlayMode = engine.getPlayMode()
    fun togglePlayMode(): SettingsPrefs.PlayMode = engine.togglePlayMode()

    // ==================== 列表操作 ====================

    /**
     * 设置播放列表（在线项只登记逻辑 URI），从 [startIndex] 开始播放。
     * [sourceId] 用于同源检测：同一歌单反复点击不同歌曲时直接 seek，避免重建列表。
     */
    fun setPlayListLazy(
        songs: List<SongInfo>,
        startIndex: Int = 0,
        sourceId: String? = null,
        source: PlaybackControlSource = PlaybackControlSource.APP_UI,
        origin: QueueOriginMetadata = QueueOriginMetadata(sourceId = sourceId),
        forceReplace: Boolean = false,
        archivePrevious: Boolean = true,
    ) {
        cancelDirectPlayRequest()
        historyRestoreGate.invalidate()
        engine.onManualPlayRequested(source)
        engine.invalidatePendingMediaRefresh()
        val requested = songs.getOrNull(startIndex)
        val playableSongs = songs.filter(SongInfo::availableForPlayback)
        val playableStartIndex = requested
            ?.takeIf(SongInfo::availableForPlayback)
            ?.let { target -> playableSongs.indexOfFirst { it.type == target.type && it.id == target.id } }
            ?.takeIf { it >= 0 }
            ?: 0
        val generation = ++replacementGeneration
        replacementPending = true
        playlistManager.setPlayListLazy(
            songs = playableSongs,
            startIndex = playableStartIndex,
            newSourceId = sourceId,
            origin = origin,
            forceReplace = forceReplace,
            archivePrevious = archivePrevious,
        ) { result ->
            if (generation == replacementGeneration) replacementPending = false
            when (result) {
                is PlaylistSetResult.Applied -> {
                    engine.persistState(force = true)
                    engine.ensurePlayableAtIndex(result.startIndex, autoPlay = true)
                }
                PlaylistSetResult.SameSource -> {
                    requested?.takeIf(SongInfo::availableForPlayback)?.let { play(it, source = source) }
                }
                PlaylistSetResult.Failed -> engine.handlePlaybackRequestFailure()
                PlaylistSetResult.Stale -> Unit
            }
        }
    }

    /** NFC 必须应用本次完整歌单，不复用旧同源快照；最终提交前再次检查房间及代次。 */
    internal suspend fun applyNfcPlaylist(
        songs: List<SongInfo>,
        origin: QueueOriginMetadata,
        canApply: () -> Boolean,
    ): Boolean = kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
        if (!canApply() || songs.isEmpty()) {
            continuation.resumeWith(Result.success(false))
            return@suspendCancellableCoroutine
        }
        cancelDirectPlayRequest()
        historyRestoreGate.invalidate()
        engine.onManualPlayRequested(PlaybackControlSource.NFC)
        engine.invalidatePendingMediaRefresh()
        val generation = ++replacementGeneration
        replacementPending = true
        playlistManager.setPlayListLazy(songs, 0, origin.sourceId, origin = origin,
            canApply = { continuation.isActive && canApply() }, forceReplace = true) { result ->
            if (generation == replacementGeneration) replacementPending = false
            val applied = result is PlaylistSetResult.Applied
            if (result is PlaylistSetResult.Applied) {
                engine.persistState(force = true)
                engine.ensurePlayableAtIndex(result.startIndex, autoPlay = true)
            }
            if (continuation.isActive) continuation.resumeWith(Result.success(applied))
        }
    }

    /** 歌手与专辑队列：首批提交成功后，返回可用于后续元数据补全的队列版本。 */
    internal suspend fun replaceArtistQueue(
        songs: List<SongInfo>, startIndex: Int, origin: QueueOriginMetadata,
        canApply: () -> Boolean,
    ): Long? = kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
        if (roomActive || !canApply() || songs.isEmpty()) {
            continuation.resumeWith(Result.success(null))
            return@suspendCancellableCoroutine
        }
        cancelDirectPlayRequest()
        historyRestoreGate.invalidate()
        engine.onManualPlayRequested(PlaybackControlSource.APP_UI)
        engine.invalidatePendingMediaRefresh()
        val generation = ++replacementGeneration
        replacementPending = true
        playlistManager.setPlayListLazy(songs, startIndex, origin.sourceId, origin = origin,
            canApply = { continuation.isActive && generation == replacementGeneration && !roomActive && canApply() },
            forceReplace = true) { result ->
            if (generation == replacementGeneration) replacementPending = false
            if (result is PlaylistSetResult.Applied) {
                engine.persistState(force = true)
                engine.ensurePlayableAtIndex(result.startIndex, autoPlay = true)
            }
            if (continuation.isActive) continuation.resumeWith(Result.success(
                if (result is PlaylistSetResult.Applied) queueRevision else null))
        }
    }

    /** 补充前、准备后均检查队列版本和会话；用户修改队列时旧分页不得落入新队列。 */
    internal suspend fun appendArtistQueue(
        songs: List<SongInfo>, sourceId: String, expectedRevision: Long,
        canApply: () -> Boolean,
    ): Long? = kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
        val valid = {
            continuation.isActive && !roomActive && !replacementPending &&
                isPlayListSource(sourceId) && queueRevision == expectedRevision && canApply()
        }
        if (!valid()) {
            continuation.resumeWith(Result.success(null))
            return@suspendCancellableCoroutine
        }
        playlistManager.appendSongsLazy(songs, onResult = { result ->
            if (result.added.isNotEmpty()) engine.persistState(force = true)
            if (continuation.isActive) {
                val expected = expectedRevision + if (result.added.isNotEmpty()) 1 else 0
                val successful = result.failed.isEmpty() && isPlayListSource(sourceId) && !roomActive && queueRevision == expected && canApply()
                continuation.resumeWith(Result.success(if (successful) queueRevision else null))
            }
        }, canApply = valid)
    }

    /** 仅当当前队列仍属于指定 [sourceId] 且非一起听/替换中时静默追加曲目。 */
    fun appendSongsIfSourceMatches(sourceId: String, songs: List<SongInfo>) {
        val playable = songs.filter(SongInfo::availableForPlayback)
        if (playable.isEmpty()) return
        val canApply = { !roomActive && !replacementPending && isPlayListSource(sourceId) }
        if (!canApply()) return
        playlistManager.appendSongsLazy(
            songs = playable,
            onApplied = { applied -> if (applied) engine.persistState(force = true) },
            canApply = canApply,
        )
    }

    /** 追加歌曲到列表尾部 */
    fun appendSongsLazy(songs: List<SongInfo>) {
        playlistManager.appendSongsLazy(songs.filter(SongInfo::availableForPlayback), onApplied = { applied ->
            if (applied) engine.persistState(force = true)
        })
    }

    fun appendSongsLazyWithResult(songs: List<SongInfo>, onResult: (PlaylistAppendResult) -> Unit) {
        playlistManager.appendSongsLazy(songs, onResult = { result ->
            if (result.added.isNotEmpty()) engine.persistState(force = true)
            onResult(result)
        })
    }

    /** 播放单曲：设置为当前歌曲，不在列表则追加到尾部 */
    fun play(
        songInfo: SongInfo,
        autoPlay: Boolean = true,
        source: PlaybackControlSource = PlaybackControlSource.APP_UI,
    ) {
        if (!songInfo.availableForPlayback) return
        PmLoggerRuntime.getOrNull()?.info(
            category = LogCategory.PLAYBACK,
            eventName = "play_requested",
            fields = mapOf("source" to songInfo.type.name, "auto_play" to autoPlay, "control_source" to source.name.lowercase()),
            source = songInfo.type.name,
            accountScope = PmLoggerRuntime.currentAccountScope(context),
        )
        engine.onManualPlayRequested(source)
        playbackScope.launch {
            try {
                performLatestPlay(songInfo, autoPlay, source)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                error.printStackTrace()
            }
        }
    }

    /**
     * Awaitable playback entrypoint used by synchronized playback flows.
     * Starting another direct play request cancels this request and makes its result ineligible to apply.
     */
    suspend fun playLatest(
        songInfo: SongInfo,
        autoPlay: Boolean = true,
        source: PlaybackControlSource = PlaybackControlSource.APP_UI,
        onApplied: () -> Unit = {},
        canApply: () -> Boolean = { true },
    ): Boolean = if (songInfo.availableForPlayback && canApply()) {
        performLatestPlay(songInfo, autoPlay, source, canApply, onApplied = onApplied)
    } else {
        false
    }

    internal fun requestSwapAndPlayCd(
        currentSong: SongInfo,
        targetSong: SongInfo,
        onResult: (Boolean) -> Unit,
        preserveSourceId: Boolean = false,
    ): Boolean {
        if (roomActive || replacementPending || engine.queueMoveBusy || !targetSong.availableForPlayback) return false
        val currentKey = factory.keyOf(currentSong)
        val revision = queueRevision
        if (!playlistManager.canSwapAndPlayCd(currentKey, factory.keyOf(targetSong), revision)) return false
        playbackScope.launch {
            var applied = false
            try {
                applied = performLatestPlay(
                    targetSong, autoPlay = true, source = PlaybackControlSource.APP_UI,
                    canApply = { !roomActive && !replacementPending && queueRevision == revision },
                    cdSwap = CdQueueSwap(currentKey, revision, preserveSourceId = preserveSourceId),
                )
            } finally {
                onResult(applied)
            }
        }
        return true
    }

    private suspend fun performLatestPlay(
        songInfo: SongInfo,
        autoPlay: Boolean,
        source: PlaybackControlSource,
        canApply: () -> Boolean = { true },
        cdSwap: CdQueueSwap? = null,
        onApplied: () -> Unit = {},
    ): Boolean {
        historyRestoreGate.invalidate()
        engine.onManualPlayRequested(source)
        val mediaToken = engine.invalidatePendingMediaRefresh()
        val currentJob = currentCoroutineContext()[Job]
            ?: error("playLatest requires a coroutine Job")
        val token = synchronized(playJobLock) {
            val nextToken = playRequestGate.next()
            val previous = playJob
            playJob = currentJob
            if (previous !== currentJob) previous?.cancel()
            nextToken
        }
        val isLatest = {
            playRequestGate.isLatest(token) && engine.isMediaRefreshCurrent(mediaToken) && currentJob.isActive && canApply()
        }
        return try {
            val applied = playlistManager.playSingleLatest(
                song = songInfo,
                autoPlay = autoPlay,
                isLatest = isLatest,
                cdSwap = cdSwap,
                onApplied = onApplied,
            )
            if (applied) {
                engine.publishActiveSourceStateIfReady()
                engine.persistState(force = true)
            }
            applied
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (!isLatest()) return false
            error.printStackTrace()
            NoAvailableSourceException.find(error)?.let { noSource ->
                engine.handleNoAvailableSource(noSource, songInfo, autoPlay)
                return false
            }
            if (!cn.partialy.pm.ui.dialog.GuestPlaybackQuotaDialog.handle(error) && autoPlay) engine.handlePlaybackRequestFailure()
            false
        } finally {
            synchronized(playJobLock) {
                if (playJob === currentJob) playJob = null
            }
        }
    }

    fun isOriginalSourceEnabled(song: SongInfo): Boolean =
        engine.isOriginalSourceEnabled(song)

    fun replayCurrentWithOriginalSource(): Boolean =
        engine.replayCurrentWithOriginalSource()

    /** 下一首播放：添加到插播队列（FIFO） */
    fun addPlayNext(songInfo: SongInfo) {
        if (factory.isPlayableWithFallback(songInfo)) {
            playlistManager.addPlayNext(songInfo)
        }
    }

    private fun captureQueueArchive(): (() -> Unit)? {
        if (!playlistManager.queueHistoryEligible || roomActive) return null
        val songs = playlistManager.playList.value
        if (songs.isEmpty()) return null
        val player = engine.exoPlayer
        val current = playlistManager.currentSong.value
        val origin = playlistManager.queueOrigin
        val snapshot = QueueHistorySnapshot(
            QueueHistorySummary(
                id = playlistManager.queueSessionId,
                origin = origin.copy(
                    title = origin.title?.takeIf { it.isNotBlank() } ?: defaultQueueTitle(origin.sourceId),
                    coverUrl = safeQueueCover(origin.coverUrl) ?: safeQueueCover(songs.first().coverUrl),
                ),
                songCount = songs.size,
                currentSongKey = current?.let(::songIdentityKey),
                currentSongName = current?.name,
                positionMs = player?.currentPosition?.coerceAtLeast(0L) ?: 0L,
                playMode = engine.getPlayMode().name,
                createdAt = playlistManager.queueCreatedAt,
                updatedAt = System.currentTimeMillis(),
            ),
            songs.map { it.toHistorySong() },
            playlistManager.playNextQueue.value.map(::songIdentityKey),
        )
        return {
            historyScope.launch {
                runCatching { historyRepository.archive(snapshot) }
                    .onFailure { android.util.Log.w("QueueHistory", "Archive failed", it) }
            }
        }
    }

    private fun defaultQueueTitle(sourceId: String?): String = when {
        sourceId == "local_music" -> "本地音乐"
        sourceId == "download_management" || sourceId == "downloaded_music" -> "已下载歌曲"
        sourceId == "loved_songs" -> "我的收藏"
        sourceId == "daily_recommend" -> "每日推荐"
        sourceId?.startsWith("roam:") == true -> "随听"
        sourceId?.startsWith("home_fm:") == true -> "FM 电台"
        sourceId?.startsWith("personal_cloud_") == true -> "音乐云盘"
        else -> "临时播放队列"
    }

    suspend fun listQueueHistory(): List<QueueHistorySummary> = historyRepository.list()
    suspend fun getQueueHistory(id: String): QueueHistorySnapshot? = historyRepository.get(id)
    suspend fun getQueueHistoryPage(id: String, offset: Int, limit: Int): List<SongInfo> =
        historyRepository.page(id, offset, limit).map { it.toSongInfo() }
    suspend fun deleteQueueHistory(id: String) = historyRepository.delete(id)
    suspend fun clearQueueHistory() = historyRepository.clear()

    fun restoreQueueHistory(id: String, onResult: (Boolean) -> Unit) {
        if (roomActive) { onResult(false); return }
        cancelPendingDirectPlay()
        engine.onManualPlayRequested(PlaybackControlSource.APP_UI)
        engine.invalidatePendingMediaRefresh()
        val token = historyRestoreGate.next()
        val revision = queueRevision
        playbackScope.launch {
            val snapshot = runCatching { historyRepository.get(id) }.getOrNull()
            if (snapshot == null || roomActive || !historyRestoreGate.isLatest(token) || revision != queueRevision) {
                onResult(false)
                return@launch
            }
            val songs = snapshot.restoreSongs().filter(SongInfo::availableForPlayback)
            if (songs.isEmpty()) { onResult(false); return@launch }
            val index = songs.indexOfFirst { songIdentityKey(it) == snapshot.summary.currentSongKey }
            val restore = QueueRestoreOptions(
                sessionId = id,
                createdAt = snapshot.summary.createdAt,
                positionMs = if (index >= 0) snapshot.summary.positionMs else 0L,
                playNextKeys = snapshot.playNextKeys,
            )
            val generation = ++replacementGeneration
            replacementPending = true
            playlistManager.setPlayListLazy(
                songs = songs,
                startIndex = index.coerceAtLeast(0),
                newSourceId = null,
                origin = snapshot.summary.origin,
                restore = restore,
                canApply = { !roomActive && historyRestoreGate.isLatest(token) && revision == queueRevision },
            ) { result ->
                if (generation == replacementGeneration) replacementPending = false
                if (result is PlaylistSetResult.Applied) {
                    val mode = SettingsPrefs.PlayMode.entries.firstOrNull { it.name == snapshot.summary.playMode }
                        ?: SettingsPrefs.PlayMode.Order
                    SettingsPrefs.setPlayMode(context, mode)
                    engine.applyPlayMode(mode)
                    engine.persistState(force = true)
                    engine.ensurePlayableAtIndex(result.startIndex, autoPlay = historyRestoreGate.isLatest(token))
                    historyScope.launch { runCatching { historyRepository.touch(id, System.currentTimeMillis()) } }
                    onResult(true)
                } else onResult(false)
            }
        }
    }

    val queueRevision: Long get() = playlistManager.queueRevision

    fun moveQueueItem(key: String, targetIndex: Int, revision: Long): QueueMoveResult {
        if (roomActive) return QueueMoveResult.RoomActive
        if (replacementPending || engine.queueMoveBusy) {
            return QueueMoveResult.Busy
        }
        return playlistManager.moveQueueItem(key, targetIndex, revision)
    }

    fun movePlayNextItem(key: String, targetIndex: Int, revision: Long): QueueMoveResult {
        if (roomActive) return QueueMoveResult.RoomActive
        return playlistManager.movePlayNextItem(key, targetIndex, revision)
    }

    fun removePlayNextItem(key: String): Boolean = !roomActive && playlistManager.removePlayNextItem(key)

    fun clearPlayNextQueue() {
        if (!roomActive) playlistManager.clearPlayNextQueue()
    }

    fun removeFromPlayList(songInfo: SongInfo, preserveSourceId: Boolean = false) {
        if (currentSong.value?.let { it.type == songInfo.type && it.id == songInfo.id } == true) engine.cancelCommentVoice()
        playlistManager.removeFromPlayList(songInfo, preserveSourceId)
    }

    fun clearPlayList() {
        cancelPendingDirectPlay()
        engine.invalidatePendingMediaRefresh()
        engine.cancelActiveFullCache()
        engine.cancelCommentVoice()
        replacementPending = false
        playlistManager.clearPlayList(engine.getStateStore())
    }

    // ==================== 进度 ====================

    fun currentSmoothPositionMs(): Long = playbackClockSnapshot.value.positionAt()

    fun seekToPositionMs(positionMs: Long) {
        historyRestoreGate.invalidate()
        engine.seekToPositionMs(positionMs)
    }

    fun setPlaying(
        playing: Boolean,
        source: PlaybackControlSource = PlaybackControlSource.APP_UI,
    ) = engine.setPlaying(playing, source)

    fun applyAudioCoexistenceMode(mode: SettingsPrefs.AudioCoexistenceMode) {
        SettingsPrefs.setAudioCoexistenceMode(context, mode)
        engine.applyAudioCoexistenceMode(mode)
    }

    fun currentTrialQualityKey(): String? = engine.currentTrialQualityKey()

    suspend fun switchCurrentSongQuality(choice: DownloadQualityChoice): Boolean =
        engine.switchCurrentSongQuality(choice)

    // ==================== 生命周期 ====================

    fun release() {
        historyRestoreGate.invalidate()
        cancelPendingDirectPlay()
        playbackScope.coroutineContext[Job]?.cancel()
        playlistManager.release()
        engine.release()
    }

    private fun cancelPendingDirectPlay() {
        nfcResolutionGate.invalidate()
        historyRestoreGate.invalidate()
        cancelDirectPlayRequest()
    }

    private fun cancelDirectPlayRequest() {
        synchronized(playJobLock) {
            playRequestGate.invalidate()
            playJob?.cancel()
            playJob = null
        }
    }

    // ==================== 向后兼容 ====================

    /** 等价于 [setPlayListLazy] */
    fun setPlayList(songs: List<SongInfo>) = setPlayListLazy(songs)

    /** 添加到播放列表；autoPlay=true 时等价于 [play] */
    fun addToPlayList(songInfo: SongInfo, autoPlay: Boolean = false) {
        if (autoPlay) play(songInfo) else appendSongsLazy(listOf(songInfo))
    }
}
