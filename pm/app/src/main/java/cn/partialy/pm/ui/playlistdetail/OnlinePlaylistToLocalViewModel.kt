package cn.partialy.pm.ui.playlistdetail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.model.CanonicalPlaylist
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class PlaylistConversionStage { IDLE, CONFIRMING, LOADING, SAVING, SUCCESS, FAILED }

data class PlaylistConversionState(
    val stage: PlaylistConversionStage = PlaylistConversionStage.IDLE,
    val readCount: Int = 0,
    val skippedCount: Int = 0,
    val createdId: String? = null,
    val songCount: Int = 0,
    val partial: Boolean = false,
    val accountLoadFailed: Boolean = false,
)

/** 会话仅存在 ViewModel 内，不把整首列表放入 Intent/SavedState；进程重建不会自动重提。 */
@HiltViewModel
class OnlinePlaylistToLocalViewModel @Inject constructor(
    private val loader: OnlinePlaylistBatchTrackLoader,
    private val manager: PlaylistCollectionManager,
) : ViewModel() {
    private val mutableState = MutableStateFlow(PlaylistConversionState())
    val state = mutableState.asStateFlow()
    private var playlist: CanonicalPlaylist? = null
    private var initial = emptyList<SongInfo>()
    private var completeSnapshot = false
    private var publicOnly = false
    private var expectedGeneration: Long = AccountSessionStore.libraryGeneration
    private var job: Job? = null

    fun request(playlist: CanonicalPlaylist, initial: List<SongInfo>, snapshotComplete: Boolean = false, publicOnly: Boolean = false) {
        if (mutableState.value.stage != PlaylistConversionStage.IDLE) return
        if (playlist.id.isBlank() || playlist.source.lowercase() !in listOf("kg", "wy") && cn.partialy.pm.network.musicservice.MusicServiceSource.entries.none { it.platform == playlist.source }) return
        this.playlist = playlist.copy()
        this.initial = initial.map { it.copy() }
        this.completeSnapshot = snapshotComplete
        this.publicOnly = publicOnly
        this.expectedGeneration = AccountSessionStore.libraryGeneration
        mutableState.value = PlaylistConversionState(PlaylistConversionStage.CONFIRMING)
    }

    fun confirm() {
        if (mutableState.value.stage != PlaylistConversionStage.CONFIRMING) return
        val metadata = playlist ?: return
        val seed = initial
        val generation = expectedGeneration
        if (generation != AccountSessionStore.libraryGeneration) {
            mutableState.value = PlaylistConversionState(PlaylistConversionStage.FAILED)
            return
        }
        val source = SongType.valueOf(metadata.source.uppercase(java.util.Locale.ROOT))
        if (!MusicSourceRuntime.can(source, MusicCapability.PLAYLIST)) {
            mutableState.value = PlaylistConversionState(PlaylistConversionStage.FAILED)
            return
        }
        // 主线程同步切换状态即为提交门禁，重复点击和新订阅不会启动第二个任务。
        mutableState.value = PlaylistConversionState(PlaylistConversionStage.LOADING)
        job = viewModelScope.launch {
            try {
                var result: OnlinePlaylistLoadState? = if (completeSnapshot) OnlinePlaylistLoadState(seed, complete = true, readCount = seed.size) else null
                if (!completeSnapshot) loader.load(source, metadata.id, metadata.song_count, seed, publicOnly = publicOnly) { loaded ->
                    withContext(Dispatchers.Main.immediate) {
                        result = loaded
                        mutableState.value = PlaylistConversionState(
                            PlaylistConversionStage.LOADING, loaded.readCount, loaded.skippedCount,
                            accountLoadFailed = loaded.failed && (source == SongType.QQ || source == SongType.WY),
                        )
                    }
                }
                ensureActive()
                check(generation == AccountSessionStore.libraryGeneration) { "账号已变化，请重新操作" }
                val complete = result?.takeIf { it.complete || (it.failed && it.songs.isNotEmpty()) }
                    ?: error("Playlist was not completely loaded")
                check(complete.readCount == 0 || complete.songs.isNotEmpty()) {
                    "Nonempty source contained no valid song identifiers"
                }
                mutableState.value = PlaylistConversionState(PlaylistConversionStage.SAVING,
                    complete.readCount, complete.skippedCount)
                // SQLite 事务很短，进入保存后必须完成，离页/旋转不得留下未知提交状态。
                withContext(NonCancellable + Dispatchers.IO) {
                    val id = synchronized(AccountSessionStore.libraryBoundary) {
                        check(generation == AccountSessionStore.libraryGeneration) { "账号已变化，请重新操作" }
                        check(MusicSourceRuntime.can(source, MusicCapability.PLAYLIST)) { "Playlist permission changed" }
                        manager.createLocalPlaylistWithSongs(metadata.name, complete.songs,
                            metadata.desc, rawRemotePlaylistCoverOrNull(source, metadata.cover).orEmpty())
                    }
                    mutableState.value = PlaylistConversionState(PlaylistConversionStage.SUCCESS,
                        complete.readCount, complete.skippedCount, id, manager.getLocalPlaylistSongs(id).size, partial = complete.failed)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                mutableState.value = mutableState.value.copy(stage = PlaylistConversionStage.FAILED)
            }
        }
    }

    fun cancel() {
        if (mutableState.value.stage !in listOf(PlaylistConversionStage.CONFIRMING, PlaylistConversionStage.LOADING)) return
        job?.cancel()
        reset()
    }

    /** 主线程消费终态后再导航，旋转后的新 observer 不会再次打开详情。 */
    fun consumeResult(): PlaylistConversionState? {
        val result = mutableState.value
        if (result.stage !in listOf(PlaylistConversionStage.SUCCESS, PlaylistConversionStage.FAILED)) return null
        reset()
        return result
    }

    private fun reset() {
        playlist = null
        initial = emptyList()
        completeSnapshot = false
        mutableState.value = PlaylistConversionState()
    }
}
