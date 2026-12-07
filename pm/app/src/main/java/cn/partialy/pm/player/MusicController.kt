package cn.partialy.pm.player

import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import android.content.Context
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import cn.partialy.pm.audioeffect.AudioEffectsManager
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.diagnostic.PlaybackControlSource
import cn.partialy.pm.player.diagnostic.PlaybackDiagnosticRecorder
import cn.partialy.pm.player.cache.PlaybackMediaCache
import cn.partialy.pm.player.source.ActivePlaybackSourceState
import cn.partialy.pm.player.source.NoAvailableSourceException
import cn.partialy.pm.player.source.PlaybackSourceResolver
import cn.partialy.pm.player.source.PlaybackSourceStateStore
import cn.partialy.pm.utils.SettingsPrefs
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
    playbackDiagnosticRecorder: PlaybackDiagnosticRecorder,
    audioEffectsManager: AudioEffectsManager,
    loveManager: LoveManager,
    private val serviceCoordinator: PlaybackServiceCoordinator,
    playbackSourceResolver: PlaybackSourceResolver,
    private val playbackSourceStateStore: PlaybackSourceStateStore,
) {
    private val factory = MediaItemFactory(
        context = context,
        playbackMediaCache = playbackMediaCache,
        playUrlGetter = playUrlGetter,
        playbackSourceResolver = playbackSourceResolver,
        playbackSourceStateStore = playbackSourceStateStore,
    )
    private val playlistManager = PlaylistManager(factory)
    private val engine: PlayerEngine
    private val playbackScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val playRequestGate = LatestRequestGate()
    private val playJobLock = Any()
    private val _playbackEvents = MutableSharedFlow<PlaybackUiEvent>(extraBufferCapacity = 1)
    private val _playerEvents = MutableSharedFlow<ExoPlayer>(extraBufferCapacity = 1)
    private var songEndedInterceptor: (() -> Boolean)? = null
    private var playJob: Job? = null
    private var replacementGeneration = 0L
    private var replacementPending = false
    private var voiceRestoreBlocked: () -> Boolean = { false }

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
            playbackDiagnosticRecorder = playbackDiagnosticRecorder,
            audioEffectsManager = audioEffectsManager,
            onNext = { next() },
            onPrevious = { previous() },
            onHardPauseObserved = ::cancelPendingDirectPlay,
            onPlaybackEvent = { event -> _playbackEvents.tryEmit(event) },
            onPlayerChanged = { player -> _playerEvents.tryEmit(player) },
            onPlaybackRequested = { serviceCoordinator.ensureStarted("playback") },
            onSongEnded = { songEndedInterceptor?.invoke() == true },
            isSongFavorite = { song -> loveManager.isSongInLoveList(song) },
            toggleSongFavorite = { song -> loveManager.toggleLikeStatus(song) },
            playbackSourceStateStore = playbackSourceStateStore,
        )
        engine.init()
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

    fun setListenTogetherActive(active: Boolean) {
        playbackSourceStateStore.setListenTogetherActive(active)
    }

    // ==================== 播放控制 ====================

    fun ensurePlaybackService() {
        engine.restoreIfPossible()
        serviceCoordinator.ensureStarted("app_foreground")
    }

    fun isPlayListSource(sourceId: String): Boolean = playlistManager.sourceId == sourceId

    val isApplyingPlaylistReplacement: Boolean get() = playlistManager.isApplyingPlaylistReplacement

    /** 一起听只订阅成功整列表替换，避免把普通单曲追加误认为切换歌单。 */
    fun setPlaylistReplacementListener(listener: (PlaylistSetResult.Applied) -> Unit) {
        playlistManager.onPlaylistReplaced = listener
    }

    fun togglePlayPause(source: PlaybackControlSource = PlaybackControlSource.APP_UI) =
        engine.togglePlayPause(source)

    fun playCurrent(source: PlaybackControlSource = PlaybackControlSource.APP_UI) =
        engine.playCurrent(source)

    fun pauseCurrent(source: PlaybackControlSource = PlaybackControlSource.APP_UI) =
        engine.pauseCurrent(source)

    /** 本机一起听操作只发送远端命令时，先保留当前设备的手动播放优先级。 */
    fun onLocalManualPlayRequested() = engine.onManualPlayRequested(PlaybackControlSource.APP_UI)

    fun setSongEndedInterceptor(interceptor: (() -> Boolean)?) {
        songEndedInterceptor = interceptor
    }

    @Suppress("UNUSED_PARAMETER")
    fun next(auto: Boolean = true) = engine.next(manual = !auto)

    @Suppress("UNUSED_PARAMETER")
    fun previous(auto: Boolean = true) = engine.previous(manual = !auto)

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
    ) {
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
        playlistManager.setPlayListLazy(playableSongs, playableStartIndex, sourceId) { result ->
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
    ): Boolean = if (songInfo.availableForPlayback) {
        performLatestPlay(songInfo, autoPlay, source)
    } else {
        false
    }

    private suspend fun performLatestPlay(
        songInfo: SongInfo,
        autoPlay: Boolean,
        source: PlaybackControlSource,
    ): Boolean {
        engine.onManualPlayRequested(source)
        engine.invalidatePendingMediaRefresh()
        val currentJob = currentCoroutineContext()[Job]
            ?: error("playLatest requires a coroutine Job")
        val token = synchronized(playJobLock) {
            val nextToken = playRequestGate.next()
            val previous = playJob
            playJob = currentJob
            if (previous !== currentJob) previous?.cancel()
            nextToken
        }
        return try {
            val applied = playlistManager.playSingleLatest(
                song = songInfo,
                autoPlay = autoPlay,
                isLatest = {
                    playRequestGate.isLatest(token) && currentJob.isActive
                },
            )
            if (applied) {
                engine.publishActiveSourceStateIfReady()
                engine.persistState(force = true)
            }
            applied
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            error.printStackTrace()
            NoAvailableSourceException.find(error)?.let { noSource ->
                engine.handleNoAvailableSource(noSource)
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

    fun removeFromPlayList(songInfo: SongInfo) {
        if (currentSong.value?.let { it.type == songInfo.type && it.id == songInfo.id } == true) engine.cancelCommentVoice()
        playlistManager.removeFromPlayList(songInfo)
    }

    fun clearPlayList() {
        engine.invalidatePendingMediaRefresh()
        engine.cancelActiveFullCache()
        engine.cancelCommentVoice()
        replacementPending = false
        playlistManager.clearPlayList(engine.getStateStore())
    }

    // ==================== 进度 ====================

    fun currentSmoothPositionMs(): Long = playbackClockSnapshot.value.positionAt()

    fun seekToPositionMs(positionMs: Long) = engine.seekToPositionMs(positionMs)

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
        cancelPendingDirectPlay()
        playbackScope.coroutineContext[Job]?.cancel()
        playlistManager.release()
        engine.release()
    }

    private fun cancelPendingDirectPlay() {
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
