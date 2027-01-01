package cn.partialy.pm.ui.player.controller

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.R
import cn.partialy.pm.activity.AudioEffectsFragment
import cn.partialy.pm.activity.LanLinkActivity
import cn.partialy.pm.activity.ShareDetailActivity
import cn.partialy.pm.activity.StatusBarLyricSettingsFragment
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.audioeffect.AudioEffectsManager
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.listen.supportsListenTogether
import cn.partialy.pm.model.MusicQualityAccessPolicy
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSong
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.network.auth.GuestPlaybackQuotaException
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.SleepTimerManager
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.dialog.GuestPlaybackQuotaDialog
import cn.partialy.pm.ui.dialog.SongOnlineAction
import cn.partialy.pm.ui.dialog.SleepTimerBottomSheet
import cn.partialy.pm.ui.player.PlayerPressScale
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.displayPlaybackQualityChoice
import cn.partialy.pm.ui.dialog.readMusicQualityAccessState
import cn.partialy.pm.ui.dialog.showDownloadQualityPicker
import cn.partialy.pm.ui.dialog.showKgLitePlaybackQualityPicker
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.LyricSettingsSheet
import cn.partialy.pm.ui.player.PlaybackSettingsSheet
import cn.partialy.pm.ui.player.PlaybackTuningSheet
import cn.partialy.pm.ui.player.PlayerActionGrid
import cn.partialy.pm.ui.player.theme.model.ResolvedThemePlan
import cn.partialy.pm.ui.player.theme.widget.PlayerButtonThemeBinder
import cn.partialy.pm.ui.player.theme.widget.ThemePlayerButton
import cn.partialy.pm.ui.settings.SettingsRegistry
import cn.partialy.pm.ui.widget.PlaybackButtonStateRenderer
import cn.partialy.pm.utils.LyricDisplayPrefs
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import android.app.Dialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 播放页操作控制栏控制器：管理顶栏操作、进度条 Seek、播放/模式/收藏/音质/音效按钮及四列操作宫格。
 */
internal class PlayerControlsController(
    private val activity: BaseActivity,
    private val binding: ActivityPlayerBinding,
    private val musicController: MusicController,
    private val loveManager: LoveManager,
    private val listenTogetherManager: ListenTogetherManager,
    private val audioEffectsManager: AudioEffectsManager,
    private val sleepTimerManager: SleepTimerManager,
    private val playlistCollectionManager: PlaylistCollectionManager,
    private val kgLiteRepository: cn.partialy.pm.network.repository.KgLiteRepository,
    private val onClosePlayer: () -> Unit,
    private val onToggleOrientation: () -> Unit = {},
    private val onOpenListenTogether: () -> Unit,
    private val onOpenQueue: () -> Unit,
    private val onLyricSettingsChanged: () -> Unit,
    private val onKeepScreenOnChanged: () -> Unit,
    private val onLandscapeImmersiveSettingsChanged: () -> Unit = {},
    private val onPlayerInterfaceStyleChanged: () -> Unit = {},
    private val onOpenLyricParser: (SongInfo) -> Unit,
    private val hasLyricMatch: (SongInfo) -> Boolean,
    private val onOpenLyricMatch: (SongInfo) -> Unit,
    private val onRemoveLyricMatch: (SongInfo) -> Unit,
    private val onButtonTap: (slot: String, centerX: Float, centerY: Float) -> Unit = { _, _, _ -> },
    private val scope: LifecycleCoroutineScope = activity.lifecycleScope,
) {
    private lateinit var playbackButtonStateRenderer: PlaybackButtonStateRenderer
    private lateinit var buttonThemeBinder: PlayerButtonThemeBinder
    private val progressController = PlayerProgressController(
        binding, musicController.playbackClockSnapshot, listenTogetherManager::requestSeek,
    )
    private var playerActionsDialog: Dialog? = null
    private var playbackSettingsDialog: Dialog? = null
    private var playbackTuningDialog: Dialog? = null
    private var resolvingOnlineSong: Job? = null
    private var onlineSong: SongInfo? = null

    @OptIn(UnstableApi::class)
    fun setup() {
        playbackButtonStateRenderer = PlaybackButtonStateRenderer(binding.playPauseButton)
        buttonThemeBinder = PlayerButtonThemeBinder(
            context = activity,
            binding = binding,
            playbackButtonStateRenderer = playbackButtonStateRenderer,
            onButtonTap = onButtonTap,
        )

        binding.collapseButton.setOnClickListener { onClosePlayer() }
        binding.rotateButton.setOnClickListener { onToggleOrientation() }

        binding.shareButton.setOnClickListener {
            musicController.currentSong.value?.let { runOnlineAction(it, SongOnlineAction.SHARE, onlineSong) }
        }
        binding.listenTogetherChip.setOnClickListener { onOpenListenTogether() }
        PlayerPressScale.attach(binding.listenTogetherChip, pressedScale = 0.92f)
        binding.listenTogetherButton.visibility =
            if (MusicSourceRuntime.isModuleEnabled("listen_together")) View.VISIBLE else View.GONE
        binding.listenTogetherButton.setOnClickListener { onOpenListenTogether() }
        binding.playerActionsButton.setOnClickListener { openPlayerActions() }

        progressController.setup()

        binding.playPauseButton.setOnClickListener {
            listenTogetherManager.requestTogglePlayPause()
        }
        binding.playPauseButton.setOnLongClickListener {
            openPlaybackTuning()
            true
        }

        binding.previousButton.setOnClickListener {
            listenTogetherManager.requestPrevious()
        }

        binding.nextButton.setOnClickListener {
            listenTogetherManager.requestNext()
        }

        binding.loveButton.setOnClickListener {
            activity.lifecycleScope.launch {
                musicController.currentSong.value
                    ?.takeIf { MusicSourceRuntime.can(it.type, MusicCapability.FAVORITE) }
                    ?.let { song ->
                        loveManager.toggleLikeStatus(song)
                        syncLoveButton(song)
                    }
            }
        }

        binding.qualityButton.setOnClickListener {
            openPlaybackQualityPicker()
        }

        binding.audioEffectsButton.setOnClickListener {
            AudioEffectsFragment.start(activity)
        }

        binding.commentButton.setOnClickListener {
            musicController.currentSong.value?.let { runOnlineAction(it, SongOnlineAction.COMMENTS, onlineSong) }
        }

        binding.repeatButton.setOnClickListener {
            musicController.togglePlayMode()
            updatePlayModeIcon()
        }

        binding.playListButton.setOnClickListener {
            onOpenQueue()
        }

        updatePlayModeIcon()

        scope.launch {
            musicController.playbackTuningState.collect { state ->
                val adjustment = state.activeAdjustment()
                val label = adjustment?.let { (speed, pitch) ->
                    val speedText = if (speed == 10) null else activity.getString(R.string.playback_tuning_label_speed, speed / 10, speed % 10)
                    val pitchText = when {
                        pitch > 0 -> activity.getString(R.string.playback_tuning_label_raise, pitch)
                        pitch < 0 -> activity.getString(R.string.playback_tuning_label_lower, -pitch)
                        else -> null
                    }
                    when {
                        speedText != null && pitchText != null -> activity.getString(R.string.playback_tuning_label_combined, speedText, pitchText)
                        else -> speedText ?: pitchText
                    }
                }
                binding.playbackTuningLabel.text = label.orEmpty()
                binding.playbackTuningLabel.visibility = if (label == null) View.INVISIBLE else View.VISIBLE
            }
        }
        scope.launch {
            audioEffectsManager.state.collect { state ->
                updateAudioEffectsButtonColor(state.enabled)
            }
        }
        scope.launch {
            loveManager.loveListFlow.collect {
                musicController.currentSong.value?.let { syncLoveButton(it) }
            }
        }
        scope.launch {
            listenTogetherManager.state.collect { state ->
                if (::buttonThemeBinder.isInitialized) {
                    buttonThemeBinder.updateListenTogetherState(state.room != null)
                }
            }
        }
    }

    fun applyThemePlan(plan: ResolvedThemePlan) {
        if (::buttonThemeBinder.isInitialized) {
            buttonThemeBinder.applyPlan(plan)
        }
    }

    fun frozenButtons(): List<ThemePlayerButton> =
        if (::buttonThemeBinder.isInitialized) buttonThemeBinder.frozenButtons() else emptyList()

    fun renderPlaybackState(playbackState: Int, isPlaying: Boolean) {
        if (::playbackButtonStateRenderer.isInitialized) {
            playbackButtonStateRenderer.render(playbackState, isPlaying)
        }
    }

    fun setProgressActive(active: Boolean) = progressController.setActive(active)

    fun setProgressExternalFrameDriving(enabled: Boolean) =
        progressController.setExternalFrameDriving(enabled)

    fun setProgressVisualObserver(observer: ProgressVisualObserver?) {
        progressController.visualObserver = observer
    }

    fun currentProgressVisualState(): ProgressVisualState = progressController.latestVisualState

    fun renderProgress(allowInternalSchedule: Boolean = true) =
        progressController.render(allowInternalSchedule = allowInternalSchedule)

    fun onSongChanged(song: SongInfo?) {
        binding.loveButton.visibility =
            if (song != null && MusicSourceRuntime.can(song.type, MusicCapability.FAVORITE)) View.VISIBLE else View.GONE
        resolvingOnlineSong?.cancel()
        updateOnlineButtons(song?.takeUnless { it.type == SongType.LOCAL })
        if (song?.type == SongType.LOCAL) {
            resolvingOnlineSong = scope.launch {
                val original = (activity as? BaseDownloadActivity)?.resolveOnlineSong(song)
                if (musicController.currentSong.value?.let(::songIdentityKey) == songIdentityKey(song)) {
                    updateOnlineButtons(original)
                }
            }
        }
        binding.qualityButton.visibility =
            if (song != null && MusicSourceRuntime.can(song.type, MusicCapability.QUALITY)) View.VISIBLE else View.GONE
        if (song != null) {
            syncLoveButton(song)
        }
    }

    private fun updateOnlineButtons(original: SongInfo?) {
        onlineSong = original
        binding.commentButton.isEnabled = SongOnlineAction.COMMENTS.isAvailable(original)
        binding.commentButton.alpha = if (binding.commentButton.isEnabled) 1f else 0.42f
        binding.shareButton.visibility = if (SongOnlineAction.SHARE.isAvailable(original)) View.VISIBLE else View.INVISIBLE
    }

    private fun isCurrent(song: SongInfo): Boolean =
        binding.root.isAttachedToWindow && musicController.currentSong.value?.let(::songIdentityKey) == songIdentityKey(song)

    private fun runOnlineAction(song: SongInfo, action: SongOnlineAction, original: SongInfo?) {
        if (action.isAvailable(original) && isCurrent(song)) {
            val downloadActivity = activity as? BaseDownloadActivity
            if (downloadActivity != null) {
                downloadActivity.runOnlineSongAction(song, action, original) { isCurrent(song) }
            } else {
                PmMessage.warning(activity, R.string.music_source_action_unavailable)
            }
        }
    }

    fun hasOpenDialogs(): Boolean =
        playerActionsDialog?.isShowing == true ||
            playbackSettingsDialog?.isShowing == true ||
            playbackTuningDialog?.isShowing == true

    fun dismissDialogs() {
        playerActionsDialog?.dismiss()
        playerActionsDialog = null
        playbackSettingsDialog?.dismiss()
        playbackSettingsDialog = null
        playbackTuningDialog?.dismiss()
        playbackTuningDialog = null
    }

    private fun openPlaybackTuning() {
        if (activity.isFinishing || activity.isDestroyed || playbackTuningDialog?.isShowing == true) return
        playbackTuningDialog = PlaybackTuningSheet.show(activity, musicController) {
            playbackTuningDialog = null
        }
    }

    private fun openPlaybackSettings() {
        if (activity.isFinishing || activity.isDestroyed || playbackSettingsDialog?.isShowing == true) return
        playbackSettingsDialog = PlaybackSettingsSheet.show(
            activity = activity,
            musicController = musicController,
            onKeepScreenOnChanged = onKeepScreenOnChanged,
            onLandscapeImmersiveSettingsChanged = onLandscapeImmersiveSettingsChanged,
            onPlayerInterfaceStyleChanged = onPlayerInterfaceStyleChanged,
        ) {
            playbackSettingsDialog = null
        }
    }

    fun release() {
        progressController.release()
        dismissDialogs()
        if (::buttonThemeBinder.isInitialized) {
            buttonThemeBinder.release()
        }
        if (::playbackButtonStateRenderer.isInitialized) {
            playbackButtonStateRenderer.release()
        }
    }

    private fun updateAudioEffectsButtonColor(enabled: Boolean) {
        if (::buttonThemeBinder.isInitialized) {
            buttonThemeBinder.updateAudioEffectsState(enabled)
        } else {
            binding.audioEffectsButton.imageTintList = ColorStateList.valueOf(
                if (enabled) LyricDisplayPrefs.readStyle(activity).currentColorArgb else Color.WHITE,
            )
        }
    }

    private fun updatePlayModeIcon() {
        val mode = musicController.getPlayMode()
        if (::buttonThemeBinder.isInitialized) {
            buttonThemeBinder.updatePlayMode(mode)
        } else {
            val icon = when (mode) {
                SettingsPrefs.PlayMode.Order -> R.drawable.ic_repeat_24
                SettingsPrefs.PlayMode.Shuffle -> R.drawable.ic_shuffle_24
                SettingsPrefs.PlayMode.Single -> R.drawable.ic_repeat_one_24
            }
            binding.repeatButton.setImageResource(icon)
        }
        binding.repeatButton.alpha = 1.0f
    }

    private fun syncLoveButton(song: SongInfo) {
        val liked = loveManager.isSongInLoveList(song)
        if (::buttonThemeBinder.isInitialized) {
            buttonThemeBinder.updateLoveState(liked)
        } else {
            binding.loveButton.setImageResource(if (liked) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24)
            binding.loveButton.setColorFilter(
                ContextCompat.getColor(activity, if (liked) R.color.red else android.R.color.white),
            )
        }
    }

    private fun openLyricSettings() {
        LyricSettingsSheet.show(activity) {
            onLyricSettingsChanged()
            if (::buttonThemeBinder.isInitialized) {
                buttonThemeBinder.refreshSemanticTints()
            } else {
                updateAudioEffectsButtonColor(audioEffectsManager.state.value.enabled)
            }
        }
    }

    private fun openPlaybackQualityPicker() {
        val song = musicController.currentSong.value
        if (song == null) {
            PmMessage.warning(activity, R.string.toast_no_current_song)
            return
        }
        if (song.type == SongType.LOCAL) {
            PmMessage.warning(activity, R.string.local_song_no_online_quality)
            return
        }
        if (!MusicSourceRuntime.can(song.type, MusicCapability.QUALITY)) return

        activity.lifecycleScope.launch {
            val access = activity.readMusicQualityAccessState()
            val options = MusicQualityAccessPolicy.playbackOptions(song.type, access)
            if (options.isEmpty()) {
                PmMessage.warning(activity, R.string.toast_playback_quality_no_options)
                return@launch
            }
            val currentQualityKey = if ((song.type == SongType.KGL || song.type.isPlaybackTrial) &&
                !(!access.vipActive && MusicSourceRuntime.lowestQualityRouteEnabled() &&
                    SettingsPrefs.getPlaybackQualityKey(activity, song.type)?.isNotBlank() == true)
            ) {
                musicController.currentTrialQualityKey()
                    ?.takeIf { it != "auto" }
                    ?: displayPlaybackQualityChoice(activity, song.type, access)?.toPlaybackQualityKey()
            } else {
                displayPlaybackQualityChoice(activity, song.type, access)?.toPlaybackQualityKey()
            }
            val selected = if (song.type == SongType.KGL) {
                showKgLitePlaybackQualityPicker(
                    context = activity,
                    baseOptions = options,
                    selectedQualityKey = currentQualityKey,
                    isStillCurrentSong = {
                        val active = musicController.currentSong.value
                        active != null && active.id == song.id && active.type == song.type
                    },
                    loadQualities = { kgLiteRepository.fetchSongQualities(song) },
                )
            } else {
                showDownloadQualityPicker(
                    context = activity,
                    songSubtitle = activity.getString(R.string.common_song_subtitle, song.artist, song.name),
                    options = options,
                    selectedQualityKey = currentQualityKey,
                    song = song,
                )
            } ?: return@launch

            val current = musicController.currentSong.value
            if (current == null || current.id != song.id || current.type != song.type) return@launch

            val stillAllowed = MusicQualityAccessPolicy.isPlaybackSelectionAllowed(
                song.type,
                selected.choice,
                activity.readMusicQualityAccessState(),
            )
            if (!stillAllowed) {
                PmMessage.warning(activity, activity.getString(R.string.download_quality_unavailable_reselect))
                return@launch
            }

            PmMessage.info(activity, R.string.toast_playback_quality_switching)
            val success = try {
                musicController.switchCurrentSongQuality(selected.choice)
            } catch (e: GuestPlaybackQuotaException) {
                GuestPlaybackQuotaDialog.handle(e)
                return@launch
            }
            if (success) {
                PmMessage.success(activity, R.string.toast_playback_quality_changed)
            } else {
                val message = if (!song.type.isPlaybackTrial) {
                    R.string.toast_playback_quality_failed
                } else {
                    R.string.toast_music_service_quality_unavailable
                }
                PmMessage.error(activity, message)
            }
        }
    }

    private fun openPlayerActions() {
        val song = musicController.currentSong.value
        if (song == null) {
            PmMessage.warning(activity, R.string.toast_no_current_song)
            return
        }
        scope.launch {
            val original = if (resolvingOnlineSong?.isActive == true) {
                resolvingOnlineSong?.join()
                onlineSong
            } else (activity as? BaseDownloadActivity)?.resolveOnlineSong(song)
            if (isCurrent(song)) {
                updateOnlineButtons(original)
                showPlayerActions(song, original)
            }
        }
    }

    private fun showPlayerActions(song: SongInfo, original: SongInfo?) {
        val liked = loveManager.isSongInLoveList(song)
        val can = { capability: MusicCapability -> MusicSourceRuntime.can(song.type, capability) }
        val upper = listOf(
            PlayerActionGrid.Item(
                if (liked) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24,
                if (liked) R.string.song_more_cancel_favorite else R.string.song_more_favorite,
                can(MusicCapability.FAVORITE),
                liked,
            ) {
                val nowLiked = loveManager.toggleLikeStatus(song)
                musicController.currentSong.value?.let(::syncLoveButton)
                PmMessage.success(activity, if (nowLiked) R.string.share_favorited else R.string.share_unfavorited)
            },
            PlayerActionGrid.Item(
                R.drawable.ic_listen_together_24,
                R.string.listen_together_title,
                song.supportsListenTogether() && can(MusicCapability.PLAY),
            ) { onOpenListenTogether() },
            PlayerActionGrid.Item(
                R.drawable.ic_add_to_playlist_24,
                R.string.song_more_add_to_playlist,
                can(MusicCapability.PLAYLIST),
            ) {
                SongMoreMenu.showAddToTargets(activity, song, musicController, playlistCollectionManager)
            },
            PlayerActionGrid.Item(
                R.drawable.ic_alarm_24,
                R.string.sleep_timer_sheet_title,
            ) { SleepTimerBottomSheet.show(activity, sleepTimerManager) },
            PlayerActionGrid.Item(
                R.drawable.ic_download_24,
                R.string.download,
                SongOnlineAction.DOWNLOAD.isAvailable(original),
            ) { runOnlineAction(song, SongOnlineAction.DOWNLOAD, original) },
            PlayerActionGrid.Item(
                R.drawable.ic_play_speed_24,
                R.string.player_pitch_placeholder,
            ) {
                openPlaybackTuning()
            },
            PlayerActionGrid.Item(
                R.drawable.ic_equalizer_24,
                R.string.player_actions_effects,
            ) { AudioEffectsFragment.start(activity) },
            PlayerActionGrid.Item(
                R.drawable.ic_audio_quality_24,
                R.string.player_actions_quality,
                can(MusicCapability.QUALITY),
            ) {
                if (musicController.currentSong.value?.let(::songIdentityKey) == songIdentityKey(song)) {
                    openPlaybackQualityPicker()
                }
            },
        )
        val playbackSettings = SettingsRegistry.playbackHome
        val lower = listOf(
            PlayerActionGrid.Item(
                R.drawable.ic_detail_24,
                R.string.song_more_detail,
            ) { ShareDetailActivity.startSongDetail(activity, song.toCanonicalSong()) },
            PlayerActionGrid.Item(
                R.drawable.ic_share_24,
                R.string.song_more_share,
                SongOnlineAction.SHARE.isAvailable(original),
            ) { runOnlineAction(song, SongOnlineAction.SHARE, original) },
            PlayerActionGrid.Item(
                R.drawable.ic_status_bar_lyric_24,
                R.string.settings_status_bar_lyric_title,
            ) { StatusBarLyricSettingsFragment.start(activity) },
            PlayerActionGrid.Item(
                R.drawable.ic_lyric_setting,
                R.string.player_actions_lyric_settings,
            ) { openLyricSettings() },
            PlayerActionGrid.Item(
                R.drawable.ic_settings_24,
                R.string.player_lyric_parser,
            ) { onOpenLyricParser(song) },
            PlayerActionGrid.Item(
                playbackSettings.icon,
                playbackSettings.title,
                tintIcon = true,
            ) { openPlaybackSettings() },
            PlayerActionGrid.Item(
                R.drawable.ic_sider_feedback_24,
                R.string.view_song_comments,
                SongOnlineAction.COMMENTS.isAvailable(original),
            ) { runOnlineAction(song, SongOnlineAction.COMMENTS, original) },
            PlayerActionGrid.Item(
                R.drawable.ic_link_device_24,
                R.string.lan_link_title,
            ) { LanLinkActivity.start(activity) },
        )
        playerActionsDialog?.dismiss()
        val lyricActions = if (song.availableForPlayback) {
            val matched = hasLyricMatch(song)
            val isLocal = song.type == SongType.LOCAL
            val localMode = MusicSourceRuntime.isLocalMode()
            buildList {
                if (!localMode) {
                    add(
                        PlayerActionGrid.Item(
                            R.drawable.ic_search_24,
                            if (isLocal || matched) R.string.lyric_match_rematch else R.string.lyric_match_title,
                        ) { onOpenLyricMatch(song) },
                    )
                }
                if (matched) {
                    add(
                        PlayerActionGrid.Item(
                            R.drawable.ic_close_24dp,
                            if (isLocal) R.string.lyric_match_remove else R.string.lyric_match_restore_original,
                            emphasis = true,
                        ) { onRemoveLyricMatch(song) },
                    )
                }
            }
        } else {
            emptyList()
        }
        playerActionsDialog = PlayerActionGrid.show(
            activity,
            song,
            listOf(upper, lower) + listOf(lyricActions).filter { it.isNotEmpty() },
        )
    }
}
