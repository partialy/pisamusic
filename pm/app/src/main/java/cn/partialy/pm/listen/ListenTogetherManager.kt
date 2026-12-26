package cn.partialy.pm.listen

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.R
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.PlaylistSetResult
import cn.partialy.pm.player.diagnostic.PlaybackControlSource
import com.google.gson.Gson
import com.google.gson.JsonObject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.abs
import java.util.UUID

@OptIn(UnstableApi::class)
@Singleton
class ListenTogetherManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: ListenTogetherRepository,
    private val socketClient: ListenTogetherSocketClient,
    private val musicController: MusicController,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val gson = Gson()
    private val _state = MutableStateFlow(ListenTogetherState())
    val state: StateFlow<ListenTogetherState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<ListenTogetherUiEvent>(extraBufferCapacity = 8)
    val uiEvents: SharedFlow<ListenTogetherUiEvent> = _events.asSharedFlow()

    private var lastSongKey: String? = null
    private var lastPlaying: Boolean? = null
    private var lastEndedSongKey: String? = null
    // 主动切歌时把期望的目标 key 加入集合，observeLocalPlayer 命中即吞掉 emit；
    // 用集合替代单值，避免快速连切时后一次写入覆盖前一次而漏抑制。
    private val expectedLocalSongKeys: MutableSet<String> = mutableSetOf()
    private var heartbeatJob: Job? = null
    private var transitionResetJob: Job? = null
    private var hostPlaybackJob: Job? = null
    private var activeHostTransitionId: String? = null
    private var activeCdSwapTransitionId: String? = null
    // sync 协程串行化：每次同步领一个递增令牌并取消上一个协程，
    // 只有持最新令牌的协程才允许清除 syncingFromRemote，避免被取消的旧协程把抑制标志踩回 false。
    private var syncJob: Job? = null
    private var syncSeq = 0L
    private var pendingSnapshotId: String? = null
    private var pendingSnapshotChunkCount: Int = 0
    private var pendingSnapshotQueueVersion: Long = -1L
    private val pendingSnapshotChunks = mutableMapOf<Int, List<ListenTogetherQueueItem>>()
    private var pendingHostPlaylistReplacement = false

    init {
        musicController.setPlaylistReplacementListener(::onPlaylistReplaced)
        scope.launch {
            _state.collect { state ->
                musicController.setListenTogetherActive(state.room != null)
            }
        }
        observeLocalPlayer()
    }

    suspend fun createRoom(
        currentSong: SongInfo?,
        roomName: String? = null,
        roomId: String? = null,
        maxPeople: Int? = null,
        memberOperation: Boolean? = null,
        replaceExisting: Boolean = false,
    ) {
        val session = requireSession() ?: return
        val song = currentSong ?: run {
            emitMessage(text(R.string.listen_together_create_need_song), ListenTogetherMessageType.WARNING)
            return
        }
        if (!song.supportsListenTogether()) {
            emitUnsupportedSong(song)
            return
        }

        val trimmedName = roomName?.trim()
        if (trimmedName != null && (trimmedName.length < 2 || trimmedName.length > 16)) {
            emitMessage(text(R.string.listen_together_room_name_invalid), ListenTogetherMessageType.WARNING)
            return
        }
        val trimmedRoomId = roomId?.trim()?.takeIf { it.isNotBlank() }
        if (trimmedRoomId != null && !trimmedRoomId.matches(Regex("\\d{4,8}"))) {
            emitMessage(text(R.string.listen_together_room_id_invalid), ListenTogetherMessageType.WARNING)
            return
        }

        runCatching {
            _state.value = _state.value.copy(joining = true, currentUserId = session.user.id)
            val config = repository.getConfig()
            val defaultName = text(
                R.string.listen_together_default_room_name,
                session.user.displayName.ifBlank { text(R.string.listen_together_default_me) },
            ).take(40)
            val effectiveName = (trimmedName ?: defaultName).take(40)
            val peopleLimit = config.maxPeopleLimit.coerceAtLeast(2)
            val effectiveMaxPeople = (maxPeople ?: config.defaultMaxPeople).coerceIn(2, peopleLimit)
            val effectiveMemberOperation = memberOperation ?: false
            val room = repository.createRoom(
                token = session.token,
                request = ListenTogetherCreateRoomRequest(
                    roomName = effectiveName,
                    roomId = trimmedRoomId,
                    maxPeople = effectiveMaxPeople,
                    memberOperation = effectiveMemberOperation,
                    replaceExisting = replaceExisting,
                ),
            )
            connectAndEnter(session, room.roomId, room)
        }.onFailure {
            _state.value = _state.value.copy(joining = false)
            if (!replaceExisting && it is ListenTogetherApiException && it.errorMsg == "USER_ALREADY_HAS_ROOM") {
                _events.tryEmit(
                    ListenTogetherUiEvent.ConfirmReplaceRoom(text(R.string.listen_together_replace_room_message)),
                )
            } else {
                emitMessage(errorMessage(it, text(R.string.listen_together_create_failed)))
            }
        }
    }

    suspend fun joinRoom(roomId: String) {
        val session = requireSession() ?: return
        val cleanRoomId = roomId.trim()
        if (!cleanRoomId.matches(Regex("\\d{4,8}"))) {
            emitMessage(text(R.string.listen_together_room_id_input_invalid), ListenTogetherMessageType.WARNING)
            return
        }
        runCatching {
            _state.value = _state.value.copy(joining = true, currentUserId = session.user.id)
            val room = repository.getRoom(session.token, cleanRoomId)
            connectAndEnter(session, room.roomId, room)
        }.onFailure {
            _state.value = _state.value.copy(joining = false)
            emitMessage(errorMessage(it, text(R.string.listen_together_join_failed)))
        }
    }

    suspend fun switchRoom(roomId: String) {
        val session = requireSession() ?: return
        val cleanRoomId = roomId.trim()
        if (!cleanRoomId.matches(Regex("\\d{4,8}"))) {
            emitMessage(text(R.string.listen_together_room_id_input_invalid), ListenTogetherMessageType.WARNING)
            return
        }
        if (_state.value.room?.roomId == cleanRoomId) return

        _state.value = _state.value.copy(joining = true, currentUserId = session.user.id)
        val targetRoom = runCatching {
            repository.getRoom(session.token, cleanRoomId)
        }.getOrElse {
            _state.value = _state.value.copy(joining = false)
            emitMessage(errorMessage(it, text(R.string.listen_together_query_failed)))
            return
        }

        val currentRoomId = _state.value.room?.roomId
        if (currentRoomId != null && currentRoomId != cleanRoomId) {
            val leaveAck = suspendCoroutine<ListenTogetherAck<Unit>> { continuation ->
                socketClient.emitLeave(currentRoomId) { continuation.resume(it) }
            }
            if (!leaveAck.success) {
                _state.value = _state.value.copy(joining = false)
                handleAckFailure(
                    leaveAck.errorMsg,
                    leaveAck.msg.ifBlank { text(R.string.listen_together_leave_current_failed) },
                )
                return
            }
            clearState(keepRoomForSwitch = true)
        }

        connectAndEnter(session, targetRoom.roomId, targetRoom)
    }

    val isInRoom: Boolean get() = _state.value.enabled

    fun leaveRoom() {
        val roomId = _state.value.room?.roomId
        if (roomId == null) {
            clearState()
            return
        }
        socketClient.emitLeave(roomId) {
            scope.launch {
                clearState()
                emitMessage(text(R.string.listen_together_left), ListenTogetherMessageType.SUCCESS)
            }
        }
    }

    /** 等待退房确认（或超时兜底清理），确保 roomActive 复位后再接管本地队列。 */
    suspend fun leaveRoomAndAwait(timeoutMs: Long = 3_000L) {
        val roomId = _state.value.room?.roomId
        if (roomId == null) {
            clearState()
            return
        }
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Unit> { continuation ->
                socketClient.emitLeave(roomId) {
                    if (continuation.isActive) continuation.resume(Unit)
                }
            }
        }
        clearState()
        emitMessage(text(R.string.listen_together_left), ListenTogetherMessageType.SUCCESS)
    }

    fun requestTogglePlayPause() {
        if (_state.value.room == null) {
            musicController.togglePlayPause(PlaybackControlSource.APP_UI)
            return
        }
        if (!guardControl()) return
        musicController.togglePlayPause(PlaybackControlSource.APP_UI)
    }

    fun requestPrevious() {
        if (!guardControl()) return
        val room = _state.value.room
        if (room == null) {
            musicController.previous(auto = false)
            return
        }
        val transitionId = beginTransition() ?: return
        if (_state.value.isHost) {
            playOffsetQueueItemAsHost(
                offset = -1,
                transitionId = transitionId,
                source = PlaybackControlSource.APP_UI,
            )
        } else {
            musicController.onLocalManualPlayRequested()
            emitQueueCommand(
                ListenTogetherQueueCommand(
                    command = QUEUE_COMMAND_PREVIOUS,
                    transitionId = transitionId,
                ),
            )
        }
    }

    fun requestNext() {
        if (!guardControl()) return
        val room = _state.value.room
        if (room == null) {
            musicController.next(auto = false)
            return
        }
        val transitionId = beginTransition() ?: return
        if (_state.value.isHost) {
            playOffsetQueueItemAsHost(
                offset = 1,
                transitionId = transitionId,
                source = PlaybackControlSource.APP_UI,
            )
        } else {
            musicController.onLocalManualPlayRequested()
            emitQueueCommand(
                ListenTogetherQueueCommand(
                    command = QUEUE_COMMAND_NEXT,
                    transitionId = transitionId,
                ),
            )
        }
    }

    fun requestPlaySong(song: SongInfo) {
        requestQueueSong(song)
    }

    fun requestQueueSong(song: SongInfo) {
        if (!guardControl()) return
        if (_state.value.room == null) {
            musicController.play(song)
            return
        }
        if (!song.supportsListenTogether()) {
            emitUnsupportedSong(song)
            return
        }
        val transitionId = beginTransition() ?: return
        if (_state.value.isHost) {
            addSongAndPlayAsHost(
                song = song,
                transitionId = transitionId,
                source = PlaybackControlSource.APP_UI,
            )
        } else {
            musicController.onLocalManualPlayRequested()
            emitQueueCommand(
                ListenTogetherQueueCommand(
                    command = QUEUE_COMMAND_ADD_AND_PLAY,
                    song = song.toListenTogetherSong(),
                    transitionId = transitionId,
                ),
            )
        }
    }

    fun requestPlayQueueItem(queueItemId: String) {
        if (!guardControl()) return
        if (_state.value.room == null) return
        val transitionId = beginTransition() ?: return
        if (_state.value.isHost) {
            playQueueItemAsHost(
                queueItemId = queueItemId,
                transitionId = transitionId,
                source = PlaybackControlSource.APP_UI,
            )
        } else {
            musicController.onLocalManualPlayRequested()
            emitQueueCommand(
                ListenTogetherQueueCommand(
                    command = QUEUE_COMMAND_PLAY_ITEM,
                    queueItemId = queueItemId,
                    transitionId = transitionId,
                ),
            )
        }
    }

    fun requestSwapAndPlayCd(
        currentSong: SongInfo,
        targetSong: SongInfo,
        currentQueueItemId: String? = null,
        targetQueueItemId: String? = null,
        onResult: (Boolean) -> Unit = {},
    ): Boolean {
        if (!guardControl()) return false
        if (musicController.currentSong.value.key() != currentSong.key()) return false
        if (_state.value.room == null) {
            if (currentQueueItemId != null || targetQueueItemId != null || currentSong.key() == targetSong.key()) return false
            return musicController.requestSwapAndPlayCd(currentSong, targetSong, onResult)
        }
        if (!targetSong.supportsListenTogether()) return false
        ensureHostQueueInitialized()
        val state = _state.value
        val queue = state.queue
        val current = queue.items.firstOrNull { it.queueItemId == queue.currentItemId } ?: return false
        if (queue.syncing || current.song.toSongInfo().key() != currentSong.key()) return false
        if (currentQueueItemId != null && current.queueItemId != currentQueueItemId) return false
        val targetId = targetQueueItemId ?: uniqueQueueItemIdForSong(targetSong) ?: return false
        val target = queue.items.firstOrNull { it.queueItemId == targetId } ?: return false
        if (targetId == current.queueItemId || target.song.toSongInfo().key() != targetSong.key()) return false
        val transitionId = beginTransition() ?: return false
        if (state.isHost) {
            if (!swapAndPlayQueueItemAsHost(current.queueItemId, targetId, queue.queueVersion, transitionId, PlaybackControlSource.APP_UI, onResult)) {
                endTransition(transitionId, ACTION_CHANGE_SONG)
                return false
            }
        } else {
            musicController.onLocalManualPlayRequested()
            emitQueueCommand(
                ListenTogetherQueueCommand(
                    command = QUEUE_COMMAND_SWAP_AND_PLAY,
                    currentItemId = current.queueItemId,
                    queueItemId = targetId,
                    queueVersion = queue.queueVersion,
                    transitionId = transitionId,
                ),
                onFailure = { onResult(false) },
            )
        }
        return true
    }

    fun requestRemoveQueueItem(queueItemId: String) {
        if (!guardControl()) return
        if (_state.value.room == null) return
        if (_state.value.isHost) {
            removeQueueItemAsHost(queueItemId)
        } else {
            emitQueueCommand(ListenTogetherQueueCommand(command = QUEUE_COMMAND_REMOVE_ITEM, queueItemId = queueItemId))
        }
    }

    fun updateMemberOperation(enabled: Boolean) {
        val state = _state.value
        val room = state.room ?: return
        if (!state.isHost) {
            emitMessage(text(R.string.listen_together_host_permission_only), ListenTogetherMessageType.WARNING)
            return
        }
        if (room.memberOperation == enabled) return
        socketClient.emitUpdateRoom(room.roomId, enabled) { handleRoomAck(it) }
    }

    fun kickMember(targetUserId: String) {
        val target = requireManageableMember(
            targetUserId = targetUserId,
            permissionMessage = text(R.string.listen_together_kick_permission_only),
            selfMessage = text(R.string.listen_together_kick_self_denied),
        ) ?: return
        val roomId = _state.value.room?.roomId ?: return
        socketClient.emitKickMember(roomId, target.userId) { ack ->
            scope.launch {
                if (ack.success) {
                    emitMessage(context.getString(R.string.listen_together_remove_member_success, target.displayName()), ListenTogetherMessageType.SUCCESS)
                } else {
                    handleMemberManagementAckFailure(
                        errorMsg = ack.errorMsg,
                        message = ack.msg.ifBlank { text(R.string.listen_together_kick_failed) },
                    )
                }
            }
        }
    }

    fun transferHost(targetUserId: String) {
        val target = requireManageableMember(
            targetUserId = targetUserId,
            permissionMessage = text(R.string.listen_together_transfer_permission_only),
            selfMessage = text(R.string.listen_together_transfer_self_denied),
        ) ?: return
        val roomId = _state.value.room?.roomId ?: return
        socketClient.emitTransferHost(roomId, target.userId) { ack ->
            scope.launch {
                if (ack.success) {
                    handleRoomAck(ack)
                    emitMessage(context.getString(R.string.listen_together_transfer_host_success, target.displayName()), ListenTogetherMessageType.SUCCESS)
                } else {
                    handleMemberManagementAckFailure(
                        errorMsg = ack.errorMsg,
                        message = ack.msg.ifBlank { text(R.string.listen_together_transfer_failed) },
                    )
                }
            }
        }
    }

    fun requestSeek(positionMs: Long) {
        // 普通播放不经过房间的歌曲协议与权限校验。
        val roomId = _state.value.room?.roomId ?: run {
            musicController.seekToPositionMs(positionMs)
            return
        }
        if (!guardControl()) return
        val song = musicController.currentSong.value ?: return
        val songRef = song.toListenTogetherSongRef() ?: run {
            emitUnsupportedSong(song)
            return
        }
        musicController.seekToPositionMs(positionMs)
        socketClient.emitSeek(
            roomId = roomId,
            songRef = songRef,
            position = positionMs.coerceAtLeast(0L),
        ) { handleRoomAck(it) }
    }

    fun shareText(): String? {
        val room = _state.value.room ?: return null
        return text(
            R.string.listen_together_share_text,
            room.roomId,
            ListenTogetherScanLink.buildWebLink(room.roomId),
        )
    }

    private fun connectAndEnter(
        session: AccountSessionStore.Session,
        roomId: String,
        initialRoom: ListenTogetherRoom,
    ) {
        musicController.setListenTogetherActive(true)
        _state.value = _state.value.copy(
            room = initialRoom,
            joining = true,
            lastVersion = initialRoom.version,
            currentUserId = session.user.id,
        )
        socketClient.connect(session.token, object : ListenTogetherSocketClient.Listener {
            override fun onConnected() {
                scope.launch {
                    _state.value = _state.value.copy(socketConnected = true)
                    updateHeartbeat()
                    if (_state.value.joining) emitJoin(roomId) else emitSync(roomId)
                }
            }

            override fun onDisconnected() {
                scope.launch {
                    _state.value = _state.value.copy(socketConnected = false, latencyMs = null)
                    updateHeartbeat()
                }
            }

            override fun onConnectError(message: String) {
                scope.launch {
                    _state.value = _state.value.copy(socketConnected = false, latencyMs = null, joining = false)
                    updateHeartbeat()
                    emitMessage(if (message.isBlank()) text(R.string.listen_together_connection_failed) else message)
                }
            }

            override fun onLatencyUpdated(latencyMs: Long) {
                scope.launch {
                    _state.value = _state.value.copy(latencyMs = latencyMs)
                }
            }

            override fun onBroadcast(event: String, raw: JsonObject) {
                scope.launch { handleBroadcast(event, raw) }
            }
        })
    }

    private fun emitJoin(roomId: String) {
        socketClient.emitJoin(roomId) { ack ->
            scope.launch {
                if (!ack.success) {
                    clearState()
                    handleAckFailure(ack.errorMsg, ack.msg.ifBlank { text(R.string.listen_together_join_failed) })
                    return@launch
                }
                val room = ack.data?.room
                if (room == null) {
                    handleAckFailure(null, text(R.string.listen_together_join_failed))
                    return@launch
                }
                applyRoom(room, joining = false)
                if (!publishPendingHostPlaylist()) syncPlayerToRoom(room, operatorUserId = null)
                requestQueueSnapshot()
            }
        }
    }

    private fun emitSync(roomId: String) {
        socketClient.emitSync(roomId) { ack ->
            scope.launch {
                if (!ack.success) {
                    handleAckFailure(ack.errorMsg, ack.msg.ifBlank { text(R.string.listen_together_sync_failed) })
                    return@launch
                }
                val room = ack.data?.room ?: return@launch
                applyRoom(room, joining = false)
                if (!publishPendingHostPlaylist()) syncPlayerToRoom(room, operatorUserId = null)
                requestQueueSnapshot()
            }
        }
    }

    private fun observeLocalPlayer() {
        scope.launch {
            musicController.currentSong.collect { song ->
                val key = song.key()
                if (lastSongKey == null) {
                    lastSongKey = key
                    return@collect
                }
                if (lastSongKey == key) return@collect
                lastSongKey = key
                if (song == null || !shouldEmitLocalPlayback()) return@collect
                if (!song.supportsListenTogether()) {
                    emitUnsupportedSong(song)
                    return@collect
                }
                if (key != null && expectedLocalSongKeys.remove(key)) {
                    return@collect
                }
                val transitionId = beginTransition() ?: return@collect
                val queueItemId = uniqueQueueItemIdForSong(song)
                emitChangeSong(
                    song = song,
                    autoPlay = musicController.isPlaying.value,
                    transitionId = transitionId,
                    queueItemId = queueItemId,
                )
            }
        }
        scope.launch {
            musicController.isPlaying.collect { playing ->
                val previous = lastPlaying
                lastPlaying = playing
                if (previous == null || previous == playing || !shouldEmitLocalPlayback() || activeCdSwapTransitionId != null) return@collect
                val room = _state.value.room ?: return@collect
                val song = musicController.currentSong.value ?: return@collect
                if (!song.supportsListenTogether()) return@collect
                if (playing) {
                    socketClient.emitPlay(
                        roomId = room.roomId,
                        song = song.toListenTogetherSong(musicController.duration.value),
                        position = musicController.currentPosition.value,
                    ) { handleRoomAck(it) }
                } else {
                    socketClient.emitPause(
                        roomId = room.roomId,
                        songRef = song.toListenTogetherSongRef() ?: return@collect,
                        position = musicController.currentPosition.value,
                    ) { handleRoomAck(it) }
                }
            }
        }
        scope.launch {
            musicController.playbackState.collect { playbackState ->
                if (playbackState != Player.STATE_ENDED) return@collect
                val state = _state.value
                if (!state.enabled || !state.socketConnected || state.syncingFromRemote || !state.isHost ||
                    musicController.isApplyingPlaylistReplacement || pendingHostPlaylistReplacement) return@collect
                val room = _state.value.room ?: return@collect
                val key = musicController.currentSong.value.key()
                if (key == null || lastEndedSongKey == key) return@collect
                lastEndedSongKey = key
                // 自动续播与用户手动 next 共用防抖窗口，避免一首歌尾 500ms 内手动 next 撞自动 advance 出双切。
                val transitionId = beginTransition() ?: return@collect
                if (playOffsetQueueItemAsHost(offset = 1, transitionId = transitionId)) return@collect
                val song = musicController.currentSong.value ?: return@collect
                val songRef = song.toListenTogetherSongRef() ?: return@collect
                socketClient.emitEnded(
                    roomId = room.roomId,
                    songRef = songRef,
                    position = musicController.duration.value,
                    transitionId = transitionId,
                ) { handleRoomAck(it) }
            }
        }
    }

    private fun emitChangeSong(
        song: SongInfo,
        autoPlay: Boolean,
        transitionId: String,
        queueItemId: String?,
    ) {
        if (!song.supportsListenTogether()) {
            emitUnsupportedSong(song)
            return
        }
        val room = _state.value.room ?: return
        socketClient.emitChangeSong(
            roomId = room.roomId,
            song = song.toListenTogetherSong(musicController.duration.value),
            autoPlay = autoPlay,
            transitionId = transitionId,
            queueItemId = queueItemId,
        ) { ack ->
            handleRoomAck(ack)
            if (ack.success && ack.data?.applied != false) {
                scope.launch {
                    endTransition(ack.data?.transitionId ?: transitionId, action = ACTION_CHANGE_SONG)
                }
            }
        }
    }

    private fun ensureHostQueueInitialized() {
        val state = _state.value
        if (!state.isHost || state.queue.items.isNotEmpty()) return
        val currentSong = musicController.currentSong.value
        val songs = musicController.playList.value
            .filter { it.supportsListenTogether() }
            .toMutableList()
        if (currentSong != null && currentSong.supportsListenTogether()) {
            val exists = songs.any { it.type == currentSong.type && it.id == currentSong.id }
            if (!exists) songs.add(0, currentSong)
        }
        val items = songs.map { it.toQueueItem(state.currentUserId) }
        val currentItemId = currentSong?.let { song ->
            items.firstOrNull { it.song.source == song.type.name.lowercase() && it.song.id == song.id }?.queueItemId
        } ?: items.firstOrNull()?.queueItemId
        _state.value = state.copy(
            queue = ListenTogetherQueueState(
                queueVersion = state.queue.queueVersion + 1,
                currentItemId = currentItemId,
                items = items,
            ),
        )
    }

    private fun onPlaylistReplaced(result: PlaylistSetResult.Applied) {
        val state = _state.value
        if (!state.isHost) return
        val selected = result.songs.getOrNull(result.startIndex) ?: return
        if (!selected.supportsListenTogether()) {
            emitUnsupportedSong(selected)
            return
        }
        // 先取消旧任务，再同步发布队列；currentSong 的 collector 可能已在通知前被唤醒。
        hostPlaybackJob?.cancel()
        hostPlaybackJob = null
        activeHostTransitionId = null
        activeCdSwapTransitionId = null
        syncSeq += 1
        syncJob?.cancel()
        syncJob = null
        expectedLocalSongKeys.clear()
        lastSongKey = selected.key()
        lastEndedSongKey = null
        val queue = replaceHostPlaylistQueue(
            previous = state.queue,
            songs = result.songs.filter {
                it.supportsListenTogether() && it.playable
            }.map { it.toListenTogetherSong() },
            selected = selected.toListenTogetherSong(),
            userId = state.currentUserId,
        )
        _state.value = _state.value.copy(queue = queue, syncingFromRemote = false)
        pendingHostPlaylistReplacement = true
        publishPendingHostPlaylist(initialRequest = true)
    }

    /** 断连期间保留房主已提交的列表，重连先发队列再发歌曲，不能应用旧房间歌曲。 */
    private fun publishPendingHostPlaylist(initialRequest: Boolean = false): Boolean {
        if (!pendingHostPlaylistReplacement) return false
        val state = _state.value
        if (!state.isHost) {
            pendingHostPlaylistReplacement = false
            return false
        }
        if (!state.socketConnected) return true
        val room = state.room ?: return false
        val queue = state.queue
        val item = queue.items.firstOrNull { it.queueItemId == queue.currentItemId } ?: return false
        val transitionId = UUID.randomUUID().toString()
        adoptTransition(transitionId)
        emitQueueDelta(queue)
        socketClient.emitChangeSong(
            roomId = room.roomId,
            song = item.song,
            autoPlay = playlistReplacementAutoPlay(initialRequest, musicController.playWhenReady),
            transitionId = transitionId,
            queueItemId = item.queueItemId,
        ) { ack ->
            scope.launch {
                if (_state.value.room?.roomId != room.roomId) return@launch
                handleRoomAck(ack)
                if (ack.success && ack.data?.applied != false &&
                    _state.value.queue.queueVersion == queue.queueVersion) {
                    pendingHostPlaylistReplacement = false
                    endTransition(ack.data?.transitionId ?: transitionId, ACTION_CHANGE_SONG)
                    publishLatestHostPlaybackIntent()
                }
            }
        }
        return true
    }

    /** 取链、暂停或断连等待 ACK 期间意图和进度仍可变化，提交后再补齐最新快照。 */
    private fun publishLatestHostPlaybackIntent() {
        val state = _state.value
        val room = state.room ?: return
        if (!state.isHost || !state.socketConnected) return
        val song = musicController.currentSong.value ?: return
        val songRef = song.toListenTogetherSongRef() ?: return
        val position = musicController.currentPosition.value.coerceAtLeast(0L)
        if (musicController.playWhenReady) {
            socketClient.emitPlay(
                roomId = room.roomId,
                song = song.toListenTogetherSong(musicController.duration.value),
                position = position,
            ) { handleRoomAck(it) }
        } else {
            socketClient.emitPause(room.roomId, songRef, position) { handleRoomAck(it) }
        }
    }

    private fun addSongAndPlayAsHost(
        song: SongInfo,
        addedByUserId: String = _state.value.currentUserId,
        transitionId: String,
        source: PlaybackControlSource = PlaybackControlSource.LISTEN_TOGETHER,
    ) {
        if (!song.supportsListenTogether()) {
            emitUnsupportedSong(song)
            return
        }
        ensureHostQueueInitialized()
        val item = song.toQueueItem(addedByUserId)
        val state = _state.value
        val queue = state.queue.copy(
            queueVersion = state.queue.queueVersion + 1,
            currentItemId = item.queueItemId,
            items = state.queue.items + item,
            syncing = false,
            snapshotId = null,
        )
        _state.value = state.copy(queue = queue)
        playQueueSongAsHost(item, queue, transitionId, source = source)
    }

    private fun playQueueItemAsHost(
        queueItemId: String,
        transitionId: String,
        source: PlaybackControlSource = PlaybackControlSource.LISTEN_TOGETHER,
    ) {
        ensureHostQueueInitialized()
        val state = _state.value
        val item = state.queue.items.firstOrNull { it.queueItemId == queueItemId } ?: return
        val queue = state.queue.copy(
            currentItemId = item.queueItemId,
            syncing = false,
            snapshotId = null,
        )
        _state.value = state.copy(queue = queue)
        // 纯指针移动（next/prev/play-item，items 不变）只发 change_song，
        // 队列当前指针由接收端跟随 room.song 推导，避免两通道分叉导致信息不一致。
        playQueueSongAsHost(item, queue, transitionId, emitDelta = false, source = source)
    }

    private fun swapAndPlayQueueItemAsHost(
        currentItemId: String,
        targetItemId: String,
        expectedVersion: Long,
        transitionId: String,
        source: PlaybackControlSource = PlaybackControlSource.LISTEN_TOGETHER,
        onResult: (Boolean) -> Unit = {},
    ): Boolean {
        ensureHostQueueInitialized()
        val state = _state.value
        val queue = state.queue
        val room = state.room ?: return false
        if (!state.isHost || !state.socketConnected || queue.syncing || queue.queueVersion != expectedVersion || queue.currentItemId != currentItemId) return false
        val current = queue.currentIndex()
        val target = queue.items.indexOfFirst { it.queueItemId == targetItemId }
        if (current < 0 || target < 0 || current == target ||
            queue.items[current].song.toSongInfo().key() != musicController.currentSong.value.key()) return false
        val item = queue.items[target]
        val items = queue.items.toMutableList().apply {
            this[target] = this[current]
            this[current] = item
        }
        val swapped = queue.copy(queueVersion = queue.queueVersion + 1, currentItemId = item.queueItemId, items = items)
        playQueueSongAsHost(
            item, swapped, transitionId, source = source, expectedQueue = queue,
            canApplySwap = {
                val now = _state.value
                now.isHost && now.room?.roomId == room.roomId &&
                    (source == PlaybackControlSource.APP_UI || now.room?.memberOperation == true)
            },
            onResult = onResult,
        )
        return true
    }

    private fun playOffsetQueueItemAsHost(
        offset: Int,
        transitionId: String,
        source: PlaybackControlSource = PlaybackControlSource.LISTEN_TOGETHER,
    ): Boolean {
        ensureHostQueueInitialized()
        val queue = _state.value.queue
        if (queue.items.isEmpty()) return false
        val currentIndex = queue.currentIndex().takeIf { it >= 0 } ?: currentQueueIndexFromSong(queue)
        val targetIndex = when {
            offset > 0 && currentIndex >= queue.items.lastIndex -> 0
            offset > 0 -> currentIndex + 1
            offset < 0 && currentIndex <= 0 -> queue.items.lastIndex
            offset < 0 -> currentIndex - 1
            else -> currentIndex
        }
        val target = queue.items.getOrNull(targetIndex) ?: return false
        playQueueItemAsHost(target.queueItemId, transitionId, source = source)
        return true
    }

    private fun removeQueueItemAsHost(queueItemId: String) {
        ensureHostQueueInitialized()
        val state = _state.value
        val queue = state.queue
        val removeIndex = queue.items.indexOfFirst { it.queueItemId == queueItemId }
        if (removeIndex < 0) return
        val wasCurrent = queue.currentItemId == queueItemId
        val nextItems = queue.items.filterNot { it.queueItemId == queueItemId }
        val nextCurrent = when {
            !wasCurrent -> queue.currentItemId
            nextItems.isEmpty() -> null
            else -> nextItems[removeIndex.coerceAtMost(nextItems.lastIndex)].queueItemId
        }
        val nextQueue = queue.copy(
            queueVersion = queue.queueVersion + 1,
            currentItemId = nextCurrent,
            items = nextItems,
            syncing = false,
            snapshotId = null,
        )
        _state.value = state.copy(queue = nextQueue)
        emitQueueDelta(nextQueue)
        if (!wasCurrent) return
        val nextItem = nextItems.firstOrNull { it.queueItemId == nextCurrent }
        if (nextItem != null) {
            val transitionId = beginTransition() ?: UUID.randomUUID().toString().also(::adoptTransition)
            playQueueSongAsHost(nextItem, nextQueue, transitionId, emitDelta = false)
        } else {
            musicController.pauseCurrent(PlaybackControlSource.LISTEN_TOGETHER)
            val song = musicController.currentSong.value
            if (song != null) {
                state.room?.roomId?.let { roomId ->
                    socketClient.emitPause(
                        roomId = roomId,
                        songRef = song.toListenTogetherSongRef() ?: return@let,
                        position = musicController.currentPosition.value,
                    ) { handleRoomAck(it) }
                }
            }
        }
    }

    private fun playQueueSongAsHost(
        item: ListenTogetherQueueItem,
        queue: ListenTogetherQueueState,
        transitionId: String,
        emitDelta: Boolean = true,
        source: PlaybackControlSource = PlaybackControlSource.LISTEN_TOGETHER,
        expectedQueue: ListenTogetherQueueState? = null,
        canApplySwap: () -> Boolean = { true },
        onResult: (Boolean) -> Unit = {},
    ) {
        val song = item.song.toSongInfo() ?: run {
            emitUnsupportedSource(item.song.source)
            onResult(false)
            return
        }
        val targetKey = song.key()
        if (targetKey != null && targetKey != musicController.currentSong.value.key()) {
            expectedLocalSongKeys.add(targetKey)
        }
        activeHostTransitionId = transitionId
        if (expectedQueue != null) activeCdSwapTransitionId = transitionId
        hostPlaybackJob?.cancel()
        hostPlaybackJob = scope.launch {
            var applied = false
            var completed = false
            try {
                applied = musicController.playLatest(
                    songInfo = song,
                    autoPlay = true,
                    source = source,
                    onApplied = {
                        // 在媒体项提交的同一主线程边界交换权威队列，防止清理 IO 期间的新操作抢占旧队列。
                        if (expectedQueue != null) {
                            _state.value = _state.value.copy(queue = queue)
                            emitQueueDelta(queue)
                            emitChangeSong(song, autoPlay = true, transitionId = transitionId, queueItemId = item.queueItemId)
                            completed = true
                        }
                    },
                    canApply = {
                        expectedQueue == null || (canApplySwap() && _state.value.queue == expectedQueue &&
                            activeHostTransitionId == transitionId)
                    },
                )
                if (expectedQueue != null) return@launch
                if (!applied || activeHostTransitionId != transitionId) return@launch
                if (emitDelta) emitQueueDelta(queue)
                emitChangeSong(
                    song = song,
                    autoPlay = true,
                    transitionId = transitionId,
                    queueItemId = item.queueItemId,
                )
                completed = true
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                emitMessage(error.message ?: text(R.string.listen_together_change_song_failed))
            } finally {
                if (!applied && targetKey != null) expectedLocalSongKeys.remove(targetKey)
                if (activeHostTransitionId == transitionId) {
                    activeHostTransitionId = null
                }
                if (activeCdSwapTransitionId == transitionId) activeCdSwapTransitionId = null
                if (!completed && expectedQueue != null) endTransition(transitionId, ACTION_CHANGE_SONG)
                onResult(completed)
            }
        }
    }

    private fun emitQueueCommand(command: ListenTogetherQueueCommand, onFailure: () -> Unit = {}) {
        val room = _state.value.room ?: return
        socketClient.emitQueueEvent(
            roomId = room.roomId,
            kind = QUEUE_KIND_COMMAND,
            targetUserId = room.hostUserId,
            data = mapOf(
                "command" to command.command,
                "queueItemId" to command.queueItemId,
                "song" to command.song,
                "transitionId" to command.transitionId,
                "currentItemId" to command.currentItemId,
                "queueVersion" to command.queueVersion,
            ),
        ) { ack ->
            scope.launch {
                if (!ack.success) {
                    handleAckFailure(
                        ack.errorMsg,
                        ack.msg.ifBlank { text(R.string.listen_together_queue_operation_failed) },
                    )
                    onFailure()
                }
            }
        }
    }

    private fun requestQueueSnapshot() {
        val room = _state.value.room ?: return
        if (_state.value.isHost) return
        _state.value = _state.value.copy(queue = _state.value.queue.copy(syncing = true))
        socketClient.emitQueueEvent(
            roomId = room.roomId,
            kind = QUEUE_KIND_SNAPSHOT_REQUEST,
            targetUserId = room.hostUserId,
        ) { ack ->
            scope.launch {
                if (!ack.success) {
                    handleAckFailure(
                        ack.errorMsg,
                        ack.msg.ifBlank { text(R.string.listen_together_queue_request_failed) },
                    )
                }
            }
        }
    }

    private fun sendQueueSnapshot(targetUserId: String) {
        ensureHostQueueInitialized()
        val room = _state.value.room ?: return
        val queue = _state.value.queue
        val snapshotId = UUID.randomUUID().toString()
        val chunks = queue.items.chunked(QUEUE_SNAPSHOT_CHUNK_SIZE).ifEmpty { listOf(emptyList()) }
        scope.launch {
            chunks.forEachIndexed { index, items ->
                socketClient.emitQueueEvent(
                    roomId = room.roomId,
                    kind = QUEUE_KIND_SNAPSHOT_CHUNK,
                    targetUserId = targetUserId,
                    data = mapOf(
                        "snapshotId" to snapshotId,
                        "queueVersion" to queue.queueVersion,
                        "total" to queue.items.size,
                        "chunkIndex" to index,
                        "chunkCount" to chunks.size,
                        "currentItemId" to queue.currentItemId,
                        "items" to items,
                    ),
                )
                if (index < chunks.lastIndex) delay(QUEUE_SNAPSHOT_CHUNK_DELAY_MS)
            }
        }
    }

    private fun emitQueueDelta(queue: ListenTogetherQueueState = _state.value.queue) {
        val room = _state.value.room ?: return
        socketClient.emitQueueEvent(
            roomId = room.roomId,
            kind = QUEUE_KIND_DELTA,
            data = mapOf(
                "queueVersion" to queue.queueVersion,
                "currentItemId" to queue.currentItemId,
                "items" to queue.items,
            ),
        )
    }

    private fun handleQueueEvent(data: JsonObject?) {
        val kind = data.getString("kind")
        val fromUserId = data.getString("fromUserId")
        if (fromUserId == _state.value.currentUserId) return
        if ((kind == QUEUE_KIND_SNAPSHOT_CHUNK || kind == QUEUE_KIND_DELTA) &&
            !shouldAcceptHostQueueStructure(
                currentUserId = _state.value.currentUserId,
                hostUserId = _state.value.room?.hostUserId,
                fromUserId = fromUserId,
            )) return
        when (kind) {
            QUEUE_KIND_SNAPSHOT_REQUEST -> {
                if (_state.value.isHost && fromUserId.isNotBlank()) sendQueueSnapshot(fromUserId)
            }
            QUEUE_KIND_SNAPSHOT_CHUNK -> applyQueueSnapshotChunk(
                gson.fromJson(data, ListenTogetherQueueSnapshotChunk::class.java),
            )
            QUEUE_KIND_COMMAND -> {
                if (_state.value.isHost && fromUserId.isNotBlank()) {
                    handleQueueCommand(fromUserId, gson.fromJson(data, ListenTogetherQueueCommand::class.java))
                }
            }
            QUEUE_KIND_DELTA -> applyQueueDelta(gson.fromJson(data, ListenTogetherQueueDelta::class.java))
        }
    }

    private fun handleQueueCommand(fromUserId: String, command: ListenTogetherQueueCommand) {
        val room = _state.value.room ?: return
        if (!room.memberOperation) return
        val transitionId = command.transitionId
            ?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()
        when (command.command) {
            QUEUE_COMMAND_ADD_AND_PLAY -> command.song?.toSongInfo()?.let {
                adoptTransition(transitionId)
                addSongAndPlayAsHost(it, fromUserId, transitionId)
            }
            QUEUE_COMMAND_PLAY_ITEM -> command.queueItemId?.let {
                adoptTransition(transitionId)
                playQueueItemAsHost(it, transitionId)
            }
            QUEUE_COMMAND_SWAP_AND_PLAY -> {
                val current = command.currentItemId ?: return
                val target = command.queueItemId ?: return
                val version = command.queueVersion ?: return
                if (_state.value.pendingTransition) return
                adoptTransition(transitionId)
                if (!swapAndPlayQueueItemAsHost(current, target, version, transitionId)) {
                    endTransition(transitionId, ACTION_CHANGE_SONG)
                }
            }
            QUEUE_COMMAND_REMOVE_ITEM -> command.queueItemId?.let { removeQueueItemAsHost(it) }
            QUEUE_COMMAND_NEXT -> {
                adoptTransition(transitionId)
                playOffsetQueueItemAsHost(offset = 1, transitionId = transitionId)
            }
            QUEUE_COMMAND_PREVIOUS -> {
                adoptTransition(transitionId)
                playOffsetQueueItemAsHost(offset = -1, transitionId = transitionId)
            }
        }
    }

    private fun applyQueueSnapshotChunk(chunk: ListenTogetherQueueSnapshotChunk) {
        if (chunk.snapshotId.isBlank() || chunk.chunkCount <= 0) return
        if (!shouldAcceptQueueSnapshotVersion(
                chunk.queueVersion,
                maxOf(_state.value.queue.queueVersion, pendingSnapshotQueueVersion),
            )) return
        if (pendingSnapshotId != chunk.snapshotId) {
            pendingSnapshotId = chunk.snapshotId
            pendingSnapshotChunkCount = chunk.chunkCount
            pendingSnapshotQueueVersion = chunk.queueVersion
            pendingSnapshotChunks.clear()
            _state.value = _state.value.copy(
                queue = _state.value.queue.copy(syncing = true, snapshotId = chunk.snapshotId),
            )
        }
        pendingSnapshotChunks[chunk.chunkIndex] = chunk.items
        if (pendingSnapshotChunks.size < pendingSnapshotChunkCount) return
        val items = (0 until pendingSnapshotChunkCount)
            .flatMap { pendingSnapshotChunks[it].orEmpty() }
            .filter { it.song.supportsListenTogether() }
        _state.value = _state.value.copy(
            queue = ListenTogetherQueueState(
                queueVersion = chunk.queueVersion,
                currentItemId = chunk.currentItemId?.takeIf { id -> items.any { it.queueItemId == id } },
                items = items,
                syncing = false,
                snapshotId = null,
            ),
        )
        pendingSnapshotId = null
        pendingSnapshotChunkCount = 0
        pendingSnapshotQueueVersion = -1L
        pendingSnapshotChunks.clear()
    }

    private fun applyQueueDelta(delta: ListenTogetherQueueDelta) {
        if (delta.queueVersion < _state.value.queue.queueVersion) return
        if (pendingSnapshotQueueVersion < delta.queueVersion) {
            pendingSnapshotId = null
            pendingSnapshotChunkCount = 0
            pendingSnapshotQueueVersion = -1L
            pendingSnapshotChunks.clear()
        }
        val currentQueue = _state.value.queue
        val items = delta.items.filter { it.song.supportsListenTogether() }
        val retainedCurrentItemId = currentQueue.currentItemId
            ?.takeIf { currentId -> items.any { it.queueItemId == currentId } }
        _state.value = _state.value.copy(
            queue = ListenTogetherQueueState(
                queueVersion = delta.queueVersion,
                currentItemId = retainedCurrentItemId,
                items = items,
                syncing = false,
                snapshotId = null,
            ),
        )
    }

    /**
     * 让队列当前指针跟随权威的 room.song：纯指针移动类操作不再单独广播 QUEUE_DELTA，
     * 当前项由这条 change_song 推导，保证「显示的歌」与「播放的歌」始终一致。
     * items 列表仍由 snapshot / 结构性 delta 维护，互不冲突。
     */
    private fun alignQueuePointerToRoomSong(song: ListenTogetherSong?, queueItemId: String?) {
        val queue = _state.value.queue
        val resolution = resolveQueuePointer(queue, song, queueItemId)
        val resolvedItemId = resolution.queueItemId
        if (resolvedItemId != null && queue.currentItemId != resolvedItemId) {
            _state.value = _state.value.copy(queue = queue.copy(currentItemId = resolvedItemId))
        }
        if (resolution.requestSnapshot && !_state.value.isHost) {
            requestQueueSnapshot()
        }
    }

    private fun uniqueQueueItemIdForSong(song: SongInfo): String? {
        val matches = _state.value.queue.items.filter {
            it.song.source.equals(song.type.name, ignoreCase = true) && it.song.id == song.id
        }
        return matches.singleOrNull()?.queueItemId
    }

    private fun currentQueueIndexFromSong(queue: ListenTogetherQueueState): Int {
        val song = musicController.currentSong.value ?: return 0
        return queue.items.indexOfFirst {
            it.song.source == song.type.name.lowercase() && it.song.id == song.id
        }.takeIf { it >= 0 } ?: 0
    }

    private fun targetQueueSong(offset: Int): SongInfo? {
        val songs = musicController.playList.value
        if (songs.isEmpty()) return null
        val current = musicController.currentSong.value
        val currentIndex = songs.indexOfFirst { current != null && it.type == current.type && it.id == current.id }
            .takeIf { it >= 0 }
            ?: musicController.currentIndex.value.coerceIn(0, songs.lastIndex)
        val targetIndex = when {
            offset > 0 && currentIndex >= songs.lastIndex -> 0
            offset > 0 -> currentIndex + 1
            offset < 0 && currentIndex <= 0 -> songs.lastIndex
            offset < 0 -> currentIndex - 1
            else -> currentIndex
        }
        return songs.getOrNull(targetIndex)
    }

    private fun updateHeartbeat() {
        val state = _state.value
        val shouldRun = state.room != null &&
            state.socketConnected &&
            state.room.hostUserId == state.currentUserId
        if (!shouldRun) {
            heartbeatJob?.cancel()
            heartbeatJob = null
            return
        }
        if (heartbeatJob?.isActive == true) return
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(HOST_HEARTBEAT_INTERVAL_MS)
                emitHostHeartbeat()
            }
        }
    }

    private fun emitHostHeartbeat() {
        val room = _state.value.room ?: return
        if (!_state.value.socketConnected || room.hostUserId != _state.value.currentUserId) return
        if (pendingHostPlaylistReplacement) {
            publishPendingHostPlaylist()
            return
        }
        if (activeHostTransitionId != null || hostPlaybackJob?.isActive == true) return
        val song = musicController.currentSong.value ?: return
        if (!song.supportsListenTogether()) return
        val position = musicController.currentPosition.value.coerceAtLeast(0L)
        if (musicController.isPlaying.value) {
            socketClient.emitPlay(
                roomId = room.roomId,
                song = song.toListenTogetherSong(musicController.duration.value),
                position = position,
            ) { handleRoomAck(it) }
            return
        }
        if (room.song == null) {
            val transitionId = UUID.randomUUID().toString()
            socketClient.emitChangeSong(
                roomId = room.roomId,
                song = song.toListenTogetherSong(musicController.duration.value),
                autoPlay = false,
                transitionId = transitionId,
                queueItemId = uniqueQueueItemIdForSong(song),
            ) { handleRoomAck(it) }
        } else {
            socketClient.emitPause(
                roomId = room.roomId,
                songRef = song.toListenTogetherSongRef() ?: return,
                position = position,
            ) { handleRoomAck(it) }
        }
    }

    private fun handleRoomAck(ack: ListenTogetherAck<ListenTogetherRoomAckData>) {
        scope.launch {
            if (!ack.success) {
                handleAckFailure(ack.errorMsg, ack.msg.ifBlank { text(R.string.listen_together_sync_failed) })
                return@launch
            }
            ack.data?.room
                ?.takeIf { it.version >= _state.value.lastVersion }
                ?.let { applyRoom(it, joining = false) }
        }
    }

    private fun handleBroadcast(event: String, raw: JsonObject) {
        val roomId = raw.getString("roomId")
        val currentRoomId = _state.value.room?.roomId ?: return
        if (roomId != currentRoomId) return
        val data = raw.getAsJsonObject("data")
        if (event == "QUEUE_EVENT") {
            handleQueueEvent(data)
            return
        }
        val version = raw.getLong("version")
        if (version < _state.value.lastVersion) return

        when (event) {
            "ROOM_STATE_CHANGED" -> {
                val payload = gson.fromJson(data, ListenTogetherStateChangedData::class.java)
                applyRoom(payload.room, joining = false, version = version)
                if (payload.action == ACTION_CHANGE_SONG) {
                    alignQueuePointerToRoomSong(payload.room.song, payload.queueItemId)
                }
                syncPlayerToRoom(payload.room, payload.operator?.userId, forceSeek = payload.action == ACTION_CHANGE_SONG)
                endTransition(payload.transitionId, payload.action)
            }
            "ROOM_UPDATED" -> {
                val payload = gson.fromJson(data, ListenTogetherRoomDataPayload::class.java)
                applyRoom(payload.room, joining = false, version = version)
            }
            "MEMBER_JOINED" -> {
                val payload = updateMembers(data, version)
                emitHostHeartbeat()
                if (_state.value.isHost) {
                    payload.member?.userId?.takeIf { it != _state.value.currentUserId }?.let { sendQueueSnapshot(it) }
                }
            }
            "MEMBER_LEFT" -> updateMembers(data, version)
            "MEMBER_KICKED" -> {
                val payload = gson.fromJson(data, ListenTogetherKickedData::class.java)
                if (payload.targetUserId == _state.value.currentUserId) {
                    clearState()
                    emitMessage(text(R.string.listen_together_kicked), ListenTogetherMessageType.WARNING)
                } else {
                    updateCurrentRoom(version) { it.copy(members = payload.members) }
                }
            }
            "HOST_TRANSFERRED" -> {
                val payload = gson.fromJson(data, ListenTogetherHostTransferredData::class.java)
                updateCurrentRoom(version) { it.copy(hostUserId = payload.newHostUserId, members = payload.members) }
            }
            "ROOM_DESTROYED" -> {
                clearState()
                emitMessage(text(R.string.listen_together_room_closed), ListenTogetherMessageType.INFO)
            }
            "ERROR_MESSAGE" -> emitMessage(
                data?.getString("msg").orEmpty().ifBlank { text(R.string.listen_together_sync_error) },
            )
        }
    }

    private fun updateMembers(data: JsonObject?, version: Long): ListenTogetherMembersData {
        val payload = gson.fromJson(data, ListenTogetherMembersData::class.java)
        updateCurrentRoom(version) { room ->
            room.copy(
                hostUserId = payload.newHostUserId?.takeIf { it.isNotBlank() } ?: room.hostUserId,
                members = payload.members,
            )
        }
        return payload
    }

    private fun syncPlayerToRoom(room: ListenTogetherRoom, operatorUserId: String?, forceSeek: Boolean = false) {
        if (pendingHostPlaylistReplacement && _state.value.isHost) return
        val remoteSong = room.song ?: return
        val remoteSongInfo = remoteSong.toSongInfo() ?: run {
            emitUnsupportedSource(remoteSong.source)
            return
        }
        // 自己刚 emit 的操作（host 或开放权限的成员），本地播放器已经在调用方主动同步过；
        // server 的回声广播仅用于元数据，不应再回放或 seek，否则会触发 observeLocalPlayer
        // 二次 emit 引起两首歌之间反复跳动。
        if (!operatorUserId.isNullOrBlank() && operatorUserId == _state.value.currentUserId) return
        // 串行化：领取最新令牌并取消上一个尚未完成的 sync 协程，避免快速连切时多个协程
        // 重叠把 syncingFromRemote 标志互相踩踏，导致抑制失效引发回发 change_song 的反馈环。
        val seq = ++syncSeq
        syncJob?.cancel()
        syncJob = scope.launch {
            val localSong = musicController.currentSong.value
            val sameSong = localSong?.type == remoteSongInfo.type && localSong.id == remoteSongInfo.id
            _state.value = _state.value.copy(syncingFromRemote = true)
            try {
                if (!sameSong) {
                    val applied = musicController.playLatest(
                        songInfo = remoteSongInfo,
                        autoPlay = false,
                        source = PlaybackControlSource.LISTEN_TOGETHER,
                    )
                    if (!applied || seq != syncSeq) return@launch
                }
                // 各设备取云盘签名耗时不同，准备完成后再计算当前房间进度。
                val target = room.targetPosition()
                val current = musicController.currentPosition.value
                if ((sameSong && forceSeek) || abs(current - target) > 1000L) {
                    musicController.seekToPositionMs(target)
                }
                when (room.status) {
                    ListenTogetherRoom.STATUS_PLAYING -> musicController.setPlaying(
                        playing = true,
                        source = PlaybackControlSource.LISTEN_TOGETHER,
                    )
                    ListenTogetherRoom.STATUS_PAUSED -> musicController.setPlaying(
                        playing = false,
                        source = PlaybackControlSource.LISTEN_TOGETHER,
                    )
                    ListenTogetherRoom.STATUS_ENDED -> {
                        musicController.setPlaying(
                            playing = false,
                            source = PlaybackControlSource.LISTEN_TOGETHER,
                        )
                        musicController.seekToPositionMs(room.position)
                    }
                }
                delay(250)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                emitMessage(error.message ?: text(R.string.listen_together_song_sync_failed))
            } finally {
                // 只有持最新令牌的协程才清除抑制标志；被取消的旧协程 seq 已过期，不会误清。
                if (seq == syncSeq) {
                    _state.value = _state.value.copy(syncingFromRemote = false)
                }
            }
        }
    }

    private fun applyRoom(room: ListenTogetherRoom, joining: Boolean, version: Long = room.version) {
        musicController.setListenTogetherActive(true)
        _state.value = _state.value.copy(
            room = room,
            joining = joining,
            lastVersion = version.coerceAtLeast(room.version),
        )
        if (!_state.value.isHost) pendingHostPlaylistReplacement = false
        ensureHostQueueInitialized()
        updateHeartbeat()
    }

    private fun updateCurrentRoom(version: Long, block: (ListenTogetherRoom) -> ListenTogetherRoom) {
        val room = _state.value.room ?: return
        _state.value = _state.value.copy(room = block(room), lastVersion = version)
        if (!_state.value.isHost) pendingHostPlaylistReplacement = false
        ensureHostQueueInitialized()
        updateHeartbeat()
    }

    private fun shouldEmitLocalPlayback(): Boolean {
        val state = _state.value
        return state.enabled && state.socketConnected && !state.syncingFromRemote && canControl(state) &&
            !(state.isHost && musicController.isApplyingPlaylistReplacement) && !pendingHostPlaylistReplacement
    }

    private fun guardControl(): Boolean {
        val state = _state.value
        if (!state.enabled) return true
        if (!state.socketConnected) {
            emitMessage(text(R.string.listen_together_reconnecting), ListenTogetherMessageType.INFO)
            return false
        }
        if (canControl(state)) return true
        emitMessage(text(R.string.listen_together_host_controlling), ListenTogetherMessageType.WARNING)
        socketClient.emitSync(state.room?.roomId ?: return false) { ack ->
            scope.launch {
                if (ack.success) ack.data?.room?.let { applyRoom(it, joining = false) }
            }
        }
        return false
    }

    private fun beginTransition(): String? {
        val state = _state.value
        if (!state.enabled || state.pendingTransition) return null
        val transitionId = UUID.randomUUID().toString()
        adoptTransition(transitionId)
        return transitionId
    }

    private fun adoptTransition(transitionId: String) {
        _state.value = _state.value.copy(pendingTransitionId = transitionId)
        transitionResetJob?.cancel()
        transitionResetJob = scope.launch {
            delay(TRANSITION_DEBOUNCE_MS)
            if (_state.value.pendingTransitionId == transitionId) {
                _state.value = _state.value.copy(pendingTransitionId = null)
            }
        }
    }

    private fun endTransition(transitionId: String?, action: String) {
        if (!shouldCompleteTransition(action, _state.value.pendingTransitionId, transitionId)) return
        transitionResetJob?.cancel()
        transitionResetJob = null
        _state.value = _state.value.copy(pendingTransitionId = null)
    }

    private fun canControl(state: ListenTogetherState): Boolean {
        val room = state.room ?: return false
        return room.hostUserId == state.currentUserId || room.memberOperation
    }

    private fun requireManageableMember(
        targetUserId: String,
        permissionMessage: String,
        selfMessage: String,
    ): ListenTogetherMember? {
        val state = _state.value
        val room = state.room ?: return null
        if (!state.isHost) {
            emitMessage(permissionMessage, ListenTogetherMessageType.WARNING)
            return null
        }
        val cleanTargetUserId = targetUserId.trim()
        if (cleanTargetUserId.isBlank()) {
            emitMessage(text(R.string.listen_together_target_missing), ListenTogetherMessageType.WARNING)
            return null
        }
        if (cleanTargetUserId == state.currentUserId) {
            emitMessage(selfMessage, ListenTogetherMessageType.WARNING)
            return null
        }
        return room.members.firstOrNull { it.userId == cleanTargetUserId } ?: run {
            emitMessage(text(R.string.listen_together_target_left), ListenTogetherMessageType.WARNING)
            null
        }
    }

    private fun handleMemberManagementAckFailure(errorMsg: String?, message: String) {
        when (errorMsg) {
            "UNAUTHORIZED" -> handleAckFailure(errorMsg, message)
            "ROOM_NOT_FOUND", "NOT_IN_ROOM" -> handleAckFailure(errorMsg, message)
            "NO_PERMISSION" -> {
                emitMessage(text(R.string.listen_together_no_longer_host), ListenTogetherMessageType.WARNING)
                _state.value.room?.roomId?.let { emitSync(it) }
            }
            "TARGET_USER_NOT_FOUND" -> {
                emitMessage(text(R.string.listen_together_target_left), ListenTogetherMessageType.WARNING)
                _state.value.room?.roomId?.let { emitSync(it) }
            }
            "HOST_CANNOT_BE_KICKED" -> emitMessage(text(R.string.listen_together_cannot_kick_host), ListenTogetherMessageType.WARNING)
            else -> emitMessage(message.ifBlank { text(R.string.listen_together_member_operation_failed) })
        }
    }

    private fun handleAckFailure(errorMsg: String?, message: String) {
        when (errorMsg) {
            "UNAUTHORIZED" -> {
                clearState()
                _events.tryEmit(ListenTogetherUiEvent.RequireLogin(text(R.string.listen_together_login_expired)))
            }
            "ROOM_NOT_FOUND", "NOT_IN_ROOM" -> {
                clearState()
                emitMessage(message.ifBlank { text(R.string.listen_together_room_missing) })
            }
            "NO_PERMISSION" -> {
                emitMessage(text(R.string.listen_together_member_control_denied), ListenTogetherMessageType.WARNING)
                _state.value.room?.roomId?.let { emitSync(it) }
            }
            else -> emitMessage(message.ifBlank { text(R.string.listen_together_operation_failed) })
        }
    }

    private fun clearState(keepRoomForSwitch: Boolean = false) {
        // 切房时旧房间清理与新房间进入之间不释放本地播放限制。
        val switchingRoom = if (keepRoomForSwitch) _state.value.room else null
        socketClient.disconnect()
        heartbeatJob?.cancel()
        heartbeatJob = null
        transitionResetJob?.cancel()
        transitionResetJob = null
        hostPlaybackJob?.cancel()
        hostPlaybackJob = null
        activeHostTransitionId = null
        activeCdSwapTransitionId = null
        syncSeq += 1
        syncJob?.cancel()
        syncJob = null
        pendingSnapshotId = null
        pendingSnapshotChunkCount = 0
        pendingSnapshotQueueVersion = -1L
        pendingSnapshotChunks.clear()
        pendingHostPlaylistReplacement = false
        expectedLocalSongKeys.clear()
        lastSongKey = null
        lastEndedSongKey = null
        musicController.setListenTogetherActive(switchingRoom != null)
        _state.value = ListenTogetherState(
            room = switchingRoom,
            joining = switchingRoom != null,
            currentUserId = AccountSessionStore.read(context).user.id,
        )
    }

    private fun requireSession(): AccountSessionStore.Session? {
        val session = AccountSessionStore.read(context)
        if (!session.loggedIn) {
            _events.tryEmit(ListenTogetherUiEvent.RequireLogin(text(R.string.listen_together_login_required)))
            return null
        }
        return session
    }

    private fun emitMessage(message: String, type: ListenTogetherMessageType = ListenTogetherMessageType.ERROR) {
        _events.tryEmit(ListenTogetherUiEvent.Message(message, type))
    }

    private fun emitUnsupportedSong(song: SongInfo) {
        emitUnsupportedSource(song.type.name)
    }

    private fun emitUnsupportedSource(source: String?) {
        val message = when {
            source.equals("local", ignoreCase = true) -> R.string.listen_together_local_unsupported
            else -> R.string.listen_together_song_sync_failed
        }
        emitMessage(text(message), ListenTogetherMessageType.WARNING)
    }

    private fun text(resId: Int, vararg args: Any): String = context.getString(resId, *args)

    private fun errorMessage(error: Throwable, fallback: String): String {
        if (error is ListenTogetherApiException) {
            return when (error.errorMsg) {
                "ROOM_FULL" -> text(R.string.listen_together_room_full)
                "ROOM_NOT_FOUND" -> text(R.string.listen_together_room_not_found)
                "ROOM_ID_EXISTS" -> text(R.string.listen_together_room_id_exists)
                "USER_ALREADY_HAS_ROOM" -> text(R.string.listen_together_leave_first)
                "UNAUTHORIZED" -> text(R.string.listen_together_login_required)
                else -> error.message.ifBlank { fallback }
            }
        }
        return error.message?.takeIf { it.isNotBlank() } ?: fallback
    }

    private fun SongInfo?.key(): String? = this?.let { "${it.type.name}:${it.id}" }

    private fun JsonObject?.getString(name: String): String =
        this?.get(name)?.takeIf { !it.isJsonNull }?.asString.orEmpty()

    private fun JsonObject?.getLong(name: String): Long =
        this?.get(name)?.takeIf { !it.isJsonNull }?.asLong ?: 0L

    private fun SongInfo.toQueueItem(addedByUserId: String): ListenTogetherQueueItem =
        ListenTogetherQueueItem(
            queueItemId = UUID.randomUUID().toString(),
            song = toListenTogetherSong(duration?.toLong()?.times(1000L)),
            addedByUserId = addedByUserId,
            addedAt = System.currentTimeMillis(),
        )

    companion object {
        private const val HOST_HEARTBEAT_INTERVAL_MS = 6_000L
        private const val TRANSITION_DEBOUNCE_MS = 450L
        private const val QUEUE_SNAPSHOT_CHUNK_SIZE = 200
        private const val QUEUE_SNAPSHOT_CHUNK_DELAY_MS = 50L
        private const val QUEUE_KIND_SNAPSHOT_REQUEST = "SNAPSHOT_REQUEST"
        private const val QUEUE_KIND_SNAPSHOT_CHUNK = "SNAPSHOT_CHUNK"
        private const val QUEUE_KIND_COMMAND = "QUEUE_COMMAND"
        private const val QUEUE_KIND_DELTA = "QUEUE_DELTA"
        private const val QUEUE_COMMAND_ADD_AND_PLAY = "ADD_AND_PLAY"
        private const val QUEUE_COMMAND_PLAY_ITEM = "PLAY_ITEM"
        private const val QUEUE_COMMAND_SWAP_AND_PLAY = "SWAP_AND_PLAY"
        private const val QUEUE_COMMAND_REMOVE_ITEM = "REMOVE_ITEM"
        private const val QUEUE_COMMAND_NEXT = "NEXT"
        private const val QUEUE_COMMAND_PREVIOUS = "PREVIOUS"
        private const val ACTION_CHANGE_SONG = "CHANGE_SONG"
    }
}
