package cn.partialy.pm.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.media3.common.C
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import cn.partialy.pm.player.tuning.PlaybackTuningController
import cn.partialy.pm.player.tuning.TuningApplyResult
import cn.partialy.pm.player.tuning.TuningBlockReason
import cn.partialy.pm.player.tuning.TuningParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.LibraryResult
import androidx.media3.common.MediaMetadata
import com.google.common.collect.ImmutableList
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import cn.partialy.pm.audioeffect.AudioEffectsRenderersFactory
import cn.partialy.pm.audioeffect.AudioEffectsManager
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.R
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.MusicServicePlaybackQuality
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.personalcloud.isPersonalCloud
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.player.cache.MUSIC_SERVICE_CACHE_SEPARATOR
import cn.partialy.pm.player.cache.PlaybackMediaCache
import cn.partialy.pm.player.source.ActivePlaybackSourceState
import cn.partialy.pm.player.source.NoAvailableSourceException
import cn.partialy.pm.player.source.PlaybackSourceErrorClassifier
import cn.partialy.pm.player.source.PlaybackSourceStateStore
import cn.partialy.pm.player.diagnostic.Media3ReasonNames
import cn.partialy.pm.player.diagnostic.PlaybackControlSource
import cn.partialy.pm.statusbarlyric.StatusBarLyricPrefs
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.fault.PlaybackFaultRecorder
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

/**
 * 播放引擎：管理 ExoPlayer / MediaSession 生命周期、事件监听、进度追踪、
 * 播放模式切换、状态持久化，以及按需 URL 解析。
 *
 * [onNext] / [onPrevious] 由 MusicController 注入；
 * [onHardPauseObserved] 用于撤销 MusicController 内仍未落地的直接播放请求；
 * [onSongEnded] 仅报告自然播放完成；
 * [isSongFavorite] / [toggleSongFavorite] 由 MusicController 绑定收藏模块，供媒体通知按钮使用。
 */
@UnstableApi
class PlayerEngine(
    private val context: Context,
    private val playlistManager: PlaylistManager,
    private val factory: MediaItemFactory,
    private val fallbackProvider: PlaybackFallbackProvider,
    private val playbackMediaCache: PlaybackMediaCache,
    private val playbackFaultRecorder: PlaybackFaultRecorder,
    private val audioEffectsManager: AudioEffectsManager,
    private val audioAnalysisManager: cn.partialy.pm.audioanalysis.AudioAnalysisManager,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
    private val onManualTrackChange: () -> Unit,
    private val onHardPauseObserved: () -> Unit,
    private val onPlaybackEvent: (PlaybackUiEvent) -> Unit,
    private val onPlayerChanged: (ExoPlayer) -> Unit,
    private val onPlaybackRequested: () -> Unit = {},
    private val onManualControl: (PlaybackControlSource) -> Unit = {},
    private val onSongEnded: () -> Boolean,
    private val isSongFavorite: (SongInfo) -> Boolean,
    private val toggleSongFavorite: (SongInfo) -> Boolean,
    private val playbackSourceStateStore: PlaybackSourceStateStore = PlaybackSourceStateStore(),
    private val localMediaCovers: cn.partialy.pm.localmedia.LocalMediaCoverRepository,
) {
    var exoPlayer: ExoPlayer? = null
        private set
    var externalControlPlayer: Player? = null
        private set
    var mediaSession: MediaLibrarySession? = null
        private set

    private var lastMediaButtonState: MediaButtonState? = null
    private var localArtworkJob: Job? = null
    private var artworkPlayer: ExoPlayer? = null
    private var artworkItem: MediaItem? = null
    private var artworkRevision = -1L
    private var replacingLocalArtwork = false
    private var lyricPrefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying = _isPlaying.asStateFlow()
    private val _playWhenReadyFlow = MutableStateFlow(false)
    val playWhenReadyFlow = _playWhenReadyFlow.asStateFlow()
    private val _playbackState = MutableStateFlow(Player.STATE_IDLE)
    val playbackState = _playbackState.asStateFlow()

    private val _currentPosition = MutableStateFlow(0L)
    val currentPosition = _currentPosition.asStateFlow()

    private val _duration = MutableStateFlow(0L)
    val duration = _duration.asStateFlow()

    private val stateStore = PlayerStateStore(context)
    private var lastPersistAtMs = 0L
    private var restoreAttempted = false
    private var restoreJob: Job? = null
    private val resumptionGate = LatestRequestGate()
    private var resumptionInFlight = 0
    private var lastFailurePauseAtMs = 0L
    private var lastManualNextAtMs = 0L
    private var lastManualPreviousAtMs = 0L
    private var lastSeekDiscontinuityAtMs = 0L
    private var progressUpdateJob: Job? = null
    private var released = false
    internal val playbackTuning = PlaybackTuningController(
        SettingsPrefs.getPlaybackTuningConfig(context),
        { SettingsPrefs.setPlaybackTuningConfig(context, it) },
        ::applyPlaybackTuning,
    )

    private fun applyPlaybackTuning(target: TuningParameters): TuningApplyResult {
        val player = exoPlayer ?: return TuningApplyResult(null, TuningBlockReason.PLAYER_UNAVAILABLE)
        fun actual() = player.playbackParameters.let { TuningParameters(it.speed, it.pitch) }
        if (!player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) {
            return TuningApplyResult(actual(), TuningBlockReason.UNSUPPORTED)
        }
        return try {
            val params = PlaybackParameters(target.speed, target.pitch)
            if (player.playbackParameters != params) player.playbackParameters = params
            val applied = actual()
            TuningApplyResult(applied, if (applied == target) TuningBlockReason.NONE else TuningBlockReason.UNSUPPORTED)
        } catch (error: RuntimeException) {
            Log.w("PlayerEngine", "Playback tuning failed", error)
            runCatching { player.playbackParameters = PlaybackParameters.DEFAULT }
            TuningApplyResult(actual(), TuningBlockReason.APPLY_FAILED)
        }
    }

    private val playbackClock = PlaybackClock()
    val playbackClockSnapshot = playbackClock.snapshot
    private var usingAudioEffectsRenderer = false
    private var audioEffectsRendererDisabledForSession = false
    private val audioRendererRetryKeys = mutableSetOf<String>()
    private val cacheSyncJob = SupervisorJob()
    private val cacheSyncScope = CoroutineScope(cacheSyncJob + Dispatchers.IO)
    private val engineJob = SupervisorJob()
    private val engineScope = CoroutineScope(engineJob + Dispatchers.Main.immediate)
    private val mediaRefreshGate = LatestRequestGate()
    private var mediaRefreshJob: Job? = null
    private val prewarmGate = LatestRequestGate()
    private var prewarmJob: Job? = null
    private var lastPrewarmAttemptKey: String? = null
    private var lastPrewarmAttemptAtMs = 0L
    private val prewarmedCloudItems = java.util.Collections.synchronizedMap(java.util.WeakHashMap<MediaItem, PrewarmedCloudStamp>())
    private var hardPauseRevision = 0L
    private val transitionGuard = DeferredRefreshTransitionGuard()
    private val commentVoiceTakeover = CommentVoiceTakeover()
    private var commentVoiceBlocked = false
    private var qualitySwitchPending = false
    private var manuallySelectedQualityItem: MediaItem? = null
    @Volatile internal var currentOfflineFileReference: String? = null
        private set
    private var lastQualityRebind: Pair<String, Long>? = null
    private val noSourceSkipGuard = NoSourceSkipGuard()
    private var fallbackAttemptSongKey: String? = null
    private val failedFallbackCandidates = LinkedHashSet<String>()
    private var fallbackContinuationCount = 0
    private var currentSourceStateGeneration = 0L
    private var forceOriginalSourceSongKey: String? = null
    private var prematureEndRecoverySongKey: String? = null
    private var prematureEndRecoveryCount = 0
    private var activeFullCacheKey: String? = null
    private var playbackHitRound = 0L
    private var lastHitRecordedToken: String? = null
    @Volatile
    private var preCachedHitRoundKey: String? = null
    private val _playbackContextMode = MutableStateFlow(PlaybackContextMode.NORMAL)
    val playbackContextMode: StateFlow<PlaybackContextMode> = _playbackContextMode.asStateFlow()
    private var nextRequestInterceptor: ((manual: Boolean) -> Boolean)? = null
    private var previousRequestInterceptor: ((manual: Boolean) -> Boolean)? = null
    val isVoiceTakeoverActive: Boolean get() = commentVoiceTakeover.active
    internal fun cancelCommentVoice() = commentVoiceTakeover.invalidate()

    fun setPlaybackContextMode(mode: PlaybackContextMode) {
        if (_playbackContextMode.value == mode) return
        _playbackContextMode.value = mode
        (mediaSession?.player as? BluetoothLyricSessionPlayer)?.notifyPlaybackContextModeChanged()
    }

    fun setNextRequestInterceptor(interceptor: ((manual: Boolean) -> Boolean)?) {
        nextRequestInterceptor = interceptor
    }

    fun setPreviousRequestInterceptor(interceptor: ((manual: Boolean) -> Boolean)?) {
        previousRequestInterceptor = interceptor
    }

    internal fun beginCommentVoice(pending: Boolean, cancel: () -> Unit): CommentVoiceTakeover.Token? {
        if (commentVoiceBlocked) return null
        val player = exoPlayer
        val token = commentVoiceTakeover.begin(player, playlistManager.currentSong.value?.let(factory::keyOf),
            pending || qualitySwitchPending || mediaRefreshJob?.isActive == true, cancel) ?: return null
        if (token.wasPlaying && player != null) {
            audioCoexistenceController.cancelPendingResume()
            markControlRequest("pause", PlaybackControlSource.VOICE_COMMENT)
            player.pause()
        }
        return token
    }

    internal fun endCommentVoice(token: CommentVoiceTakeover.Token, restore: Boolean) {
        val player = exoPlayer
        val shouldRestore = commentVoiceTakeover.end(token, player, playlistManager.currentSong.value?.let(factory::keyOf),
            restore && !commentVoiceBlocked && mediaRefreshJob?.isActive != true)
        if (shouldRestore && player != null) {
            markControlRequest("play", PlaybackControlSource.VOICE_COMMENT)
            player.play()
        }
    }
    private var pendingControlContext: PendingControlContext? = null
    private val handledPauseRequestIds = LinkedHashSet<String>()
    private val playbackAudioAttributes = AudioAttributes.Builder()
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .setUsage(C.USAGE_MEDIA)
        .build()
    private data class PendingControlContext(
        val requestId: String,
        val action: String,
        val source: PlaybackControlSource,
        val controllerPackage: String = "",
        val expectedPlayWhenReady: Boolean,
        val createdAtElapsed: Long,
    )

    private data class PrewarmedCloudStamp(
        val resolvedAtElapsedMs: Long,
        val accountGeneration: Long,
    )

    private data class MediaButtonState(
        val songKey: String,
        val favoriteEnabled: Boolean,
        val liked: Boolean,
        val lyricEnabled: Boolean,
    )

    private val audioCoexistenceController = AudioCoexistenceController(
        context = context,
        isPlaybackActive = {
            exoPlayer?.let { it.playWhenReady || it.isPlaying } == true
        },
        pausePlayback = {
            cancelCommentVoice()
            exoPlayer?.pause()
        },
        resumePlayback = {
            cancelCommentVoice()
            markControlRequest(
                action = "play",
                source = PlaybackControlSource.AUDIO_COEXISTENCE,
                reason = "coexistence_blocker_cleared",
            )
            exoPlayer?.play()
        },
        onSnapshotChanged = { snapshot ->
            commentVoiceBlocked = snapshot.blocking || snapshot.cjActive
            if (commentVoiceBlocked) cancelCommentVoice()
        },
    )

    /** 由 MusicController 在构造后调用 */
    fun init() {
        playlistManager.performPreparedSeek = ::performPreparedSeek
        initPlayer()
        observeMediaButtonState()
        engineScope.launch {
            localMediaCovers.versions.collect { refreshLocalNotificationArtwork() }
        }
        engineScope.launch {
            playlistManager.currentSong.collect { refreshLocalNotificationArtwork() }
        }
    }

    /** Only replace MediaMetadata of the existing item; preserve URI/config, position and playWhenReady. */
    private fun refreshLocalNotificationArtwork() {
        val player = exoPlayer ?: return
        val index = player.currentMediaItemIndex
        val item = player.currentMediaItem
        val song = playlistManager.playList.value.getOrNull(index)
        if (song == null || song.type != SongType.LOCAL || item == null ||
            item.mediaId != factory.keyOf(song) || factory.isPlaceholderMediaItem(item)) {
            localArtworkJob?.cancel()
            artworkPlayer = null; artworkItem = null; artworkRevision = -1
            return
        }
        val revision = localMediaCovers.version(song.id)
        if (artworkPlayer === player && artworkItem == item && artworkRevision == revision) return
        artworkPlayer = player; artworkItem = item; artworkRevision = revision
        localArtworkJob?.cancel()
        localArtworkJob = engineScope.launch {
            try {
                val bytes = localMediaCovers.notificationArt(song)
                if (exoPlayer !== player || player.currentMediaItemIndex != index ||
                    player.currentMediaItem != item || localMediaCovers.version(song.id) != revision) return@launch
                val updated = LocalNotificationArtwork.replace(item,bytes) ?: return@launch
                artworkItem = updated
                replacingLocalArtwork = true
                try { player.replaceMediaItem(index,updated) } finally { replacingLocalArtwork = false }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                artworkItem = null
                Log.w(TAG,"本地媒体封面更新失败",e)
            }
        }
    }

    /** 通知按钮图标跟随当前歌曲、收藏态、播放态和状态栏歌词开关变化。 */
    private fun observeMediaButtonState() {
        engineScope.launch {
            playlistManager.currentSong.collect { refreshMediaButtonPreferences() }
        }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener {
            _, _ -> refreshMediaButtonPreferences(force = true)
        }
        lyricPrefListener = listener
        StatusBarLyricPrefs.prefs(context).registerOnSharedPreferenceChangeListener(listener)
    }

    fun getStateStore(): PlayerStateStore = stateStore

    // ==================== ExoPlayer / MediaSession 初始化 ====================

    private fun initPlayer() {
        replacePlayer(
            useAudioEffectsRenderer = shouldUseAudioEffectsRenderer(),
            mediaItems = emptyList(),
            startIndex = 0,
            startPositionMs = 0L,
        )
        audioCoexistenceController.applyMode(SettingsPrefs.getAudioCoexistenceMode(context))
    }

    private fun buildPlayer(useAudioEffectsRenderer: Boolean): ExoPlayer {
        val builder = ExoPlayer.Builder(context)
            // 规避 Media3 1.11.1 默认开启动态调度导致的 currentPosition 休眠冻结回归（androidx/media#3286），升级至 1.12.0+ 后可移除。
            .experimentalSetDynamicSchedulingEnabled(false)
        if (useAudioEffectsRenderer) {
            builder.setTrackSelector(androidx.media3.exoplayer.trackselection.DefaultTrackSelector(context).apply {
                setParameters(buildUponParameters().setTunnelingEnabled(false)
                    .setAudioOffloadPreferences(androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.DEFAULT))
            })
            builder.setRenderersFactory(
                AudioEffectsRenderersFactory(
                    context,
                    audioEffectsManager,
                    audioAnalysisManager,
                ),
            )
        }
        if (!useAudioEffectsRenderer) {
            audioAnalysisManager.nativeFallback()
            builder.setRenderersFactory(
                androidx.media3.exoplayer.DefaultRenderersFactory(context)
                    .setEnableAudioOutputPlaybackParameters(false),
            )
        }
        return builder
            .setMediaSourceFactory(playbackMediaCache.mediaSourceFactory())
            .setAudioAttributes(
                playbackAudioAttributes,
                SettingsPrefs.getAudioCoexistenceMode(context) == SettingsPrefs.AudioCoexistenceMode.Off,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
            .apply {
                applyPlayModeToPlayer(this, SettingsPrefs.getPlayMode(context))
                addListener(playerListener)
            }
    }

    private fun replacePlayer(
        useAudioEffectsRenderer: Boolean,
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ExoPlayer {
        val oldPlayer = exoPlayer
        val oldSession = mediaSession
        // 缓存由进程级播放引擎共享，重建时不关闭仍被新旧播放器引用的缓存。
        oldPlayer?.removeListener(playerListener)
        oldPlayer?.pause()
        audioEffectsManager.release()

        if (!useAudioEffectsRenderer) audioEffectsManager.beginSink(nativeFallback = true)
        val player = buildPlayer(useAudioEffectsRenderer)
        audioAnalysisManager.setPlaying(false)
        audioAnalysisManager.setSpeed(player.playbackParameters.speed)
        usingAudioEffectsRenderer = useAudioEffectsRenderer
        if (mediaItems.isNotEmpty()) {
            player.setMediaItems(
                mediaItems,
                startIndex.coerceIn(0, mediaItems.lastIndex),
                startPositionMs.coerceAtLeast(0L),
            )
        }
        exoPlayer = player
        playbackTuning.reapply()
        _playWhenReadyFlow.value = player.playWhenReady
        playlistManager.exoPlayer = player
        transitionGuard.reset()
        cancelNextTrackPrewarm(clearAttempt = true)
        prewarmedCloudItems.clear()

        externalControlPlayer = PlaybackIntentForwardingPlayer(
            player = player,
            onPlayRequested = {
                onManualPlayRequested(PlaybackControlSource.EXTERNAL_DIRECT_PLAYER)
                markControlRequest("play", PlaybackControlSource.EXTERNAL_DIRECT_PLAYER)
            },
            onPauseRequested = {
                cancelCommentVoice()
                val context = if (player.playWhenReady) {
                    markControlRequest("pause", PlaybackControlSource.EXTERNAL_DIRECT_PLAYER)
                } else {
                    null
                }
                handleHardPauseRequest(
                    reason = "explicit_pause_external_direct_player",
                    source = PlaybackControlSource.EXTERNAL_DIRECT_PLAYER,
                    handledRequestId = context?.requestId,
                )
            },
        )
        // 会话 id 固定，不随播放器重建变化，避免系统侧把它当成新会话而丢失媒体卡片和续播状态；
        // 通知封面由 Media3 按 MediaMetadata.artworkUri 加载，不再依赖通知适配器单独取图。
        val sessionPlayer = BluetoothLyricSessionPlayer(
            player = requireNotNull(externalControlPlayer),
            playbackContextModeProvider = { _playbackContextMode.value },
        )
        if (oldSession == null) {
            mediaSession = MediaLibrarySession.Builder(context, sessionPlayer, sessionCallback)
                .setId(SESSION_ID)
                .setBitmapLoader(androidx.media3.session.CacheBitmapLoader(DataSourceBitmapLoader(context)))
                .setMediaButtonPreferences(buildMediaButtonPreferences())
                .build()
        } else {
            oldSession.setPlayer(sessionPlayer)
            oldPlayer?.release()
        }
        lastMediaButtonState = null
        refreshMediaButtonPreferences(force = true)
        updateProgressSnapshot(player, newMedia = true)
        onPlayerChanged(player)
        return player
    }

    private fun shouldUseAudioEffectsRenderer(): Boolean =
        !audioEffectsRendererDisabledForSession &&
            AudioRendererPolicy.shouldUseAudioEffectsRenderer(audioEffectsManager.state.value)

    private fun retryWithNativeRendererIfNeeded(error: PlaybackException): Boolean {
        if (!usingAudioEffectsRenderer || !AudioRendererPolicy.isAudioRendererError(error)) return false
        val player = exoPlayer ?: return false
        val mediaItems = (0 until player.mediaItemCount).map { index -> player.getMediaItemAt(index) }
        if (mediaItems.isEmpty()) return false
        val startIndex = player.currentMediaItemIndex.coerceIn(0, mediaItems.lastIndex)
        val song = playlistManager.playList.value.getOrNull(startIndex)
        val retryKey = song?.let { factory.keyOf(it) } ?: "index:$startIndex"
        if (!audioRendererRetryKeys.add(retryKey)) return false

        audioEffectsRendererDisabledForSession = true
        val startPositionMs = player.currentPosition.coerceAtLeast(0L)
        val shouldPlay = desiredAutoPlay(player)
        Log.w(TAG, "Retry playback with native renderer: ${buildPlaybackErrorSummary(error)?.toDebugString()}")
        val replacement = replacePlayer(
            useAudioEffectsRenderer = false,
            mediaItems = mediaItems,
            startIndex = startIndex,
            startPositionMs = startPositionMs,
        )
        replacement.prepare()
        if (shouldPlay) {
            clearStalePauseControlContext()
            replacement.play()
        } else {
            replacement.pause()
        }
        persistState(force = true)
        return true
    }

    // ==================== Player.Listener ====================

    private val playerListener = object : Player.Listener {

        /**
         * 媒体项切换回调。
         * 自然播完（顺序/随机 AUTO 及单曲循环 REPEAT）时优先消费插播队列：把队首歌曲插入目标位置并跳转播放。
         */
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            super.onMediaItemTransition(mediaItem, reason)
            currentOfflineFileReference = factory.localCopyReference(mediaItem)
            if (manuallySelectedQualityItem?.mediaId != mediaItem?.mediaId) manuallySelectedQualityItem = null
            if (replacingLocalArtwork && reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) return
            if (commentVoiceTakeover.active) cancelCommentVoice()
            cancelNextTrackPrewarm(clearAttempt = true)
            val player = exoPlayer ?: return
            val previousIndex = playlistManager.currentIndex.value
            syncPlaybackCacheAt(previousIndex)
            playbackHitRound += 1L
            preCachedHitRoundKey = null
            val newIndex = player.currentMediaItemIndex
            probePreCachedForCurrentRound(newIndex, playbackHitRound)
            val newSong = playlistManager.playList.value.getOrNull(newIndex)
            val newSongKey = newSong?.let(factory::keyOf)
            val shouldContinuePlaying = desiredAutoPlay(player)
            if (newSongKey != fallbackAttemptSongKey) {
                resetSourceFallbackAttempt(newSongKey)
            }
            if (newSongKey != prematureEndRecoverySongKey) {
                prematureEndRecoverySongKey = newSongKey
                prematureEndRecoveryCount = 0
            }
            val songEndedNaturally = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                playlistManager.beginLyricPlaybackRound()
                if (mediaItem != null) prewarmedCloudItems.remove(mediaItem)
            }
            if (songEndedNaturally && onSongEnded()) {
                player.pause()
                playlistManager.updateCurrentIndex(newIndex)
                if (newIndex != previousIndex) syncPlaybackCacheAt(newIndex)
                persistState(force = true)
                return
            }

            if (songEndedNaturally && playlistManager.hasPlayNext()) {
                val song = playlistManager.dequeuePlayNext()!!
                val requestedIndex = if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                    newIndex + 1
                } else {
                    newIndex
                }
                val targetIndex = playlistManager.placePlayNextAt(requestedIndex, song)
                val targetKey = factory.keyOf(song)
                if (targetKey != fallbackAttemptSongKey) {
                    resetSourceFallbackAttempt(targetKey)
                }
                if (targetKey != prematureEndRecoverySongKey) {
                    prematureEndRecoverySongKey = targetKey
                    prematureEndRecoveryCount = 0
                }
                playlistManager.updateCurrentIndex(targetIndex)
                if (targetIndex != previousIndex) syncPlaybackCacheAt(targetIndex)
                if (needsDeferredRefreshAt(player, targetIndex)) {
                    pauseForInternalTransition(player)
                } else if (player.currentMediaItemIndex != targetIndex) {
                    performPreparedSeek(player, targetIndex, 0L)
                }
                ensurePlayableAtIndex(targetIndex, autoPlay = shouldContinuePlaying)
                return
            }

            playlistManager.updateCurrentIndex(newIndex)
            if (newIndex != previousIndex) syncPlaybackCacheAt(newIndex)
            when (reason) {
                Player.MEDIA_ITEM_TRANSITION_REASON_SEEK,
                Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
                Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT,
                -> {
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK &&
                        transitionGuard.consumePreparedSeekTransition(newIndex)
                    ) {
                        publishActiveSourceStateIfReady()
                        return
                    }
                    pauseBeforeDeferredRefresh(player, newIndex)
                    ensurePlayableAtIndex(newIndex, autoPlay = shouldContinuePlaying)
                }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            _playWhenReadyFlow.value = playWhenReady
            if (playWhenReady) onPlaybackRequested()
            val now = SystemClock.elapsedRealtime()
            val currentContext = pendingControlContext
            val matchedContext = currentContext?.takeIf {
                it.expectedPlayWhenReady == playWhenReady &&
                    now - it.createdAtElapsed <= CONTROL_CONTEXT_TTL_MS
            }
            val handledPauseContext = currentContext?.takeIf {
                shouldTreatAsHandledExplicitPauseCallback(
                    context = it,
                    playWhenReady = playWhenReady,
                    reason = reason,
                    nowElapsed = now,
                )
            }
            val effectiveContext = matchedContext ?: handledPauseContext
            if (effectiveContext === currentContext) {
                pendingControlContext = null
            }
            val isInternalTransitionPause = effectiveContext == null && transitionGuard.consumeInternalPause(
                playWhenReady = playWhenReady,
                isUserRequestReason = reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
            )
            val source = when {
                effectiveContext != null -> effectiveContext.source
                isInternalTransitionPause -> PlaybackControlSource.INTERNAL_TRANSITION
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ->
                    PlaybackControlSource.AUDIO_FOCUS
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY ->
                    PlaybackControlSource.AUDIO_BECOMING_NOISY
                else -> PlaybackControlSource.EXTERNAL_DIRECT_PLAYER
            }
            if (source != PlaybackControlSource.VOICE_COMMENT &&
                source != PlaybackControlSource.INTERNAL_TRANSITION
            ) {
                cancelCommentVoice()
            }
            if (source == PlaybackControlSource.VOICE_COMMENT ||
                source == PlaybackControlSource.INTERNAL_TRANSITION
            ) {
                return
            }
            handleObservedPlayIntent(
                playWhenReady = playWhenReady,
                reason = reason,
                source = source,
                hardPauseAlreadyHandled = effectiveContext?.let {
                    it.action == "pause" && consumeHandledPauseRequest(it.requestId)
                } == true,
            )
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            audioAnalysisManager.setPlaying(isPlaying)
            if (isPlaying && commentVoiceTakeover.active) cancelCommentVoice()
            _isPlaying.value = isPlaying
            if (isPlaying) {
                noSourceSkipGuard.reset()
                onPlaybackRequested()
                audioCoexistenceController.onPlaybackStarted()
                recordPlaybackCacheHitIfEligible()
                startProgressUpdate()
            } else {
                stopProgressUpdate()
            }
        }


        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) cancelCommentVoice()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                resumptionGate.invalidate()
                cancelCommentVoice()
                lastSeekDiscontinuityAtMs = SystemClock.elapsedRealtime()
            }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (player !== exoPlayer || released) return
            if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                currentOfflineFileReference = factory.localCopyReference(player.currentMediaItem)
            }
            if (events.contains(Player.EVENT_AVAILABLE_COMMANDS_CHANGED) &&
                playbackTuning.state.value.reason == TuningBlockReason.UNSUPPORTED &&
                player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)
            ) playbackTuning.reapply()
            if (events.contains(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)) {
                player.playbackParameters.let { playbackTuning.observeActual(TuningParameters(it.speed, it.pitch)) }
            }
            if (events.containsAny(Player.EVENT_TIMELINE_CHANGED,Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                refreshLocalNotificationArtwork()
            }
            val newMedia = events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) && !replacingLocalArtwork
            val discontinuity = events.contains(Player.EVENT_POSITION_DISCONTINUITY)
            if (events.contains(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)) {
                audioAnalysisManager.setSpeed(player.playbackParameters.speed)
            }
            val playingChanged = events.contains(Player.EVENT_IS_PLAYING_CHANGED)
            if (newMedia || discontinuity || playingChanged || events.containsAny(
                    Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_TIMELINE_CHANGED,
                    Player.EVENT_AVAILABLE_COMMANDS_CHANGED,
                )
            ) {
                updateProgressSnapshot(player, resetPosition = discontinuity, newMedia = newMedia)
                if (discontinuity || (playingChanged && !player.isPlaying)) persistState(force = false)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            cancelCommentVoice()
            super.onPlayerError(error)
            val player = exoPlayer
            val currentItem = player?.currentMediaItem
            val song = player?.let { playlistManager.playList.value.getOrNull(it.currentMediaItemIndex) }
            val songKey = song?.let(factory::keyOf)
            val isPlaceholderError = cn.partialy.pm.player.cache.PlaceholderMediaException.find(error) != null ||
                factory.isPlaceholderMediaItem(currentItem)
            val ignoredByRefresh = transitionGuard.shouldIgnorePlayerError(
                isPlaceholder = isPlaceholderError,
                errorSongKey = songKey,
            )
            if (ignoredByRefresh) return
            if (isPlaceholderError) {
                val shouldPlay = desiredAutoPlay(player)
                if (player != null && song != null && shouldPlay) {
                    val targetIndex = player.currentMediaItemIndex
                    pauseBeforeDeferredRefresh(player, targetIndex)
                    ensurePlayableAtIndex(targetIndex, autoPlay = true)
                }
                return
            }
            NoAvailableSourceException.find(error)?.let { noSource ->
                handleNoAvailableSource(noSource, song, autoPlay = desiredAutoPlay(player))
                return
            }
            if (cn.partialy.pm.ui.dialog.GuestPlaybackQuotaDialog.handle(error)) {
                exoPlayer?.pause()
                return
            }
            if (player != null && currentItem != null && factory.isLocalCopyMediaItem(currentItem)) {
                if (retryWithNativeRendererIfNeeded(error)) return
                factory.markLocalCopyFailed(currentItem)
                ensurePlayableAtIndex(player.currentMediaItemIndex, desiredAutoPlay(player), skipLocalCopy = true)
                return
            }
            if (recoverEffectiveQuality(error)) return
            val forceOriginal = isForceOriginalSource(songKey)
            if (player != null && song != null && song.type !in setOf(SongType.LOCAL, SongType.CLOUD) && !song.isPersonalCloud &&
                currentItem?.let { !factory.isPlaceholderMediaItem(it) && !factory.hasCurrentCacheRoute(song, it, forceOriginalSource = forceOriginal) } == true) {
                ensurePlayableAtIndex(player.currentMediaItemIndex, desiredAutoPlay(player))
                return
            }
            if (recoverWithSourceFallbackContinuation(error)) return
            val summary = buildPlaybackErrorSummary(error)
            recordPlaybackFailure(error, summary)
            logPlaybackFailure(summary)
            PmLoggerRuntime.getOrNull()?.log(
                category = LogCategory.PLAYBACK,
                level = LogLevel.ERROR,
                eventName = "player_error",
                message = error.message ?: error.errorCodeName,
                fields = mapOf(
                    "error_code_name" to error.errorCodeName,
                    "song_source" to (song?.type?.name ?: ""),
                ),
                outcome = "failed",
                source = song?.type?.name,
                errorCode = error.errorCodeName,
                accountScope = PmLoggerRuntime.currentAccountScope(context),
                throwable = error,
            )
            if (retryWithNativeRendererIfNeeded(error)) return
            if (forceOriginal) {
                player?.pause()
                persistState(force = true)
                val message = error.cause?.message?.takeIf { it.isNotBlank() }
                    ?: error.message?.takeIf { it.isNotBlank() }
                    ?: summary?.cause?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.player_source_switch_original_fetch_failed)
                onPlaybackEvent(PlaybackUiEvent.NoAvailableSource(message))
                return
            }
            handlePlaybackFailureAndSkip(error, summary)
        }

        @SuppressLint("SwitchIntDef")
        override fun onPlaybackStateChanged(playbackState: Int) {
            _playbackState.value = playbackState
            when (playbackState) {
                Player.STATE_BUFFERING,
                Player.STATE_READY,
                Player.STATE_ENDED,
                -> syncPlaybackCacheAt(playlistManager.currentIndex.value)
            }
            if (playbackState == Player.STATE_READY) {
                _isPlaying.value = exoPlayer?.isPlaying == true
                publishActiveSourceStateIfReady()
                scheduleFullCacheForCurrentSong()
            }
            val endedAfterRecentSeek = SystemClock.elapsedRealtime() - lastSeekDiscontinuityAtMs <
                MANUAL_END_SEEK_GUARD_MS
            if (playbackState == Player.STATE_ENDED && !endedAfterRecentSeek) {
                val activePlayer = exoPlayer
                if (playlistManager.isApplyingPlaylistReplacement || activePlayer == null || activePlayer.mediaItemCount == 0) {
                    return
                }
                if (recoverFromPrematureEnded()) return
                if (onSongEnded()) activePlayer.pause()
            }
        }
    }

    /** A successful server downgrade already consumed its quota. Rebind the returned URL,
     * never issue a second request merely to put the same bytes under a different key. */
    private fun recoverEffectiveQuality(error: Throwable): Boolean {
        val changed = cn.partialy.pm.network.api.PlaybackQualityChangedException.find(error) ?: return false
        val player = exoPlayer ?: return false
        val index = player.currentMediaItemIndex
        val song = playlistManager.playList.value.getOrNull(index) ?: return false
        if (changed.songKey != factory.keyOf(song) || changed.accountGeneration != cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration) return false
        val identity = factory.keyOf(song) + "|" + changed.effectiveKey
        val now = SystemClock.elapsedRealtime()
        if (lastQualityRebind?.let { it.first == identity && now - it.second < 10_000L } == true) return false
        lastQualityRebind = identity to now
        val token = mediaRefreshGate.next()
        val pauseRevision = hardPauseRevision
        val position = player.currentPosition.coerceAtLeast(0L)
        val shouldPlay = desiredAutoPlay(player)
        val account = cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
        val songKey = factory.keyOf(song)
        transitionGuard.beginDeferredRefresh(token, songKey, shouldPlay)
        mediaRefreshJob?.cancel()
        mediaRefreshJob = engineScope.launch {
            try {
                val item = withContext(Dispatchers.IO) {
                    if (changed.shouldRefreshPolicy) {
                        factory.refreshPlaybackPolicy(force = true)
                    }
                    check(account == cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration)
                    factory.createEffectiveMediaItem(song, changed.effectiveKey, changed.resolvedUrl)
                }
                val index = resolveQueueIndex(player, songKey) ?: return@launch
                if (!mediaRefreshGate.isLatest(token) || player !== exoPlayer ||
                    player.currentMediaItemIndex != index || playlistManager.playList.value.getOrNull(index)?.let(factory::keyOf) != songKey ||
                    account != cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration) return@launch
                replaceMediaItemAndRefreshCurrent(index, item, position)
                player.seekTo(index, position)
                player.prepare()
                if (shouldPlay && pauseRevision == hardPauseRevision) {
                    clearStalePauseControlContext()
                    player.play()
                } else {
                    player.pause()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "Playback quality rebind failed", failure)
                if (mediaRefreshGate.isLatest(token) && player === exoPlayer) player.pause()
            } finally {
                transitionGuard.endDeferredRefresh(token)
            }
        }
        return true
    }

    private fun recordPlaybackFailure(error: PlaybackException, summary: PlaybackErrorSummary?) {
        val player = exoPlayer ?: return
        val song = playlistManager.playList.value.getOrNull(player.currentMediaItemIndex) ?: return
        if (song.type == SongType.LOCAL || song.type == SongType.CLOUD || song.isPersonalCloud) return
        val currentMediaItem = player.currentMediaItem
        val resolvedUrl = currentMediaItem?.localConfiguration?.uri?.toString().orEmpty()
        val quality = currentMediaItem
            ?.let { runCatching { playbackMediaCache.qualityKeyOf(song, it) }.getOrNull() }
            ?: runCatching { factory.playbackQualityKeyOf(song) }
                .getOrNull()
                ?.takeIf(String::isNotBlank)
            ?: "unknown"
        CoroutineScope(Dispatchers.IO).launch {
            playbackFaultRecorder.recordPlayerFailure(
                song = song,
                resolvedUrl = resolvedUrl,
                quality = quality,
                trace = null,
                error = error,
                diagnosticSummary = summary?.toDebugString().orEmpty(),
            )
        }
    }

    private fun buildPlaybackErrorSummary(error: Throwable?): PlaybackErrorSummary? {
        val player = exoPlayer
        val index = player?.currentMediaItemIndex ?: playlistManager.currentIndex.value
        val song = playlistManager.playList.value.getOrNull(index)
        if (song == null && error == null) return null
        val uri = player?.currentMediaItem?.localConfiguration?.uri?.toString()
            .orEmpty()
            .ifBlank { song?.id.orEmpty() }
        return PlaybackErrorSummary(
            songType = song?.type?.name ?: "UNKNOWN",
            uriScheme = uriSchemeOf(uri),
            errorCodeName = (error as? PlaybackException)?.errorCodeName
                ?: error?.javaClass?.simpleName
                ?: "unknown",
            cause = summarizeCause(error),
        )
    }

    private fun logPlaybackFailure(summary: PlaybackErrorSummary?) {
        if (summary == null) return
        Log.w(TAG, "Playback failure: ${summary.toDebugString()}")
    }

    private fun uriSchemeOf(value: String): String {
        val separator = value.indexOf(':')
        return if (separator > 0) value.substring(0, separator).lowercase() else "none"
    }

    private fun summarizeCause(error: Throwable?): String {
        var target = error
        while (target?.cause != null) {
            target = target.cause
        }
        if (target == null) return "unknown"
        val type = target.javaClass.name
        val message = target.message?.takeIf { it.isNotBlank() }
        return limitDiagnostic(if (message == null) type else "$type: $message")
    }

    private fun limitDiagnostic(value: String): String =
        if (value.length <= MAX_DIAGNOSTIC_LENGTH) value else value.take(MAX_DIAGNOSTIC_LENGTH)

    // ==================== MediaSession.Callback ====================

    private val sessionCallback = object : MediaLibrarySession.Callback {
        // 普通浏览只提供空根；系统最近播放树由 Media3 内部处理，不公开个人歌单或真实 URI。
        override fun onGetLibraryRoot(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(
            LibraryResult.ofItem(MediaItem.Builder().setMediaId("pm_library_root")
                .setMediaMetadata(MediaMetadata.Builder().setIsBrowsable(true).setIsPlayable(false).build())
                .build(), params)
        )

        override fun onGetChildren(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String,
            page: Int, pageSize: Int, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            if (parentId == "pm_library_root") Futures.immediateFuture(LibraryResult.ofItemList(emptyList(), params))
            else Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))


        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val result = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            val pauseRevision = hardPauseRevision
            val token = if (isForPlayback) resumptionGate.next() else null
            val job = engineScope.launch {
                if (isForPlayback) resumptionInFlight++
                try {
                    check(!released && this@PlayerEngine.mediaSession === mediaSession)
                    if (!isForPlayback) {
                        // 开机卡片只读取本地快照，不准备播放器、不签发云盘地址。
                        val song = playlistManager.currentSong.value ?: withContext(Dispatchers.IO) {
                            stateStore.load()?.let { state -> state.songs.getOrNull(state.currentIndex)?.toSongInfo() }
                        }
                        check(song != null && song.availableForPlayback) { "No saved song" }
                        val item = MediaItem.Builder().setMediaId("pm_recent")
                            .setMediaMetadata(MediaMetadata.Builder().setTitle(song.name).setArtist(song.artist)
                                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).setIsBrowsable(false).setIsPlayable(true).build())
                            .build()
                        result.set(MediaSession.MediaItemsWithStartPosition(listOf(item), 0, 0L))
                        return@launch
                    }
                    restoreIfPossible(prepareCurrent = false)
                    restoreJob?.join()
                    val player = exoPlayer
                    check(!released && player != null && this@PlayerEngine.mediaSession === mediaSession)
                    check(token != null && resumptionGate.isLatest(token) && hardPauseRevision == pauseRevision && !player.playWhenReady)
                    val songs = playlistManager.playList.value
                    check(player.mediaItemCount > 0 && player.mediaItemCount == songs.size) { "No saved queue" }
                    val index = player.currentMediaItemIndex.coerceIn(0, player.mediaItemCount - 1)
                    val song = songs[index]
                    val position = player.currentPosition.coerceAtLeast(0L)
                    val items = (0 until player.mediaItemCount).map(player::getMediaItemAt).toMutableList()
                    // 真正续播时重新生成当前媒体项，尤其是已过期的云盘签名链接。
                    items[index] = withContext(Dispatchers.IO) { factory.createMediaItem(song, triggerReason = "resumption") }
                    check(!released && exoPlayer === player && this@PlayerEngine.mediaSession === mediaSession &&
                        resumptionGate.isLatest(token) && hardPauseRevision == pauseRevision &&
                        !player.playWhenReady && playlistManager.playList.value == songs &&
                        player.currentMediaItemIndex == index) { "Playback intent changed" }
                    result.set(MediaSession.MediaItemsWithStartPosition(items, index, position))
                } catch (error: Exception) {
                    result.setException(error)
                } finally {
                    if (isForPlayback) resumptionInFlight--
                }
            }
            result.addListener({ if (result.isCancelled) job.cancel() }, com.google.common.util.concurrent.MoreExecutors.directExecutor())
            return result
        }

        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            if (intent.action == Intent.ACTION_MEDIA_BUTTON) {
                val keyEvent = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
                if (keyEvent?.action == KeyEvent.ACTION_DOWN) {
                    // 冷启动队列尚未恢复时交给 Media3 的续播回调，而非吞掉播放键。
                    if (exoPlayer?.mediaItemCount == 0 && keyEvent.keyCode in setOf(
                            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) return false
                    when (keyEvent.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_NEXT -> {
                            if (keyEvent.repeatCount == 0) next(manual = true)
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                            if (keyEvent.repeatCount == 0) previous(manual = true)
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PLAY -> {
                            if (keyEvent.repeatCount == 0) {
                                playCurrent(
                                    source = PlaybackControlSource.MEDIA_BUTTON,
                                    controllerPackage = controllerInfo.packageName,
                                )
                            }
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                            if (keyEvent.repeatCount == 0) {
                                pauseCurrent(
                                    source = PlaybackControlSource.MEDIA_BUTTON,
                                    controllerPackage = controllerInfo.packageName,
                                )
                            }
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                            if (keyEvent.repeatCount == 0) {
                                togglePlayPause(
                                    source = PlaybackControlSource.MEDIA_BUTTON,
                                    controllerPackage = controllerInfo.packageName,
                                )
                            }
                            return true
                        }
                    }
                }
            }
            return false
        }

        @Deprecated("Media3 deprecated this hook, but it is still needed to keep system controls on the app entrypoint.")
        override fun onPlayerCommandRequest(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            playerCommand: Int,
        ): Int {
            if (playerCommand in setOf(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_MEDIA_ITEM, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD,
                    Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_STOP)) cancelCommentVoice()
            return when (playerCommand) {
                Player.COMMAND_SET_SPEED_AND_PITCH -> SessionResult.RESULT_ERROR_PERMISSION_DENIED
                Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> {
                    next(manual = true)
                    SessionResult.RESULT_INFO_SKIPPED
                }
                Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> {
                    previous(manual = true)
                    SessionResult.RESULT_INFO_SKIPPED
                }
                Player.COMMAND_PLAY_PAUSE -> {
                    super.onPlayerCommandRequest(session, controller, playerCommand)
                }
                else -> super.onPlayerCommandRequest(session, controller, playerCommand)
            }
        }

        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.ConnectionResult> {
            // Media3 1.11 的旧 onConnect 默认返回空命令占位结果，不能再从 super.onConnect 派生。
            // 保持原有可信控制器边界；通知控制器为本进程 UID，亦使用完整的可信默认权限。
            if (!controller.isTrusted && controller.uid != android.os.Process.myUid()) {
                return Futures.immediateFuture(MediaSession.ConnectionResult.reject())
            }
            val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .add(Player.COMMAND_PLAY_PAUSE)
                .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                .remove(Player.COMMAND_SET_SPEED_AND_PITCH)
                .build()
            // SET_MEDIA_ITEM 仍用于 Media3 最近播放恢复，onSetMediaItems 拒绝任意外部 URI。
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(SessionCommand(ACTION_NOTIFICATION_TOGGLE_FAVORITE, Bundle.EMPTY))
                .add(SessionCommand(ACTION_NOTIFICATION_TOGGLE_LYRIC, Bundle.EMPTY))
                .build()
            return Futures.immediateFuture(
                MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                    .setAvailablePlayerCommands(playerCommands)
                    .setAvailableSessionCommands(sessionCommands)
                    .setMediaButtonPreferences(buildMediaButtonPreferences())
                    .build()
            )
        }

        override fun onPostConnect(session: MediaSession, controller: MediaSession.ControllerInfo) {
            // 使用统一布局，重连时也同步当前收藏与歌词状态。
            refreshMediaButtonPreferences(force = true)
        }

        override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                ACTION_NOTIFICATION_TOGGLE_FAVORITE -> {
                    val song = playlistManager.currentSong.value
                    if (song != null) {
                        engineScope.launch {
                            val liked = withContext(Dispatchers.IO) { toggleSongFavorite(song) }
                            refreshMediaButtonPreferences(force = true)
                            recordNotificationCommand("toggle_favorite", controller, liked.toString())
                        }
                    }
                }
                ACTION_NOTIFICATION_TOGGLE_LYRIC -> {
                    val config = StatusBarLyricPrefs.read(context)
                    StatusBarLyricPrefs.write(context, config.copy(enabled = !config.enabled))
                    refreshMediaButtonPreferences(force = true)
                    recordNotificationCommand("toggle_status_bar_lyric", controller, (!config.enabled).toString())
                }
                else -> return super.onCustomCommand(session, controller, customCommand, args)
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onSetMediaItems(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            if (mediaItems.size == 1 && mediaItems[0].mediaId in setOf("pm_recent", "androidx.media3.session.recent.item")) {
                return onPlaybackResumption(session, controller, true)
            }
            // 外部不能直接替换 PM 业务队列或传入任意 URI。
            return Futures.immediateFailedFuture(UnsupportedOperationException("External queue replacement is not supported"))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> =
            Futures.immediateFailedFuture(UnsupportedOperationException("External queue insertion is not supported"))
    }

    // ==================== 媒体通知按钮 ====================

    /**
     * 只下发收藏和状态栏歌词两个按钮；上一曲 / 播放暂停 / 下一曲由 Media3 按 playerCommands
     * 自动生成，避免重复追加导致通知 action 超过系统显示上限。
     */
    private fun buildMediaButtonPreferences(): List<CommandButton> {
        val song = playlistManager.currentSong.value
        val canFavorite = song != null && MusicSourceRuntime.can(song.type, MusicCapability.FAVORITE)
        val liked = song != null && isSongFavorite(song)
        val lyricEnabled = StatusBarLyricPrefs.isEnabled(context)
        return listOf(
            notificationButton(
                action = ACTION_NOTIFICATION_TOGGLE_FAVORITE,
                icon = if (liked) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24,
                label = context.getString(
                    if (liked) R.string.song_more_cancel_favorite else R.string.song_more_favorite
                ),
                enabled = canFavorite,
                slot = CommandButton.SLOT_BACK_SECONDARY,
            ),
            notificationButton(
                action = ACTION_NOTIFICATION_TOGGLE_LYRIC,
                icon = if (lyricEnabled) R.drawable.ic_notification_lyric_enabled_24 else R.drawable.ic_notification_lyric_disabled_24,
                label = context.getString(
                    if (lyricEnabled) R.string.notification_action_hide_lyric
                    else R.string.notification_action_show_lyric
                ),
                slot = CommandButton.SLOT_FORWARD_SECONDARY,
            ),
        )
    }

    private fun notificationButton(
        action: String,
        icon: Int,
        label: String,
        slot: Int,
        enabled: Boolean = true,
    ): CommandButton = CommandButton.Builder()
        .setSessionCommand(SessionCommand(action, Bundle.EMPTY))
        .setCustomIconResId(icon)
        .setDisplayName(label)
        .setEnabled(enabled)
        .setSlots(slot, CommandButton.SLOT_OVERFLOW)
        .build()

    /** 收藏列表在播放页等外部入口变化时，由 MusicController 调用同步通知图标。 */
    fun onFavoriteListChanged() = refreshMediaButtonPreferences(force = true)

    /** 状态相同则不下发，避免播放进度更新时反复重建通知。 */
    private fun refreshMediaButtonPreferences(force: Boolean = false) {
        val session = mediaSession ?: return
        val song = playlistManager.currentSong.value
        val state = MediaButtonState(
            songKey = song?.let { "${it.type.name}:${it.id}" }.orEmpty(),
            favoriteEnabled = song != null && MusicSourceRuntime.can(song.type, MusicCapability.FAVORITE),
            liked = song != null && isSongFavorite(song),
            lyricEnabled = StatusBarLyricPrefs.isEnabled(context),
        )
        if (!force && state == lastMediaButtonState) return
        lastMediaButtonState = state
        session.setMediaButtonPreferences(buildMediaButtonPreferences())
    }

    private fun recordNotificationCommand(
        action: String,
        controller: MediaSession.ControllerInfo,
        details: String? = null,
    ) {
    }

    // ==================== 播放控制 ====================

    /** 下一曲：优先命中场景拦截器（如网易 FM 单曲流），其次消费插播队列与常规队列逻辑 */
    fun next(manual: Boolean = false) {
        cancelCommentVoice()
        val player = exoPlayer ?: return
        if (playlistManager.playList.value.isEmpty() || player.mediaItemCount == 0) return
        if (manual && shouldIgnoreManualNavigation(next = true)) return
        val navigationToken = if (manual) beginManualTrackChange() else null
        if (nextRequestInterceptor?.invoke(manual) == true) return

        CoroutineScope(Dispatchers.Main).launch {
            try {
                if (navigationToken != null && (!isMediaRefreshCurrent(navigationToken) || exoPlayer !== player)) return@launch
                val queued = playlistManager.dequeuePlayNext()
                if (queued != null) {
                    val insertAt = player.currentMediaItemIndex + 1
                    val targetIndex = playlistManager.placePlayNextAt(insertAt, queued)
                    ensurePlayableAtIndex(targetIndex, autoPlay = true)
                    return@launch
                }

                val idx = player.currentMediaItemIndex
                val targetIndex = if (player.shuffleModeEnabled) {
                    player.nextMediaItemIndex.takeIf { it >= 0 } ?: return@launch
                } else {
                    val last = player.mediaItemCount - 1
                    if (idx >= last) 0 else idx + 1
                }
                ensurePlayableAtIndex(targetIndex, autoPlay = true)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    /** 上一曲：优先命中场景拦截器（如网易 FM 单曲流回听历史或重播当前曲目） */
    fun previous(manual: Boolean = false) {
        cancelCommentVoice()
        val player = exoPlayer ?: return
        if (playlistManager.playList.value.isEmpty() || player.mediaItemCount == 0) return
        if (manual && shouldIgnoreManualNavigation(next = false)) return
        val navigationToken = if (manual) beginManualTrackChange() else null
        if (previousRequestInterceptor?.invoke(manual) == true) return

        CoroutineScope(Dispatchers.Main).launch {
            try {
                if (navigationToken != null && (!isMediaRefreshCurrent(navigationToken) || exoPlayer !== player)) return@launch
                val idx = player.currentMediaItemIndex
                val targetIndex = if (player.shuffleModeEnabled) {
                    player.previousMediaItemIndex.takeIf { it >= 0 } ?: return@launch
                } else {
                    val last = player.mediaItemCount - 1
                    if (idx <= 0) last else idx - 1
                }
                ensurePlayableAtIndex(targetIndex, autoPlay = true)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun beginManualTrackChange(): Long {
        onManualPlayRequested(PlaybackControlSource.APP_UI)
        onManualTrackChange()
        return invalidatePendingMediaRefresh()
    }

    /** 从头重播当前曲目（如网易 FM 历史栈为空时点击上一曲） */
    fun replayCurrent(source: PlaybackControlSource = PlaybackControlSource.APP_UI) {
        cancelCommentVoice()
        val player = exoPlayer ?: return
        if (playlistManager.playList.value.isEmpty() || player.mediaItemCount == 0) return
        onManualPlayRequested(source)
        player.seekTo(0L)
        _currentPosition.value = 0L
        playCurrent(source = source)
    }

    /** 播放/暂停切换 */
    fun togglePlayPause(source: PlaybackControlSource = PlaybackControlSource.APP_UI) {
        togglePlayPause(source = source, controllerPackage = "")
    }

    private fun togglePlayPause(
        source: PlaybackControlSource,
        controllerPackage: String,
    ) {
        cancelCommentVoice()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val player = exoPlayer ?: return@launch
                if (player.playWhenReady) {
                    pauseCurrent(source = source, controllerPackage = controllerPackage)
                } else {
                    onManualPlayRequested(source)
                    playCurrent(source = source, controllerPackage = controllerPackage)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    // ==================== 播放模式 ====================

    fun getPlayMode(): SettingsPrefs.PlayMode = SettingsPrefs.getPlayMode(context)

    fun togglePlayMode(): SettingsPrefs.PlayMode {
        val next = when (getPlayMode()) {
            SettingsPrefs.PlayMode.Order -> SettingsPrefs.PlayMode.Shuffle
            SettingsPrefs.PlayMode.Shuffle -> SettingsPrefs.PlayMode.Single
            SettingsPrefs.PlayMode.Single -> SettingsPrefs.PlayMode.Order
        }
        SettingsPrefs.setPlayMode(context, next)
        applyPlayMode(next)
        persistState(force = true)
        return next
    }

    fun applyPlayMode(mode: SettingsPrefs.PlayMode) {
        exoPlayer?.let { applyPlayModeToPlayer(it, mode) }
    }

    private fun applyPlayModeToPlayer(player: ExoPlayer, mode: SettingsPrefs.PlayMode) {
        when (mode) {
            SettingsPrefs.PlayMode.Order -> {
                player.shuffleModeEnabled = false
                player.repeatMode = Player.REPEAT_MODE_ALL
            }
            SettingsPrefs.PlayMode.Shuffle -> {
                player.shuffleModeEnabled = true
                player.repeatMode = Player.REPEAT_MODE_ALL
            }
            SettingsPrefs.PlayMode.Single -> {
                player.shuffleModeEnabled = false
                player.repeatMode = Player.REPEAT_MODE_ONE
            }
        }
    }

    // ==================== 进度 ====================

    fun seekToPositionMs(positionMs: Long) {
        resumptionGate.invalidate()
        cancelCommentVoice()
        exoPlayer?.let { player ->
            val d = player.duration
            val clamped =
                if (d > 0) positionMs.coerceIn(0L, d) else positionMs.coerceAtLeast(0L)
            player.seekTo(clamped)
            _currentPosition.value = player.currentPosition
        }
    }

    fun playCurrent(source: PlaybackControlSource = PlaybackControlSource.APP_UI) {
        playCurrent(source = source, controllerPackage = "")
    }

    private fun playCurrent(
        source: PlaybackControlSource,
        controllerPackage: String,
    ) {
        onManualPlayRequested(source)
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val pauseRevision = hardPauseRevision
                if (exoPlayer?.mediaItemCount == 0) {
                    restoreIfPossible(prepareCurrent = false)
                    restoreJob?.join()
                }
                if (pauseRevision != hardPauseRevision) return@launch
                val player = exoPlayer ?: return@launch
                if (player.playWhenReady) {
                    return@launch
                }
                markControlRequest("play", source, controllerPackage)
                ensurePlayableAtIndex(playlistManager.currentIndex.value, autoPlay = true)
                persistState(force = true)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun pauseCurrent(source: PlaybackControlSource = PlaybackControlSource.APP_UI) {
        pauseCurrent(source = source, controllerPackage = "")
    }

    private fun pauseCurrent(
        source: PlaybackControlSource,
        controllerPackage: String,
    ) {
        cancelCommentVoice()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val player = exoPlayer
                val context = if (player?.playWhenReady == true) {
                    markControlRequest("pause", source, controllerPackage)
                } else {
                    null
                }
                handleHardPauseRequest(
                    reason = "explicit_pause",
                    source = source,
                    controllerPackage = controllerPackage,
                    handledRequestId = context?.requestId,
                )
                player?.pause()
                persistState(force = true)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun handlePlaybackRequestFailure() {
        handleExhaustedPlaybackFailure(null)
    }

    fun setPlaying(
        playing: Boolean,
        source: PlaybackControlSource = PlaybackControlSource.APP_UI,
    ) {
        if (playing) {
            onManualPlayRequested(source)
            playCurrent(source)
        } else {
            pauseCurrent(source)
        }
    }

    fun applyAudioCoexistenceMode(mode: SettingsPrefs.AudioCoexistenceMode) {
        audioCoexistenceController.applyMode(mode)
        exoPlayer?.setAudioAttributes(
            playbackAudioAttributes,
            mode == SettingsPrefs.AudioCoexistenceMode.Off,
        )
    }

    /** 供直接点歌等异步播放入口在取链前登记本机播放意图。 */
    fun onManualPlayRequested(source: PlaybackControlSource) {
        resumptionGate.invalidate()
        clearStalePauseControlContext()
        onPlaybackRequested()
        if (source != PlaybackControlSource.VOICE_COMMENT) cancelCommentVoice()
        if (source.isManualPlayRequest()) {
            noSourceSkipGuard.reset()
            onManualControl(source)
            audioCoexistenceController.onManualPlayRequested()
        }
    }

    private fun shouldIgnoreManualNavigation(next: Boolean): Boolean {
        val now = System.currentTimeMillis()
        return if (next) {
            if (now - lastManualNextAtMs < MANUAL_NAVIGATION_DEBOUNCE_MS) {
                true
            } else {
                lastManualNextAtMs = now
                false
            }
        } else {
            if (now - lastManualPreviousAtMs < MANUAL_NAVIGATION_DEBOUNCE_MS) {
                true
            } else {
                lastManualPreviousAtMs = now
                false
            }
        }
    }

    private fun PlaybackControlSource.isManualPlayRequest(): Boolean = when (this) {
        PlaybackControlSource.APP_UI,
        PlaybackControlSource.NFC,
        PlaybackControlSource.MEDIA_BUTTON,
        PlaybackControlSource.MEDIA_SESSION,
        PlaybackControlSource.EXTERNAL_DIRECT_PLAYER,
        -> true

        else -> false
    }

    fun currentTrialQualityKey(): String? {
        val player = exoPlayer ?: return null
        val item = player.currentMediaItem ?: return null
        val song = playlistManager.playList.value.getOrNull(player.currentMediaItemIndex) ?: return null
        val custom=item.localConfiguration?.uri?.let(cn.partialy.pm.customsource.security.CustomPlaybackHandles::find)
        if(custom!=null&&custom.songId==song.id&&custom.source==song.type.name)return custom.qualityKey
        return playbackMediaCache.qualityKeyOf(song, item)?.substringBefore(MUSIC_SERVICE_CACHE_SEPARATOR)
    }

    suspend fun switchCurrentSongQuality(choice: DownloadQualityChoice): Boolean {
        cancelCommentVoice()
        qualitySwitchPending = true
        try { return switchCurrentSongQualityInternal(choice) } finally { qualitySwitchPending = false }
    }

    private suspend fun switchCurrentSongQualityInternal(choice: DownloadQualityChoice): Boolean {
        val player = exoPlayer ?: return false
        val index = player.currentMediaItemIndex
        val song = playlistManager.playList.value.getOrNull(index) ?: return false
        if (!song.playable || song.type == SongType.LOCAL || song.isPersonalCloud || index !in 0 until player.mediaItemCount) return false

        val refreshToken = mediaRefreshGate.next()
        val requestedPauseRevision = hardPauseRevision
        mediaRefreshJob?.cancel()
        mediaRefreshJob = null
        val songKey = factory.keyOf(song)
        val playingPreview = (choice as? DownloadQualityChoice.MusicService)?.quality ==
            MusicServicePlaybackQuality.PREVIEW.wireValue
        val positionMs = if (playingPreview) 0L else player.currentPosition.coerceAtLeast(0L)
        val shouldPlay = player.playWhenReady || player.isPlaying

        return try {
            val currentMediaItem = player.currentMediaItem
            val switchedInfo = currentMediaItem?.let(playbackMediaCache::switchedMediaInfoOf)
            if (switchedInfo?.isSwitched == true) {
                val access = cn.partialy.pm.model.MusicQualityAccessState(
                    cn.partialy.pm.network.auth.AccountSessionStore.read(context).loggedIn,
                    cn.partialy.pm.network.auth.AccountSessionStore.read(context).vipActive,
                )
                if (!cn.partialy.pm.model.MusicQualityAccessPolicy.isPlaybackSelectionAllowed(song.type, choice, access)) {
                    return false
                }
                SettingsPrefs.setPlaybackQualityKey(context, song.type, choice.toPlaybackQualityKey())
                persistState(force = true)
                return true
            }
            val currentCacheQualityKey = currentMediaItem?.let { playbackMediaCache.qualityKeyOf(song, it) }
            val targetCacheQualityKey = factory.effectiveCacheKeyForSelection(song, choice)
            if (currentCacheQualityKey != null && targetCacheQualityKey != null && currentCacheQualityKey == targetCacheQualityKey) {
                manuallySelectedQualityItem = currentMediaItem
                SettingsPrefs.setPlaybackQualityKey(context, song.type, choice.toPlaybackQualityKey())
                persistState(force = true)
                return true
            }
            val resolved = coroutineScope {
                val request = async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                    factory.createMediaItemWithQuality(song, choice)
                }
                mediaRefreshJob = request
                try {
                    request.await()
                } finally {
                    if (mediaRefreshJob === request) mediaRefreshJob = null
                }
            }
            if (!mediaRefreshGate.isLatest(refreshToken) || exoPlayer !== player) return false
            val index = resolveQueueIndex(player, songKey) ?: return false
            if (player.currentMediaItemIndex != index) return false
            val currentSong = playlistManager.playList.value.getOrNull(index) ?: return false
            if (factory.keyOf(currentSong) != songKey) return false

            manuallySelectedQualityItem = resolved
            replaceMediaItemAndRefreshCurrent(index, resolved, positionMs)
            cancelActiveFullCache()
            player.seekTo(index, positionMs)
            player.prepare()
            scheduleFullCacheForCurrentSong()
            val staleToken = !mediaRefreshGate.isLatest(refreshToken)
            val hardPaused = requestedPauseRevision != hardPauseRevision
            val stillWantsPlay = player.playWhenReady
            if (shouldPlay && !staleToken && !hardPaused && stillWantsPlay) {
                clearStalePauseControlContext()
                player.play()
            } else {
                player.pause()
                if (shouldPlay && (staleToken || hardPaused || !stillWantsPlay)) {
                }
            }
            SettingsPrefs.setPlaybackQualityKey(context, song.type, choice.toPlaybackQualityKey())
            persistState(force = true)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            cn.partialy.pm.network.auth.GuestPlaybackQuotaException.find(e)?.let { throw it }
            if (recoverEffectiveQuality(e)) {
                SettingsPrefs.setPlaybackQualityKey(context, song.type, choice.toPlaybackQualityKey())
                persistState(force = true)
                return true
            }
            e.printStackTrace()
            false
        }
    }

    private fun startProgressUpdate() {
        if (progressUpdateJob?.isActive == true) return
        progressUpdateJob = CoroutineScope(Dispatchers.Main).launch {
            while (isActive) {
                exoPlayer?.let { player ->
                    updateProgressSnapshot(player)
                    maybePrewarmNextTrack(player)
                    persistState(force = false)
                }
                delay(PROGRESS_UPDATE_INTERVAL_MS)
            }
        }
    }

    private fun stopProgressUpdate() {
        progressUpdateJob?.cancel()
        progressUpdateJob = null
    }

    private fun updateProgressSnapshot(
        player: Player,
        resetPosition: Boolean = false,
        newMedia: Boolean = false,
    ) {
        audioAnalysisManager.updateMediaIdentity(player.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() },
            newMedia || resetPosition)
        val positionMs = player.currentPosition
        val nowMs = SystemClock.elapsedRealtime()
        val durationMs = player.duration
        playbackClock.update(
            positionMs = positionMs,
            nowMs = nowMs,
            durationMs = durationMs,
            isPlaying = player.isPlaying,
            playbackSpeed = player.playbackParameters.speed,
            isSeekable = player.isCurrentMediaItemSeekable,
            resetPosition = resetPosition,
            newMedia = newMedia,
        )
        _currentPosition.value = positionMs
        _duration.value = durationMs
    }

    // ==================== 已登记媒体项播放 ====================

    /** 新的播放请求取消在途的媒体项准备，并使旧取链结果失去提交资格。 */
    fun invalidatePendingMediaRefresh(): Long {
        resumptionGate.invalidate()
        cancelCommentVoice()
        cancelNextTrackPrewarm(clearAttempt = true)
        transitionGuard.clearDeferredRefresh()
        val token = mediaRefreshGate.next()
        mediaRefreshJob?.cancel()
        mediaRefreshJob = null
        return token
    }

    internal fun isMediaRefreshCurrent(token: Long): Boolean = mediaRefreshGate.isLatest(token)

    /**
     * 队列媒体项激活入口。占位项或线路变化时重新准备媒体项，并在 Main 线程确认
     * type+id、播放器实例和请求代次仍一致后原子替换对应 MediaItem。
     */
    fun ensurePlayableAtIndex(index: Int, autoPlay: Boolean, skipLocalCopy: Boolean = false) {
        cancelCommentVoice()
        cancelNextTrackPrewarm()
        val token = mediaRefreshGate.next()
        val requestedPauseRevision = hardPauseRevision
        mediaRefreshJob?.cancel()
        val initialSong = playlistManager.playList.value.getOrNull(index)
        if (initialSong != null) {
            transitionGuard.beginDeferredRefresh(token, factory.keyOf(initialSong), autoPlay)
        } else {
            transitionGuard.clearDeferredRefresh()
        }
        mediaRefreshJob = engineScope.launch {
            try {
                val expectedPlayer = exoPlayer ?: return@launch
                val expectedSong = playlistManager.playList.value.getOrNull(index) ?: run {
                    return@launch
                }
                if (!expectedSong.playable || index !in 0 until expectedPlayer.mediaItemCount) {
                    if (autoPlay && !expectedSong.playable) handlePlaybackRequestFailure()
                    return@launch
                }
                val expectedKey = factory.keyOf(expectedSong)
                if (expectedKey != fallbackAttemptSongKey) {
                    resetSourceFallbackAttempt(expectedKey)
                }
                val startPositionMs = if (expectedPlayer.currentMediaItemIndex == index) {
                    expectedPlayer.currentPosition.coerceAtLeast(0L)
                } else {
                    0L
                }

                val previousItem = expectedPlayer.getMediaItemAt(index)
                val forceOriginal = isForceOriginalSource(expectedKey)
                val manualQuality = manuallySelectedQualityItem === previousItem
                val needsRefresh = skipLocalCopy || needsDeferredRefreshAt(expectedPlayer, index)
                val mayReplace = needsRefresh || !expectedPlayer.isPlaying || expectedPlayer.currentMediaItemIndex != index
                if (needsRefresh) pauseBeforeDeferredRefresh(expectedPlayer, index)
                val localItem = if (mayReplace && !skipLocalCopy && !manualQuality) {
                    withContext(Dispatchers.IO) { factory.findLocalCopyMediaItem(expectedSong, forceOriginal) }
                } else null
                if (!mediaRefreshGate.isLatest(token) || exoPlayer !== expectedPlayer) return@launch
                if (localItem == null && !factory.isPlayableWithFallback(expectedSong)) {
                    if (expectedPlayer.currentMediaItemIndex == index) expectedPlayer.pause()
                    if (autoPlay) handlePlaybackRequestFailure()
                    return@launch
                }
                val refreshedMediaItem = if (localItem != null) {
                    localItem.takeUnless { it == previousItem }
                } else if (needsRefresh || (mayReplace && factory.isLocalCopyMediaItem(previousItem))) {
                    withContext(Dispatchers.IO) {
                        factory.createMediaItem(
                            song = expectedSong,
                            forceOriginalSource = forceOriginal,
                            allowLocalCopy = false,
                        )
                    }
                } else if (mayReplace && !manualQuality) {
                    // Previously prepared queue routes may now have a better complete physical cache.
                    // Probe only local data; a miss preserves the existing MediaItem/short-lived URL.
                    val previousKey = previousItem.localConfiguration?.customCacheKey
                    withContext(Dispatchers.IO) {
                        factory.findCachedMediaItem(expectedSong, forceOriginal = forceOriginal)
                            ?.takeIf { it.localConfiguration?.customCacheKey != previousKey }
                    }
                } else {
                    null
                }
                if (!mediaRefreshGate.isLatest(token)) {
                    return@launch
                }

                val player = exoPlayer ?: return@launch
                if (player !== expectedPlayer) {
                    return@launch
                }
                val index = resolveQueueIndex(player, expectedKey) ?: run {
                    return@launch
                }
                val currentSong = playlistManager.playList.value.getOrNull(index) ?: return@launch
                if (factory.keyOf(currentSong) != expectedKey || !currentSong.playable) {
                    return@launch
                }

                if (refreshedMediaItem != null) {
                    replaceMediaItemAndRefreshCurrent(index, refreshedMediaItem, startPositionMs)
                }
                if (!mediaRefreshGate.isLatest(token)) {
                    return@launch
                }

                val activePlayer = exoPlayer ?: return@launch
                val activeSong = playlistManager.playList.value.getOrNull(index) ?: return@launch
                if (activePlayer !== expectedPlayer || factory.keyOf(activeSong) != expectedKey) return@launch
                playlistManager.updateCurrentIndex(index)
                if (activePlayer.currentMediaItemIndex != index) {
                    performPreparedSeek(activePlayer, index, startPositionMs)
                }
                activePlayer.prepare()
                publishActiveSourceStateIfReady()
                scheduleFullCacheForCurrentSong()
                if (!mediaRefreshGate.isLatest(token)) {
                    return@launch
                }
                if (autoPlay && requestedPauseRevision != hardPauseRevision) {
                    activePlayer.pause()
                    return@launch
                }
                if (autoPlay) {
                    clearStalePauseControlContext()
                    activePlayer.play()
                } else {
                    activePlayer.pause()
                }
                persistState(force = true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (!mediaRefreshGate.isLatest(token)) return@launch
                val failedSong = playlistManager.playList.value.getOrNull(index) ?: initialSong
                NoAvailableSourceException.find(error)?.let { noSource ->
                    if (requestedPauseRevision != hardPauseRevision) return@launch
                    handleNoAvailableSource(noSource, failedSong, autoPlay)
                    return@launch
                }
                if (cn.partialy.pm.ui.dialog.GuestPlaybackQuotaDialog.handle(error)) {
                    exoPlayer?.pause()
                    return@launch
                }
                Log.w(TAG, "Failed to refresh media item before playback: ${failedSong?.let(factory::keyOf)}", error)
                if (autoPlay) handlePlaybackRequestFailure() else exoPlayer?.pause()
            } finally {
                transitionGuard.endDeferredRefresh(token)
            }
        }
    }

    /** 曲尾 15 秒后台预热下一曲（优先插播队首，其次顺序/随机下一曲），避免自然切歌时临时暂停释放音频焦点。 */
    private fun maybePrewarmNextTrack(player: ExoPlayer) {
        if (released || player !== exoPlayer) return
        if (mediaRefreshJob?.isActive == true || prewarmJob?.isActive == true) return
        if (!NextTrackPrewarmPolicy.shouldTriggerPrewarm(
                isPlaying = player.isPlaying,
                playWhenReady = player.playWhenReady,
                listenTogetherActive = playbackSourceStateStore.isListenTogetherActive,
                positionMs = player.currentPosition,
                durationMs = player.duration,
            )
        ) {
            return
        }
        val songs = playlistManager.playList.value
        val currentIndex = player.currentMediaItemIndex
        val currentSong = songs.getOrNull(currentIndex) ?: return
        val playNextHeadKey = playlistManager.playNextQueue.value.firstOrNull()?.let(factory::keyOf)
        val targetIndex = NextTrackPrewarmPolicy.selectPrewarmTargetIndex(
            currentIndex = currentIndex,
            repeatModeOne = player.repeatMode == Player.REPEAT_MODE_ONE,
            playNextHeadKey = playNextHeadKey,
            nextTimelineIndex = player.nextMediaItemIndex,
            size = minOf(songs.size, player.mediaItemCount),
            keyAt = { songs.getOrNull(it)?.let(factory::keyOf) },
        ) ?: return
        val targetSong = songs.getOrNull(targetIndex) ?: return
        if (!targetSong.playable || !factory.isPlayableWithFallback(targetSong)) return
        if (!needsDeferredRefreshAt(player, targetIndex)) return

        val currentKey = factory.keyOf(currentSong)
        val targetKey = factory.keyOf(targetSong)
        val attemptKey = "$currentKey->$targetKey"
        val nowElapsed = SystemClock.elapsedRealtime()
        if (lastPrewarmAttemptKey == attemptKey &&
            nowElapsed - lastPrewarmAttemptAtMs < PREWARM_RETRY_COOLDOWN_MS
        ) {
            return
        }
        lastPrewarmAttemptKey = attemptKey
        lastPrewarmAttemptAtMs = nowElapsed

        val token = prewarmGate.next()
        val accountGen = cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
        val forceOriginal = isForceOriginalSource(targetKey)
        prewarmJob = engineScope.launch {
            try {
                val resolvedItem = withContext(Dispatchers.IO) {
                    factory.createMediaItem(
                        song = targetSong,
                        allowNetwork = true,
                        triggerReason = "prewarm",
                        forceOriginalSource = forceOriginal,
                    )
                }
                if (released || !prewarmGate.isLatest(token) || exoPlayer !== player ||
                    accountGen != cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
                ) {
                    return@launch
                }
                val resolvedIndex = resolveQueueIndex(player, targetKey) ?: return@launch
                if (resolvedIndex == player.currentMediaItemIndex) return@launch
                if (!needsDeferredRefreshAt(player, resolvedIndex)) return@launch
                if (targetSong.type == SongType.CLOUD || targetSong.isPersonalCloud) {
                    prewarmedCloudItems[resolvedItem] = PrewarmedCloudStamp(
                        resolvedAtElapsedMs = SystemClock.elapsedRealtime(),
                        accountGeneration = accountGen,
                    )
                }
                player.replaceMediaItem(resolvedIndex, resolvedItem)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                Log.d(TAG, "Background prewarm skipped for $targetKey: ${failure.message}")
            }
        }
    }

    private fun cancelNextTrackPrewarm(clearAttempt: Boolean = false) {
        prewarmGate.invalidate()
        prewarmJob?.cancel()
        prewarmJob = null
        if (clearAttempt) {
            lastPrewarmAttemptKey = null
            lastPrewarmAttemptAtMs = 0L
        }
    }

    private fun desiredAutoPlay(player: ExoPlayer?): Boolean =
        player?.playWhenReady == true || transitionGuard.hasPendingAutoPlay()

    private fun clearStalePauseControlContext() {
        if (pendingControlContext?.expectedPlayWhenReady == false) {
            pendingControlContext = null
        }
    }

    private fun isFreshPrewarmedCloudItem(item: MediaItem): Boolean {
        if (factory.isPlaceholderMediaItem(item)) return false
        val uri = item.localConfiguration?.uri?.toString().orEmpty()
        if (!uri.startsWith("http://") && !uri.startsWith("https://")) return false
        val stamp = prewarmedCloudItems[item] ?: return false
        if (stamp.accountGeneration != cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration) {
            prewarmedCloudItems.remove(item)
            return false
        }
        val age = SystemClock.elapsedRealtime() - stamp.resolvedAtElapsedMs
        return age in 0L..NextTrackPrewarmPolicy.CLOUD_PREWARM_FRESHNESS_MS
    }

    /** 自动切换到需要激活的媒体项时，先暂停再替换占位地址。 */
    private fun pauseBeforeDeferredRefresh(
        player: ExoPlayer,
        index: Int,
        requireCurrentIndexMatch: Boolean = true,
    ) {
        if (requireCurrentIndexMatch && player.currentMediaItemIndex != index) return
        if (needsDeferredRefreshAt(player, index)) {
            pauseForInternalTransition(player)
        }
    }

    private fun needsDeferredRefreshAt(player: ExoPlayer, index: Int): Boolean {
        val song = playlistManager.playList.value.getOrNull(index) ?: return false
        if (index !in 0 until player.mediaItemCount) return false
        val item = player.getMediaItemAt(index)
        val forceOriginal = isForceOriginalSource(factory.keyOf(song))
        if (manuallySelectedQualityItem !== item && !factory.isLocalCopyMediaItem(item) &&
            factory.hasLocalCopy(song, forceOriginal)) return true
        if (factory.isLocalCopyMediaItem(item)) return !factory.hasCurrentCacheRoute(song, item, forceOriginal)
        if (song.type == SongType.CLOUD || song.isPersonalCloud) {
            return !isFreshPrewarmedCloudItem(item)
        }
        return (!forceOriginal && !factory.isPlayableWithFallback(song)) ||
            (forceOriginal && !factory.isSourceEnabled(song)) ||
            !factory.hasCurrentCacheRoute(song, item, forceOriginalSource = forceOriginal)
    }

    private fun pauseForInternalTransition(player: ExoPlayer) {
        if (!transitionGuard.markInternalPause(player.playWhenReady)) return
        player.pause()
    }

    private fun performPreparedSeek(player: ExoPlayer, targetIndex: Int, positionMs: Long) {
        if (targetIndex !in 0 until player.mediaItemCount) return
        val tracked = transitionGuard.markPreparedSeekTransition(player.currentMediaItemIndex, targetIndex)
        player.seekTo(targetIndex, positionMs.coerceAtLeast(0L))
        if (tracked && player.currentMediaItemIndex != targetIndex) {
            transitionGuard.clearPreparedSeekTransitions()
        }
    }

    private fun handlePlaybackFailureAndSkip(
        error: Throwable? = null,
        previousSummary: PlaybackErrorSummary? = null,
    ) {
        // 恢复态（pause + prepare）若触发 source error，不应自动切歌导致看起来“自动播放”。
        val player = exoPlayer ?: return
        if (!desiredAutoPlay(player)) return
        val summary = previousSummary ?: buildPlaybackErrorSummary(error)
        handleExhaustedPlaybackFailure(summary)
    }

    private fun handleExhaustedPlaybackFailure(summary: PlaybackErrorSummary?) {
        val now = System.currentTimeMillis()
        if (now - lastFailurePauseAtMs < 1200L) return
        lastFailurePauseAtMs = now

        val mode = SettingsPrefs.getAutoSwitchListMode(context)
        if (mode == SettingsPrefs.AutoSwitchListMode.Off) {
            pauseCurrentAfterPlaybackFailure(summary)
            return
        }
        val requestedPauseRevision = hardPauseRevision

        CoroutineScope(Dispatchers.Main).launch {
            val fallback = withContext(Dispatchers.IO) {
                fallbackProvider.load(mode, factory)
            }
            if (requestedPauseRevision != hardPauseRevision) {
                return@launch
            }
            if (fallback.songs.isEmpty()) {
                pauseCurrentAfterPlaybackFailure(summary)
                return@launch
            }
            playlistManager.setPlayListLazy(
                songs = fallback.songs,
                startIndex = 0,
                newSourceId = "auto_switch_${mode.name}_${System.currentTimeMillis()}",
            ) { result ->
                if (requestedPauseRevision != hardPauseRevision) {
                    return@setPlayListLazy
                }
                when (result) {
                    is PlaylistSetResult.Applied -> {
                        if (requestedPauseRevision != hardPauseRevision) {
                            return@setPlayListLazy
                        }
                        persistState(force = true)
                        ensurePlayableAtIndex(result.startIndex, autoPlay = true)
                        onPlaybackEvent(PlaybackUiEvent.AutoSwitched(mode))
                    }
                    PlaylistSetResult.Failed -> pauseCurrentAfterPlaybackFailure(summary)
                    PlaylistSetResult.SameSource,
                    PlaylistSetResult.Stale,
                    -> Unit
                }
            }
        }
    }

    private fun pauseCurrentAfterPlaybackFailure(summary: PlaybackErrorSummary?) {
        exoPlayer?.pause()
        persistState(force = true)
        onPlaybackEvent(PlaybackUiEvent.NetworkPoorPaused(summary))
    }

    private fun markControlRequest(
        action: String,
        source: PlaybackControlSource,
        controllerPackage: String = "",
        reason: String = "",
    ): PendingControlContext {
        val expectedPlayWhenReady = when (action) {
            "play" -> true
            "pause" -> false
            else -> error("Only explicit play/pause can create a pending context")
        }
        val context = PendingControlContext(
            requestId = UUID.randomUUID().toString(),
            action = action,
            source = source,
            controllerPackage = controllerPackage,
            expectedPlayWhenReady = expectedPlayWhenReady,
            createdAtElapsed = SystemClock.elapsedRealtime(),
        )
        pendingControlContext = context
        return context
    }

    private fun handleObservedPlayIntent(
        playWhenReady: Boolean,
        reason: Int,
        source: PlaybackControlSource,
        hardPauseAlreadyHandled: Boolean,
    ) {
        val disposition = audioCoexistenceController.onPlayWhenReadyChanged(playWhenReady)
        if (playWhenReady || disposition == AudioCoexistencePauseDisposition.OWN_PAUSE_OBSERVED) {
            return
        }
        if (hardPauseAlreadyHandled) return
        invalidatePendingPlayback(
            reason = "${Media3ReasonNames.playWhenReady(reason)}:${source.name.lowercase(Locale.ROOT)}",
            controlSource = source,
        )
    }

    private fun handleHardPauseRequest(
        reason: String,
        source: PlaybackControlSource,
        controllerPackage: String = "",
        handledRequestId: String? = null,
    ) {
        audioCoexistenceController.cancelPendingResume()
        handledRequestId?.let(::rememberHandledPauseRequest)
        invalidatePendingPlayback(
            reason = reason,
            controlSource = source,
            controllerPackage = controllerPackage,
        )
    }

    private fun rememberHandledPauseRequest(requestId: String) {
        handledPauseRequestIds.add(requestId)
        while (handledPauseRequestIds.size > MAX_HANDLED_PAUSE_REQUEST_IDS) {
            val oldest = handledPauseRequestIds.firstOrNull() ?: break
            handledPauseRequestIds.remove(oldest)
        }
    }

    private fun consumeHandledPauseRequest(requestId: String): Boolean =
        handledPauseRequestIds.remove(requestId)

    private fun shouldTreatAsHandledExplicitPauseCallback(
        context: PendingControlContext,
        playWhenReady: Boolean,
        reason: Int,
        nowElapsed: Long,
    ): Boolean =
        !playWhenReady &&
            reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST &&
            nowElapsed - context.createdAtElapsed <= CONTROL_CONTEXT_TTL_MS &&
            context.action == "pause" &&
            context.expectedPlayWhenReady == false &&
            handledPauseRequestIds.contains(context.requestId)

    private fun invalidatePendingPlayback(
        reason: String,
        controlSource: PlaybackControlSource = PlaybackControlSource.UNKNOWN,
        controllerPackage: String = "",
        details: Map<String, String> = emptyMap(),
    ) {
        hardPauseRevision += 1L
        transitionGuard.clearPendingInternalPauses()
        cancelNextTrackPrewarm()
        resumptionGate.invalidate()
        mediaRefreshGate.invalidate()
        mediaRefreshJob?.cancel()
        mediaRefreshJob = null
        onHardPauseObserved()
        Log.d(TAG, "Invalidate pending playback: $reason")
    }

    private fun syncPlaybackCacheAt(index: Int) {
        val song = playlistManager.playList.value.getOrNull(index) ?: return
        if (song.type == SongType.LOCAL || song.type == SongType.CLOUD || song.isPersonalCloud) return
        val player = exoPlayer ?: return
        if (index !in 0 until player.mediaItemCount) return
        val mediaItem = player.getMediaItemAt(index)
        val switched = playbackMediaCache.switchedMediaInfoOf(mediaItem)
        if (switched?.isSwitched == true && switched.actualSong != null) {
            cacheSyncScope.launch {
                runCatching { playbackMediaCache.syncEntry(switched.actualSong, switched.qualityKey) }
                    .onFailure { error ->
                        Log.w(TAG, "Failed to synchronize switched playback cache catalog", error)
                    }
            }
            return
        }
        val qualityKey = playbackMediaCache.qualityKeyOf(song, mediaItem) ?: return
        cacheSyncScope.launch {
            runCatching { playbackMediaCache.syncEntry(song, qualityKey) }
                .onFailure { error ->
                    Log.w(TAG, "Failed to synchronize playback cache catalog", error)
                }
        }
    }

    /** 切歌瞬间在后台探测目标曲目是否已完整存在于本地物理缓存，用于区分首次下载与缓存命中。 */
    private fun probePreCachedForCurrentRound(index: Int, round: Long) {
        val song = playlistManager.playList.value.getOrNull(index) ?: return
        if (song.type == SongType.LOCAL || song.type == SongType.CLOUD || song.isPersonalCloud) return
        val player = exoPlayer ?: return
        if (index !in 0 until player.mediaItemCount) return
        val mediaItem = player.getMediaItemAt(index)
        if (factory.isPlaceholderMediaItem(mediaItem)) return
        val switched = playbackMediaCache.switchedMediaInfoOf(mediaItem)
        val targetSong: SongInfo
        val targetQualityKey: String
        if (switched?.isSwitched == true && switched.actualSong != null) {
            targetSong = switched.actualSong
            targetQualityKey = switched.qualityKey
        } else {
            targetSong = song
            targetQualityKey = playbackMediaCache.qualityKeyOf(song, mediaItem) ?: return
        }
        val cacheKey = runCatching { playbackMediaCache.cacheKeyOf(targetSong, targetQualityKey) }.getOrNull() ?: return
        if (switched?.fromCache == true) {
            preCachedHitRoundKey = "$round:$cacheKey"
            return
        }
        cacheSyncScope.launch {
            val ready = runCatching {
                playbackMediaCache.isPhysicalCacheReady(targetSong, targetQualityKey)
            }.getOrDefault(false)
            if (ready && playbackHitRound == round) {
                preCachedHitRoundKey = "$round:$cacheKey"
            }
        }
    }

    /** 实际起播时若命中本地完整缓存则递增命中次数，同一轮播内暂停/恢复不重复计数。 */
    private fun recordPlaybackCacheHitIfEligible() {
        val player = exoPlayer ?: return
        val index = player.currentMediaItemIndex
        val song = playlistManager.playList.value.getOrNull(index) ?: return
        if (song.type == SongType.LOCAL || song.type == SongType.CLOUD || song.isPersonalCloud) return
        if (index !in 0 until player.mediaItemCount) return
        val mediaItem = player.getMediaItemAt(index)
        if (factory.isPlaceholderMediaItem(mediaItem)) return

        val switched = playbackMediaCache.switchedMediaInfoOf(mediaItem)
        val targetSong: SongInfo
        val targetQualityKey: String
        if (switched?.isSwitched == true && switched.actualSong != null) {
            targetSong = switched.actualSong
            targetQualityKey = switched.qualityKey
        } else {
            targetSong = song
            targetQualityKey = playbackMediaCache.qualityKeyOf(song, mediaItem) ?: return
        }
        val cacheKey = runCatching {
            playbackMediaCache.cacheKeyOf(targetSong, targetQualityKey)
        }.getOrNull() ?: return
        val token = "$playbackHitRound:$cacheKey"
        if (lastHitRecordedToken == token) return
        lastHitRecordedToken = token

        val hitByTag = switched?.fromCache == true
        val hitByProbe = preCachedHitRoundKey == token
        if (!hitByTag && !hitByProbe) return
        cacheSyncScope.launch {
            runCatching { playbackMediaCache.recordCacheHit(cacheKey) }
                .onFailure { error ->
                    Log.w(TAG, "Failed to record playback cache hit", error)
                }
        }
    }

    /** 起播后触发当前在线歌曲后台全速整首缓存；暂停时不取消，切歌或销毁时取消。 */
    private fun scheduleFullCacheForCurrentSong() {
        val player = exoPlayer ?: return
        val index = player.currentMediaItemIndex
        val song = playlistManager.playList.value.getOrNull(index) ?: return
        if (song.type == SongType.LOCAL || song.type == SongType.CLOUD || song.isPersonalCloud) {
            cancelActiveFullCache()
            return
        }
        if (index !in 0 until player.mediaItemCount) return
        val mediaItem = player.getMediaItemAt(index)
        if (factory.isPlaceholderMediaItem(mediaItem)) return

        val switched = playbackMediaCache.switchedMediaInfoOf(mediaItem)
        val targetSong: SongInfo
        val targetQualityKey: String
        if (switched?.isSwitched == true && switched.actualSong != null) {
            targetSong = switched.actualSong
            targetQualityKey = switched.qualityKey
        } else {
            targetSong = song
            targetQualityKey = playbackMediaCache.qualityKeyOf(song, mediaItem) ?: return
        }
        val cacheKey = runCatching {
            playbackMediaCache.cacheKeyOf(targetSong, targetQualityKey)
        }.getOrNull() ?: return

        if (activeFullCacheKey != null && activeFullCacheKey != cacheKey) {
            playbackMediaCache.cancelFullCache(activeFullCacheKey)
        }
        activeFullCacheKey = cacheKey
        runCatching {
            playbackMediaCache.scheduleFullCache(
                song = targetSong,
                qualityKey = targetQualityKey,
            )
        }.onFailure { error ->
            Log.w(TAG, "Failed to schedule full playback cache", error)
        }
    }

    internal fun cancelActiveFullCache() {
        val key = activeFullCacheKey ?: return
        activeFullCacheKey = null
        runCatching { playbackMediaCache.cancelFullCache(key) }
    }

    /**
     * 校验 STATE_ENDED 是否发生于歌曲可信时长之前（典型症状为上游提前 EOF 导致缓存截断）。
     * 命中时修复或清理单曲截断缓存，刷新链接并从断点位置继续播放。
     */
    private fun recoverFromPrematureEnded(): Boolean {
        val player = exoPlayer ?: return false
        if (!player.playWhenReady) return false
        val index = player.currentMediaItemIndex
        val song = playlistManager.playList.value.getOrNull(index) ?: return false
        if (song.type in setOf(SongType.LOCAL, SongType.CLOUD) || song.isPersonalCloud) return false
        if (index !in 0 until player.mediaItemCount) return false
        val mediaItem = player.getMediaItemAt(index)
        if (factory.isPlaceholderMediaItem(mediaItem)) return false

        val trustedDurationMs = song.durationMs?.takeIf { it > 0L }
            ?: song.duration?.takeIf { it > 0 }?.let { it * 1000L }
            ?: player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            ?: return false
        if (trustedDurationMs < MIN_PREMATURE_END_DURATION_MS) return false

        val posMs = player.currentPosition.coerceAtLeast(0L)
        val remainingMs = trustedDurationMs - posMs
        if (remainingMs <= PREMATURE_END_TOLERANCE_MS ||
            posMs >= (trustedDurationMs * PREMATURE_END_RATIO).toLong()
        ) {
            return false
        }

        val songKey = factory.keyOf(song)
        if (songKey != prematureEndRecoverySongKey) {
            prematureEndRecoverySongKey = songKey
            prematureEndRecoveryCount = 0
        }
        if (prematureEndRecoveryCount >= MAX_PREMATURE_END_RECOVERY) return false
        prematureEndRecoveryCount += 1
        PmLoggerRuntime.getOrNull()?.warn(
            category = LogCategory.PLAYBACK,
            eventName = "premature_eof_recovery",
            message = "Premature STATE_ENDED recovery attempt #$prematureEndRecoveryCount",
            fields = mapOf(
                "pos_ms" to posMs,
                "trusted_duration_ms" to trustedDurationMs,
                "attempt" to prematureEndRecoveryCount,
            ),
            source = song.type.name,
            accountScope = PmLoggerRuntime.currentAccountScope(context),
        )

        val switched = playbackMediaCache.switchedMediaInfoOf(mediaItem)
        val targetSong = if (switched?.isSwitched == true && switched.actualSong != null) {
            switched.actualSong
        } else {
            song
        }
        val targetQualityKey = switched?.qualityKey
            ?: playbackMediaCache.qualityKeyOf(song, mediaItem)
            ?: return false

        val token = mediaRefreshGate.next()
        val pauseRevision = hardPauseRevision
        val accountGen = cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
        cancelActiveFullCache()
        transitionGuard.beginDeferredRefresh(token, songKey, autoPlay = true)
        mediaRefreshJob?.cancel()
        mediaRefreshJob = engineScope.launch {
            try {
                val refreshedItem = withContext(Dispatchers.IO) {
                    playbackMediaCache.repairTruncatedResource(
                        song = targetSong,
                        qualityKey = targetQualityKey,
                        expectedDurationMs = trustedDurationMs,
                        forceResetIfUnverified = true,
                    )
                    factory.createMediaItem(
                        song = song,
                        allowNetwork = true,
                        triggerReason = "premature_eof_recovery",
                        forceOriginalSource = isForceOriginalSource(songKey),
                    )
                }
                val index = resolveQueueIndex(player, songKey) ?: return@launch
                if (!mediaRefreshGate.isLatest(token) || player !== exoPlayer ||
                    player.currentMediaItemIndex != index ||
                    playlistManager.playList.value.getOrNull(index)?.let(factory::keyOf) != songKey ||
                    accountGen != cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
                ) {
                    return@launch
                }
                replaceMediaItemAndRefreshCurrent(index, refreshedItem, posMs)
                player.seekTo(index, posMs)
                player.prepare()
                publishActiveSourceStateIfReady()
                scheduleFullCacheForCurrentSong()
                if (pauseRevision == hardPauseRevision) {
                    clearStalePauseControlContext()
                    player.play()
                } else {
                    player.pause()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (!mediaRefreshGate.isLatest(token) || player !== exoPlayer) return@launch
                Log.w(TAG, "Premature STATE_ENDED recovery failed for $songKey at ${posMs}ms", failure)
                if (!recoverWithSourceFallbackContinuation(
                        androidx.media3.common.PlaybackException(
                            "Premature EOF at ${posMs}ms",
                            failure,
                            androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                        ),
                    )
                ) {
                    if (onSongEnded()) player.pause()
                }
            } finally {
                transitionGuard.endDeferredRefresh(token)
            }
        }
        return true
    }

    private fun isForceOriginalSource(songKey: String?): Boolean =
        songKey != null && forceOriginalSourceSongKey == songKey

    internal fun isOriginalSourceEnabled(song: SongInfo): Boolean =
        factory.isSourceEnabled(song)

    internal fun replayCurrentWithOriginalSource(): Boolean {
        val player = exoPlayer ?: return false
        val index = player.currentMediaItemIndex
        val song = playlistManager.playList.value.getOrNull(index) ?: return false
        if (index !in 0 until player.mediaItemCount) return false
        if (!song.availableForPlayback || !factory.isSourceEnabled(song)) return false

        val songKey = factory.keyOf(song)
        forceOriginalSourceSongKey = songKey
        cancelCommentVoice()
        cancelActiveFullCache()
        val token = mediaRefreshGate.next()
        val accountGen = cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
        mediaRefreshJob?.cancel()
        mediaRefreshJob = engineScope.launch {
            try {
                val item = withContext(Dispatchers.IO) {
                    factory.createMediaItem(
                        song = song,
                        allowNetwork = true,
                        triggerReason = "manual_revert_original",
                        forceOriginalSource = true,
                    )
                }
                val index = resolveQueueIndex(player, songKey) ?: return@launch
                if (!mediaRefreshGate.isLatest(token) || player !== exoPlayer ||
                    player.currentMediaItemIndex != index ||
                    playlistManager.playList.value.getOrNull(index)?.let(factory::keyOf) != songKey ||
                    accountGen != cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
                ) {
                    return@launch
                }
                replaceMediaItemAndRefreshCurrent(index, item, 0L)
                player.seekTo(index, 0L)
                player.prepare()
                publishActiveSourceStateIfReady()
                scheduleFullCacheForCurrentSong()
                markControlRequest(
                    action = "play",
                    source = PlaybackControlSource.APP_UI,
                    reason = "manual_revert_original",
                )
                player.play()
                persistState(force = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (!mediaRefreshGate.isLatest(token) || player !== exoPlayer) return@launch
                if (cn.partialy.pm.ui.dialog.GuestPlaybackQuotaDialog.handle(failure)) {
                    player.pause()
                    return@launch
                }
                player.pause()
                persistState(force = true)
                val summary = buildPlaybackErrorSummary(failure)
                val message = failure.message?.takeIf { it.isNotBlank() }
                    ?: summary?.cause?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.player_source_switch_original_fetch_failed)
                onPlaybackEvent(PlaybackUiEvent.NoAvailableSource(message))
            }
        }
        return true
    }

    private fun resetSourceFallbackAttempt(songKey: String?) {
        fallbackAttemptSongKey = songKey
        forceOriginalSourceSongKey = null
        failedFallbackCandidates.clear()
        fallbackContinuationCount = 0
        currentSourceStateGeneration = playbackSourceStateStore.clearForSongChange()
    }

    internal fun publishActiveSourceStateIfReady() {
        val player = exoPlayer ?: return
        val index = player.currentMediaItemIndex
        val song = playlistManager.playList.value.getOrNull(index) ?: return
        if (index !in 0 until player.mediaItemCount) return
        val item = player.getMediaItemAt(index)
        currentOfflineFileReference = factory.localCopyReference(item)
        if (factory.isPlaceholderMediaItem(item)) return
        val mediaId = factory.keyOf(song)
        val switched = playbackMediaCache.switchedMediaInfoOf(item)
        if (switched != null) {
            playbackSourceStateStore.commit(
                ActivePlaybackSourceState(
                    mediaId = mediaId,
                    generation = currentSourceStateGeneration,
                    originalSource = song.type,
                    actualSource = switched.actualSource,
                    actualQualityKey = switched.qualityKey,
                    isSwitched = switched.isSwitched,
                    policyRevision = switched.policyRevision,
                    fromCache = switched.fromCache,
                ),
            )
        } else {
            playbackSourceStateStore.commit(
                ActivePlaybackSourceState(
                    mediaId = mediaId,
                    generation = currentSourceStateGeneration,
                    originalSource = song.type,
                    actualSource = song.type,
                    actualQualityKey = "",
                    isSwitched = false,
                ),
            )
        }
    }

    fun handleNoAvailableSource(error: NoAvailableSourceException, failedSong: SongInfo?, autoPlay: Boolean) {
        playbackSourceStateStore.clear()
        val message = error.message?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.playback_no_available_source)
        onPlaybackEvent(PlaybackUiEvent.NoAvailableSource(message))
        if (autoPlay && failedSong != null &&
            SettingsPrefs.isAutoNextNoSourceEnabled(context) &&
            !playbackSourceStateStore.isListenTogetherActive &&
            NoSourceSkipGuard.isOriginExhausted(error, failedSong) &&
            tryNextAfterNoSource(failedSong)
        ) return

        exoPlayer?.pause()
        persistState(force = true)
    }

    private fun tryNextAfterNoSource(failedSong: SongInfo): Boolean {
        val player = exoPlayer ?: return false
        val failedKey = factory.keyOf(failedSong)
        noSourceSkipGuard.markFailed(playlistManager.queueSessionId, failedKey)
        val anchor = playlistManager.playList.value.indexOfFirst { factory.keyOf(it) == failedKey }
            .takeIf { it in 0 until player.mediaItemCount } ?: player.currentMediaItemIndex
        if (anchor !in 0 until player.mediaItemCount) return false

        // 和手动下一曲一样优先插播；已失败的插播曲目不重复尝试。
        while (playlistManager.hasPlayNext()) {
            val queued = playlistManager.dequeuePlayNext() ?: break
            if (!noSourceSkipGuard.canTry(factory.keyOf(queued))) continue
            val index = playlistManager.placePlayNextAt(anchor + 1, queued)
            if (playlistManager.playList.value.getOrNull(index)?.let(factory::keyOf) != factory.keyOf(queued)) continue
            pauseForInternalTransition(player)
            ensurePlayableAtIndex(index, autoPlay = true)
            return true
        }

        // 按现有顺序/随机队列走下一曲，单曲循环也不反复尝试同一个无源项。
        val timeline = player.currentTimeline
        val targetIndex = noSourceSkipGuard.nextIndex(
            start = anchor,
            size = player.mediaItemCount,
            next = { timeline.getNextWindowIndex(it, Player.REPEAT_MODE_ALL, player.shuffleModeEnabled) },
            keyAt = { playlistManager.playList.value.getOrNull(it)?.let(factory::keyOf) },
        ) ?: return false
        pauseForInternalTransition(player)
        ensurePlayableAtIndex(targetIndex, autoPlay = true)
        return true
    }

    private fun recoverWithSourceFallbackContinuation(error: PlaybackException): Boolean {
        if (PlaybackSourceErrorClassifier.isTerminalNonSourceError(error)) return false
        val player = exoPlayer ?: return false
        if (!desiredAutoPlay(player)) return false
        val index = player.currentMediaItemIndex
        val song = playlistManager.playList.value.getOrNull(index) ?: return false
        val songKey = factory.keyOf(song)
        if (isForceOriginalSource(songKey)) return false
        if (!factory.shouldUseSourceFallback(song)) return false
        if (songKey != fallbackAttemptSongKey) {
            resetSourceFallbackAttempt(songKey)
        }
        if (fallbackContinuationCount >= MAX_FALLBACK_CONTINUATION) return false

        val currentItem = player.currentMediaItem
        val currentSwitched = currentItem?.let(playbackMediaCache::switchedMediaInfoOf)
        val failedKey = if (currentSwitched?.isSwitched == true) {
            "${currentSwitched.actualSource.toCanonicalSource()}_${currentSwitched.actualSongId}"
        } else {
            "${song.type.toCanonicalSource()}_${song.id}"
        }
        if (!failedFallbackCandidates.add(failedKey) && fallbackContinuationCount > 0) return false
        fallbackContinuationCount += 1

        val token = mediaRefreshGate.next()
        val pauseRevision = hardPauseRevision
        val accountGen = cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
        val excludedSnapshot = failedFallbackCandidates.toSet()
        transitionGuard.beginDeferredRefresh(token, songKey, autoPlay = true)
        mediaRefreshJob?.cancel()
        mediaRefreshJob = engineScope.launch {
            try {
                val item = withContext(Dispatchers.IO) {
                    factory.createMediaItem(
                        song = song,
                        allowNetwork = true,
                        excludedCandidates = excludedSnapshot,
                        triggerReason = "cdn_recovery",
                    )
                }
                val index = resolveQueueIndex(player, songKey) ?: return@launch
                if (!mediaRefreshGate.isLatest(token) || player !== exoPlayer ||
                    player.currentMediaItemIndex != index ||
                    playlistManager.playList.value.getOrNull(index)?.let(factory::keyOf) != songKey ||
                    accountGen != cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
                ) {
                    return@launch
                }
                replaceMediaItemAndRefreshCurrent(index, item, 0L)
                player.seekTo(index, 0L)
                player.prepare()
                publishActiveSourceStateIfReady()
                if (pauseRevision == hardPauseRevision) {
                    clearStalePauseControlContext()
                    player.play()
                } else {
                    player.pause()
                }
                val switchedNext = playbackMediaCache.switchedMediaInfoOf(item)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (!mediaRefreshGate.isLatest(token) || player !== exoPlayer) return@launch
                NoAvailableSourceException.find(failure)?.let { noSource ->
                    if (pauseRevision != hardPauseRevision ||
                        playlistManager.playList.value.getOrNull(player.currentMediaItemIndex)?.let(factory::keyOf) != songKey ||
                        accountGen != cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
                    ) return@launch
                    handleNoAvailableSource(noSource, song, autoPlay = true)
                    return@launch
                }
                if (cn.partialy.pm.ui.dialog.GuestPlaybackQuotaDialog.handle(failure)) {
                    player.pause()
                    return@launch
                }
                val summary = buildPlaybackErrorSummary(failure)
                handlePlaybackFailureAndSkip(failure, summary)
            } finally {
                transitionGuard.endDeferredRefresh(token)
            }
        }
        return true
    }

    private fun replaceMediaItemAndRefreshCurrent(
        index: Int,
        mediaItem: MediaItem,
        startPositionMs: Long,
    ) {
        val player = exoPlayer ?: return
        if (index !in 0 until player.mediaItemCount) return
        if (index != player.currentMediaItemIndex) {
            player.replaceMediaItem(index, mediaItem)
            return
        }

        val items = (0 until player.mediaItemCount).map { itemIndex ->
            if (itemIndex == index) mediaItem else player.getMediaItemAt(itemIndex)
        }
        player.setMediaItems(items, index, startPositionMs.coerceAtLeast(0L))
    }

    // ==================== 状态持久化 ====================

    /** 持久化当前播放状态；非 force 时每 5 秒写一次，避免频繁 IO */
    internal val queueMoveBusy: Boolean get() = restoreJob?.isActive == true || resumptionInFlight > 0

    private fun resolveQueueIndex(player: ExoPlayer, key: String): Int? {
        if (player !== exoPlayer) return null
        val index = playlistManager.playList.value.indexOfFirst { factory.keyOf(it) == key }
        return index.takeIf { it in 0 until player.mediaItemCount && player.getMediaItemAt(it).mediaId == key }
    }

    fun persistState(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastPersistAtMs < 5_000) return
        val songs = playlistManager.playList.value
        if (songs.isEmpty()) return
        val idx = playlistManager.currentIndex.value.coerceIn(0, (songs.size - 1).coerceAtLeast(0))
        val position = exoPlayer?.currentPosition ?: _currentPosition.value
        val dur = exoPlayer?.duration ?: _duration.value
        val playing = exoPlayer?.playWhenReady == true &&
                (exoPlayer?.isPlaying == true || exoPlayer?.playbackState == Player.STATE_READY)
        val songsSnapshot = songs.toList()
        val playNextSnapshot = playlistManager.playNextQueue.value.toList()
        val queueSessionId = playlistManager.queueSessionId
        val queueOrigin = playlistManager.queueOrigin
        val queueCreatedAt = playlistManager.queueCreatedAt
        val queueHistoryEligible = playlistManager.queueHistoryEligible
        lastPersistAtMs = now
        stateStore.saveAsync {
            PersistedPlayerState(
                songs = songsSnapshot.map { it.toPersistedSong() },
                currentIndex = idx,
                currentSongUrl = null,
                positionMs = position,
                durationMs = dur,
                playWhenReady = playing,
                playNextKeys = playNextSnapshot.map(::songIdentityKey),
                queueSessionId = queueSessionId,
                queueOrigin = queueOrigin,
                queueCreatedAt = queueCreatedAt,
                queueHistoryEligible = queueHistoryEligible,
            )
        }
    }

    /** 启动时在 IO 构造完整逻辑队列，Main 一次性交付且不自动播放。 */
    internal fun restoreIfPossible(prepareCurrent: Boolean = true) {
        if (restoreAttempted || playlistManager.playList.value.isNotEmpty()) return
        restoreAttempted = true
        val restoreGeneration = playlistManager.beginRestorePreparation()
        restoreJob = engineScope.launch(Dispatchers.IO) {
            val state = stateStore.load() ?: return@launch
            if (state.songs.isEmpty()) return@launch
            val normalized = normalizePlaylist(
                songs = state.songs.map { it.toSongInfo() },
                currentIndex = state.currentIndex,
                keyOf = factory::keyOf,
            )
            val songs = normalized.songs
            val idx = normalized.currentIndex
            val pos = state.positionMs.coerceAtLeast(0L)
            val prepared = prepareRestoredQueueSuspending(
                values = songs,
                requestedIndex = idx,
                transform = factory::createQueueMediaItem,
            ) ?: return@launch
            val restoredItems = prepared.items.toMutableList()
            var restoredIndex = prepared.currentIndex
            if (prepareCurrent && factory.isPlaceholderMediaItem(restoredItems[restoredIndex])) {
                var resolvedIndex: Int? = null
                for (offset in prepared.values.indices) {
                    val candidateIndex = (prepared.currentIndex + offset) % prepared.values.size
                    val candidateSong = prepared.values[candidateIndex]
                    val candidateItem = if (factory.isPlaceholderMediaItem(restoredItems[candidateIndex])) {
                        runCatching {
                            factory.createMediaItem(
                                song = candidateSong,
                                allowNetwork = !factory.shouldUseSourceFallback(candidateSong),
                                triggerReason = "restore",
                            )
                        }.getOrNull()
                    } else {
                        restoredItems[candidateIndex]
                    }
                    if (candidateItem != null) {
                        restoredItems[candidateIndex] = candidateItem
                        resolvedIndex = candidateIndex
                        break
                    }
                }
                if (resolvedIndex != null) restoredIndex = resolvedIndex
            }
            withContext(Dispatchers.Main) {
                if (!playlistManager.restorePreparedState(
                        generation = restoreGeneration,
                        songs = prepared.values,
                        index = restoredIndex,
                        playNextKeys = state.playNextKeys,
                        sessionId = state.queueSessionId,
                        origin = state.queueOrigin,
                        createdAt = state.queueCreatedAt,
                        historyEligible = state.queueHistoryEligible,
                    )
                ) {
                    return@withContext
                }
                val restoredPosition = if (
                    restoredIndex == prepared.currentIndex && prepared.selectedOriginalIndex == idx
                ) {
                    pos
                } else {
                    0L
                }
                exoPlayer?.apply {
                    clearMediaItems()
                    setMediaItems(restoredItems, restoredIndex, restoredPosition)
                    applyPlayMode(SettingsPrefs.getPlayMode(context))
                    if (prepareCurrent && !factory.isPlaceholderMediaItem(restoredItems[restoredIndex])) prepare()
                    pause()
                    updateProgressSnapshot(this, resetPosition = true)
                }
                refreshMediaButtonPreferences(force = true)
                restoreOriginalMediaMetadata(forceInvalidate = true)
            }
        }
    }

    /** 仅向当前会话代理发送展示数据，失效媒体项由代理拒绝。 */
    internal fun updateBluetoothLyricOutput(output: cn.partialy.pm.bluetoothlyric.BluetoothLyricOutput?): Boolean =
        (mediaSession?.player as? BluetoothLyricSessionPlayer)?.updateOutput(output) ?: (output == null)

    /** 暂停保活与启动广播时强制清除歌词覆写，向系统提供歌曲原始元数据。 */
    internal fun restoreOriginalMediaMetadata(forceInvalidate: Boolean = true) {
        (mediaSession?.player as? BluetoothLyricSessionPlayer)?.restoreOriginalMetadata(forceInvalidate)
    }

    /** 释放 ExoPlayer 和 MediaSession */
    fun release() {
        cancelCommentVoice()
        if (released) return
        released = true
        currentOfflineFileReference = null
        audioAnalysisManager.nativeFallback()
        lyricPrefListener?.let {
            StatusBarLyricPrefs.prefs(context).unregisterOnSharedPreferenceChangeListener(it)
        }
        lyricPrefListener = null
        lastMediaButtonState = null
        cacheSyncJob.cancel()
        cancelNextTrackPrewarm(clearAttempt = true)
        prewarmedCloudItems.clear()
        mediaRefreshGate.invalidate()
        mediaRefreshJob?.cancel()
        mediaRefreshJob = null
        engineJob.cancel()
        stopProgressUpdate()
        playbackClock.clear()
        val player = exoPlayer
        exoPlayer = null
        playbackTuning.detach()
        _playWhenReadyFlow.value = false
        externalControlPlayer = null
        playlistManager.exoPlayer = null
        playlistManager.performPreparedSeek = null
        transitionGuard.reset()
        audioCoexistenceController.release()
        audioEffectsManager.release()
        mediaSession?.release()
        mediaSession = null
        player?.release()
        cn.partialy.pm.customsource.security.CustomPlaybackHandles.clear()
        cancelActiveFullCache()
        playbackMediaCache.shutdown()
        playbackSourceStateStore.clear()
    }

    private companion object {
        private const val MAX_FALLBACK_CONTINUATION = 3
        private const val MAX_PREMATURE_END_RECOVERY = 2
        private const val MIN_PREMATURE_END_DURATION_MS = 15_000L
        private const val PREMATURE_END_TOLERANCE_MS = 5_000L
        private const val PREMATURE_END_RATIO = 0.92
        private const val TAG = "PlayerEngine"
        private const val SESSION_ID = "PisamusicMusicSession"
        private const val CONTROL_CONTEXT_TTL_MS = 2_000L
        private const val MAX_HANDLED_PAUSE_REQUEST_IDS = 32
        private const val PROGRESS_UPDATE_INTERVAL_MS = 160L
        private const val PREWARM_RETRY_COOLDOWN_MS = 20_000L
        private const val MANUAL_NAVIGATION_DEBOUNCE_MS = 650L
        private const val MANUAL_END_SEEK_GUARD_MS = 1_000L
        private const val MAX_DIAGNOSTIC_LENGTH = 512
        private const val ACTION_NOTIFICATION_TOGGLE_FAVORITE = "cn.partialy.pm.notification.toggle_favorite"
        private const val ACTION_NOTIFICATION_TOGGLE_LYRIC = "cn.partialy.pm.notification.toggle_lyric"
    }
}
