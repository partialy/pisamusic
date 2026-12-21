package cn.partialy.pm.activity

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import android.view.animation.PathInterpolator
import android.widget.ImageView
import androidx.activity.addCallback
import androidx.annotation.OptIn
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.Fragment
import androidx.media3.common.util.UnstableApi
import kotlin.math.roundToLong
import cn.partialy.pm.R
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
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.ClassicPlayerFragment
import cn.partialy.pm.ui.player.PlayerBehindScaleCoordinator
import cn.partialy.pm.ui.player.PlayerCoverTransitionSpec
import cn.partialy.pm.ui.player.PlayerHostBridge
import cn.partialy.pm.ui.player.PlayerPageHostFragment
import cn.partialy.pm.ui.player.apple.AppleMusicPlayerFragment
import cn.partialy.pm.ui.player.theme.data.ThemeConfigRepository
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * 播放页单宿主 Activity：
 * - 统一承接全部外部入口、通知栏 PendingIntent、大屏分栏白名单与 Hilt 依赖；
 * - 内部根据「播放界面样式」设置热切换 [ClassicPlayerFragment] 与 [AppleMusicPlayerFragment]。
 */
@AndroidEntryPoint
class PlayerActivity : BaseDownloadActivity(), PlayerHostBridge {
    protected override val defaultActivityTransitionEnabled: Boolean = false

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

    override val hostActivity: BaseDownloadActivity get() = this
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

    private var mountedStyle: SettingsPrefs.PlayerInterfaceStyle? = null
    private var finishedImmediatelyWithoutTransition: Boolean = false
    private var useSheetTransition: Boolean = false
    private var sheetAnimator: ValueAnimator? = null
    private var sheetExitRunning: Boolean = false
    private val sheetInterpolator = PathInterpolator(0.25f, 0.25f, 0.30f, 1.0f)

    private val listenTogetherScanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (contents.isNullOrBlank()) {
            PmMessage.info(this, R.string.drawer_scan_cancelled)
        } else {
            activeHostFragment()?.onHostListenTogetherScanResult(contents)
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val still = R.anim.pm_drawer_window_still
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, still, still)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, still, still)
        }
        useSheetTransition = intent.getBooleanExtra(EXTRA_SHEET_TRANSITION, false)
        musicController.ensurePlaybackService()
        try {
            setContentView(R.layout.activity_player_host)
            enableEdgeToEdgeSystemBars(lightStatusBarIcons = false, lightNavigationBarIcons = false)

            syncFragmentForCurrentStyle(allowStateLoss = false)
            if (savedInstanceState == null && useSheetTransition) {
                playSheetEnterAnimation()
            }

            onBackPressedDispatcher.addCallback(this) {
                if (activeHostFragment()?.onHostBackPressed() != true) {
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
        syncFragmentForCurrentStyle(allowStateLoss = true)
        activeHostFragment()?.onHostNewIntent(intent)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (sheetExitRunning) return true
        if (activeHostFragment()?.onHostDispatchTouchEvent(ev) == true) {
            if (ev.actionMasked == MotionEvent.ACTION_UP) {
                val cancel = MotionEvent.obtain(ev).apply {
                    action = MotionEvent.ACTION_CANCEL
                }
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
            }
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        updateKeepScreenOn()
        syncFragmentForCurrentStyle(allowStateLoss = true)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        activeHostFragment()?.onHostWindowFocusChanged(hasFocus)
    }

    override fun onPause() {
        window.clearFlags(FLAG_KEEP_SCREEN_ON)
        if (isFinishing) {
            activeHostFragment()?.onHostPauseActiveRendering()
        }
        super.onPause()
    }

    override fun onDestroy() {
        sheetAnimator?.cancel()
        sheetAnimator = null
        if (isFinishing) {
            PlayerBehindScaleCoordinator.restoreImmediate()
        }
        super.onDestroy()
    }

    override fun requestClosePlayer() {
        finish()
    }

    override fun finishPlayerImmediately() {
        sheetAnimator?.cancel()
        sheetAnimator = null
        PlayerBehindScaleCoordinator.restoreImmediate()
        finishedImmediatelyWithoutTransition = true
        super.finish()
        overridePendingTransition(0, 0)
    }

    override fun requestToggleScreenOrientation() {
        val isLandscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (isLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    override fun requestUpdateKeepScreenOn() {
        updateKeepScreenOn()
    }

    override fun requestLaunchListenTogetherScanner(options: ScanOptions) {
        listenTogetherScanLauncher.launch(options)
    }

    override fun requestDownloadSong(song: SongInfo) {
        onDownloadClick(song)
    }

    override fun requestSyncPlayerInterfaceStyle() {
        syncFragmentForCurrentStyle(allowStateLoss = true)
    }

    override fun finish() {
        if (finishedImmediatelyWithoutTransition) {
            activeHostFragment()?.onHostPauseActiveRendering()
            PlayerBehindScaleCoordinator.restoreImmediate()
            super.finish()
            overridePendingTransition(0, 0)
            return
        }
        if (sheetExitRunning) return
        if (activeHostFragment()?.onHostFinishRequested() == true) {
            return
        }
        if (useSheetTransition) {
            playSheetExitAnimation()
            return
        }
        activeHostFragment()?.onHostPauseActiveRendering()
        PlayerBehindScaleCoordinator.restoreImmediate()
        super.finish()
        overridePendingTransition(0, 0)
    }

    private fun playSheetEnterAnimation() {
        val container = findViewById<View>(R.id.playerFragmentContainer) ?: return
        if (!ValueAnimator.areAnimatorsEnabled()) {
            PlayerBehindScaleCoordinator.applyBehindProgress(1f)
            return
        }
        container.visibility = View.INVISIBLE
        container.doOnPreDraw {
            if (isFinishing || isDestroyed || sheetExitRunning) return@doOnPreDraw
            val h = container.height.takeIf { it > 0 }?.toFloat()
                ?: resources.displayMetrics.heightPixels.toFloat()
            container.translationY = h
            container.visibility = View.VISIBLE
            sheetAnimator?.cancel()
            var cancelled = false
            sheetAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SHEET_ENTER_DURATION_MS
                interpolator = sheetInterpolator
                addUpdateListener {
                    val p = it.animatedValue as Float
                    container.translationY = h * (1f - p)
                    PlayerBehindScaleCoordinator.applyBehindProgress(p)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }

                    override fun onAnimationEnd(animation: Animator) {
                        if (sheetAnimator === animation) {
                            sheetAnimator = null
                        }
                        if (!cancelled) {
                            container.translationY = 0f
                            PlayerBehindScaleCoordinator.applyBehindProgress(1f)
                        }
                    }
                })
                start()
            }
        }
    }

    private fun playSheetExitAnimation() {
        if (sheetExitRunning) return
        sheetExitRunning = true
        sheetAnimator?.cancel()
        sheetAnimator = null
        activeHostFragment()?.onHostPauseActiveRendering()
        val container = findViewById<View>(R.id.playerFragmentContainer)
        val h = container?.height?.takeIf { it > 0 }?.toFloat()
            ?: resources.displayMetrics.heightPixels.toFloat()
        val startY = container?.translationY?.coerceIn(0f, h) ?: 0f
        if (container == null || !ValueAnimator.areAnimatorsEnabled() || startY >= h - 0.5f) {
            PlayerBehindScaleCoordinator.restoreImmediate()
            finishPlayerImmediately()
            return
        }
        val durationMs = (SHEET_EXIT_DURATION_MS * ((h - startY) / h))
            .roundToLong()
            .coerceAtLeast(SHEET_EXIT_MIN_DURATION_MS)
        var cancelled = false
        sheetAnimator = ValueAnimator.ofFloat(startY, h).apply {
            duration = durationMs
            interpolator = sheetInterpolator
            addUpdateListener {
                val y = it.animatedValue as Float
                container.translationY = y
                val dismissProgress = (y / h).coerceIn(0f, 1f)
                PlayerBehindScaleCoordinator.applyBehindProgress(1f - dismissProgress)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (sheetAnimator === animation) {
                        sheetAnimator = null
                    }
                    if (!cancelled) {
                        PlayerBehindScaleCoordinator.restoreImmediate()
                        finishPlayerImmediately()
                    }
                }
            })
            start()
        }
    }

    private fun updateKeepScreenOn() {
        if (SettingsPrefs.isPlayerKeepScreenOnEnabled(this)) {
            window.addFlags(FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun activeHostFragment(): PlayerPageHostFragment? =
        supportFragmentManager.findFragmentById(R.id.playerFragmentContainer) as? PlayerPageHostFragment

    private fun syncFragmentForCurrentStyle(allowStateLoss: Boolean) {
        if (isFinishing || isDestroyed) return
        val desired = SettingsPrefs.getPlayerInterfaceStyle(this)
        findViewById<View>(R.id.playerFragmentContainer).setBackgroundColor(
            if (desired == SettingsPrefs.PlayerInterfaceStyle.AppleMusic) Color.TRANSPARENT else Color.BLACK,
        )
        val existing = supportFragmentManager.findFragmentById(R.id.playerFragmentContainer)
        val expectedClass = fragmentClassForStyle(desired)
        if (existing != null && existing::class.java == expectedClass) {
            mountedStyle = desired
            return
        }
        mountedStyle = desired
        val fragment: Fragment = when (desired) {
            SettingsPrefs.PlayerInterfaceStyle.Classic -> ClassicPlayerFragment()
            SettingsPrefs.PlayerInterfaceStyle.AppleMusic -> AppleMusicPlayerFragment()
        }
        val tx = supportFragmentManager.beginTransaction()
            .setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out)
            .replace(R.id.playerFragmentContainer, fragment, desired.key)
        if (allowStateLoss) {
            tx.commitAllowingStateLoss()
        } else {
            tx.commit()
        }
    }

    private fun fragmentClassForStyle(style: SettingsPrefs.PlayerInterfaceStyle): Class<out Fragment> =
        when (style) {
            SettingsPrefs.PlayerInterfaceStyle.Classic -> ClassicPlayerFragment::class.java
            SettingsPrefs.PlayerInterfaceStyle.AppleMusic -> AppleMusicPlayerFragment::class.java
        }

    companion object {
        internal const val EXTRA_LISTEN_TOGETHER_ROOM_ID =
            "cn.partialy.pm.extra.LISTEN_TOGETHER_ROOM_ID"
        private const val EXTRA_SHEET_TRANSITION =
            "cn.partialy.pm.extra.SHEET_TRANSITION"
        private const val SHEET_ENTER_DURATION_MS = 480L
        private const val SHEET_EXIT_DURATION_MS = 440L
        private const val SHEET_EXIT_MIN_DURATION_MS = 180L

        fun createLaunchIntent(context: Context): Intent =
            Intent(context, PlayerActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }

        fun start(context: Context) {
            val intent = createLaunchIntent(context).apply {
                putExtra(EXTRA_SHEET_TRANSITION, true)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            AppActivityTransitions.startPlayerSheet(context, intent)
        }

        fun startFromMiniCover(
            context: Context,
            coverView: ImageView,
            miniCardView: View? = null,
            decorViews: List<View> = emptyList(),
        ) {
            if (!ThemeConfigRepository.isCoverLinkageAllowed(context)) {
                start(context)
                return
            }
            val spec = PlayerCoverTransitionSpec.captureFrom(
                coverView = coverView,
                miniCardView = miniCardView,
                decorViews = decorViews,
            )
            if (spec != null && context is Activity && ValueAnimator.areAnimatorsEnabled()) {
                PlayerCoverTransitionSpec.onMiniHostLiftOff(coverView, miniCardView, decorViews)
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
                putExtra(EXTRA_SHEET_TRANSITION, true)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            AppActivityTransitions.startPlayerSheet(context, intent)
        }
    }
}
