package cn.partialy.pm.nfc

import android.os.SystemClock
import cn.partialy.pm.network.auth.AccountSessionStore
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.activity.MainActivity
import cn.partialy.pm.activity.PlayerLaunchRequest
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.nfc.playback.NfcPlaylistResolver
import cn.partialy.pm.nfc.playback.NfcSongResolver
import cn.partialy.pm.nfc.protocol.NfcAction
import cn.partialy.pm.nfc.protocol.NfcActionProtocol
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.diagnostic.PlaybackControlSource
import cn.partialy.pm.ui.message.PmMessage
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Singleton
class NfcActionCoordinator @Inject constructor(
    private val songs: NfcSongResolver,
    private val playlists: NfcPlaylistResolver,
    private val controller: MusicController,
    private val rooms: ListenTogetherManager,
) {
    private var pending: NfcAction? = null
    private var lastUri: String? = null
    private var lastAt = 0L
    private var generation = 0L
    private var job: Job? = null
    var initialized = false
        private set

    fun markInitialized() { initialized = true }
    fun hasPending(): Boolean = pending != null
    fun resetForStartupBlock() {
        initialized = false
        generation++
        pending = null
        job?.cancel()
    }

    fun submit(action: NfcAction): Boolean {
        val uri = NfcActionProtocol.build(if (action is NfcAction.PlaySong && action.source == "kg") action.copy(id = action.id.uppercase(java.util.Locale.ROOT)) else action)
        val now = SystemClock.elapsedRealtime()
        if (uri == lastUri && now - lastAt < 3000L) return false
        lastUri = uri
        lastAt = now
        generation++
        job?.cancel()
        pending = action
        return true
    }

    fun consume(activity: ComponentActivity, onComplete: (Boolean) -> Unit = {}) {
        val action = pending ?: return onComplete(false)
        if (!initialized) return
        pending = null
        val token = generation
        val account = PmLoggerRuntime.currentAccountScope(activity)
        val accountGeneration = AccountSessionStore.libraryGeneration
        val revision = controller.beginNfcResolution()
        fun eligible() = generation == token && controller.isNfcResolutionCurrent(revision) &&
            rooms.state.value.room == null && accountGeneration == AccountSessionStore.libraryGeneration
        fun log(event: String) {
            PmLoggerRuntime.getOrNull()?.info(LogCategory.PLAYBACK, event,
                fields = mapOf("action" to when (action) {
                    is NfcAction.PlaySong -> "play_song"
                    is NfcAction.PlayPlaylist -> "play_playlist"
                    NfcAction.PlayFavorites -> "play_favorites"
                }), accountScope = account)
        }
        job = activity.lifecycleScope.launch {
            var applied = false
            try {
                log("nfc_action_received")
                check(rooms.state.value.room == null) { "一起听期间暂不支持 NFC 播放" }
                val ok = when (action) {
                    is NfcAction.PlaySong -> {
                        val song = songs.resolve(action)
                        if (!eligible()) return@launch
                        val current = controller.currentSong.value
                        if (current?.type == song.type && current.id == song.id) {
                            if (!controller.playWhenReady) controller.playCurrent(PlaybackControlSource.NFC)
                            true
                        } else controller.playLatest(song, source = PlaybackControlSource.NFC, canApply = ::eligible)
                    }
                    else -> {
                        val target = when (action) {
                            is NfcAction.PlayPlaylist -> playlists.resolve(action)
                            NfcAction.PlayFavorites -> playlists.favorites()
                            else -> error("不支持的 NFC 动作")
                        }
                        check(target.songs.isNotEmpty()) { "暂无可播放歌曲" }
                        if (!eligible()) return@launch
                        controller.applyNfcPlaylist(target.songs, target.origin, ::eligible)
                    }
                }
                if (ok && eligible()) {
                    log("nfc_playback_applied")
                    applied = true
                    if (activity !is MainActivity || !activity.openEmbeddedPlayer()) {
                        activity.startActivity(PlayerLaunchRequest.createIntent(activity))
                    }
                } else if (eligible()) PmMessage.error(activity, "NFC 播放失败")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                log("nfc_playback_failed")
                if (token == generation) PmMessage.error(activity, error.message?.takeIf {
                    it.length <= 80 && it.any { c -> c in '\u4e00'..'\u9fff' }
                } ?: "无法获取音乐信息，请稍后重试")
            } finally {
                if (token == generation) onComplete(applied)
            }
        }
    }
}
