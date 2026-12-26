package cn.partialy.pm.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.download.DownloadFileLocks
import cn.partialy.pm.download.DownloadPlaybackReservations
import java.io.File
import java.util.UUID
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.player.history.QueueRestoreOptions
import cn.partialy.pm.player.queue.QueueMoveResult
import cn.partialy.pm.player.queue.moveByKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class PlaylistAppendResult(val added: List<SongInfo>, val existing: List<SongInfo>, val failed: List<SongInfo>)

internal data class CdQueueSwap(
    val currentKey: String,
    val revision: Long,
    val preserveSourceId: Boolean = false,
)

sealed interface PlaylistSetResult {
    data class Applied(val songs: List<SongInfo>, val startIndex: Int) : PlaylistSetResult
    data object SameSource : PlaylistSetResult
    data object Failed : PlaylistSetResult
    data object Stale : PlaylistSetResult
}

/**
 * 播放列表管理器：维护列表状态、插播队列（FIFO），同步 ExoPlayer 逻辑 MediaItem。
 */
@UnstableApi
class PlaylistManager(private val factory: MediaItemFactory) {

    /** 成功整列表替换的同步通知；追加、单曲播放和恢复列表不触发。 */
    var onPlaylistReplaced: ((PlaylistSetResult.Applied) -> Unit)? = null
    var isApplyingPlaylistReplacement: Boolean = false
        private set

    private val preparationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val preparationGate = PlaylistPreparationGate()
    private val restoreGate = PlaylistPreparationGate()
    private val playNextGate = PlaylistPreparationGate()
    private val preparationMutex = Mutex()

    /** 由 PlayerEngine 初始化后注入 */
    var exoPlayer: ExoPlayer? = null

    /** 由 PlayerEngine 注入：对已准备好的目标索引执行 seek，抑制 onMediaItemTransition(SEEK) 重复刷新。 */
    internal var performPreparedSeek: ((ExoPlayer, Int, Long) -> Unit)? = null

    private val _playList = MutableStateFlow<List<SongInfo>>(emptyList())
    val playList = _playList.asStateFlow()

    private val _currentIndex = MutableStateFlow(0)
    val currentIndex = _currentIndex.asStateFlow()

    private val _currentSong = MutableStateFlow<SongInfo?>(null)
    val currentSong = _currentSong.asStateFlow()
    private val _lyricPlaybackRound = MutableStateFlow(0L)
    internal val lyricPlaybackRound = _lyricPlaybackRound.asStateFlow()

    internal fun beginLyricPlaybackRound() {
        _lyricPlaybackRound.value++
    }

    private fun publishCurrentSong(song: SongInfo?, restart: Boolean = false) {
        if (restart || song?.let(factory::keyOf) != _currentSong.value?.let(factory::keyOf)) {
            beginLyricPlaybackRound()
        }
        _currentSong.value = song
    }

    /** 当前播放列表的来源标识，用于同源检测避免重复替换 */
    private val _sourceIdFlow = MutableStateFlow<String?>(null)
    val sourceIdFlow = _sourceIdFlow.asStateFlow()
    private var _sourceId: String? = null
        set(value) {
            field = value
            _sourceIdFlow.value = value
        }
    val sourceId: String? get() = _sourceId

    /** 插播队列内部存储（FIFO），同一音源的同一首歌只保留一次 */
    private val playNextQueueInternal = ArrayDeque<SongInfo>()
    private val _playNextQueue = MutableStateFlow<List<SongInfo>>(emptyList())
    val playNextQueue = _playNextQueue.asStateFlow()
    private val preparedPlayNextItems = mutableMapOf<String, MediaItem>()

    internal var onQueueChanged: (() -> Unit)? = null
    internal var captureArchive: (() -> (() -> Unit)?)? = null
    var queueSessionId: String = UUID.randomUUID().toString()
        private set
    var queueOrigin: QueueOriginMetadata = QueueOriginMetadata()
        private set
    var queueCreatedAt: Long = System.currentTimeMillis()
        private set
    var queueHistoryEligible: Boolean = true
        private set
    internal var roomActive: Boolean = false
        set(value) {
            if (field == value) return
            if (value) captureArchive?.invoke()?.invoke()
            field = value
            queueHistoryEligible = false
            onQueueChanged?.invoke()
        }

    private fun startQueueSession(origin: QueueOriginMetadata, restore: QueueRestoreOptions? = null) {
        queueSessionId = restore?.sessionId ?: UUID.randomUUID().toString()
        queueOrigin = origin
        queueCreatedAt = restore?.createdAt ?: System.currentTimeMillis()
        queueHistoryEligible = !roomActive
    }
    var queueRevision = 0L
        private set

    private fun changed() {
        queueRevision++
        onQueueChanged?.invoke()
    }

    internal fun moveQueueItem(key: String, targetIndex: Int, revision: Long): QueueMoveResult {
        if (revision != queueRevision) return QueueMoveResult.Stale
        if (preparationMutex.isLocked || isApplyingPlaylistReplacement) return QueueMoveResult.Busy
        val player = exoPlayer ?: return QueueMoveResult.Invalid
        val old = _playList.value
        val moved = moveByKey(old, key, targetIndex, factory::keyOf) ?: return QueueMoveResult.Invalid
        if (moved === old) return QueueMoveResult.Unchanged
        val from = old.indexOfFirst { factory.keyOf(it) == key }
        if (player.mediaItemCount != old.size || player.getMediaItemAt(from).mediaId != key) return QueueMoveResult.Stale
        restoreGate.invalidate()
        _sourceId = "list_updated"
        _playList.value = moved
        player.moveMediaItem(from, targetIndex)
        updateCurrentIndex(player.currentMediaItemIndex)
        changed()
        return QueueMoveResult.Applied
    }

    internal fun movePlayNextItem(key: String, targetIndex: Int, revision: Long): QueueMoveResult {
        if (revision != queueRevision) return QueueMoveResult.Stale
        if (preparationMutex.isLocked || isApplyingPlaylistReplacement) return QueueMoveResult.Busy
        val old = _playNextQueue.value
        val moved = moveByKey(old, key, targetIndex, factory::keyOf) ?: return QueueMoveResult.Invalid
        if (moved === old) return QueueMoveResult.Unchanged
        playNextQueueInternal.clear()
        playNextQueueInternal.addAll(moved)
        _playNextQueue.value = moved
        changed()
        return QueueMoveResult.Applied
    }

    internal fun removePlayNextItem(key: String): Boolean {
        if (!playNextQueueInternal.removeAll { factory.keyOf(it) == key }) return false
        preparedPlayNextItems.remove(key)
        _playNextQueue.value = playNextQueueInternal.toList()
        changed()
        return true
    }

    internal fun clearPlayNextQueue() {
        playNextGate.invalidate()
        if (playNextQueueInternal.isEmpty()) return
        playNextQueueInternal.clear()
        preparedPlayNextItems.clear()
        _playNextQueue.value = emptyList()
        changed()
    }

    // ==================== 插播队列 ====================

    /**
     * 添加到插播队列尾部（FIFO）。
     * 重复点击同一首歌不会重复入队；若歌曲不在主列表则追加可直接播放的逻辑项到主列表尾部。
     */
    fun addPlayNext(song: SongInfo) {
        if (!song.availableForPlayback) return
        restoreGate.invalidate()
        val generation = preparationGate.current()
        val nextGeneration = playNextGate.current()
        preparationScope.launch {
            preparationMutex.withLock {
                val player = exoPlayer ?: return@withLock
                val mediaItem = withContext(Dispatchers.IO) {
                    runCatching { factory.createQueueMediaItem(song) }.getOrNull()
                } ?: return@withLock
                if (!preparationGate.isCurrent(generation) || !playNextGate.isCurrent(nextGeneration) || player !== exoPlayer) return@withLock

                val updatedQueue = enqueueUniqueBy(
                    items = playNextQueueInternal.toList(),
                    item = song,
                    keyOf = ::songIdentityKey,
                )
                if (updatedQueue.size == playNextQueueInternal.size) return@withLock
                playNextQueueInternal.clear()
                playNextQueueInternal.addAll(updatedQueue)
                _playNextQueue.value = updatedQueue

                if (_playList.value.isEmpty()) startQueueSession(QueueOriginMetadata())
                val songKey = factory.keyOf(song)
                preparedPlayNextItems[songKey] = mediaItem
                val exists = _playList.value.any { factory.keyOf(it) == factory.keyOf(song) }
                if (!exists) {
                    _playList.value = _playList.value + song
                    player.addMediaItem(mediaItem)
                }
                updateCurrentIndex(player.currentMediaItemIndex)
                changed()
            }
        }
    }

    /** 从队列头部取出一首；队列为空返回 null */
    fun dequeuePlayNext(): SongInfo? {
        if (playNextQueueInternal.isEmpty()) return null
        val song = playNextQueueInternal.removeFirst()
        _playNextQueue.value = playNextQueueInternal.toList()
        queueRevision++
        return song
    }

    fun hasPlayNext(): Boolean = playNextQueueInternal.isNotEmpty()

    // ==================== 列表操作 ====================

    /**
     * 设置播放列表（在线歌曲只登记逻辑 URI，不提前取链）。
     * 同源检测：若 [newSourceId] 与当前 sourceId 一致，通过 [onResult] 返回 [PlaylistSetResult.SameSource]。
     * 否则按 type+id 去重，清空插播队列，从 [startIndex] 开始播放。
     */
    fun setPlayListLazy(
        songs: List<SongInfo>,
        startIndex: Int = 0,
        newSourceId: String? = null,
        origin: QueueOriginMetadata = QueueOriginMetadata(sourceId = newSourceId),
        restore: QueueRestoreOptions? = null,
        canApply: () -> Boolean = { true },
        forceReplace: Boolean = false,
        archivePrevious: Boolean = true,
        onResult: (PlaylistSetResult) -> Unit = {},
    ) {
        restoreGate.invalidate()
        val generation = preparationGate.nextReplacement()
        val playableSongs = songs.filter(SongInfo::availableForPlayback)
        if (playableSongs.isEmpty()) {
            onResult(PlaylistSetResult.Failed)
            return
        }
        if (!forceReplace && restore == null && newSourceId != null && newSourceId == _sourceId && playableSongs.size <= _playList.value.size) {
            onResult(PlaylistSetResult.SameSource)
            return
        }

        val deduped = LinkedHashMap<String, SongInfo>(playableSongs.size)
        for (s in playableSongs) deduped[factory.keyOf(s)] = s
        val list = deduped.values.toList()
        if (list.isEmpty()) {
            onResult(PlaylistSetResult.Failed)
            return
        }

        val requestedKey = playableSongs.getOrNull(startIndex)?.let(factory::keyOf)
        val idx = list.indexOfFirst { factory.keyOf(it) == requestedKey }.takeIf { it >= 0 }
            ?: startIndex.coerceIn(0, list.lastIndex)
        preparationScope.launch {
            preparationMutex.withLock {
                val prepared = withContext(Dispatchers.IO) {
                    if (restore != null) prepareRestoredQueueSuspending(list, idx) { song ->
                        if (song.type == SongType.LOCAL) check(factory.canReadLocalForHistory(song))
                        factory.createQueueMediaItem(song)
                    }
                    else prepareAllOrNullSuspending(list, factory::createQueueMediaItem)?.let {
                        PreparedRestoredQueue(list, it, idx, idx)
                    }
                }
                if (!preparationGate.isCurrent(generation) || !canApply()) {
                    onResult(PlaylistSetResult.Stale)
                    return@withLock
                }
                val player = exoPlayer
                if (prepared == null || player == null) {
                    onResult(PlaylistSetResult.Failed)
                    return@withLock
                }
                val appliedSongs = prepared.values
                val appliedIndex = prepared.currentIndex
                val startPosition = if (restore != null && prepared.selectedOriginalIndex == idx) restore.positionMs.coerceAtLeast(0L) else 0L
                val archive = if (archivePrevious && restore?.sessionId != queueSessionId) captureArchive?.invoke() else null

                isApplyingPlaylistReplacement = true
                try {
                    startQueueSession(origin, restore)
                    _sourceId = newSourceId
                    _playList.value = appliedSongs
                    _currentIndex.value = appliedIndex
                    publishCurrentSong(appliedSongs[appliedIndex], restart = true)
                    playNextQueueInternal.clear()
                    preparedPlayNextItems.clear()
                    if (restore != null) {
                        val byKey = appliedSongs.associateBy(factory::keyOf)
                        playNextQueueInternal.addAll(restore.playNextKeys.distinct().mapNotNull(byKey::get))
                    }
                    _playNextQueue.value = playNextQueueInternal.toList()

                    player.apply {
                        clearMediaItems()
                        setMediaItems(prepared.items, appliedIndex, startPosition)
                        if (appliedSongs[appliedIndex].type != SongType.CLOUD) prepare()
                    }
                    archive?.invoke()
                    // 同步通知先于启动播放，不能用可丢失或合并的 Flow 代替此提交边界。
                    val result = PlaylistSetResult.Applied(appliedSongs, appliedIndex)
                    changed()
                    onPlaylistReplaced?.invoke(result)
                    onResult(result)
                } finally {
                    isApplyingPlaylistReplacement = false
                }
            }
        }
    }

    /** 追加歌曲到列表尾部（在线歌曲为逻辑项，按 key 去重已有的跳过） */
    fun appendSongsLazy(
        songs: List<SongInfo>,
        onApplied: (Boolean) -> Unit = {},
        onResult: (PlaylistAppendResult) -> Unit = {},
        canApply: () -> Boolean = { true },
    ) {
        restoreGate.invalidate()
        val requested = songs.distinctBy { it.type to it.id }
        val generation = preparationGate.current()
        preparationScope.launch {
            var result = PlaylistAppendResult(emptyList(), emptyList(), requested)
            try {
                preparationMutex.withLock {
                    val player = exoPlayer ?: return@withLock
                    if (!preparationGate.isCurrent(generation) || !canApply()) return@withLock
                    val valid = requested.filter { it.availableForPlayback && it.id.isNotBlank() }
                    val rejected = requested.filter { !it.availableForPlayback || it.id.isBlank() }
                    val keys = _playList.value.mapTo(HashSet()) { factory.keyOf(it) }
                    val pending = valid.filter { factory.keyOf(it) !in keys }
                    val existing = valid.filter { factory.keyOf(it) in keys }
                    result = PlaylistAppendResult(emptyList(), existing, rejected + pending)
                    if (pending.isEmpty()) return@withLock
                    val items = withContext(Dispatchers.IO) {
                        prepareAllOrNullSuspending(pending, factory::createQueueMediaItem)
                    }
                    if (!preparationGate.isCurrent(generation) || player !== exoPlayer || !canApply()) {
                        result = PlaylistAppendResult(emptyList(), emptyList(), requested)
                        return@withLock
                    }
                    if (items == null) return@withLock
                    val currentKeys = _playList.value.mapTo(HashSet()) { factory.keyOf(it) }
                    val indices = pending.indices.filter { currentKeys.add(factory.keyOf(pending[it])) }
                    val added = indices.map(pending::get)
                    val addedKeys = added.mapTo(HashSet()) { factory.keyOf(it) }
                    if (_playList.value.isEmpty() && added.isNotEmpty()) startQueueSession(QueueOriginMetadata())
                    player.addMediaItems(indices.map(items::get))
                    _playList.value = _playList.value + added
                    // 空队列追加会同步触发媒体切换；发布列表后补齐当前歌曲，不改变播放意图。
                    updateCurrentIndex(player.currentMediaItemIndex)
                    if (added.isNotEmpty()) changed()
                    result = PlaylistAppendResult(added, valid.filter { factory.keyOf(it) !in addedKeys }, rejected)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // 保留失败项，由上层统一反馈，队列未应用不声称成功。
            } finally {
                onApplied(result.added.isNotEmpty())
                onResult(result)
            }
        }
    }

    /** 检查拟真换碟所需的当前曲目、队列版本与真实媒体项。 */
    internal fun canSwapAndPlayCd(currentKey: String, targetKey: String, revision: Long): Boolean {
        if (revision != queueRevision || preparationMutex.isLocked || isApplyingPlaylistReplacement) return false
        val player = exoPlayer ?: return false
        val songs = _playList.value
        val current = _currentIndex.value
        val target = songs.indexOfFirst { factory.keyOf(it) == targetKey }
        return current != target && target in songs.indices && current in songs.indices &&
            songs[current].let(factory::keyOf) == currentKey && _currentSong.value?.let(factory::keyOf) == currentKey &&
            player.currentMediaItemIndex == current && player.mediaItemCount == songs.size &&
            player.getMediaItemAt(current).mediaId == currentKey && player.getMediaItemAt(target).mediaId == targetKey
    }

    /**
     * Resolve first, then atomically apply the song on the main thread.
     * [isLatest] prevents a late URL response from an older request replacing a newer song.
     */
    internal suspend fun playSingleLatest(
        song: SongInfo,
        autoPlay: Boolean,
        isLatest: () -> Boolean,
        cdSwap: CdQueueSwap? = null,
        onApplied: () -> Unit = {},
    ): Boolean {
        if (!song.availableForPlayback) return false
        restoreGate.invalidate()
        val generation = preparationGate.nextReplacement()
        val localFile = song.takeIf { it.type == SongType.LOCAL }?.id?.let(::File)?.takeIf { it.isAbsolute }
        var reservation: DownloadPlaybackReservations.Handle? = null
        var referenceLease: java.io.Closeable? = null
        try {
            if (song.type == SongType.LOCAL) {
                withContext(Dispatchers.IO) { referenceLease = factory.reserveLocal(song.id) }
                if (referenceLease == null) return false
            }
            if (localFile != null) {
                // 赋值在 IO 块内部：若返回主线程时取消，finally 仍能释放已取得的预留。
                withContext(Dispatchers.IO) { reservation = DownloadFileLocks.reserveForPlayback(localFile) }
                if (reservation == null) return false
            }
            val mediaItem = withContext(Dispatchers.IO) {
                factory.createMediaItem(song)
            }
            return withContext(Dispatchers.Main.immediate) {
                if (!isLatest() || !preparationGate.isCurrent(generation)) return@withContext false
                val player = exoPlayer ?: return@withContext false
                var index = _playList.value.indexOfFirst {
                    it.type == song.type && it.id == song.id
                }
                if (cdSwap != null) {
                    if (!canSwapAndPlayCd(cdSwap.currentKey, factory.keyOf(song), cdSwap.revision)) return@withContext false
                    val current = _currentIndex.value
                    val target = index
                    val swapped = _playList.value.toMutableList().apply {
                        val previous = this[current]
                        this[current] = this[target]
                        this[target] = previous
                    }
                    if (!cdSwap.preserveSourceId) {
                        _sourceId = "list_updated"
                    }
                    _playList.value = swapped
                    player.moveMediaItem(target, current)
                    // 第一次移动使原曲索引向目标方向偏移一位，再将其移回目标原位置。
                    val shiftedCurrent = current + if (target > current) 1 else -1
                    if (shiftedCurrent != target) player.moveMediaItem(shiftedCurrent, target)
                    player.replaceMediaItem(current, mediaItem)
                    index = current
                } else if (index < 0) {
                    if (_playList.value.isEmpty()) startQueueSession(QueueOriginMetadata())
                    _sourceId = "list_updated"
                    val newList = _playList.value + song
                    _playList.value = newList
                    index = newList.lastIndex
                    player.addMediaItem(mediaItem)
                    queueRevision++
                } else {
                    if (index !in 0 until player.mediaItemCount) return@withContext false
                    player.replaceMediaItem(index, mediaItem)
                }
                if (!isLatest()) return@withContext false
                if (!autoPlay) player.pause()
                _currentIndex.value = index
                publishCurrentSong(song, restart = true)
                val preparedSeek = performPreparedSeek
                if (preparedSeek != null) {
                    preparedSeek(player, index, 0L)
                } else {
                    player.seekTo(index, 0L)
                }
                player.prepare()
                if (autoPlay) player.play() else player.pause()
                if (cdSwap != null) changed()
                onApplied()
                true
            }
        } finally {
            // 成功时 currentSong 已发布；失败、过期请求与取消均释放短期预留。
            withContext(NonCancellable + Dispatchers.IO) { try { reservation?.close() } finally { referenceLease?.close() } }
        }
    }

    /** 从列表移除歌曲，同步 ExoPlayer 并修正索引 */
    fun removeFromPlayList(song: SongInfo, preserveSourceId: Boolean = false) {
        restoreGate.invalidate()
        preparationGate.invalidate()
        val list = _playList.value.toMutableList()
        val index = list.indexOfFirst { factory.keyOf(it) == factory.keyOf(song) }
        if (index == -1) return
        val wasCurrent = index == _currentIndex.value

        if (!preserveSourceId) _sourceId = "list_updated"
        list.removeAt(index)
        val key = factory.keyOf(song)
        playNextQueueInternal.removeAll { factory.keyOf(it) == key }
        preparedPlayNextItems.remove(key)
        _playNextQueue.value = playNextQueueInternal.toList()
        _playList.value = list
        exoPlayer?.removeMediaItem(index)

        when {
            list.isEmpty() -> {
                publishCurrentSong(null)
                _currentIndex.value = 0
                exoPlayer?.stop()
            }
            wasCurrent -> {
                _currentIndex.value = index.coerceAtMost(list.size - 1)
                publishCurrentSong(list.getOrNull(_currentIndex.value))
                exoPlayer?.seekTo(_currentIndex.value, 0)
            }
            index < _currentIndex.value -> Unit
        }
        exoPlayer?.let { if (list.isNotEmpty()) updateCurrentIndex(it.currentMediaItemIndex) }
        changed()
    }

    /** 清空列表和插播队列 */
    fun clearPlayList(stateStore: PlayerStateStore) {
        restoreGate.invalidate()
        preparationGate.invalidate()
        val archive = captureArchive?.invoke()
        _sourceId = null
        startQueueSession(QueueOriginMetadata())
        _playList.value = emptyList()
        _currentIndex.value = 0
        publishCurrentSong(null)
        playNextQueueInternal.clear()
        preparedPlayNextItems.clear()
        _playNextQueue.value = emptyList()
        exoPlayer?.clearMediaItems()
        exoPlayer?.stop()
        stateStore.clear()
        archive?.invoke()
        changed()
    }

    /** 把插播歌曲移动或插入指定位置，并保持业务列表与 ExoPlayer 列表一致。 */
    fun placePlayNextAt(index: Int, song: SongInfo): Int {
        if (!song.availableForPlayback) return exoPlayer?.currentMediaItemIndex?.coerceAtLeast(0) ?: 0
        val placement = planPlayNextPlacement(
            songs = _playList.value,
            requestedIndex = index,
            song = song,
            keyOf = factory::keyOf,
        )
        val player = exoPlayer
        val previousIndex = placement.previousIndex
        val preparedItem = if (previousIndex == null) {
            preparedPlayNextItems.remove(factory.keyOf(song))
        } else {
            preparedPlayNextItems.remove(factory.keyOf(song))
            null
        }
        if (player != null && previousIndex == null && preparedItem == null) {
            return player.currentMediaItemIndex.coerceAtLeast(0)
        }

        _sourceId = "list_updated"
        _playList.value = placement.songs
        when {
            player == null -> Unit
            previousIndex == null -> player.addMediaItem(
                placement.targetIndex,
                requireNotNull(preparedItem),
            )
            previousIndex != placement.targetIndex -> player.moveMediaItem(
                previousIndex,
                placement.targetIndex,
            )
        }
        changed()
        return placement.targetIndex
    }

    /** 更新当前播放索引和对应歌曲信息 */
    fun updateCurrentIndex(index: Int) {
        _currentIndex.value = index
        publishCurrentSong(_playList.value.getOrNull(index))
    }

    fun beginRestorePreparation(): Long = restoreGate.nextReplacement()

    /** 仅当前恢复请求可以提交已在 IO 完整构造的列表。 */
    fun restorePreparedState(
        generation: Long,
        songs: List<SongInfo>,
        index: Int,
        playNextKeys: List<String> = emptyList(),
        sessionId: String? = null,
        origin: QueueOriginMetadata? = null,
        createdAt: Long = 0L,
        historyEligible: Boolean = true,
    ): Boolean {
        if (!restoreGate.isCurrent(generation)) return false
        queueSessionId = sessionId ?: UUID.randomUUID().toString()
        queueOrigin = origin ?: QueueOriginMetadata()
        _sourceId = null
        queueCreatedAt = createdAt.takeIf { it > 0 } ?: System.currentTimeMillis()
        queueHistoryEligible = historyEligible && !roomActive
        _playList.value = songs
        _currentIndex.value = index
        publishCurrentSong(songs.getOrNull(index), restart = true)
        val byKey = songs.associateBy(factory::keyOf)
        playNextQueueInternal.clear()
        preparedPlayNextItems.clear()
        playNextQueueInternal.addAll(playNextKeys.distinct().mapNotNull(byKey::get))
        _playNextQueue.value = playNextQueueInternal.toList()
        queueRevision++
        return true
    }

    fun release() {
        restoreGate.invalidate()
        preparationGate.invalidate()
        preparationScope.cancel()
    }
}
