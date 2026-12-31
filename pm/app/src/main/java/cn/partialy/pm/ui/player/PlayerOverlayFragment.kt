package cn.partialy.pm.ui.player

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.PlayerActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.audioeffect.AudioEffectsManager
import cn.partialy.pm.databinding.FragmentPlayerOverlayBinding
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
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.adaptive.PmScreenOrientationController
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.apple.AppleMusicPlayerFragment
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.SettingsPrefs.ScreenOrientationMode
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 统一全屏播放页容器 Fragment：
 * - 嵌入模式（embedded=true）：常驻热复用挂载于 [BaseActivity] 的 `android.R.id.content` 顶层，
 *   配合 [PlayerJellyTransitionController] 与 [PlayerInteractiveMorphGesture] 实现
 *   单进度 1:1 跟手、四层共享元素连续形变与接近临界阻尼收尾；
 * - 独立模式（embedded=false）：由外部入口薄壳 [PlayerActivity] 承载，保持通知栏/NFC/DeepLink 兼容。
 */
@AndroidEntryPoint
class PlayerOverlayFragment : Fragment(), PlayerHostBridge {

    @Inject lateinit var musicController: MusicController
    @Inject lateinit var loveManager: LoveManager
    @Inject lateinit var mediaIndexDb: LocalMediaIndexDbStore
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var lyricRepository: LyricRepository
    @Inject lateinit var localLyricMatches: LocalLyricMatchRepository
    @Inject lateinit var localMediaCovers: LocalMediaCoverRepository
    @Inject lateinit var songSearch: SongSearchRepository
    @Inject lateinit var kgLiteRepository: KgLiteRepository
    @Inject lateinit var configManager: ConfigManager
    @Inject lateinit var listenTogetherManager: ListenTogetherManager
    @Inject lateinit var audioEffectsManager: AudioEffectsManager
    @Inject lateinit var sleepTimerManager: SleepTimerManager

    override val hostActivity: BaseActivity get() = requireActivity() as BaseActivity
    override val hostMusicController: MusicController get() = musicController
    override val hostLoveManager: LoveManager get() = loveManager
    override val hostMediaIndexDb: LocalMediaIndexDbStore get() = mediaIndexDb
    override val hostPlaylistCollectionManager: PlaylistCollectionManager get() = playlistCollectionManager
    override val hostLyricRepository: LyricRepository get() = lyricRepository
    override val hostLocalLyricMatches: LocalLyricMatchRepository get() = localLyricMatches
    override val hostLocalMediaCovers: LocalMediaCoverRepository get() = localMediaCovers
    override val hostSongSearch: SongSearchRepository get() = songSearch
    override val hostKgLiteRepository: KgLiteRepository get() = kgLiteRepository
    override val hostConfigManager: ConfigManager get() = configManager
    override val hostListenTogetherManager: ListenTogetherManager get() = listenTogetherManager
    override val hostAudioEffectsManager: AudioEffectsManager get() = audioEffectsManager
    override val hostSleepTimerManager: SleepTimerManager get() = sleepTimerManager

    private var _binding: FragmentPlayerOverlayBinding? = null
    private val binding get() = _binding!!

    private val embedded: Boolean
        get() = arguments?.getBoolean(ARG_EMBEDDED, true) ?: true

    override val isEmbeddedOverlay: Boolean
        get() = embedded

    private var embeddedExpanded: Boolean = true
    override val isEmbeddedExpanded: Boolean
        get() = !embedded || embeddedExpanded

    private var jellyController: PlayerJellyTransitionController? = null
    private var interactiveMorphGesture: PlayerInteractiveMorphGesture? = null
    private var dismissRunning = false
    private var hostOccluded = false
    private var savedLightStatusBars: Boolean? = null
    private var savedLightNavBars: Boolean? = null
    private var temporaryOrientation: ScreenOrientationMode? = null
    private var pendingRoomId: String? = null
    private var lastObservedSongKey: String? = null

    private val listenTogetherScanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (contents.isNullOrBlank()) {
            PmMessage.info(this, R.string.drawer_scan_cancelled)
        } else {
            activeChildFragment()?.onHostListenTogetherScanResult(contents)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            pendingRoomId = arguments?.getString(ARG_LISTEN_TOGETHER_ROOM_ID)
            embeddedExpanded = true
        } else {
            embeddedExpanded = savedInstanceState.getBoolean(STATE_EMBEDDED_EXPANDED, true)
            if (savedInstanceState.containsKey(STATE_TEMPORARY_ORIENTATION)) {
                temporaryOrientation = ScreenOrientationMode.fromPrefValue(
                    savedInstanceState.getInt(STATE_TEMPORARY_ORIENTATION),
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_EMBEDDED_EXPANDED, embeddedExpanded)
        temporaryOrientation?.let { outState.putInt(STATE_TEMPORARY_ORIENTATION, it.prefValue) }
        super.onSaveInstanceState(outState)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentPlayerOverlayBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val hostAct = hostActivity
        hostAct.musicController.ensurePlaybackService()

        if (embedded && embeddedExpanded) {
            captureSystemBarsBaseline(hostAct)
        }

        syncFragmentForCurrentStyle(allowStateLoss = false)
        pendingRoomId?.takeIf { it.isNotBlank() }?.let { roomId ->
            pendingRoomId = null
            binding.root.post {
                if (!isAdded) return@post
                activeChildFragment()?.onHostNewIntent(
                    Intent().putExtra(PlayerActivity.EXTRA_LISTEN_TOGETHER_ROOM_ID, roomId),
                )
            }
        }

        if (embedded) {
            val controller = PlayerJellyTransitionController(
                overlayRoot = binding.playerOverlayRoot,
                scrimView = binding.playerOverlayScrim,
                morphContainer = binding.playerMorphContainer,
                backdropView = binding.playerMorphBackdrop,
                contentView = binding.playerChildContainer,
                morphGlassSurface = binding.playerMorphGlassSurface,
                miniSurfaceView = binding.playerMorphMiniSurface,
                miniLeadingControlsView = binding.playerMorphMiniLeadingControls,
                miniControlsView = binding.playerMorphMiniControls,
                titleGroup = binding.playerMorphTitleGroup,
                inlineTitleRow = binding.playerMorphInlineTitleRow,
                titleView = binding.playerMorphSongTitle,
                artistSuffixView = binding.playerMorphArtistSuffix,
                artistView = binding.playerMorphArtistText,
                vinylRingView = binding.playerMorphVinylRing,
                coverCard = binding.playerMorphCoverCard,
                coverImage = binding.playerMorphCoverImage,
                anchorViewProvider = { hostAct.currentEmbeddedPlayerAnchor() },
                currentSongProvider = { musicController.currentSong.value },
                playbackBadgeKeyProvider = {
                    "${musicController.isPlaying.value}:${musicController.playbackState.value}:${musicController.playWhenReadyFlow.value}"
                },
                targetSnapshotProvider = { activeChildFragment()?.provideMorphTargetSnapshot(binding.playerOverlayRoot) },
                onApplyMorphFrame = { frame, coverDeltaY, titleDeltaY ->
                    activeChildFragment()?.applyMorphFrame(frame, coverDeltaY, titleDeltaY)
                },
                onMorphActiveChanged = { morphing ->
                    val style = SettingsPrefs.getPlayerInterfaceStyle(requireContext())
                    binding.playerChildContainer.setBackgroundColor(
                        if (morphing || style == SettingsPrefs.PlayerInterfaceStyle.AppleMusic) {
                            Color.TRANSPARENT
                        } else {
                            Color.BLACK
                        },
                    )
                    activeChildFragment()?.onMorphStateChanged(morphing)
                },
                onSystemBarsDarkChanged = { dark -> applyPlayerSystemBars(dark) },
            )
            jellyController = controller

            interactiveMorphGesture = PlayerInteractiveMorphGesture(
                rootView = binding.playerOverlayRoot,
                canStartAt = { rawX, rawY ->
                    embeddedExpanded && !dismissRunning &&
                        activeChildFragment()?.canStartInteractiveMorphAt(rawX, rawY) == true
                },
                isMorphRunning = { controller.isSpringRunning },
                currentMorphProgress = { controller.currentProgress },
                travelDistanceProvider = { controller.resolveTravelDistancePx() },
                onDragStarted = { fromInterrupt ->
                    dismissRunning = false
                    notifyHostEmbeddedOcclusion(false)
                    controller.beginInteractiveDrag(fromInterrupt)
                },
                onDragMoved = { progress ->
                    controller.updateInteractiveDrag(progress)
                },
                onDragEnded = { targetProgress, velocityY ->
                    dismissRunning = targetProgress < 0.5f
                    controller.finishInteractiveDrag(
                        targetProgress = targetProgress,
                        velocityYPxPerSec = velocityY,
                        onCollapsed = { onCollapseFinished() },
                        onRestored = {
                            dismissRunning = false
                            embeddedExpanded = true
                            activeChildFragment()?.onHostResumeActiveRendering()
                            notifyHostEmbeddedOcclusion(true)
                        },
                    )
                },
                onDragCancelled = { currentProgress ->
                    dismissRunning = currentProgress < 0.5f
                    controller.handleDragCancelled(
                        currentProgress = currentProgress,
                        onCollapsed = { onCollapseFinished() },
                        onRestored = {
                            dismissRunning = false
                            embeddedExpanded = true
                            activeChildFragment()?.onHostResumeActiveRendering()
                            notifyHostEmbeddedOcclusion(true)
                        },
                    )
                },
                onCancelChildTouches = { sendCancelToChildContainer() },
            )

            // 切歌或播放态变更时失效静止快照与按钮条缓存，确保下次收起落向最新位置。
            lastObservedSongKey = musicController.currentSong.value?.let(::songIdentityKey)
            viewLifecycleOwner.lifecycleScope.launch {
                musicController.currentSong
                    .map { it?.let(::songIdentityKey) }
                    .distinctUntilChanged()
                    .collect { key ->
                        if (key != lastObservedSongKey) {
                            lastObservedSongKey = key
                            controller.invalidateEndpointsForStateChange()
                        }
                    }
            }

            if (savedInstanceState == null) {
                // 等待目标布局可用再显示并接手，避免首帧闪烁或隐藏真实迷你条过早。
                binding.playerOverlayRoot.visibility = View.INVISIBLE
                binding.playerMorphContainer.doOnPreDraw {
                    if (!isAdded || dismissRunning) return@doOnPreDraw
                    controller.startExpand(onSettled = {
                        if (isAdded && embeddedExpanded && !dismissRunning) {
                            notifyHostEmbeddedOcclusion(true)
                        }
                    })
                }
            } else if (embeddedExpanded) {
                controller.snapToExpanded()
                notifyHostEmbeddedOcclusion(true)
            } else {
                controller.snapToCollapsed()
                activeChildFragment()?.onHostPauseActiveRendering()
                hostAct.onEmbeddedPlayerCollapsed()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (embedded && !embeddedExpanded) return
        updateKeepScreenOn()
        syncFragmentForCurrentStyle(allowStateLoss = true)
    }

    override fun onPause() {
        activity?.window?.clearFlags(FLAG_KEEP_SCREEN_ON)
        super.onPause()
    }

    override fun onDestroyView() {
        notifyHostEmbeddedOcclusion(false)
        interactiveMorphGesture?.cancel()
        interactiveMorphGesture = null
        if (embedded && embeddedExpanded) {
            restoreSystemBars()
            if (activity?.isChangingConfigurations != true) {
                restoreOrientationIfNeeded()
            }
        }
        jellyController?.release()
        jellyController = null
        _binding = null
        super.onDestroyView()
    }

    fun isExpandedOrMorphing(): Boolean =
        !embedded || embeddedExpanded || (jellyController?.isAnimating == true)

    /** 热保活二次打开入口：跳过布局 inflate 与 Fragment 重建，沿真实路径反向展开。 */
    fun expandEmbedded(listenTogetherRoomId: String? = null) {
        if (!embedded || !isAdded || _binding == null) return
        if (!listenTogetherRoomId.isNullOrBlank()) {
            activeChildFragment()?.onHostNewIntent(
                Intent().putExtra(PlayerActivity.EXTRA_LISTEN_TOGETHER_ROOM_ID, listenTogetherRoomId),
            )
        }
        if (embeddedExpanded && !dismissRunning && jellyController?.isAnimating != true) {
            return
        }
        dismissRunning = false
        embeddedExpanded = true
        captureSystemBarsBaseline(hostActivity)
        updateKeepScreenOn()
        val replaced = syncFragmentForCurrentStyle(allowStateLoss = true)
        if (replaced) {
            binding.playerOverlayRoot.visibility = View.INVISIBLE
            binding.playerMorphContainer.doOnPreDraw {
                if (!isAdded || dismissRunning || !embeddedExpanded) return@doOnPreDraw
                activeChildFragment()?.onHostResumeActiveRendering()
                jellyController?.startExpand(onSettled = {
                    if (isAdded && embeddedExpanded && !dismissRunning) {
                        notifyHostEmbeddedOcclusion(true)
                    }
                })
            }
        } else {
            activeChildFragment()?.onHostResumeActiveRendering()
            jellyController?.startExpand(onSettled = {
                if (isAdded && embeddedExpanded && !dismissRunning) {
                    notifyHostEmbeddedOcclusion(true)
                }
            })
        }
    }

    override fun requestClosePlayer() {
        if (embedded) {
            requestDismiss(immediate = false)
        } else {
            activity?.finish()
        }
    }

    override fun finishPlayerImmediately() {
        if (embedded) {
            requestDismiss(immediate = true)
        } else {
            (activity as? PlayerActivity)?.finishStandaloneImmediately() ?: activity?.finish()
        }
    }

    override fun requestToggleScreenOrientation() {
        val act = activity ?: return
        temporaryOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            ScreenOrientationMode.Portrait
        } else {
            ScreenOrientationMode.Landscape
        }
        PmScreenOrientationController.applyTo(act)
    }

    override fun requestUpdateKeepScreenOn() {
        if (!embedded || embeddedExpanded) {
            updateKeepScreenOn()
        }
    }

    override fun requestLaunchListenTogetherScanner(options: ScanOptions) {
        listenTogetherScanLauncher.launch(options)
    }

    override fun requestSyncPlayerInterfaceStyle() {
        syncFragmentForCurrentStyle(allowStateLoss = true)
    }

    override fun onPlayerPullProgressChanged(dismissProgress: Float) {
        if (!embedded) {
            PlayerBehindScaleCoordinator.applyBehindProgress(1f - dismissProgress)
        }
    }

    override fun requestPullDismissCollapse(currentOffsetY: Float, currentCornerRadiusPx: Float): Boolean {
        if (!embedded) return false
        requestDismiss(immediate = false)
        return true
    }

    fun dispatchHostTouchEvent(ev: MotionEvent): Boolean {
        if (!isExpandedOrMorphing()) return false
        if (embedded && interactiveMorphGesture?.onDispatchTouchEvent(ev) == true) {
            return true
        }
        if (dismissRunning && jellyController?.isAnimating != true) return true
        return activeChildFragment()?.onHostDispatchTouchEvent(ev) == true
    }

    fun handleHostBackPressed(): Boolean {
        if (!isExpandedOrMorphing()) return false
        if (dismissRunning) return true
        if (activeChildFragment()?.onHostBackPressed() == true) {
            return true
        }
        requestClosePlayer()
        return true
    }

    fun onHostWindowFocusChanged(hasFocus: Boolean) {
        if (!isExpandedOrMorphing()) return
        activeChildFragment()?.onHostWindowFocusChanged(hasFocus)
    }

    fun onHostNewIntent(intent: Intent) {
        syncFragmentForCurrentStyle(allowStateLoss = true)
        activeChildFragment()?.onHostNewIntent(intent)
    }

    fun onHostFinishRequested(): Boolean =
        isExpandedOrMorphing() && activeChildFragment()?.onHostFinishRequested() == true

    fun pauseActiveRendering() {
        activeChildFragment()?.onHostPauseActiveRendering()
    }

    fun requestDismiss(immediate: Boolean = false) {
        if (!embedded) {
            activity?.finish()
            return
        }
        if (dismissRunning) return
        dismissRunning = true
        notifyHostEmbeddedOcclusion(false)
        interactiveMorphGesture?.cancel()
        activity?.window?.clearFlags(FLAG_KEEP_SCREEN_ON)
        val controller = jellyController
        if (immediate || controller == null) {
            controller?.snapToCollapsed()
            onCollapseFinished()
            return
        }
        controller.startCollapse(onSettled = { onCollapseFinished() })
    }

    private fun onCollapseFinished() {
        dismissRunning = false
        embeddedExpanded = false
        notifyHostEmbeddedOcclusion(false)
        activeChildFragment()?.onHostPauseActiveRendering()
        activity?.window?.clearFlags(FLAG_KEEP_SCREEN_ON)
        restoreSystemBars()
        restoreOrientationIfNeeded()
        val act = activity as? BaseActivity ?: return
        if (act.isDestroyed) return
        act.onEmbeddedPlayerCollapsed()
    }

    private fun notifyHostEmbeddedOcclusion(occluded: Boolean) {
        if (!embedded || hostOccluded == occluded) return
        hostOccluded = occluded
        (activity as? BaseActivity)?.notifyEmbeddedPlayerOcclusionChanged(occluded)
    }

    private fun sendCancelToChildContainer() {
        val target = _binding?.playerChildContainer ?: return
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        target.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    private fun captureSystemBarsBaseline(act: BaseActivity) {
        if (savedLightStatusBars != null) return
        val controller = WindowInsetsControllerCompat(act.window, act.window.decorView)
        savedLightStatusBars = controller.isAppearanceLightStatusBars
        savedLightNavBars = controller.isAppearanceLightNavigationBars
    }

    private fun applyPlayerSystemBars(darkIconsOff: Boolean) {
        val act = activity ?: return
        val lightStatus = if (darkIconsOff) false else (savedLightStatusBars ?: return)
        val lightNav = if (darkIconsOff) false else (savedLightNavBars ?: return)
        WindowInsetsControllerCompat(act.window, act.window.decorView).apply {
            isAppearanceLightStatusBars = lightStatus
            isAppearanceLightNavigationBars = lightNav
        }
    }

    private fun restoreSystemBars() {
        val act = activity ?: return
        val status = savedLightStatusBars ?: return
        val nav = savedLightNavBars ?: return
        savedLightStatusBars = null
        savedLightNavBars = null
        WindowInsetsControllerCompat(act.window, act.window.decorView).apply {
            isAppearanceLightStatusBars = status
            isAppearanceLightNavigationBars = nav
        }
    }

    internal fun activeScreenOrientation(): ScreenOrientationMode? =
        temporaryOrientation.takeIf { isExpandedOrMorphing() }

    private fun restoreOrientationIfNeeded() {
        if (temporaryOrientation == null) return
        temporaryOrientation = null
        activity?.let { PmScreenOrientationController.applyTo(it) }
    }

    private fun updateKeepScreenOn() {
        val win = activity?.window ?: return
        if (SettingsPrefs.isPlayerKeepScreenOnEnabled(requireContext())) {
            win.addFlags(FLAG_KEEP_SCREEN_ON)
        } else {
            win.clearFlags(FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun activeChildFragment(): PlayerPageHostFragment? =
        childFragmentManager.findFragmentById(R.id.playerChildContainer) as? PlayerPageHostFragment

    /** 返回是否实际替换了子 Fragment。 */
    private fun syncFragmentForCurrentStyle(allowStateLoss: Boolean): Boolean {
        if (!isAdded || _binding == null) return false
        val desired = SettingsPrefs.getPlayerInterfaceStyle(requireContext())
        binding.playerChildContainer.setBackgroundColor(
            if (desired == SettingsPrefs.PlayerInterfaceStyle.AppleMusic || jellyController?.isAnimating == true) {
                Color.TRANSPARENT
            } else {
                Color.BLACK
            },
        )
        val existing = childFragmentManager.findFragmentById(R.id.playerChildContainer)
        val expectedClass = when (desired) {
            SettingsPrefs.PlayerInterfaceStyle.Classic -> ClassicPlayerFragment::class.java
            SettingsPrefs.PlayerInterfaceStyle.AppleMusic -> AppleMusicPlayerFragment::class.java
        }
        if (existing != null && existing::class.java == expectedClass) return false
        val fragment: Fragment = when (desired) {
            SettingsPrefs.PlayerInterfaceStyle.Classic -> ClassicPlayerFragment()
            SettingsPrefs.PlayerInterfaceStyle.AppleMusic -> AppleMusicPlayerFragment()
        }
        val tx = childFragmentManager.beginTransaction()
            .setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out)
            .replace(R.id.playerChildContainer, fragment, desired.key)
        if (allowStateLoss) tx.commitAllowingStateLoss() else tx.commit()
        return true
    }

    companion object {
        private const val ARG_EMBEDDED = "pm_player_embedded"
        private const val ARG_LISTEN_TOGETHER_ROOM_ID = "pm_player_room_id"
        private const val STATE_EMBEDDED_EXPANDED = "pm_player_embedded_expanded"
        private const val STATE_TEMPORARY_ORIENTATION = "cn.partialy.pm.state.PLAYER_TEMPORARY_ORIENTATION"

        fun newEmbeddedInstance(listenTogetherRoomId: String? = null): PlayerOverlayFragment =
            PlayerOverlayFragment().apply {
                arguments = Bundle().apply {
                    putBoolean(ARG_EMBEDDED, true)
                    if (!listenTogetherRoomId.isNullOrBlank()) {
                        putString(ARG_LISTEN_TOGETHER_ROOM_ID, listenTogetherRoomId)
                    }
                }
            }

        fun newStandaloneInstance(listenTogetherRoomId: String? = null): PlayerOverlayFragment =
            PlayerOverlayFragment().apply {
                arguments = Bundle().apply {
                    putBoolean(ARG_EMBEDDED, false)
                    if (!listenTogetherRoomId.isNullOrBlank()) {
                        putString(ARG_LISTEN_TOGETHER_ROOM_ID, listenTogetherRoomId)
                    }
                }
            }
    }
}
