package cn.partialy.pm.activity

import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.ui.message.PmMessage
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.net.Uri
import android.text.style.ForegroundColorSpan
import android.os.Bundle
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.animation.ValueAnimator
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.addCallback
import androidx.annotation.OptIn
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.databinding.LayoutListenTogetherBottomSheetBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.listen.supportsListenTogether
import cn.partialy.pm.listen.ListenTogetherMember
import cn.partialy.pm.listen.ListenTogetherScanLink
import cn.partialy.pm.share.ShareLink
import cn.partialy.pm.listen.ListenTogetherState
import cn.partialy.pm.listen.ListenTogetherMessageType
import cn.partialy.pm.listen.ListenTogetherUiEvent
import cn.partialy.pm.listen.targetPosition
import cn.partialy.pm.listen.toSongInfo
import cn.partialy.pm.lyric.LyricContent
import cn.partialy.pm.lyric.LyricFormat
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.lyric.LyricRepository
import cn.partialy.pm.lyric.LocalLyricMatchRepository
import cn.partialy.pm.network.search.SongSearchRepository
import cn.partialy.pm.ui.lyricmatch.LocalLyricMatchBottomSheet
import cn.partialy.pm.ui.dialog.displayPlaybackQualityChoice
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.ensureActive
import cn.partialy.pm.model.playbackOptionsForSongType
import cn.partialy.pm.model.MusicQualityAccessState
import cn.partialy.pm.model.toCanonicalSong
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.dialog.ListenTogetherMemberActionMenu
import cn.partialy.pm.ui.dialog.ListenTogetherQrDialog
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.ShareBottomSheet
import cn.partialy.pm.ui.dialog.SleepTimerBottomSheet
import cn.partialy.pm.player.SleepTimerManager
import cn.partialy.pm.ui.player.PlayerActionGrid
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.effectivePlaybackQualityChoice
import cn.partialy.pm.ui.dialog.openQualityRestrictionAction
import cn.partialy.pm.ui.dialog.readMusicQualityAccessState
import cn.partialy.pm.ui.dialog.showDownloadQualityPicker
import cn.partialy.pm.ui.player.PlayerCoverTransitionController
import cn.partialy.pm.ui.player.PlayerCoverTransitionSpec
import cn.partialy.pm.ui.player.PlayerPagesController
import cn.partialy.pm.ui.player.LyricRow
import cn.partialy.pm.ui.player.LyricSettingsSheet
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectConfigRepository
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectStyleId
import cn.partialy.pm.ui.player.LyricsAdapter
import cn.partialy.pm.ui.player.background.PlayerBackgroundController
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.widget.PlaybackButtonStateRenderer
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.utils.AudioEmbeddedArtReader
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import cn.partialy.pm.utils.LyricDisplayPrefs
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.SongCoverUrl
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import coil.load
import coil.transform.CircleCropTransformation
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import com.google.android.material.imageview.ShapeableImageView
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dagger.hilt.android.AndroidEntryPoint
import kotlin.math.abs
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import cn.partialy.pm.audioeffect.AudioEffectsManager
import androidx.core.view.isGone

@AndroidEntryPoint
class PlayerActivity : BaseDownloadActivity() {
    protected override val defaultActivityTransitionEnabled: Boolean = false

    @Inject lateinit var mediaIndexDb: LocalMediaIndexDbStore
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var lyricRepository: LyricRepository
    @Inject lateinit var localLyricMatches: LocalLyricMatchRepository
    @Inject lateinit var songSearch: SongSearchRepository
    @Inject lateinit var configManager: ConfigManager
    @Inject lateinit var listenTogetherManager: ListenTogetherManager
    @Inject lateinit var audioEffectsManager: AudioEffectsManager
    @Inject lateinit var sleepTimerManager: SleepTimerManager

    private var playerActionsDialog: BottomSheetDialog? = null

    private lateinit var binding: ActivityPlayerBinding
    private lateinit var pages: PlayerPagesController
    private lateinit var bottomSheetBehavior: BottomSheetBehavior<FrameLayout>
    private var listenTogetherDialog: BottomSheetDialog? = null
    private var listenTogetherSheetBinding: LayoutListenTogetherBottomSheetBinding? = null
    private var pendingListenTogetherRoomId: String? = null
    private var waitingForListenTogetherLogin = false
    private var switchListenTogetherDialog: Dialog? = null
    private lateinit var lyricsAdapter: LyricsAdapter
    private var lyricRows: List<LyricRow> = emptyList()
    private var lyricContent: LyricContent = LyricContent.noLyrics()
    private var lyricStyleId = LyricEffectStyleId.DEFAULT
    private var lyricCurrentIndex: Int = -1
    private var lastUserLyricScrollAtMs: Long = 0L
    private var lyricScrollState: Int = RecyclerView.SCROLL_STATE_IDLE
    private var lyricCenterSeekIndex: Int = -1
    private var lyricLoadJob: Job? = null
    private var lyricRequestRevision = 0L
    private var lyricLoading = true
    private var localHasManualMatch = false
    private var displayedLyricSongKey: String? = null
    private var lyricLoadKey: LyricLoadKey? = null
    private var lyricMatchSheet: LocalLyricMatchBottomSheet? = null
    private var coverTransitionController: PlayerCoverTransitionController? = null
    private var finishedViaCoverTransition: Boolean = false
    private lateinit var playbackButtonStateRenderer: PlaybackButtonStateRenderer
    private lateinit var playerBackgroundController: PlayerBackgroundController
    private var karaokeBasePaddingTop: Int = -1
    private var karaokeBasePaddingBottom: Int = -1
    private var pendingSeekProgress: Int? = null
    private var allPlaylistSongs: List<SongInfo> = emptyList()
    /** 自动跟唱等代码触发的 [smoothScrollLyricsToCenter] 期间为 true，避免误显中线指示器。 */
    private var lyricsProgrammaticScrollInProgress: Boolean = false
    private val lyricSeekButtonHideRunnable = Runnable {
        updateLyricCenterSeekUi()
        if (SystemClock.elapsedRealtime() - lastUserLyricScrollAtMs >= 3_000 && lyricCurrentIndex >= 0) {
            smoothScrollLyricsToCenter(lyricCurrentIndex)
        }
    }
    private val listenTogetherScanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (contents.isNullOrBlank()) {
            PmMessage.info(this, R.string.drawer_scan_cancelled)
        } else {
            handleListenTogetherScanContent(contents)
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        musicController.ensurePlaybackService()
        try {
            binding = ActivityPlayerBinding.inflate(layoutInflater)
            setContentView(binding.root)
            pages = PlayerPagesController(binding, savedInstanceState?.getInt("player_page"))
            pages.cover.compactLyrics.positionProvider = ::currentPlaybackPositionMs
            pages.lyrics.karaokeLyricsView.positionProvider = ::currentPlaybackPositionMs
            pages.accompanistLyrics.readPositionMs = ::currentPlaybackPositionMs
            pages.accompanistLyrics.onSeek = listenTogetherManager::requestSeek
            playerBackgroundController = PlayerBackgroundController(
                legacyBackground = binding.blurredBgImageView,
                flowingBackground = binding.flowingCoverBackgroundView,
                scope = lifecycleScope,
                scrim = binding.bgScrim,
            )
            playerBackgroundController.setConfig(SettingsPrefs.getPlayerFlowBackgroundConfig(this))
            playerBackgroundController.setDynamicEnabled(
                SettingsPrefs.isDynamicLyricBackgroundEnabled(this),
            )
            enableEdgeToEdgeSystemBars(lightStatusBarIcons = false, lightNavigationBarIcons = false)
            applyInsets()

            setupBottomSheet()

            binding.playlistBottomSheet.playlistRecyclerView.apply {
                layoutManager = LinearLayoutManager(this@PlayerActivity)
                adapter = PlaylistAdapter(
                    songs = emptyList(),
                    currentPlayingKey = musicController.currentSong.value?.let(::songIdentityKey),
                    onItemClick = { song ->
                        lifecycleScope.launch {
                            val state = listenTogetherManager.state.value
                            val queueItemId = findListenTogetherQueueItemId(song)
                            if (state.enabled && queueItemId != null) {
                                listenTogetherManager.requestPlayQueueItem(queueItemId)
                            } else {
                                listenTogetherManager.requestPlaySong(song)
                            }
                            bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
                        }
                    },
                    onRemoveClick = { song ->
                        val state = listenTogetherManager.state.value
                        if (state.enabled) {
                            findListenTogetherQueueItemId(song)?.let {
                                listenTogetherManager.requestRemoveQueueItem(it)
                            }
                        } else {
                            musicController.removeFromPlayList(song)
                        }
                    },
                )
            }

            observePlaylist()

            setupPlaybackControls()
            setupLyricsList()
            playbackButtonStateRenderer = PlaybackButtonStateRenderer(binding.playPauseButton)
            observePlaybackState()
            observeListenTogether()
            observeAudioEffects()
            consumePendingListenTogetherJoin(intent)

            coverTransitionController = PlayerCoverTransitionController(
                binding = binding,
                pages = pages,
                spec = if (SettingsPrefs.isPlayerCoverLinkageEnabled(this)) {
                    PlayerCoverTransitionSpec.fromIntent(intent)
                } else {
                    null
                },
            ).also { it.playEnterIfEligible(savedInstanceState) }

            onBackPressedDispatcher.addCallback(this) {
                if (bottomSheetBehavior.state != BottomSheetBehavior.STATE_HIDDEN) {
                    bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
                } else {
                    finish()
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            finish()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumePendingListenTogetherJoin(intent)
    }

    override fun onResume() {
        super.onResume()
        if (::playerBackgroundController.isInitialized) {
            playerBackgroundController.setConfig(SettingsPrefs.getPlayerFlowBackgroundConfig(this))
            playerBackgroundController.setDynamicEnabled(
                SettingsPrefs.isDynamicLyricBackgroundEnabled(this),
            )
        }
        if (waitingForListenTogetherLogin && AccountSessionStore.read(this).loggedIn) {
            waitingForListenTogetherLogin = false
            attemptPendingListenTogetherJoin()
        }
    }

    override fun onStart() {
        super.onStart()
        if (::playerBackgroundController.isInitialized) playerBackgroundController.onStart()
        if (::pages.isInitialized) pages.setStarted(true)
        if (::lyricsAdapter.isInitialized) updateLyricTime(currentPlaybackPositionMs())
    }

    override fun onPause() {
        if (isFinishing) pauseActiveRendering()
        super.onPause()
    }

    override fun onStop() {
        pauseActiveRendering()
        super.onStop()
    }

    private fun pauseActiveRendering() {
        if (::playerBackgroundController.isInitialized) playerBackgroundController.onStop()
        if (::pages.isInitialized) pages.setStarted(false)
    }

    @OptIn(UnstableApi::class)
    private fun setupPlaybackControls() {
        binding.collapseButton.setOnClickListener { finish() }

        binding.shareButton.setOnClickListener {
            musicController.currentSong.value?.takeIf { MusicSourceRuntime.canShareSong(it.type, it.id) }
                ?.let { ShareBottomSheet.showSong(this, it) }
        }
        binding.listenTogetherChip.setOnClickListener { showListenTogetherSheet() }
        binding.listenTogetherButton.setOnClickListener { showListenTogetherSheet() }
        binding.playerActionsButton.setOnClickListener { openPlayerActions() }

        binding.progressBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    pendingSeekProgress = progress
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val progress = pendingSeekProgress ?: seekBar?.progress ?: return
                pendingSeekProgress = null
                val duration = musicController.duration.value
                val target = if (duration > 0L) (progress.toLong() * duration) / 100L else 0L
                listenTogetherManager.requestSeek(target)
            }
        })

        binding.playPauseButton.setOnClickListener {
            listenTogetherManager.requestTogglePlayPause()
        }

        binding.previousButton.setOnClickListener {
            listenTogetherManager.requestPrevious()
        }

        binding.nextButton.setOnClickListener {
            listenTogetherManager.requestNext()
        }

        binding.loveButton.setOnClickListener {
            lifecycleScope.launch {
                musicController.currentSong.value?.takeIf { MusicSourceRuntime.can(it.type, MusicCapability.FAVORITE) }?.let { song ->
                    loveManager.toggleLikeStatus(song)
                    syncLoveButton(song)
                }
            }
        }

        binding.qualityButton.setOnClickListener {
            openPlaybackQualityPicker()
        }

        binding.audioEffectsButton.setOnClickListener {
            AudioEffectsActivity.start(this)
        }

        binding.commentButton.setOnClickListener {
            musicController.currentSong.value?.let { SongCommentsActivity.start(this, it) }
        }

        binding.repeatButton.setOnClickListener {
            musicController.togglePlayMode()
            updatePlayModeIcon()
        }

        binding.playListButton.setOnClickListener {
            updatePlaylist(musicController.playList.value)
            bottomSheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED
            scrollPlaylistToNowPlaying()
        }

        updatePlayModeIcon()
    }

    private fun observeAudioEffects() {
        lifecycleScope.launch {
            audioEffectsManager.state.collect { state ->
                updateAudioEffectsButtonColor(state.enabled)
            }
        }
    }

    private fun updateAudioEffectsButtonColor(enabled: Boolean) {
        binding.audioEffectsButton.imageTintList = ColorStateList.valueOf(
            if (enabled) LyricDisplayPrefs.readStyle(this).currentColorArgb else Color.WHITE,
        )
    }

    private fun openPlaybackQualityPicker() {
        val song = musicController.currentSong.value
        if (song == null) {
            PmMessage.warning(this, R.string.toast_no_current_song)
            return
        }
        if (song.type == SongType.LOCAL) {
            PmMessage.warning(this, R.string.local_song_no_online_quality)
            return
        }

        if (!MusicSourceRuntime.can(song.type, MusicCapability.QUALITY)) return

        lifecycleScope.launch {
            val access = readMusicQualityAccessState()
            val options = cn.partialy.pm.model.MusicQualityAccessPolicy.playbackOptions(song.type, access)
            if (options.isEmpty()) {
                PmMessage.warning(this@PlayerActivity, R.string.toast_playback_quality_no_options)
                return@launch
            }
            val currentQualityKey = if (song.type.isPlaybackTrial &&
                !( !access.vipActive && cn.partialy.pm.network.config.MusicSourceRuntime.lowestQualityRouteEnabled() &&
                    SettingsPrefs.getPlaybackQualityKey(this@PlayerActivity, song.type)?.isNotBlank() == true )
            ) {
                musicController.currentTrialQualityKey()
            } else {
                displayPlaybackQualityChoice(this@PlayerActivity, song.type, access)?.toPlaybackQualityKey()
            }
            val selected = showDownloadQualityPicker(
                context = this@PlayerActivity,
                songSubtitle = getString(R.string.common_song_subtitle, song.artist, song.name),
                options = options,
                selectedQualityKey = currentQualityKey,
                song = song,

            ) ?: return@launch

            val current = musicController.currentSong.value
            if (current == null || current.id != song.id || current.type != song.type) return@launch

            val stillAllowed = cn.partialy.pm.model.MusicQualityAccessPolicy.isPlaybackSelectionAllowed(song.type, selected.choice, readMusicQualityAccessState())
            if (!stillAllowed) {
                PmMessage.warning(this@PlayerActivity, getString(R.string.download_quality_unavailable_reselect))
                return@launch
            }

            PmMessage.info(this@PlayerActivity, R.string.toast_playback_quality_switching)
            val success = try {
                musicController.switchCurrentSongQuality(selected.choice)
            } catch (e: cn.partialy.pm.network.auth.GuestPlaybackQuotaException) {
                cn.partialy.pm.ui.dialog.GuestPlaybackQuotaDialog.handle(e)
                return@launch
            }
            if (success) {
                PmMessage.success(this@PlayerActivity, R.string.toast_playback_quality_changed)
            } else {
                val message = if (!song.type.isPlaybackTrial) R.string.toast_playback_quality_failed
                    else R.string.toast_music_service_quality_unavailable
                PmMessage.error(this@PlayerActivity, message)
            }
        }
    }

    private fun updatePlayModeIcon() {
        val mode = musicController.getPlayMode()
        val icon = when (mode) {
            SettingsPrefs.PlayMode.Order -> R.drawable.ic_repeat_24
            SettingsPrefs.PlayMode.Shuffle -> R.drawable.ic_shuffle_24
            SettingsPrefs.PlayMode.Single -> R.drawable.ic_repeat_one_24
        }
        binding.repeatButton.setImageResource(icon)
        binding.repeatButton.alpha = 1.0f
    }

    private fun openLyricSettings() {
        LyricSettingsSheet.show(this) {
            lyricsAdapter.applyStyleFromPrefs(this@PlayerActivity)
            applyLyricDisplayMode()
            updateCompactLyrics(currentPlaybackPositionMs())
            updateAudioEffectsButtonColor(audioEffectsManager.state.value.enabled)
        }
    }

    private fun openPlayerActions() {
        val song = musicController.currentSong.value
        if (song == null) {
            PmMessage.warning(this, R.string.toast_no_current_song)
            return
        }
        val liked = loveManager.isSongInLoveList(song)
        val can = { capability: MusicCapability -> MusicSourceRuntime.can(song.type, capability) }
        val upper = listOf(
            PlayerActionGrid.Item(
                if (liked) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24,
                if (liked) R.string.song_more_cancel_favorite else R.string.song_more_favorite,
                can(MusicCapability.FAVORITE), liked,
            ) {
                val nowLiked = loveManager.toggleLikeStatus(song)
                musicController.currentSong.value?.let(::syncLoveButton)
                PmMessage.success(this, if (nowLiked) R.string.share_favorited else R.string.share_unfavorited)
            },
            PlayerActionGrid.Item(R.drawable.ic_listen_together_24, R.string.listen_together_title,
                song.supportsListenTogether() && can(MusicCapability.PLAY)) { showListenTogetherSheet() },
            PlayerActionGrid.Item(R.drawable.ic_add_to_playlist_24, R.string.song_more_add_to_playlist, can(MusicCapability.PLAYLIST)) {
                SongMoreMenu.showAddToTargets(this, song, musicController, playlistCollectionManager)
            },
            PlayerActionGrid.Item(R.drawable.ic_alarm_24, R.string.sleep_timer_sheet_title) { SleepTimerBottomSheet.show(this, sleepTimerManager) },
            PlayerActionGrid.Item(R.drawable.ic_download_24, R.string.download, song.playable && can(MusicCapability.DOWNLOAD)) { onDownloadClick(song) },
            PlayerActionGrid.Item(R.drawable.ic_play_speed_24, R.string.player_pitch_placeholder) {
                PmMessage.info(this, R.string.player_pitch_unavailable)
            },
            PlayerActionGrid.Item(R.drawable.ic_equalizer_24, R.string.player_actions_effects) { AudioEffectsActivity.start(this) },
            PlayerActionGrid.Item(R.drawable.ic_audio_quality_24, R.string.player_actions_quality, can(MusicCapability.QUALITY)) {
                if (musicController.currentSong.value?.let(::songIdentityKey) == songIdentityKey(song)) openPlaybackQualityPicker()
            },
        )
        val lower = listOf(
            PlayerActionGrid.Item(R.drawable.ic_info_24, R.string.song_more_detail) { ShareDetailActivity.startSongDetail(this, song.toCanonicalSong()) },
            PlayerActionGrid.Item(R.drawable.ic_share_24, R.string.song_more_share, MusicSourceRuntime.canShareSong(song.type, song.id)) { ShareBottomSheet.showSong(this, song) },
            PlayerActionGrid.Item(R.drawable.ic_status_bar_lyric_24, R.string.settings_status_bar_lyric_title) { StatusBarLyricSettingsActivity.start(this) },
            PlayerActionGrid.Item(R.drawable.ic_lyric_setting, R.string.player_actions_lyric_settings) { openLyricSettings() },
            PlayerActionGrid.Item(R.drawable.ic_sider_feedback_24, R.string.view_song_comments, SongCommentsActivity.supports(song)) {
                SongCommentsActivity.start(this, song)
            },
        )
        playerActionsDialog?.dismiss()
        val localActions = if (song.type == SongType.LOCAL && song.availableForPlayback) buildList {
            add(PlayerActionGrid.Item(R.drawable.ic_search_24, R.string.lyric_match_rematch) { openLocalLyricMatch(song) })
            if (localHasManualMatch && displayedLyricSongKey == songIdentityKey(song)) add(PlayerActionGrid.Item(R.drawable.ic_close_24dp, R.string.lyric_match_remove, emphasis = true) { removeLocalLyricMatch(song) })
        } else emptyList()
        playerActionsDialog = PlayerActionGrid.show(this, song, listOf(upper, lower) + listOf(localActions).filter { it.isNotEmpty() })
    }

    private fun openLocalLyricMatch(song: SongInfo? = musicController.currentSong.value) {
        if (song == null || song.type != SongType.LOCAL || !song.availableForPlayback ||
            musicController.currentSong.value?.let(::songIdentityKey) != songIdentityKey(song)) return
        if (configManager.isLocalMode() || songSearch.lyricSources().isEmpty()) {
            PmMessage.warning(this, if (configManager.isLocalMode()) R.string.lyric_match_offline else R.string.lyric_match_no_sources)
            return
        }
        lyricMatchSheet?.dismiss()
        lyricMatchSheet = LocalLyricMatchBottomSheet.show(
            activity = this,
            target = song,
            songSearch = songSearch,
            lyricRepository = lyricRepository,
            localLyricMatches = localLyricMatches,
            musicController = musicController,
            configManager = configManager,
        )
    }
    private fun removeLocalLyricMatch(song: SongInfo) {
        PmMinimalDialog.show(this, title = getString(R.string.lyric_match_remove),
            message = getString(R.string.lyric_match_remove_message), cancelText = getString(R.string.lyric_match_cancel),
            confirmText = getString(R.string.lyric_match_remove), onConfirm = {
                if (musicController.currentSong.value?.let(::songIdentityKey) == songIdentityKey(song)) lifecycleScope.launch {
                    try {
                        localLyricMatches.remove(song)
                        PmMessage.success(this@PlayerActivity, R.string.lyric_match_removed)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (_: Exception) { PmMessage.error(this@PlayerActivity, R.string.lyric_match_save_failed) }
                }
            })
    }
    private data class LyricLoadKey(
        val songKey: String,
        val available: Boolean,
        val endpoint: String?,
        val sourceEndpoint: String?,
        val sourceFields: Map<String, String>?,
    )

    private fun buildLyricLoadKey(song: SongInfo, runtime: ConfigManager.RuntimeBootstrapState): LyricLoadKey {
        val available = song.type == SongType.LOCAL ||
            MusicSourceRuntime.can(song.type, MusicCapability.LYRICS, runtime, configManager.isLocalMode())
        val endpoint = when (song.type) {
            SongType.LOCAL -> null
            SongType.KG -> runtime.endpoints.kgBaseUrl
            SongType.WY -> runtime.endpoints.wyBaseUrl
            SongType.CLOUD -> runtime.endpoints.proxyBaseUrl
            else -> runtime.endpoints.msBaseUrl
        }
        val sourceEndpoint = if (song.type == SongType.LOCAL) {
            null
        } else {
            runtime.musicSources?.sources?.get(song.type.toCanonicalSource())?.serviceBaseUrl
        }
        return LyricLoadKey(
            songKey = songIdentityKey(song),
            available = available,
            endpoint = endpoint,
            sourceEndpoint = sourceEndpoint,
            sourceFields = song.musicServiceExtra,
        )
    }

    private fun refreshLyricsIfNeeded(song: SongInfo?, runtime: ConfigManager.RuntimeBootstrapState) {
        val key = song?.let { buildLyricLoadKey(it, runtime) }
        if (key == lyricLoadKey && (key != null || lyricRequestRevision != 0L)) return
        val songChanged = key?.songKey != lyricLoadKey?.songKey
        lyricLoadKey = key
        if (song == null) {
            reloadLyrics(null, false)
            return
        }
        reloadLyrics(song, showLoading = songChanged || !lyricContent.hasLyrics)
    }

    private fun reloadLyrics(song: SongInfo?, showLoading: Boolean) {
        lyricLoadJob?.cancel()
        lyricLoadJob = null
        val revision = ++lyricRequestRevision
        if (song == null) {
            lyricLoading = false; localHasManualMatch = false; displayedLyricSongKey = null
            submitLyrics(LyricContent.noLyrics()); return
        }
        val key = songIdentityKey(song)
        if (showLoading) {
            lyricLoading = true; localHasManualMatch = false; displayedLyricSongKey = key
            submitLyrics(LyricContent.message(getString(R.string.player_lyric_loading)))
        }
        lyricLoadJob = lifecycleScope.launch {
            val loaded = lyricRepository.loadLyrics(song)
            val hasMatch = song.type == SongType.LOCAL && localLyricMatches.get(song) != null
            ensureActive()
            if (revision == lyricRequestRevision && musicController.currentSong.value?.let(::songIdentityKey) == key) {
                lyricLoading = false; localHasManualMatch = hasMatch; displayedLyricSongKey = key
                submitLyrics(loaded)
            }
        }
    }
    private fun observePlaybackState() {
        pages.lyrics.findLyricButton.setOnClickListener { openLocalLyricMatch() }
        lifecycleScope.launch {
            combine(musicController.currentSong, localLyricMatches.versions) { song, _ ->
                Triple(song, song?.let(::songIdentityKey), localLyricMatches.version(song))
            }.distinctUntilChanged { old, new -> old.second == new.second && old.third == new.third }
                .collect { (song, key, version) ->
                    if (song?.type == SongType.LOCAL && key == displayedLyricSongKey && version != 0L) reloadLyrics(song, false)
                }
        }
        lifecycleScope.launch {
            combine(
                musicController.playbackState,
                musicController.isPlaying,
            ) { playbackState, isPlaying -> playbackState to isPlaying }
                .collect { (playbackState, isPlaying) ->
                    playbackButtonStateRenderer.render(playbackState, isPlaying)
                    pages.setPlayback(isPlaying)
                    updateLyricTime(currentPlaybackPositionMs())
                }
        }

        lifecycleScope.launch {
            combine(musicController.currentSong, configManager.runtimeChanges) { song, runtime -> song to runtime }.collectLatest { (song, runtime) ->
                refreshLyricsIfNeeded(song, runtime)

                binding.loveButton.visibility = if (song != null && MusicSourceRuntime.can(song.type, MusicCapability.FAVORITE)) View.VISIBLE else View.GONE
                binding.commentButton.isEnabled = SongCommentsActivity.supports(song)
                binding.commentButton.alpha = if (binding.commentButton.isEnabled) 1f else 0.42f
                binding.shareButton.visibility = if (song != null && MusicSourceRuntime.canShareSong(song.type, song.id)) View.VISIBLE else View.INVISIBLE
                binding.qualityButton.visibility = if (song != null && MusicSourceRuntime.can(song.type, MusicCapability.QUALITY)) View.VISIBLE else View.GONE
                if (song == null) {
                    (binding.playlistBottomSheet.playlistRecyclerView.adapter as? PlaylistAdapter)
                        ?.setCurrentPlayingSong(null)
                    pages.bindSong(null)
                    playerBackgroundController.bind(songKey = "empty", model = null)
                    return@collectLatest
                }

                val lyricSongKey = songIdentityKey(song)

                (binding.playlistBottomSheet.playlistRecyclerView.adapter as? PlaylistAdapter)
                    ?.setCurrentPlayingSong(song)
                syncLoveButton(song)
                applyLocalMediaFallbacks(song)
                if (musicController.currentSong.value?.let(::songIdentityKey) != lyricSongKey) return@collectLatest
                pages.bindSong(song)
                playerBackgroundController.bind(
                    songKey = songIdentityKey(song),
                    model = SongCoverUrl.getSongCoverData(song, SongCoverUrl.SIZE_XLARGE),
                )
            }
        }

        lifecycleScope.launch {
            musicController.progress.collect { progress ->
                binding.progressBar.progress = progress.toInt()
            }
        }

        lifecycleScope.launch {
            musicController.currentPosition.collect { position ->
                binding.currentTimeTextView.text = formatTime(position.toInt())
                if (!musicController.isPlaying.value || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    updateLyricTime(currentPlaybackPositionMs())
                }
            }
        }

        lifecycleScope.launch {
            musicController.duration.collect { duration ->
                binding.totalTimeTextView.text = formatTime(duration.toInt())
            }
        }

        lifecycleScope.launch {
            loveManager.loveListFlow.collect {
                musicController.currentSong.value?.let { syncLoveButton(it) }
            }
        }
    }

    private fun observeListenTogether() {
        lifecycleScope.launch {
            listenTogetherManager.state.collect { state ->
                renderListenTogetherChip(state)
                listenTogetherSheetBinding?.let { renderListenTogetherSheet(it, state) }
                updateEffectivePlaylist()
                applyListenTogetherTransitionLock(state.pendingTransition && state.enabled)
            }
        }
        lifecycleScope.launch {
            listenTogetherManager.uiEvents.collect { event ->
                when (event) {
                    is ListenTogetherUiEvent.Message -> {
                        when (event.type) {
                            ListenTogetherMessageType.INFO -> PmMessage.info(this@PlayerActivity, event.message)
                            ListenTogetherMessageType.SUCCESS -> PmMessage.success(this@PlayerActivity, event.message)
                            ListenTogetherMessageType.WARNING -> PmMessage.warning(this@PlayerActivity, event.message)
                            ListenTogetherMessageType.ERROR -> PmMessage.error(this@PlayerActivity, event.message)
                        }
                    }
                    is ListenTogetherUiEvent.RequireLogin -> {
                        PmMessage.warning(this@PlayerActivity, event.message)
                        LoginActivity.start(this@PlayerActivity)
                    }
                    is ListenTogetherUiEvent.ConfirmReplaceRoom -> {
                        showReplaceListenTogetherRoomDialog(event.message)
                    }
                }
            }
        }
    }

    private fun showReplaceListenTogetherRoomDialog(message: String) {
        PmMinimalDialog.show(
            context = this,
            title = getString(R.string.listen_together_create_new_room),
            message = message,
            cancelText = getString(R.string.cancel),
            confirmText = getString(R.string.dialog_ok),
            onConfirm = {
                lifecycleScope.launch {
                    listenTogetherManager.createRoom(
                        currentSong = musicController.currentSong.value,
                        replaceExisting = true,
                    )
                }
            },
        )
    }

    private fun renderListenTogetherChip(state: ListenTogetherState) {
        val room = state.room
        pages.setTogetherActive(room != null)
        if (room == null) {
            binding.listenTogetherChip.visibility = View.GONE
            applyListenTogetherLyricSpacing()
            return
        }
        binding.listenTogetherChip.visibility = View.VISIBLE
        applyListenTogetherLyricSpacing()
        binding.listenTogetherChipPeopleText.text = getString(
            R.string.listen_together_people_active,
            room.displayPeople(),
        )
        val latencyMs = state.latencyMs
        val latencyReady = state.socketConnected && latencyMs != null
        binding.listenTogetherChipLatencyText.text = if (latencyReady) {
            getString(R.string.common_milliseconds_value, latencyMs)
        } else {
            getString(R.string.common_milliseconds_pending)
        }
        applyListenTogetherChipStatus(latencyReady)
        bindListenTogetherChipAvatars(room, state.currentUserId)
        binding.listenTogetherChip.post { applyListenTogetherLyricSpacing() }
    }

    private fun applyListenTogetherChipStatus(connected: Boolean) {
        val color = Color.parseColor(if (connected) "#34D399" else "#FBBF24")
        binding.listenTogetherChipStatusDot.backgroundTintList = ColorStateList.valueOf(color)
        binding.listenTogetherChipLatencyText.setTextColor(color)
    }

    /**
     * 一起听切歌防抖窗口期内灰显上一首/下一首按钮，避免用户快速连点造成 song 来回跳动。
     * 房间未启用（独立播放）时不做处理。
     */
    private fun applyListenTogetherTransitionLock(locked: Boolean) {
        val alphaValue = if (locked) 0.4f else 1f
        binding.previousButton.isEnabled = !locked
        binding.previousButton.alpha = alphaValue
        binding.nextButton.isEnabled = !locked
        binding.nextButton.alpha = alphaValue
    }

    private fun bindListenTogetherChipAvatars(
        room: cn.partialy.pm.listen.ListenTogetherRoom,
        currentUserId: String,
    ) {
        val displayMembers = room.members
            .filter { it.online }
            .ifEmpty { room.members }
            .sortedWith(
                compareBy<ListenTogetherMember> {
                    when (it.userId) {
                        room.hostUserId -> 0
                        currentUserId -> 1
                        else -> 2
                    }
                }.thenBy { it.joinedAt.takeIf { joinedAt -> joinedAt > 0L } ?: Long.MAX_VALUE }
                    .thenBy { it.displayName() },
            )
        val peopleCount = room.displayPeople()
        val firstMember = if (peopleCount == 1 && currentUserId.isNotBlank()) {
            room.members.firstOrNull { it.userId == currentUserId } ?: displayMembers.firstOrNull()
        } else {
            displayMembers.firstOrNull()
        }
        bindListenTogetherAvatar(binding.listenTogetherAvatarFirst, firstMember)

        val secondMember = displayMembers.getOrNull(1).takeIf { peopleCount >= 2 }
        binding.listenTogetherAvatarSecondContainer.visibility = if (secondMember != null) {
            View.VISIBLE
        } else {
            View.GONE
        }
        secondMember?.let { bindListenTogetherAvatar(binding.listenTogetherAvatarSecond, it) }
        binding.listenTogetherAvatarMoreBadge.visibility = if (peopleCount > 2 && displayMembers.size > 2) {
            View.VISIBLE
        } else {
            View.GONE
        }
    }

    private fun bindListenTogetherAvatar(
        imageView: ShapeableImageView,
        member: ListenTogetherMember?,
    ) {
        val avatarUrl = member?.avatarUrl.orEmpty()
        if (avatarUrl.isBlank()) {
            imageView.setImageResource(R.drawable.ic_pm_icon)
            return
        }
        imageView.load(avatarUrl) {
            crossfade(true)
            placeholder(R.drawable.ic_pm_icon)
            error(R.drawable.ic_pm_icon)
            transformations(CircleCropTransformation())
        }
    }

    private fun showListenTogetherSheet() {
        val dialog = BottomSheetDialog(
            this,
            R.style.ThemeOverlay_Pm_BottomSheetDialog,
        )
        val sheetBinding = LayoutListenTogetherBottomSheetBinding.inflate(layoutInflater)
        listenTogetherDialog = dialog
        listenTogetherSheetBinding = sheetBinding

        val session = AccountSessionStore.read(this)
        val username = session.user.username.ifBlank { getString(R.string.listen_together_default_me) }
        sheetBinding.listenTogetherRoomNameLayout.placeholderText = getString(
            R.string.listen_together_default_room_name,
            username,
        )
        sheetBinding.listenTogetherRoomIdInput.setText(generateRandomRoomId())
        sheetBinding.listenTogetherRoomIdInput.setSelection(
            sheetBinding.listenTogetherRoomIdInput.text?.length ?: 0,
        )

        val minPeople = 2
        val maxPeopleLimit = 8
        var currentMaxPeople = minPeople
        fun refreshMaxPeople() {
            sheetBinding.listenTogetherMaxPeopleValue.text =
                getString(R.string.listen_together_max_people_value, currentMaxPeople)
            sheetBinding.listenTogetherMaxPeopleMinus.isEnabled = currentMaxPeople > minPeople
            sheetBinding.listenTogetherMaxPeopleMinus.alpha =
                if (sheetBinding.listenTogetherMaxPeopleMinus.isEnabled) 1f else 0.4f
            sheetBinding.listenTogetherMaxPeoplePlus.isEnabled = currentMaxPeople < maxPeopleLimit
            sheetBinding.listenTogetherMaxPeoplePlus.alpha =
                if (sheetBinding.listenTogetherMaxPeoplePlus.isEnabled) 1f else 0.4f
        }
        refreshMaxPeople()
        sheetBinding.listenTogetherMaxPeopleMinus.setOnClickListener {
            if (currentMaxPeople > minPeople) {
                currentMaxPeople--
                refreshMaxPeople()
            }
        }
        sheetBinding.listenTogetherMaxPeoplePlus.setOnClickListener {
            if (currentMaxPeople < maxPeopleLimit) {
                currentMaxPeople++
                refreshMaxPeople()
            }
        }

        sheetBinding.listenTogetherMemberOperationSwitchCreate.isChecked = true
        sheetBinding.listenTogetherMemberOperationStatus.text =
            getString(R.string.listen_together_member_op_on)
        sheetBinding.listenTogetherMemberOperationSwitchCreate.setOnCheckedChangeListener { _, checked ->
            sheetBinding.listenTogetherMemberOperationStatus.text = getString(
                if (checked) R.string.listen_together_member_op_on
                else R.string.listen_together_member_op_off,
            )
        }

        sheetBinding.listenTogetherCloseButton.setOnClickListener { dialog.dismiss() }
        sheetBinding.listenTogetherCreateButton.setOnClickListener {
            val nameInput = sheetBinding.listenTogetherRoomNameInput.text?.toString()?.trim().orEmpty()
            val roomName = nameInput.ifBlank {
                sheetBinding.listenTogetherRoomNameLayout.placeholderText?.toString().orEmpty()
            }
            val roomId = sheetBinding.listenTogetherRoomIdInput.text?.toString()?.trim()
                ?.takeIf { it.isNotBlank() }
            val memberOperation = sheetBinding.listenTogetherMemberOperationSwitchCreate.isChecked
            val people = currentMaxPeople
            lifecycleScope.launch {
                listenTogetherManager.createRoom(
                    currentSong = musicController.currentSong.value,
                    roomName = roomName,
                    roomId = roomId,
                    maxPeople = people,
                    memberOperation = memberOperation,
                )
            }
        }
        sheetBinding.listenTogetherJoinButton.setOnClickListener {
            val roomId = sheetBinding.listenTogetherRoomInput.text?.toString().orEmpty()
            lifecycleScope.launch { listenTogetherManager.joinRoom(roomId) }
        }
        sheetBinding.listenTogetherScanJoinButton.setOnClickListener {
            dialog.dismiss()
            openListenTogetherScanner()
        }
        sheetBinding.listenTogetherCopyButton.setOnClickListener {
            val roomId = listenTogetherManager.state.value.room?.roomId ?: return@setOnClickListener
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText(getString(R.string.listen_together_clipboard_room_label), roomId),
            )
            if (android.os.Build.VERSION.SDK_INT < 33) PmMessage.success(this, R.string.listen_together_room_id_copied)
        }
        sheetBinding.listenTogetherShareButton.setOnClickListener {
            val text = listenTogetherManager.shareText() ?: return@setOnClickListener
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }, getString(R.string.listen_together_share_room)))
        }
        sheetBinding.listenTogetherQrButton.setOnClickListener {
            val room = listenTogetherManager.state.value.room ?: return@setOnClickListener
            ListenTogetherQrDialog.show(
                context = this,
                roomName = room.roomName,
                roomId = room.roomId,
            )
        }
        sheetBinding.listenTogetherLeaveButton.setOnClickListener {
            PmMinimalDialog.show(
                context = this,
                title = getString(R.string.listen_together_leave_confirm_title),
                message = getString(R.string.listen_together_leave_confirm_message),
                confirmText = getString(R.string.dialog_ok),
            ) {
                listenTogetherManager.leaveRoom()
                dialog.dismiss()
            }
        }

        renderListenTogetherSheet(sheetBinding, listenTogetherManager.state.value)
        dialog.setContentView(sheetBinding.root)
        dialog.setOnShowListener { applyListenTogetherSheetBehavior(dialog) }
        dialog.setOnDismissListener {
            if (listenTogetherDialog === dialog) {
                listenTogetherDialog = null
                listenTogetherSheetBinding = null
            }
        }
        dialog.show()
        PmMessage.register(dialog)
    }

    private fun renderListenTogetherSheet(
        sheetBinding: LayoutListenTogetherBottomSheetBinding,
        state: ListenTogetherState,
    ) {
        val room = state.room
        val currentSong = musicController.currentSong.value
        sheetBinding.listenTogetherCreateButton.isEnabled = !state.joining
        sheetBinding.listenTogetherCreateButton.alpha = if (state.joining) 0.6f else 1f
        sheetBinding.listenTogetherJoinButton.isEnabled = !state.joining
        sheetBinding.listenTogetherJoinButton.alpha = if (state.joining) 0.6f else 1f

        if (currentSong != null) {
            sheetBinding.listenTogetherCurrentSongName.text = currentSong.name
            sheetBinding.listenTogetherCurrentSongArtist.text = currentSong.artist
            val cover = SongCoverUrl.getSongCover(currentSong, SongCoverUrl.SIZE_SMALL)
            if (cover.isNotBlank()) {
                sheetBinding.listenTogetherCurrentSongCover.load(cover)
            } else {
                sheetBinding.listenTogetherCurrentSongCover.setImageDrawable(null)
            }
        } else {
            sheetBinding.listenTogetherCurrentSongName.setText(R.string.listen_together_no_current_song)
            sheetBinding.listenTogetherCurrentSongArtist.text = ""
            sheetBinding.listenTogetherCurrentSongCover.setImageDrawable(null)
        }

        if (room == null) {
            sheetBinding.listenTogetherTitleView.text = getString(R.string.listen_together_title)
            sheetBinding.listenTogetherIdleGroup.visibility = View.VISIBLE
            sheetBinding.listenTogetherRoomGroup.visibility = View.GONE
            return
        }

        sheetBinding.listenTogetherTitleView.text = room.roomName.trim().ifBlank {
            getString(R.string.listen_together_active_title)
        }
        sheetBinding.listenTogetherIdleGroup.visibility = View.GONE
        sheetBinding.listenTogetherRoomGroup.visibility = View.VISIBLE
        sheetBinding.listenTogetherMembersLabel.text = getString(
            R.string.listen_together_section_members_count,
            room.displayPeople(),
        )
        sheetBinding.listenTogetherInviteLabel.text = getString(
            R.string.listen_together_section_invite_room,
            room.roomId,
        )
        val roomSong = room.song
        if (roomSong != null) {
            sheetBinding.listenTogetherRoomSongView.text = roomSong.name
            sheetBinding.listenTogetherRoomSongArtist.text = roomSong.singer
            sheetBinding.listenTogetherRoomSongArtist.visibility = View.VISIBLE
            val cover = SongCoverUrl.getRemoteCover(roomSong.source, roomSong.cover, SongCoverUrl.SIZE_SMALL)
            if (cover.isNotBlank()) {
                sheetBinding.listenTogetherRoomSongCover.load(cover) {
                    crossfade(true)
                }
            } else {
                sheetBinding.listenTogetherRoomSongCover.setImageDrawable(null)
            }
        } else {
            sheetBinding.listenTogetherRoomSongView.text =
                getString(R.string.listen_together_room_empty_song)
            sheetBinding.listenTogetherRoomSongArtist.text = ""
            sheetBinding.listenTogetherRoomSongArtist.visibility = View.GONE
            sheetBinding.listenTogetherRoomSongCover.setImageDrawable(null)
        }
        val durationMs = roomSong?.duration?.takeIf { it > 0L } ?: musicController.duration.value
        val positionMs = if (state.isHost) {
            musicController.currentPosition.value
        } else {
            room.targetPosition()
        }
        sheetBinding.listenTogetherRoomPositionView.text = getString(
            R.string.listen_together_position_value,
            formatListenTogetherTime(positionMs),
            formatListenTogetherTime(durationMs),
        )
        val latencyMs = state.latencyMs
        if (state.socketConnected && latencyMs != null && latencyMs >= 0) {
            sheetBinding.listenTogetherLatencyBadge.visibility = View.VISIBLE
            sheetBinding.listenTogetherLatencyView.text = getString(
                R.string.listen_together_latency_value,
                latencyMs,
            )
        } else {
            sheetBinding.listenTogetherLatencyBadge.visibility = View.GONE
        }

        populateListenTogetherMemberChips(sheetBinding.listenTogetherMembersView, room, state)

        sheetBinding.listenTogetherShareButton.isEnabled = true
        sheetBinding.listenTogetherQrButton.isEnabled = true
        sheetBinding.listenTogetherQrButton.alpha = 1f
        sheetBinding.listenTogetherMemberOperationSwitch.apply {
            setOnCheckedChangeListener(null)
            isChecked = room.memberOperation
            isEnabled = state.isHost && state.socketConnected
            alpha = if (state.isHost) 1f else 0.48f
            setOnCheckedChangeListener { _, checked ->
                val latest = listenTogetherManager.state.value.room?.memberOperation
                if (latest != checked) listenTogetherManager.updateMemberOperation(checked)
            }
        }
    }

    private fun populateListenTogetherMemberChips(
        container: LinearLayout,
        room: cn.partialy.pm.listen.ListenTogetherRoom,
        state: ListenTogetherState,
    ) {
        container.removeAllViews()
        val members = room.members
        if (members.isEmpty()) return
        val density = resources.displayMetrics.density
        fun dp(value: Float): Int = (value * density + 0.5f).toInt()
        val sorted = members.sortedWith(
            compareBy<ListenTogetherMember> {
                if (it.userId == room.hostUserId) 0 else 1
            }.thenBy {
                if (it.userId == state.currentUserId) 0 else 1
            }.thenBy { it.displayName() },
        )
        sorted.forEachIndexed { index, member ->
            val isHost = member.userId == room.hostUserId
            val isMe = member.userId == state.currentUserId
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                background = ContextCompat.getDrawable(
                    this@PlayerActivity,
                    if (isHost) R.drawable.bg_listen_together_member_chip_host
                    else R.drawable.bg_listen_together_member_chip,
                )
                setPadding(dp(10f), dp(5f), dp(12f), dp(5f))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                if (index > 0) lp.marginStart = dp(8f)
                layoutParams = lp
            }
            val avatar = ImageView(this).apply {
                val size = dp(20f)
                layoutParams = LinearLayout.LayoutParams(size, size)
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = member.displayName()
                val url = member.avatarUrl
                if (url.isNotBlank()) {
                    load(url) {
                        transformations(coil.transform.CircleCropTransformation())
                        placeholder(R.drawable.ic_pm_icon)
                        error(R.drawable.ic_pm_icon)
                    }
                } else {
                    load(R.drawable.ic_pm_icon) {
                        transformations(coil.transform.CircleCropTransformation())
                    }
                }
            }
            chip.addView(avatar)
            val nameLabel = if (isMe) getString(R.string.listen_together_role_me)
            else member.displayName()
            val nameView = TextView(this).apply {
                text = if (isHost && !isMe) "$nameLabel ${getString(R.string.listen_together_role_host)}" else nameLabel
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(
                    ContextCompat.getColor(
                        this@PlayerActivity,
                        if (isHost) R.color.listen_together_member_chip_host_text
                        else R.color.listen_together_member_chip_text,
                    ),
                )
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                lp.marginStart = dp(6f)
                layoutParams = lp
            }
            chip.addView(nameView)
            if (state.isHost && !isMe) {
                chip.isClickable = true
                chip.isFocusable = true
                chip.contentDescription = getString(
                    R.string.listen_together_manage_member,
                    member.displayName(),
                )
                chip.setOnClickListener {
                    ListenTogetherMemberActionMenu.show(
                        activity = this,
                        member = member,
                        onTransferHost = { listenTogetherManager.transferHost(member.userId) },
                        onKickMember = { listenTogetherManager.kickMember(member.userId) },
                    )
                }
            }
            container.addView(chip)
        }
    }

    private fun formatListenTogetherTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalSec = safe / 1000L
        val mm = totalSec / 60L
        val ss = totalSec % 60L
        return String.format(java.util.Locale.US, "%02d:%02d", mm, ss)
    }

    private fun applyListenTogetherSheetBehavior(dialog: BottomSheetDialog) {
        val bottomSheet = dialog.findViewById<View>(
            com.google.android.material.R.id.design_bottom_sheet,
        ) ?: return
        val capHeight = (resources.displayMetrics.heightPixels * 0.8f).toInt()
        bottomSheet.layoutParams = bottomSheet.layoutParams.apply {
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        BottomSheetBehavior.from(bottomSheet as ViewGroup).apply {
            skipCollapsed = true
            isFitToContents = true
            isDraggable = true
            maxHeight = capHeight
            state = BottomSheetBehavior.STATE_EXPANDED
        }
        bottomSheet.requestLayout()
    }

    private fun generateRandomRoomId(): String = (100000..999999).random().toString()

    private fun syncLoveButton(song: SongInfo) {
        val liked = loveManager.isSongInLoveList(song)
        binding.loveButton.setImageResource(if (liked) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24)
        binding.loveButton.setColorFilter(
            ContextCompat.getColor(this, if (liked) R.color.red else android.R.color.white)
        )
    }

    private fun setupLyricsList() {
        lyricsAdapter = LyricsAdapter()
        lyricsAdapter.applyStyleFromPrefs(this)
        pages.lyrics.lyricCenterSeekOverlay.setOnClickListener {
            val idx = lyricCenterSeekIndex
            val rows = lyricRows
            if (idx < 0 || idx >= rows.size) return@setOnClickListener
            pages.lyrics.lyricsRecyclerView.removeCallbacks(lyricSeekButtonHideRunnable)
            pages.lyrics.lyricCenterSeekOverlay.visibility = View.GONE
            lastUserLyricScrollAtMs = SystemClock.elapsedRealtime()
            lifecycleScope.launch {
                pages.lyrics.karaokeLyricsView.resumeAutoScroll()
                listenTogetherManager.requestSeek(rows[idx].startTime)
            }
        }
        pages.lyrics.karaokeLyricsView.onBrowseLineChanged = { idx ->
            lyricCenterSeekIndex = idx
            updateKaraokeCenterSeekUi()
        }
        pages.lyrics.karaokeLyricsView.onBrowseEnded = {
            if (pages.lyrics.karaokeLyricsView.visibility == View.VISIBLE) {
                pages.lyrics.lyricCenterSeekOverlay.visibility = View.GONE
                lyricCenterSeekIndex = -1
            }
        }
        pages.lyrics.secondaryLyricToggle.onSelectMode = { mode ->
            LyricDisplayPrefs.setSecondaryLyricMode(this, mode)
            applyLyricDisplayMode()
            updateCompactLyrics(currentPlaybackPositionMs())
        }
        pages.lyrics.lyricsRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@PlayerActivity)
            adapter = lyricsAdapter
            itemAnimator = null
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    super.onScrollStateChanged(recyclerView, newState)
                    lyricScrollState = newState
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                        lastUserLyricScrollAtMs = SystemClock.elapsedRealtime()
                        lyricsProgrammaticScrollInProgress = false
                    }
                    if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                        lyricsProgrammaticScrollInProgress = false
                    }
                    updateLyricCenterSeekUi()
                }

                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    super.onScrolled(recyclerView, dx, dy)
                    if (lyricsProgrammaticScrollInProgress) return
                    updateLyricCenterSeekUi()
                }
            })
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                applyLyricsRecyclerVerticalPadding()
            }
        }
    }

    /** 与 [smoothScrollLyricsToCenter] 使用同一竖直中线，取距中线最近的一行。 */
    private fun findLyricIndexAtCenter(): Int {
        val rv = pages.lyrics.lyricsRecyclerView
        val lm = rv.layoutManager as? LinearLayoutManager ?: return -1
        if (rv.height <= 0) return -1
        val parentCenter =
            rv.paddingTop + (rv.height - rv.paddingTop - rv.paddingBottom) / 2
        var bestPos = -1
        var bestDist = Int.MAX_VALUE
        val first = lm.findFirstVisibleItemPosition()
        val last = lm.findLastVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION || last == RecyclerView.NO_POSITION) return -1
        for (i in first..last) {
            val child = lm.findViewByPosition(i) ?: continue
            val childCenter = (child.top + child.bottom) / 2
            val dist = abs(childCenter - parentCenter)
            if (dist < bestDist) {
                bestDist = dist
                bestPos = i
            }
        }
        return bestPos
    }

    private fun updateLyricCenterSeekUi() {
        val rv = pages.lyrics.lyricsRecyclerView
        rv.removeCallbacks(lyricSeekButtonHideRunnable)
        val overlay = pages.lyrics.lyricCenterSeekOverlay
        if (lyricStyleId == LyricEffectStyleId.ACCOMPANIST) {
            overlay.visibility = View.GONE
            return
        }
        if (pages.lyrics.karaokeLyricsView.visibility == View.VISIBLE) {
            updateKaraokeCenterSeekUi()
            return
        }
        if (lyricsProgrammaticScrollInProgress) {
            overlay.visibility = View.GONE
            return
        }
        lyricCenterSeekIndex = findLyricIndexAtCenter()
        val rows = lyricRows
        if (rows.isEmpty()) {
            overlay.visibility = View.GONE
            return
        }
        val since = SystemClock.elapsedRealtime() - lastUserLyricScrollAtMs
        val inBrowseWindow = since < 3_000
        // 仅用户拖动/惯性滚动后的浏览窗口内显示；自动跟唱滚动由 lyricsProgrammaticScrollInProgress 屏蔽
        val show =
            lyricScrollState == RecyclerView.SCROLL_STATE_DRAGGING ||
                lyricScrollState == RecyclerView.SCROLL_STATE_SETTLING ||
                (lyricScrollState == RecyclerView.SCROLL_STATE_IDLE && inBrowseWindow)
        val visible = show && lyricCenterSeekIndex >= 0
        overlay.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible && lyricCenterSeekIndex < rows.size) {
            pages.lyrics.lyricCenterSeekTimeText.text =
                formatTime(rows[lyricCenterSeekIndex].startTime.toInt())
        }
        if (show && lyricScrollState == RecyclerView.SCROLL_STATE_IDLE && inBrowseWindow) {
            val delay = (3_000 - since).coerceAtLeast(0L)
            rv.postDelayed(lyricSeekButtonHideRunnable, delay)
        }
    }

    private fun updateKaraokeCenterSeekUi() {
        val overlay = pages.lyrics.lyricCenterSeekOverlay
        val rows = lyricRows
        val idx = pages.lyrics.karaokeLyricsView.browsedLineIndex
        lyricCenterSeekIndex = idx
        if (lyricStyleId == LyricEffectStyleId.ACCOMPANIST ||
            pages.lyrics.karaokeLyricsView.visibility != View.VISIBLE || idx !in rows.indices
        ) {
            overlay.visibility = View.GONE
            return
        }
        pages.lyrics.lyricCenterSeekTimeText.text = formatTime(rows[idx].startTime.toInt())
        overlay.visibility = View.VISIBLE
    }

    /** 上下各约为列表可视高度一半，首尾句可滚到与当前高亮相同的竖直中线位置。 */
    private fun applyLyricsRecyclerVerticalPadding() {
        val rv = pages.lyrics.lyricsRecyclerView
        val h = rv.height
        if (h <= 0) return
        val bottomPad = h / 2
        val topPad = bottomPad + listenTogetherLyricTopOffsetPx()
        if (rv.paddingTop == topPad && rv.paddingBottom == bottomPad) return
        rv.updatePadding(top = topPad, bottom = bottomPad)
        if (lyricCurrentIndex >= 0) {
            rv.post {
                smoothScrollLyricsToCenter(lyricCurrentIndex)
                updateLyricCenterSeekUi()
            }
        }
    }

    private fun applyListenTogetherLyricSpacing() {
        pages.lyrics.lyricsRecyclerView.post { applyLyricsRecyclerVerticalPadding() }
        applyKaraokeListenTogetherPadding()
        pages.lyrics.accompanistLyrics.updatePadding(top = dp(12) + listenTogetherLyricTopOffsetPx())
    }

    private fun applyKaraokeListenTogetherPadding() {
        val view = pages.lyrics.karaokeLyricsView
        if (karaokeBasePaddingTop < 0) {
            karaokeBasePaddingTop = view.paddingTop
            karaokeBasePaddingBottom = view.paddingBottom
        }
        view.updatePadding(
            top = karaokeBasePaddingTop + listenTogetherLyricTopOffsetPx(),
            bottom = karaokeBasePaddingBottom,
        )
    }

    private fun listenTogetherLyricTopOffsetPx(): Int {
        if (listenTogetherManager.state.value.room == null) return 0
        val measuredChipHeight = binding.listenTogetherChip.height
        return measuredChipHeight.takeIf { it > 0 } ?: dp(48)
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun openListenTogetherScanner() {
        val options = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt(getString(R.string.drawer_scan_prompt))
            setBeepEnabled(false)
            setOrientationLocked(true)
            setCaptureActivity(PortraitCaptureActivity::class.java)
        }
        listenTogetherScanLauncher.launch(options)
        AppActivityTransitions.applyForward(this)
    }

    private fun handleListenTogetherScanContent(raw: String) {
        when (val action = ListenTogetherScanLink.parse(raw)) {
            is ListenTogetherScanLink.Action.JoinRoom -> queueListenTogetherJoin(action.roomId)
            null -> {
                val share = ShareLink.parse(raw)
                if (share != null) {
                    ShareDetailActivity.start(this, share.uuid)
                } else {
                    PmMessage.warning(this, R.string.listen_together_scan_invalid)
                }
            }
        }
    }

    private fun consumePendingListenTogetherJoin(intent: Intent?) {
        val roomId = intent?.getStringExtra(EXTRA_LISTEN_TOGETHER_ROOM_ID)?.trim().orEmpty()
        if (roomId.isEmpty()) return
        intent?.removeExtra(EXTRA_LISTEN_TOGETHER_ROOM_ID)
        queueListenTogetherJoin(roomId)
    }

    private fun queueListenTogetherJoin(roomId: String) {
        pendingListenTogetherRoomId = roomId
        waitingForListenTogetherLogin = false
        attemptPendingListenTogetherJoin()
    }

    private fun attemptPendingListenTogetherJoin() {
        val targetRoomId = pendingListenTogetherRoomId ?: return
        if (!AccountSessionStore.read(this).loggedIn) {
            waitingForListenTogetherLogin = true
            LoginActivity.start(this)
            return
        }

        val currentRoomId = listenTogetherManager.state.value.room?.roomId
        if (currentRoomId == targetRoomId) {
            pendingListenTogetherRoomId = null
            showListenTogetherSheet()
            return
        }
        if (currentRoomId != null) {
            showSwitchListenTogetherRoomDialog(targetRoomId)
            return
        }

        pendingListenTogetherRoomId = null
        lifecycleScope.launch { listenTogetherManager.joinRoom(targetRoomId) }
    }

    private fun showSwitchListenTogetherRoomDialog(targetRoomId: String) {
        if (switchListenTogetherDialog?.isShowing == true) return
        switchListenTogetherDialog = PmMinimalDialog.show(
            context = this,
            title = getString(R.string.listen_together_switch_room_title),
            message = getString(R.string.listen_together_switch_room_confirm, targetRoomId),
            cancelText = getString(R.string.listen_together_cancel),
            confirmText = getString(R.string.listen_together_confirm),
            onCancel = { pendingListenTogetherRoomId = null },
            onConfirm = {
                pendingListenTogetherRoomId = null
                lifecycleScope.launch { listenTogetherManager.switchRoom(targetRoomId) }
            },
        ).also { dialog ->
            dialog.setOnDismissListener {
                if (switchListenTogetherDialog === dialog) switchListenTogetherDialog = null
            }
        }
    }

    private fun submitLyrics(content: LyricContent) {
        val current = musicController.currentSong.value
        pages.lyrics.findLyricButton.visibility = if (!lyricLoading && !content.hasLyrics && current?.type == SongType.LOCAL && current.availableForPlayback) View.VISIBLE else View.GONE
        if (lyricRows.isNotEmpty() && lyricContent == content) return
        pages.lyrics.karaokeLyricsView.resetContent()
        lyricContent = content
        lyricRows = content.displayLines
        lyricCurrentIndex = if (lyricRows.isEmpty()) -1 else 0
        applyLyricDisplayMode()
        updateCompactLyrics(currentPlaybackPositionMs())
        lyricsAdapter.submitList(lyricRows) {
            lyricsAdapter.setCurrentIndex(lyricCurrentIndex)
            if (lyricCurrentIndex >= 0) {
                pages.lyrics.lyricsRecyclerView.post { smoothScrollLyricsToCenter(lyricCurrentIndex) }
            }
            pages.lyrics.lyricsRecyclerView.post { updateLyricCenterSeekUi() }
        }
    }

    private fun updateLyricTime(currentTime: Long) {
        updateCompactLyrics(currentTime)
        if (pages.lyrics.accompanistLyrics.visibility == View.VISIBLE) {
            if (!musicController.isPlaying.value) pages.accompanistLyrics.updatePosition(currentTime)
            return
        }
        val rows = lyricRows
        if (rows.isEmpty()) return
        val current = LyricParser.findCurrentLine(rows, currentTime) ?: return
        updateKaraokeLyricsView(currentTime, current.index)
        val idx = current.index
        if (idx == lyricCurrentIndex) return
        lyricCurrentIndex = idx
        lyricsAdapter.setCurrentIndex(idx)
        val sinceUser = SystemClock.elapsedRealtime() - lastUserLyricScrollAtMs
        if (sinceUser >= 3_000 && pages.lyrics.karaokeLyricsView.visibility != View.VISIBLE) {
            smoothScrollLyricsToCenter(idx)
        }
    }

    private fun smoothScrollLyricsToCenter(position: Int) {
        val lm = pages.lyrics.lyricsRecyclerView.layoutManager as? LinearLayoutManager ?: return
        if (pages.lyrics.lyricsRecyclerView.height <= 0) return
        val scroller = object : LinearSmoothScroller(this) {
            override fun getVerticalSnapPreference(): Int = SNAP_TO_ANY

            /** 默认约 25ms/inch，短距离跟唱常在百毫秒内结束，观感像「闪一下」。略放慢并加最短滚动时长。 */
            override fun calculateSpeedPerPixel(displayMetrics: DisplayMetrics): Float =
                40f / displayMetrics.densityDpi

            override fun calculateTimeForScrolling(dx: Int): Int =
                super.calculateTimeForScrolling(dx).coerceAtLeast(240)

            override fun calculateDyToMakeVisible(view: View, snapPreference: Int): Int {
                val parentCenter =
                    (pages.lyrics.lyricsRecyclerView.paddingTop +
                        (pages.lyrics.lyricsRecyclerView.height - pages.lyrics.lyricsRecyclerView.paddingTop - pages.lyrics.lyricsRecyclerView.paddingBottom) / 2)
                val childCenter = (view.top + view.bottom) / 2
                // dy>0 表示内容上移（向下滚动），dy<0 表示内容下移（向上滚动）
                return parentCenter - childCenter
            }
        }
        scroller.targetPosition = position
        lyricsProgrammaticScrollInProgress = true
        lm.startSmoothScroll(scroller)
    }

    private fun applyLyricDisplayMode() {
        val effectConfig = LyricEffectConfigRepository.read(this)
        lyricStyleId = effectConfig.styleId
        val secondaryMode = LyricDisplayPrefs.getSecondaryLyricMode(this)
        val effectiveSecondaryMode = lyricContent.resolveEffectiveSecondaryMode(secondaryMode)
        pages.lyrics.secondaryLyricToggle.bind(
            hasTranslation = lyricContent.hasTranslation,
            hasRomanization = lyricContent.hasRomanization,
            effectiveMode = effectiveSecondaryMode,
        )
        lyricsAdapter.setSecondaryMode(secondaryMode)

        val position = currentPlaybackPositionMs()
        // TXT 只有展示用的时间轴，与加载和无歌词提示一并沿用原生显示。
        val timedLyrics = lyricContent.lines.takeIf {
            lyricStyleId == LyricEffectStyleId.ACCOMPANIST &&
                lyricContent.hasLyrics && lyricContent.format != LyricFormat.NONE
        }
        pages.accompanistLyrics.updatePosition(position)
        val usingAccompanist = pages.accompanistLyrics.bind(
            timedLyrics,
            useWordTiming = timedLyrics != null && LyricDisplayPrefs.isUseWordLyricEnabled(this),
            config = effectConfig.accompanist,
            secondaryMode = secondaryMode,
        )
        pages.lyrics.karaokeLyricsView.visibility = if (usingAccompanist) View.GONE else View.VISIBLE
        pages.lyrics.lyricsRecyclerView.visibility = View.GONE
        applyListenTogetherLyricSpacing()
        pages.lyrics.lyricCenterSeekOverlay.visibility = View.GONE
        if (!usingAccompanist) updateKaraokeLyricsView(position)
    }

    private fun updateCompactLyrics(positionMs: Long) {
        pages.cover.compactLyrics.bind(
            lines = lyricRows,
            currentIndex = cn.partialy.pm.ui.player.CompactLyricRules.currentIndex(lyricRows, positionMs),
            positionMs = positionMs,
            isPlaying = musicController.isPlaying.value,
            style = LyricDisplayPrefs.readStyle(this),
            useWordTiming = LyricDisplayPrefs.isUseWordLyricEnabled(this),
            secondaryMode = LyricDisplayPrefs.getSecondaryLyricMode(this),
        )
    }

    private fun updateKaraokeLyricsView(positionMs: Long, index: Int? = null) {
        if (pages.lyrics.karaokeLyricsView.visibility != View.VISIBLE) return
        val current = if (index != null) {
            LyricParser.findCurrentLine(lyricRows, positionMs)?.takeIf { it.index == index }
        } else {
            LyricParser.findCurrentLine(lyricRows, positionMs)
        } ?: return
        if (current.index != lyricCurrentIndex) {
            lyricCurrentIndex = current.index
            lyricsAdapter.setCurrentIndex(current.index)
        }
        val selectedEffect = LyricEffectConfigRepository.read(this)
        val effectConfig = if (selectedEffect.styleId == LyricEffectStyleId.ACCOMPANIST) {
            selectedEffect.withStyle(LyricEffectStyleId.DEFAULT)
        } else {
            selectedEffect
        }
        val useWordTiming = LyricDisplayPrefs.isUseWordLyricEnabled(this) && lyricContent.hasWordTiming
        pages.lyrics.karaokeLyricsView.bind(
            lines = lyricRows,
            currentIndex = current.index,
            positionMs = positionMs,
            style = LyricDisplayPrefs.readStyle(this),
            isPlaying = musicController.isPlaying.value,
            effectConfig = effectConfig,
            useWordTiming = useWordTiming,
            secondaryMode = LyricDisplayPrefs.getSecondaryLyricMode(this),
            interludeFormat = lyricContent.format,
        )
    }

    private fun currentPlaybackPositionMs(): Long =
        musicController.currentSmoothPositionMs()

    override fun onSaveInstanceState(outState: Bundle) {
        if (::pages.isInitialized) outState.putInt("player_page", pages.currentPage)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        playerActionsDialog?.dismiss()
        playerActionsDialog = null
        lyricMatchSheet?.dismiss()
        lyricMatchSheet = null
        coverTransitionController?.cancel()
        coverTransitionController = null
        lyricLoadJob?.cancel()
        lyricLoadJob = null
        if (::playbackButtonStateRenderer.isInitialized) playbackButtonStateRenderer.release()
        if (::playerBackgroundController.isInitialized) playerBackgroundController.release()
        if (::pages.isInitialized) pages.release()
        super.onDestroy()
    }

    private suspend fun applyLocalMediaFallbacks(song: SongInfo) {
        if (song.coverUrl.isNotBlank()) {
            withContext(Dispatchers.IO) {
                mediaIndexDb.upsertCover(song, source = "remote_url", value = song.coverUrl)
            }
        }
        if (song.type != SongType.LOCAL) return
        if (song.embeddedCoverArt == null) {
            val bytes = withContext(Dispatchers.IO) {
                if (song.id.startsWith("content://")) {
                    AudioEmbeddedArtReader.readEmbeddedCoverBytes(this@PlayerActivity, Uri.parse(song.id))
                } else {
                    AudioEmbeddedArtReader.readEmbeddedCoverBytes(this@PlayerActivity, File(song.id))
                }
            }
            if (bytes != null && bytes.isNotEmpty()) {
                song.embeddedCoverArt = bytes
                withContext(Dispatchers.IO) {
                    mediaIndexDb.upsertCover(song, source = "embedded", value = song.id)
                }
            }
        } else {
            withContext(Dispatchers.IO) {
                mediaIndexDb.upsertCover(song, source = "embedded", value = song.id)
            }
        }
    }

    private fun formatTime(milliseconds: Int): String {
        val seconds = milliseconds / 1000
        val minutes = seconds / 60
        val remainingSeconds = seconds % 60
        return String.format("%02d:%02d", minutes, remainingSeconds)
    }

    private fun observePlaylist() {
        lifecycleScope.launch {
            musicController.playList.collect {
                updateEffectivePlaylist()
            }
        }
    }

    private fun updateEffectivePlaylist() {
        val state = listenTogetherManager.state.value
        val songs = if (state.enabled) {
            state.queue.items.mapNotNull { it.song.toSongInfo() }
        } else {
            musicController.playList.value
        }
        updatePlaylist(songs)
    }

    private fun updatePlaylist(songs: List<SongInfo>) {
        allPlaylistSongs = songs
        val adapter = binding.playlistBottomSheet.playlistRecyclerView.adapter as? PlaylistAdapter ?: return
        val keyword = binding.playlistBottomSheet.searchInput.text?.toString().orEmpty().trim()
        val displaySongs = if (keyword.isNotEmpty()) {
            songs.filter { it.name.contains(keyword, ignoreCase = true) || it.artist.contains(keyword, ignoreCase = true) }
        } else {
            songs
        }
        adapter.updateSongs(displaySongs)
        findViewById<TextView>(R.id.playingQueueTitle)?.text = if (listenTogetherManager.state.value.enabled) {
            getString(R.string.listen_together_queue_title, songs.size)
        } else {
            getString(R.string.player_queue_title, songs.size)
        }
        binding.playlistBottomSheet.clearPlayList.isEnabled = !listenTogetherManager.state.value.enabled
        binding.playlistBottomSheet.clearPlayList.alpha = if (listenTogetherManager.state.value.enabled) 0.36f else 1f
        if (songs.isEmpty()) {
            binding.playlistBottomSheet.playlistEmptyText.visibility = View.VISIBLE
            binding.playlistBottomSheet.playlistRecyclerView.visibility = View.GONE
        } else {
            binding.playlistBottomSheet.playlistEmptyText.visibility = View.GONE
            binding.playlistBottomSheet.playlistRecyclerView.visibility = View.VISIBLE
        }
    }

    private fun findListenTogetherQueueItemId(song: SongInfo): String? =
        listenTogetherManager.state.value.queue.items.firstOrNull { item ->
            val queueSong = item.song.toSongInfo()
            queueSong != null && queueSong.type == song.type && queueSong.id == song.id
        }?.queueItemId

    private fun scrollPlaylistToNowPlaying() {
        val rv = binding.playlistBottomSheet.playlistRecyclerView
        val state = listenTogetherManager.state.value
        val songs = if (state.enabled) {
            state.queue.items.mapNotNull { it.song.toSongInfo() }
        } else {
            musicController.playList.value
        }
        if (songs.isEmpty()) return
        val currentKey = musicController.currentSong.value?.let(::songIdentityKey) ?: return
        val idx = songs.indexOfFirst { songIdentityKey(it) == currentKey }
        if (idx < 0) return

        rv.post {
            (rv.layoutManager as? LinearLayoutManager)
                ?.scrollToPositionWithOffset(idx, rv.height / 3)
                ?: rv.scrollToPosition(idx)
        }
    }

    @SuppressLint("SetTextI18n")
    private fun setupBottomSheet() {
        val bottomSheet = binding.standardBottomSheet
        val screenHeight = resources.displayMetrics.heightPixels
        val sheetHeight = (screenHeight * 0.7f).toInt()
        (bottomSheet.layoutParams as CoordinatorLayout.LayoutParams).height = sheetHeight

        bottomSheetBehavior = BottomSheetBehavior.from(bottomSheet)
        bottomSheetBehavior.maxHeight = sheetHeight
        bottomSheetBehavior.apply {
            isFitToContents = true
            isHideable = true
            state = BottomSheetBehavior.STATE_HIDDEN
            peekHeight = (screenHeight * 0.4).toInt()
        }

        val title = findViewById<TextView>(R.id.playingQueueTitle)
        title?.apply {
            text = getString(R.string.player_queue_title, musicController.playList.value.size)
        }

        binding.playlistBottomSheet.clearPlayList.setOnClickListener {
            if (listenTogetherManager.state.value.enabled) {
                PmMessage.warning(this, R.string.listen_together_clear_queue_unsupported)
            } else {
                musicController.clearPlayList()
                bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
            }
        }

        binding.dimOverlay.setOnClickListener {
            bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
        }

        binding.playlistBottomSheet.root.setOnClickListener { }

        setupPlaylistSearch()

        bottomSheetBehavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                when (newState) {
                    BottomSheetBehavior.STATE_HIDDEN -> {
                        binding.dimOverlay.animate()
                            .alpha(0f)
                            .setDuration(200)
                            .withEndAction { binding.dimOverlay.visibility = View.GONE }
                    }
                    else -> {
                        if (binding.dimOverlay.visibility == View.GONE) {
                            binding.dimOverlay.alpha = 0f
                            binding.dimOverlay.visibility = View.VISIBLE
                            binding.dimOverlay.animate().alpha(1f).setDuration(200)
                        }
                    }
                }
            }

            override fun onSlide(bottomSheet: View, slideOffset: Float) {
                if (slideOffset >= 0) {
                    binding.dimOverlay.visibility = View.VISIBLE
                    binding.dimOverlay.alpha = slideOffset
                } else {
                    binding.dimOverlay.visibility = View.GONE
                }
            }
        })
    }

    private fun setupPlaylistSearch() {
        val searchButton = binding.playlistBottomSheet.searchPlaylistButton
        val searchBar = binding.playlistBottomSheet.searchBarLayout
        val searchInput = binding.playlistBottomSheet.searchInput
        val cancelText = binding.playlistBottomSheet.searchCancelText

        searchButton.setOnClickListener {
            if (searchBar.isGone) {
                searchBar.visibility = View.VISIBLE
                searchInput.requestFocus()
                showSoftKeyboard(searchInput)
            } else {
                hidePlaylistSearch()
            }
        }

        cancelText.setOnClickListener {
            hidePlaylistSearch()
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applyPlaylistSearchFilter(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun hidePlaylistSearch() {
        binding.playlistBottomSheet.searchBarLayout.visibility = View.GONE
        binding.playlistBottomSheet.searchInput.text?.clear()
        binding.playlistBottomSheet.searchInput.clearFocus()
        hideSoftKeyboard()
        applyPlaylistSearchFilter("")
    }

    private fun applyPlaylistSearchFilter(keyword: String) {
        val adapter = binding.playlistBottomSheet.playlistRecyclerView.adapter as? PlaylistAdapter ?: return
        val trimmed = keyword.trim()
        val filtered = if (trimmed.isEmpty()) {
            allPlaylistSongs
        } else {
            allPlaylistSongs.filter { song ->
                song.name.contains(trimmed, ignoreCase = true) ||
                song.artist.contains(trimmed, ignoreCase = true)
            }
        }
        adapter.updateSongs(filtered)
    }

    private fun showSoftKeyboard(view: View) {
        (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
            ?.showSoftInput(view, 0)
    }

    private fun hideSoftKeyboard() {
        currentFocus?.let { view ->
            (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                ?.hideSoftInputFromWindow(view.windowToken, 0)
        }
    }

    private fun applyInsets() {
        binding.playerRoot.applySystemBarsInsets { insets ->
            binding.headerBar.updatePadding(top = insets.top)
            binding.controlsLayout.updatePadding(bottom = insets.bottom + (resources.displayMetrics.density * 16).toInt())
            binding.standardBottomSheet.updatePadding(bottom = insets.bottom)
        }
    }

    override fun finish() {
        if (!finishedViaCoverTransition) {
            val handled = coverTransitionController?.playExitIfEligible(
                onBeforeStart = {
                    pauseActiveRendering()
                    playerActionsDialog?.dismiss()
                    playerActionsDialog = null
                    lyricMatchSheet?.dismiss()
                    lyricMatchSheet = null
                },
                onComplete = {
                    finishedViaCoverTransition = true
                    super.finish()
                    overridePendingTransition(0, 0)
                },
            ) == true
            if (handled) return
        }
        pauseActiveRendering()
        super.finish()
        if (finishedViaCoverTransition) {
            overridePendingTransition(0, 0)
        } else {
            AppActivityTransitions.applyPlayerBack(this)
        }
    }

    companion object {
        private const val EXTRA_LISTEN_TOGETHER_ROOM_ID =
            "cn.partialy.pm.extra.LISTEN_TOGETHER_ROOM_ID"

        fun createLaunchIntent(context: Context): Intent =
            Intent(context, PlayerActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }

        fun start(context: Context) {
            val intent = createLaunchIntent(context)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            AppActivityTransitions.applyPlayerForward(context)
        }

        fun startFromMiniCover(
            context: Context,
            coverView: ImageView,
            miniCardView: View? = null,
        ) {
            if (!SettingsPrefs.isPlayerCoverLinkageEnabled(context)) {
                start(context)
                return
            }
            val spec = PlayerCoverTransitionSpec.captureFrom(
                coverView = coverView,
                miniCardView = miniCardView,
            )
            if (spec != null && context is Activity && ValueAnimator.areAnimatorsEnabled()) {
                PlayerCoverTransitionSpec.onMiniHostLiftOff(coverView, miniCardView)
                val intent = createLaunchIntent(context).apply {
                    spec.writeToIntent(this)
                }
                context.startActivity(intent)
                context.overridePendingTransition(0, 0)
            } else {
                start(context)
            }
        }

        fun startForListenTogetherJoin(context: Context, roomId: String) {
            val intent = createLaunchIntent(context).apply {
                putExtra(EXTRA_LISTEN_TOGETHER_ROOM_ID, roomId)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            AppActivityTransitions.applyPlayerForward(context)
        }
    }
}

class PlaylistAdapter(
    private var songs: List<SongInfo>,
    private var currentPlayingKey: String?,
    private val onItemClick: (SongInfo) -> Unit,
    private val onRemoveClick: (SongInfo) -> Unit,
) : RecyclerView.Adapter<PlaylistAdapter.ViewHolder>() {

    fun updateSongs(newSongs: List<SongInfo>) {
        val diff = DiffUtil.calculateDiff(SongDiffCallback(songs, newSongs))
        songs = newSongs
        diff.dispatchUpdatesTo(this)
    }

    fun setCurrentPlayingSong(song: SongInfo?) {
        val key = song?.let(::songIdentityKey)
        if (currentPlayingKey == key) return
        val oldIdx = songs.indexOfFirst { songIdentityKey(it) == currentPlayingKey }
        val newIdx = songs.indexOfFirst { songIdentityKey(it) == key }
        currentPlayingKey = key
        if (oldIdx >= 0) notifyItemChanged(oldIdx)
        if (newIdx >= 0) notifyItemChanged(newIdx)
    }

    private class SongDiffCallback(
        private val old: List<SongInfo>,
        private val new: List<SongInfo>,
    ) : DiffUtil.Callback() {
        override fun getOldListSize() = old.size
        override fun getNewListSize() = new.size
        override fun areItemsTheSame(o: Int, n: Int) =
            old[o].type == new[n].type && old[o].id == new[n].id
        override fun areContentsTheSame(o: Int, n: Int) =
            old[o].name == new[n].name && old[o].artist == new[n].artist
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_playlist_song, parent, false)
        return ViewHolder(view, onRemoveClick)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val song = songs[position]
        val isCurrent = songIdentityKey(song) == currentPlayingKey
        holder.bind(song, isCurrent)
        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) onItemClick(song)
        }
    }

    override fun getItemCount() = songs.size

    class ViewHolder(
        view: View,
        private val onRemoveClick: (SongInfo) -> Unit,
    ) : RecyclerView.ViewHolder(view) {
        private val lineText: TextView = view.findViewById(R.id.songLineText)
        private val tagView: TextView = view.findViewById(R.id.songSourceTagTextView)
        private val removeButton: View = view.findViewById(R.id.removeFromPlayList)

        fun bind(song: SongInfo, isCurrent: Boolean) {
            val ctx = itemView.context
            val separator = " - "
            removeButton.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onRemoveClick(song)
            }
            SongSourceTagBinder.bind(tagView, song.type)

            if (isCurrent) {
                itemView.setBackgroundColor(
                    ContextCompat.getColor(ctx, R.color.playlist_now_playing_row_bg),
                )
                lineText.text = buildString {
                    append(song.name)
                    append(separator)
                    append(song.artist)
                }
                lineText.setTextColor(ContextCompat.getColor(ctx, R.color.playlist_playing_text))
            } else {
                itemView.setBackgroundColor(Color.TRANSPARENT)
                val onSurface = MaterialColors.getColor(
                    itemView,
                    com.google.android.material.R.attr.colorOnSurface,
                    Color.BLACK,
                )
                val artistColor = ContextCompat.getColor(ctx, R.color.playlist_item_artist)
                val ssb = SpannableStringBuilder().apply {
                    append(song.name)
                    setSpan(
                        ForegroundColorSpan(onSurface),
                        0,
                        song.name.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    append(separator)
                    append(song.artist)
                    setSpan(
                        ForegroundColorSpan(artistColor),
                        song.name.length,
                        length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                lineText.text = ssb
            }
        }
    }
}
