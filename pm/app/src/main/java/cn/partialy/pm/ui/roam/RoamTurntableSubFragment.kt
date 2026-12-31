package cn.partialy.pm.ui.roam

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.R
import cn.partialy.pm.activity.PlayerLaunchRequest
import cn.partialy.pm.audioanalysis.AudioAnalysisManager
import cn.partialy.pm.databinding.FragmentRoamTurntableBinding
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import cn.partialy.pm.lyric.LyricContent
import cn.partialy.pm.lyric.LyricRepository
import cn.partialy.pm.lyric.SecondaryLyricMode
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.home.MainBottomChromeHost
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.CompactLyricRules
import cn.partialy.pm.ui.player.LyricAlignment
import cn.partialy.pm.ui.player.LyricDisplayStyle
import cn.partialy.pm.ui.player.cdswitcher.ClassicCdArtworkLoader
import cn.partialy.pm.ui.roam.skin.BuiltinTurntableSkins
import cn.partialy.pm.ui.roam.skin.RoamLyricPosition
import cn.partialy.pm.ui.widget.PmFloatingBottomNavView
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Tab 0「随听」核心页面：
 * 顶部在播信息 + 纯原生拟真黑胶唱机 + 双行歌词 + 复用选碟台 + 右下换一批液态玻璃圆岛。
 */
@OptIn(UnstableApi::class)
@AndroidEntryPoint
class RoamTurntableSubFragment : Fragment() {
    private var _binding: FragmentRoamTurntableBinding? = null
    private val binding get() = _binding!!

    private val viewModel: RoamViewModel by viewModels({ requireParentFragment() })

    @Inject lateinit var musicController: MusicController
    @Inject lateinit var lyricRepository: LyricRepository
    @Inject lateinit var localMediaCovers: LocalMediaCoverRepository
    @Inject lateinit var audioAnalysisManager: AudioAnalysisManager

    private var deckController: RoamDeckController? = null
    private var artworkLoader: ClassicCdArtworkLoader? = null
    private var lyricJob: Job? = null
    private var loadedLyricSongKey: String? = null
    private var currentLyricContent: LyricContent = LyricContent.noLyrics()
    private var lastAppliedBatchId: Long = -1L
    private var lastAppliedDeckSize: Int = -1
    private var tabForegroundActive: Boolean = false
    private var pendingArtwork: Pair<Bitmap?, Int?>? = null
    private var appliedLargeScreenLyricPosition: RoamLyricPosition? = null

    private val roamLyricStyle = LyricDisplayStyle(
        textSizeSp = 15f,
        normalColorArgb = Color.argb(122, 255, 255, 255),
        currentColorArgb = Color.WHITE,
        currentLineBold = true,
        currentLineEnlarged = true,
        currentLineEnlargedDxSp = 2,
        wordScaleEnabled = false,
        inactiveOpacityPercent = 48,
        alignment = LyricAlignment.CENTER,
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentRoamTurntableBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val host = parentFragment as? RoamHostFragment
        val hostBackdrop = host?.ambientBackdropView()

        val isLargeScreenSplit =
            binding.roamContentColumn.orientation == android.widget.LinearLayout.HORIZONTAL

        binding.roamTurntableView.attachAudioAnalysisManager(audioAnalysisManager)
        binding.roamTurntableView.bindAcrylicBackdrop(
            view = binding.roamAcrylicBackdrop,
            backdropSource = hostBackdrop,
            excludeBranch = binding.roamTurntableStage,
        )
        binding.roamTurntableView.setSkinSwipeAxis(
            if (isLargeScreenSplit) {
                cn.partialy.pm.ui.roam.turntable.RoamTurntableView.SkinSwipeAxis.VERTICAL
            } else {
                cn.partialy.pm.ui.roam.turntable.RoamTurntableView.SkinSwipeAxis.HORIZONTAL
            },
        )
        binding.roamTurntableView.onSkinSwipeRequested = { step ->
            val skins = BuiltinTurntableSkins.ALL_SKINS
            val currentIdx = skins.indexOfFirst { it.id == viewModel.uiState.value.activeSkinId }.coerceAtLeast(0)
            val nextIdx = (currentIdx + step + skins.size) % skins.size
            viewModel.selectSkin(skins[nextIdx].id)
        }
        binding.roamTurntableView.onPlatterTap = {
            viewModel.togglePlayPause()
        }
        binding.roamTurntableView.onChassisTap = {
            host?.dismissSkinPickerIfOpen()
        }

        val openPlayer = View.OnClickListener {
            if (viewModel.roamActiveSong.value != null) {
                val hostAct = activity as? cn.partialy.pm.activity.base.BaseActivity
                if (hostAct == null || !hostAct.openEmbeddedPlayer(sourceAnchor = view)) {
                    val activity = requireActivity()
                    activity.startActivity(PlayerLaunchRequest.createIntent(activity))
                }
            }
        }
        binding.roamNowPlayingBar.setOnClickListener(openPlayer)
        binding.roamLyricsHost.setOnClickListener(openPlayer)

        binding.roamCompactLyrics.positionProvider = {
            musicController.currentSmoothPositionMs()
        }
        binding.roamDeckErrorView.setActions(onRetry = { viewModel.retryLoad() })

        val loader = ClassicCdArtworkLoader(requireContext(), localMediaCovers)
        artworkLoader = loader
        val overlayHost = host?.flightOverlayHost()
        if (overlayHost != null) {
            val (overlayRoot, flyingDisc, ejectedDisc) = overlayHost
            deckController = RoamDeckController(
                overlayRoot = overlayRoot,
                deckView = binding.roamCdDeckView,
                flyingDiscView = flyingDisc,
                ejectedDiscView = ejectedDisc,
                turntableView = binding.roamTurntableView,
                hintPill = binding.roamDeckHintPill,
                focusTitleView = binding.roamDeckFocusTitle,
                focusArtistView = binding.roamDeckFocusArtist,
                focusSourceTagView = binding.roamDeckFocusSourceTag,
                refreshOrb = binding.roamRefreshOrb,
                refreshOrbGlass = binding.roamRefreshOrbGlass,
                refreshOrbIcon = binding.roamRefreshOrbIcon,
                artworkLoader = loader,
                scope = viewLifecycleOwner.lifecycleScope,
                isSongInCurrentBatch = { song -> viewModel.isSongInCurrentBatch(song) },
                onRequestCommitPlayback = { index, song -> viewModel.commitDiscPlayback(index, song) },
                onRequestDismissDisc = { song -> viewModel.dismissDisc(song) },
                onRequestRefreshBatch = { viewModel.refreshBatch() },
                isVerticalDeck = isLargeScreenSplit,
            ).also { controller ->
                controller.attach(hostBackdrop)
            }
        }

        tabForegroundActive = host?.isTurntableTabForeground() == true
        if (viewModel.roamActiveSong.value != null) {
            val cached = pendingArtwork ?: host?.cachedCoverArtwork()
            cached?.let { (bmp, accent) ->
                binding.roamTurntableView.setCoverArtwork(bmp, accent)
            }
        } else {
            binding.roamTurntableView.setCoverArtwork(null, null)
        }

        applyBottomDockInsets()
        observeState()
        viewModel.ensureInitialBatchLoaded()
        syncForegroundState()
    }

    private fun applyBottomDockInsets() {
        val dock = binding.roamBottomDock
        val density = resources.displayMetrics.density
        val isLandscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        ViewCompat.setOnApplyWindowInsetsListener(dock) { view, windowInsets ->
            val navBottom = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            val bottomPad = if (isLandscape) {
                navBottom + (8f * density).toInt()
            } else {
                val isFloating = SettingsPrefs.getBottomNavStyle(view.context).isFloating
                val baseOffset = if (isFloating) (navBottom - (4f * density).toInt()).coerceAtLeast(0) else navBottom
                baseOffset + (14f * density).toInt()
            }
            view.updatePadding(bottom = bottomPad)
            windowInsets
        }
        ViewCompat.requestApplyInsets(dock)
    }

    fun onTabForegroundChanged(active: Boolean) {
        tabForegroundActive = active
        syncForegroundState()
    }

    fun applyCoverArtwork(bitmap: Bitmap?, accentColor: Int?) {
        pendingArtwork = bitmap to accentColor
        _binding?.roamTurntableView?.setCoverArtwork(bitmap, accentColor)
    }

    private fun syncForegroundState() {
        val b = _binding ?: return
        val active = tabForegroundActive && isResumed
        b.roamTurntableView.setForegroundActive(active)
        b.roamCompactLyrics.setRenderingActive(active && currentLyricContent.displayLines.isNotEmpty())
        deckController?.setForegroundActive(active)
    }

    override fun onResume() {
        super.onResume()
        _binding?.roamBottomDock?.let { ViewCompat.requestApplyInsets(it) }
        tabForegroundActive = (parentFragment as? RoamHostFragment)?.isTurntableTabForeground() == true
        syncForegroundState()
    }

    override fun onPause() {
        _binding?.roamTurntableView?.setForegroundActive(false)
        _binding?.roamCompactLyrics?.setRenderingActive(false)
        deckController?.setForegroundActive(false)
        super.onPause()
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { state ->
                        val b = _binding ?: return@collect
                        val skinSpec = BuiltinTurntableSkins.byId(state.activeSkinId)
                        b.roamTurntableView.setSkin(skinSpec)
                        b.roamTurntableView.setFxPreset(state.fxMode)
                        b.roamTurntableView.setAmbientLightConfig(
                            enabled = state.ambientLightEnabled,
                            vinylTranslucent = state.vinylTranslucentEnabled,
                        )
                        applyLargeScreenLyricPosition(
                            position = state.lyricPosition,
                            animate = appliedLargeScreenLyricPosition != null,
                        )

                        b.roamDeckLoadingView.isVisible = state.isInitialLoading && state.deckSongs.isEmpty()
                        if (state.errorKind != null && state.deckSongs.isEmpty()) {
                            b.roamDeckErrorView.showFailure(state.errorKind)
                            b.roamCdDeckView.isVisible = false
                        } else {
                            b.roamDeckErrorView.isVisible = false
                            b.roamCdDeckView.isVisible = state.deckSongs.isNotEmpty()
                        }

                        if (state.batchId != lastAppliedBatchId || state.deckSongs.size != lastAppliedDeckSize) {
                            lastAppliedBatchId = state.batchId
                            lastAppliedDeckSize = state.deckSongs.size
                            deckController?.updateBatch(state.batchId, state.deckSongs)
                        }
                    }
                }

                launch {
                    viewModel.events.collect { event ->
                        when (event) {
                            is RoamUiEvent.ConfirmExitListenTogether -> showExitListenTogetherDialog(event.index, event.song)
                            is RoamUiEvent.ShowMessage -> when (event.type) {
                                RoamMessageType.INFO -> PmMessage.info(this@RoamTurntableSubFragment, event.message)
                                RoamMessageType.SUCCESS -> PmMessage.success(this@RoamTurntableSubFragment, event.message)
                                RoamMessageType.WARNING -> PmMessage.warning(this@RoamTurntableSubFragment, event.message)
                                RoamMessageType.ERROR -> PmMessage.error(this@RoamTurntableSubFragment, event.message)
                            }
                            RoamUiEvent.ActiveSongCannotDismiss -> Unit
                        }
                    }
                }

                launch {
                    viewModel.roamActiveSong.collect { song ->
                        bindNowPlayingSong(song)
                        val playing = viewModel.roamIsPlaying.value
                        deckController?.updatePlaybackState(song, playing)
                        _binding?.roamTurntableView?.setPlaybackState(
                            songKey = song?.let(::songIdentityKey),
                            isPlaying = playing,
                        )
                        loadLyricsForSong(song)
                    }
                }

                launch {
                    viewModel.roamIsPlaying.collect { playing ->
                        val song = viewModel.roamActiveSong.value
                        deckController?.updatePlaybackState(song, playing)
                        _binding?.roamTurntableView?.setPlaybackState(
                            songKey = song?.let(::songIdentityKey),
                            isPlaying = playing,
                        )
                        bindLyricsFrame(playing)
                    }
                }

                launch {
                    viewModel.playbackClockSnapshot.collect {
                        if (viewModel.roamActiveSong.value != null) {
                            bindLyricsFrame(viewModel.roamIsPlaying.value)
                        }
                    }
                }

                // 平板横屏避让左侧收拢轨道
                (activity as? MainBottomChromeHost)?.leftContentInsetFlow?.let { insetFlow ->
                    launch {
                        insetFlow.collect { leftInset ->
                            _binding?.roamContentColumn?.updatePadding(left = leftInset)
                        }
                    }
                }
            }
        }
    }

    private fun applyLargeScreenLyricPosition(position: RoamLyricPosition, animate: Boolean) {
        val b = _binding ?: return
        val leftColumn = b.root.findViewById<ConstraintLayout>(R.id.roamLeftColumn) ?: return
        if (appliedLargeScreenLyricPosition == position) return
        appliedLargeScreenLyricPosition = position

        val lyrics = b.roamLyricsHost
        val stage = b.roamTurntableStage
        val lyricsLp = lyrics.layoutParams as? ConstraintLayout.LayoutParams ?: return
        val stageLp = stage.layoutParams as? ConstraintLayout.LayoutParams ?: return

        val density = resources.displayMetrics.density
        val dp = { v: Int -> (v * density).toInt() }
        val oldLyricsTop = lyrics.top.toFloat()
        val oldStageTop = stage.top.toFloat()
        val canAnimate = animate && lyrics.isLaidOut && stage.isLaidOut && ValueAnimator.areAnimatorsEnabled()

        if (position == RoamLyricPosition.TOP) {
            lyricsLp.topToBottom = R.id.roamNowPlayingBar
            lyricsLp.bottomToBottom = ConstraintLayout.LayoutParams.UNSET
            lyricsLp.topMargin = dp(4)
            lyricsLp.bottomMargin = dp(4)

            stageLp.topToBottom = R.id.roamLyricsHost
            stageLp.bottomToTop = ConstraintLayout.LayoutParams.UNSET
            stageLp.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
            stageLp.bottomMargin = dp(18)
        } else {
            lyricsLp.topToBottom = ConstraintLayout.LayoutParams.UNSET
            lyricsLp.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
            lyricsLp.topMargin = 0
            lyricsLp.bottomMargin = dp(18)

            stageLp.topToBottom = R.id.roamNowPlayingBar
            stageLp.bottomToTop = R.id.roamLyricsHost
            stageLp.bottomToBottom = ConstraintLayout.LayoutParams.UNSET
            stageLp.bottomMargin = 0
        }

        lyrics.layoutParams = lyricsLp
        stage.layoutParams = stageLp

        if (canAnimate) {
            OneShotPreDrawListener.add(leftColumn) {
                if (_binding == null) return@add
                val dyLyrics = oldLyricsTop - lyrics.top.toFloat()
                val dyStage = oldStageTop - stage.top.toFloat()
                lyrics.animate().cancel()
                stage.animate().cancel()
                lyrics.translationY = dyLyrics
                lyrics.elevation = 12f * density
                stage.translationY = dyStage
                lyrics.animate()
                    .translationY(0f)
                    .setDuration(420L)
                    .setInterpolator(PmFloatingBottomNavView.MAC_DOCK_EASE)
                    .withEndAction {
                        if (_binding != null) {
                            lyrics.elevation = 0f
                        }
                    }
                    .start()
                stage.animate()
                    .translationY(0f)
                    .setDuration(420L)
                    .setInterpolator(PmFloatingBottomNavView.MAC_DOCK_EASE)
                    .withEndAction {
                        _binding?.roamAcrylicBackdrop?.notifyBackdropChanged()
                    }
                    .start()
            }
        } else {
            lyrics.animate().cancel()
            stage.animate().cancel()
            lyrics.translationY = 0f
            lyrics.elevation = 0f
            stage.translationY = 0f
        }
    }

    private fun bindNowPlayingSong(song: SongInfo?) {
        val b = _binding ?: return
        if (song == null) {
            b.roamNowPlayingTitle.setText(R.string.roam_idle_title)
            b.roamNowPlayingArtist.setText(R.string.roam_idle_subtitle)
            b.roamNowPlayingSourceTag.isVisible = false
            return
        }
        b.roamNowPlayingTitle.text = song.name.ifBlank { getString(R.string.roam_idle_title) }
        b.roamNowPlayingArtist.text = song.artist.ifBlank { "未知歌手" }
        SongSourceTagBinder.bind(
            tagView = b.roamNowPlayingSourceTag,
            type = song.type,
            surface = SongSourceTagBinder.Surface.ON_DARK,
        )
    }

    private fun loadLyricsForSong(song: SongInfo?) {
        val newKey = song?.let(::songIdentityKey)
        if (newKey == loadedLyricSongKey) return
        loadedLyricSongKey = newKey
        lyricJob?.cancel()
        currentLyricContent = LyricContent.noLyrics()
        bindLyricsFrame(viewModel.roamIsPlaying.value)
        if (song == null) return

        lyricJob = viewLifecycleOwner.lifecycleScope.launch {
            val content = try {
                lyricRepository.loadLyrics(song)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                LyricContent.noLyrics()
            }
            if (loadedLyricSongKey != newKey) return@launch
            currentLyricContent = content
            bindLyricsFrame(viewModel.roamIsPlaying.value)
        }
    }

    private fun bindLyricsFrame(isPlaying: Boolean) {
        val b = _binding ?: return
        val lines = currentLyricContent.displayLines
        if (viewModel.roamActiveSong.value == null || lines.isEmpty()) {
            b.roamCompactLyrics.setRenderingActive(false)
            b.roamCompactLyrics.isVisible = false
            b.roamLyricsEmptyHint.isVisible = viewModel.roamActiveSong.value != null
            return
        }
        b.roamLyricsEmptyHint.isVisible = false
        b.roamCompactLyrics.isVisible = true
        val posMs = musicController.currentSmoothPositionMs()
        b.roamCompactLyrics.bind(
            lines = lines,
            currentIndex = CompactLyricRules.currentIndex(lines, posMs),
            positionMs = posMs,
            isPlaying = isPlaying,
            style = roamLyricStyle,
            animateTransitions = true,
            useWordTiming = true,
            secondaryMode = SecondaryLyricMode.OFF,
            particleDisperseEnabled = true,
            singleLineOnly = true,
        )
        b.roamCompactLyrics.setRenderingActive(tabForegroundActive && isResumed)
    }

    private fun showExitListenTogetherDialog(index: Int, song: SongInfo) {
        PmMinimalDialog.Builder(requireContext())
            .setTitle(getString(R.string.roam_listen_together_exit_title))
            .setMessage(getString(R.string.roam_listen_together_exit_message))
            .setConfirmButton(text = getString(R.string.roam_listen_together_exit_confirm)) {
                viewModel.confirmExitListenTogetherAndPlay(index, song)
                deckController?.launchConfirmedDisc(index, song)
            }
            .show()
    }

    override fun onDestroyView() {
        lyricJob?.cancel()
        lyricJob = null
        loadedLyricSongKey = null
        deckController?.release()
        deckController = null
        artworkLoader?.clear()
        artworkLoader = null
        _binding?.roamCompactLyrics?.setRenderingActive(false)
        _binding?.roamTurntableView?.release()
        _binding?.roamAcrylicBackdrop?.release()
        _binding = null
        super.onDestroyView()
    }
}
