package cn.partialy.pm.activity

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import androidx.activity.addCallback
import androidx.annotation.OptIn
import androidx.core.view.doOnPreDraw
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.player.PlayerBehindScaleCoordinator
import cn.partialy.pm.ui.player.PlayerOverlayFragment
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.AndroidEntryPoint
import kotlin.math.roundToLong

/**
 * 播放页外部入口薄壳 Activity（通知栏 PendingIntent / NFC / DeepLink / 跨任务拉起）。
 * App 内部点击 MiniPlayer 与播放页入口统一通过 [cn.partialy.pm.activity.base.BaseActivity.openEmbeddedPlayer]
 * 以单 Activity 多 Fragment + 果冻弹开方式挂载 [PlayerOverlayFragment]。
 */
@AndroidEntryPoint
class PlayerActivity : BaseDownloadActivity() {
    override val defaultActivityTransitionEnabled: Boolean = false

    private var finishedImmediatelyWithoutTransition: Boolean = false
    private var useSheetTransition: Boolean = false
    private var sheetAnimator: ValueAnimator? = null
    private var sheetExitRunning: Boolean = false
    private val sheetInterpolator = PathInterpolator(0.25f, 0.25f, 0.30f, 1.0f)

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

            if (supportFragmentManager.findFragmentById(R.id.playerFragmentContainer) == null) {
                val roomId = intent.getStringExtra(EXTRA_LISTEN_TOGETHER_ROOM_ID)
                supportFragmentManager.beginTransaction()
                    .replace(
                        R.id.playerFragmentContainer,
                        PlayerOverlayFragment.newStandaloneInstance(roomId),
                        TAG_STANDALONE_OVERLAY,
                    )
                    .commitNow()
            }
            if (savedInstanceState == null && useSheetTransition) {
                playSheetEnterAnimation()
            }

            onBackPressedDispatcher.addCallback(this) {
                if (overlayFragment()?.handleHostBackPressed() != true) {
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
        overlayFragment()?.onHostNewIntent(intent)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (sheetExitRunning) return true
        if (overlayFragment()?.dispatchHostTouchEvent(ev) == true) {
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

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        overlayFragment()?.onHostWindowFocusChanged(hasFocus)
    }

    override fun onPause() {
        if (isFinishing) {
            overlayFragment()?.pauseActiveRendering()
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

    internal fun finishStandaloneImmediately() {
        sheetAnimator?.cancel()
        sheetAnimator = null
        PlayerBehindScaleCoordinator.restoreImmediate()
        finishedImmediatelyWithoutTransition = true
        super.finish()
        overridePendingTransition(0, 0)
    }

    override fun finish() {
        if (finishedImmediatelyWithoutTransition) {
            overlayFragment()?.pauseActiveRendering()
            PlayerBehindScaleCoordinator.restoreImmediate()
            super.finish()
            overridePendingTransition(0, 0)
            return
        }
        if (sheetExitRunning) return
        if (overlayFragment()?.onHostFinishRequested() == true) {
            return
        }
        if (useSheetTransition) {
            playSheetExitAnimation()
            return
        }
        overlayFragment()?.pauseActiveRendering()
        PlayerBehindScaleCoordinator.restoreImmediate()
        super.finish()
        overridePendingTransition(0, 0)
    }

    override fun temporaryScreenOrientation(): SettingsPrefs.ScreenOrientationMode? =
        overlayFragment()?.activeScreenOrientation()

    private fun overlayFragment(): PlayerOverlayFragment? =
        supportFragmentManager.findFragmentById(R.id.playerFragmentContainer) as? PlayerOverlayFragment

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
                        if (sheetAnimator === animation) sheetAnimator = null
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
        overlayFragment()?.pauseActiveRendering()
        val container = findViewById<View>(R.id.playerFragmentContainer)
        val h = container?.height?.takeIf { it > 0 }?.toFloat()
            ?: resources.displayMetrics.heightPixels.toFloat()
        val startY = container?.translationY?.coerceIn(0f, h) ?: 0f
        if (container == null || !ValueAnimator.areAnimatorsEnabled() || startY >= h - 0.5f) {
            PlayerBehindScaleCoordinator.restoreImmediate()
            finishStandaloneImmediately()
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
                    if (sheetAnimator === animation) sheetAnimator = null
                    if (!cancelled) {
                        PlayerBehindScaleCoordinator.restoreImmediate()
                        finishStandaloneImmediately()
                    }
                }
            })
            start()
        }
    }

    companion object {
        internal const val EXTRA_LISTEN_TOGETHER_ROOM_ID =
            "cn.partialy.pm.extra.LISTEN_TOGETHER_ROOM_ID"
        private const val EXTRA_SHEET_TRANSITION =
            "cn.partialy.pm.extra.SHEET_TRANSITION"
        private const val TAG_STANDALONE_OVERLAY = "standalone_player_overlay"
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
