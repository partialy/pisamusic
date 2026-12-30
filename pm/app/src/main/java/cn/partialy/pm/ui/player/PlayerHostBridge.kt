package cn.partialy.pm.ui.player

import android.content.Intent
import android.view.MotionEvent
import android.view.ViewGroup
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.audioeffect.AudioEffectsManager
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import cn.partialy.pm.lyric.LocalLyricMatchRepository
import cn.partialy.pm.lyric.LyricRepository
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.repository.KgLiteRepository
import cn.partialy.pm.network.search.SongSearchRepository
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.SleepTimerManager
import cn.partialy.pm.ui.dialog.SongOnlineAction
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import com.journeyapps.barcodescanner.ScanOptions

/**
 * 播放页宿主 Activity 向子 Fragment 暴露的统一能力契约。
 */
internal interface PlayerHostBridge {
    val hostActivity: BaseActivity
    val hostMusicController: MusicController
    val hostLoveManager: LoveManager
    val hostMediaIndexDb: LocalMediaIndexDbStore
    val hostPlaylistCollectionManager: PlaylistCollectionManager
    val hostLyricRepository: LyricRepository
    val hostLocalLyricMatches: LocalLyricMatchRepository
    val hostLocalMediaCovers: LocalMediaCoverRepository
    val hostSongSearch: SongSearchRepository
    val hostKgLiteRepository: KgLiteRepository
    val hostConfigManager: ConfigManager
    val hostListenTogetherManager: ListenTogetherManager
    val hostAudioEffectsManager: AudioEffectsManager
    val hostSleepTimerManager: SleepTimerManager

    fun requestClosePlayer()
    fun finishPlayerImmediately()
    fun requestToggleScreenOrientation()
    fun requestUpdateKeepScreenOn()
    fun requestLaunchListenTogetherScanner(options: ScanOptions)
    fun requestSyncPlayerInterfaceStyle()
    suspend fun resolveOnlineSong(song: SongInfo): SongInfo? =
        (hostActivity as? BaseDownloadActivity)?.resolveOnlineSong(song)

    fun runOnlineSongAction(
        song: SongInfo,
        action: SongOnlineAction,
        expected: SongInfo? = null,
        isCurrent: () -> Boolean = { true },
    ) {
        val downloadActivity = hostActivity as? BaseDownloadActivity
        if (downloadActivity != null) {
            downloadActivity.runOnlineSongAction(song, action, expected, isCurrent)
        } else {
            PmMessage.warning(hostActivity, R.string.music_source_action_unavailable)
        }
    }
    val isEmbeddedOverlay: Boolean get() = false
    val isEmbeddedExpanded: Boolean get() = true
    fun onPlayerPullProgressChanged(dismissProgress: Float) {
        PlayerBehindScaleCoordinator.applyBehindProgress(1f - dismissProgress)
    }
    fun requestPullDismissCollapse(currentOffsetY: Float, currentCornerRadiusPx: Float): Boolean = false
}

/**
 * 播放页子 Fragment（经典 / 类 Apple Music）统一契约，供单宿主 PlayerActivity / PlayerOverlayFragment 转发事件。
 */
internal interface PlayerPageHostFragment {
    fun onHostDispatchTouchEvent(ev: MotionEvent): Boolean = false
    fun onHostWindowFocusChanged(hasFocus: Boolean) {}
    fun onHostNewIntent(intent: Intent) {}
    fun onHostListenTogetherScanResult(contents: String) {}
    fun onHostBackPressed(): Boolean = false
    fun onHostFinishRequested(): Boolean = false
    fun onHostPauseActiveRendering() {}
    fun onHostResumeActiveRendering() {}
    fun canStartInteractiveMorphAt(rawX: Float, rawY: Float): Boolean = false
    fun applyMorphFrame(frame: PlayerJellySpringMath.MorphFrame, coverDeltaYPx: Float, titleDeltaYPx: Float) {}
    fun provideMorphTargetSnapshot(overlayRoot: ViewGroup): PlayerTargetSnapshot? = null
    fun onMorphStateChanged(morphing: Boolean) {}
}
