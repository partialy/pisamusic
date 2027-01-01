package cn.partialy.pm.activity

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.core.view.isInvisible
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityLocalMainBinding
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.localmain.LocalLibraryFragment
import cn.partialy.pm.ui.localmain.LocalMainHost
import cn.partialy.pm.ui.localmain.LocalMainMiniPlayerController
import cn.partialy.pm.ui.localmain.LocalToolsFragment
import cn.partialy.pm.ui.localmedia.LocalMediaMatchFragment
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.navigation.HyperOsSpringSlideTransitionSpec
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/**
 * 纯本地模式独立宿主 Activity：
 * - 曲库（[LocalLibraryFragment]）合并浏览本地导入与已完成下载，通过「更多 → 设置」打开 [LocalToolsFragment]，同页保留曲库状态与底部迷你播放器
 * - 复用 [HomeMiniPlayerBinder] 打开内嵌播放器与 [cn.partialy.pm.ui.dialog.PlayerQueueBottomSheet]
 * - 重连过程不停止 MusicService，保持本地播放不断流
 */
@AndroidEntryPoint
class LocalMainActivity : BaseActivity(), LocalMainHost {

    override val defaultActivityTransitionEnabled: Boolean = false

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private lateinit var binding: ActivityLocalMainBinding
    private lateinit var miniPlayerController: LocalMainMiniPlayerController
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null
    private var imeBinding: PmImeBindingHandle? = null

    private var toolsOpen = false
    private var toolsProgress = 0f
    private var toolsAnimator: ValueAnimator? = null
    private var transitionScrimView: View? = null
    private var reconnectInProgress: Boolean = false
    private var lastBackPressMs: Long = 0L
    private var localModeReason: String? = null

    override val bottomContentInsetFlow: StateFlow<Int>
        get() = miniPlayerController.bottomContentInsetFlow

    override fun onCreate(savedInstanceState: Bundle?) {
        toolsOpen = savedInstanceState?.getInt(STATE_CURRENT_PAGE) == STATE_TOOLS
        binding = ActivityLocalMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)

        // 确保进程重建后仍处于显式本地模式
        runtimeConfigManager.enterLocalMode()
        localModeReason = intent.getStringExtra(EXTRA_LOCAL_MODE_REASON)

        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !isNight, lightNavigationBarIcons = !isNight)

        miniPlayerController = LocalMainMiniPlayerController(binding).apply { attach() }

        mountFragmentsIfNeeded()
        settlePage()

        miniPlayerBinder = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@LocalMainActivity)
        }

        imeBinding = binding.localMainRoot.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = PmImeAnimationStrategy.ANIMATED_PADDING,
            onSystemBarsChanged = miniPlayerController::applyInsets,
            onInsetsApplied = { _, ime -> miniPlayerController.onImeStateChanged(ime) },
            onFrameUpdate = { ime -> miniPlayerController.onImeStateChanged(ime) },
        )

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (closeLocalMediaMatchTasks()) return
                    if (toolsOpen || toolsAnimator != null) {
                        setToolsOpen(false)
                        return
                    }
                    if (findLibraryFragment()?.handleBackPressed() == true) return
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastBackPressMs <= BACK_EXIT_WINDOW_MS) {
                        moveTaskToBack(true)
                    } else {
                        lastBackPressMs = now
                        PmMessage.info(this@LocalMainActivity, R.string.local_main_press_back_again)
                    }
                }
            },
        )

        loveManager.preloadFromDiskAsync()
        playlistCollectionManager.preloadIndexFromDiskAsync()
        musicController.ensurePlaybackService()

        showLocalModeNoticeIfNeeded()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        runtimeConfigManager.enterLocalMode()
        localModeReason = intent.getStringExtra(EXTRA_LOCAL_MODE_REASON)
        showLocalModeNoticeIfNeeded()
    }

    override fun onPostResume() {
        super.onPostResume()
        openPlayerFromLaunchIntent()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_CURRENT_PAGE, if (toolsOpen) STATE_TOOLS else 0)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        imeBinding?.dispose()
        imeBinding = null
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        cancelPageTransition()
        detachScrim()
        HyperOsSpringSlideTransitionSpec.resetView(binding.localToolsContainer)
        HyperOsSpringSlideTransitionSpec.resetView(binding.localLibraryContainer)
        miniPlayerController.release()
        super.onDestroy()
    }

    override fun requestReconnect() {
        if (reconnectInProgress || isFinishing || isDestroyed) return
        reconnectInProgress = true
        SplashActivity.startReconnect(this)
        finish()
    }

    override fun setToolsOpen(open: Boolean) {
        if (toolsOpen == open) return
        toolsOpen = open
        lastBackPressMs = 0L
        if (open) {
            findLibraryFragment()?.dismissPopups()
            findToolsFragment()?.refreshFromHost()
        }
        transitionPage()
    }

    override fun notifyLocalLibraryMutated() {
        findLibraryFragment()?.reloadLocalLibrary()
    }

    override fun openLocalMediaMatchTasks(jobId: String?): Boolean {
        val fm = supportFragmentManager
        if (fm.isStateSaved || isFinishing || isDestroyed || isEmbeddedPlayerOpen()) return false
        if (fm.findFragmentById(R.id.localMediaMatchContainer) != null) return true
        findLibraryFragment()?.dismissPopups()
        lastBackPressMs = 0L
        cancelPageTransition()
        fm.beginTransaction()
            .add(R.id.localMediaMatchContainer, LocalMediaMatchFragment.newInstance(jobId))
            .commitNow()
        settlePage()
        return true
    }

    override fun closeLocalMediaMatchTasks(): Boolean {
        val fm = supportFragmentManager
        val page = fm.findFragmentById(R.id.localMediaMatchContainer) ?: return false
        if (!fm.isStateSaved) {
            fm.beginTransaction().remove(page).commitNow()
            settlePage()
        }
        return true
    }

    private fun mountFragmentsIfNeeded() {
        val fm = supportFragmentManager
        val tx = fm.beginTransaction()
        var changed = false
        if (fm.findFragmentByTag(TAG_LIBRARY) == null) {
            tx.add(R.id.localLibraryContainer, LocalLibraryFragment(), TAG_LIBRARY)
            changed = true
        }
        if (fm.findFragmentByTag(TAG_TOOLS) == null) {
            tx.add(R.id.localToolsContainer, LocalToolsFragment(), TAG_TOOLS)
            changed = true
        }
        if (changed) tx.commitNow()
    }

    private fun transitionPage() = with(binding) {
        cancelPageTransition()
        val target = if (toolsOpen) 1f else 0f
        val startEased = toolsProgress
        val pageWidth = localContentBackdrop.width
        if (startEased == target || !ValueAnimator.areAnimatorsEnabled() || pageWidth <= 0) {
            settlePage()
            return@with
        }
        val durationMs = if (toolsOpen) {
            HyperOsSpringSlideTransitionSpec.enterDurationMs
        } else {
            HyperOsSpringSlideTransitionSpec.exitDurationMs
        }
        localLibraryContainer.isInvisible = false
        localToolsContainer.isInvisible = false
        attachScrimBelowTools(HyperOsSpringSlideTransitionSpec.resolveScrimAlphaForEased(startEased))
        renderPageFrame(startEased, pageWidth)
        updatePageAccessibility()
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val raw = anim.animatedValue as Float
                val spring = HyperOsSpringSlideTransitionSpec.evaluateSpringProgress(raw)
                val eased = (startEased + (target - startEased) * spring).coerceIn(0f, 1f)
                renderPageFrame(eased, pageWidth)
                miniPlayerController.notifyBackdropChanged()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (toolsAnimator === animation) {
                        toolsAnimator = null
                        if (toolsProgress == target) settlePage()
                    }
                }
            })
        }
        toolsAnimator = animator
        animator.start()
    }

    private fun cancelPageTransition() {
        val animator = toolsAnimator
        toolsAnimator = null
        animator?.cancel()
    }

    private fun renderPageFrame(eased: Float, pageWidth: Int) = with(binding) {
        toolsProgress = eased.coerceIn(0f, 1f)
        HyperOsSpringSlideTransitionSpec.applyEasedFrame(
            frontView = localToolsContainer,
            backView = localLibraryContainer,
            easedProgress = toolsProgress,
            containerWidthPx = pageWidth,
        )
        updateScrimAlpha(HyperOsSpringSlideTransitionSpec.resolveScrimAlphaForEased(toolsProgress))
    }

    private fun settlePage() = with(binding) {
        toolsProgress = if (toolsOpen) 1f else 0f
        detachScrim()
        HyperOsSpringSlideTransitionSpec.resetView(localToolsContainer)
        HyperOsSpringSlideTransitionSpec.resetView(localLibraryContainer)
        val mediaMatchOpen = supportFragmentManager.findFragmentById(R.id.localMediaMatchContainer) != null
        localLibraryContainer.isInvisible = toolsOpen || mediaMatchOpen
        localToolsContainer.isInvisible = !toolsOpen || mediaMatchOpen
        localMediaMatchContainer.isInvisible = !mediaMatchOpen
        updatePageAccessibility()
        miniPlayerController.notifyBackdropChanged()
    }

    private fun attachScrimBelowTools(initialAlpha: Float) {
        val backdrop = binding.localContentBackdrop
        val scrim = transitionScrimView ?: View(this).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }.also { transitionScrimView = it }
        (scrim.parent as? ViewGroup)?.removeView(scrim)
        val toolsIndex = backdrop.indexOfChild(binding.localToolsContainer)
        if (toolsIndex >= 0) {
            backdrop.addView(
                scrim,
                toolsIndex,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            scrim.alpha = initialAlpha.coerceIn(0f, 1f)
            scrim.visibility = View.VISIBLE
        }
    }

    private fun updateScrimAlpha(alpha: Float) {
        transitionScrimView?.alpha = alpha.coerceIn(0f, 1f)
    }

    private fun detachScrim() {
        val scrim = transitionScrimView ?: return
        scrim.alpha = 0f
        (scrim.parent as? ViewGroup)?.removeView(scrim)
    }

    private fun updatePageAccessibility() = with(binding) {
        localLibraryContainer.importantForAccessibility = if (toolsOpen || localLibraryContainer.isInvisible) {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
        localToolsContainer.importantForAccessibility = if (toolsOpen && !localToolsContainer.isInvisible) {
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
    }

    private fun showLocalModeNoticeIfNeeded() {
        val reason = localModeReason?.takeIf { it.isNotBlank() } ?: return
        localModeReason = null
        binding.root.post {
            if (!isFinishing && !isDestroyed) {
                PmMessage.warning(this, getString(R.string.main_local_mode_entered))
            }
        }
    }

    private fun findLibraryFragment(): LocalLibraryFragment? =
        supportFragmentManager.findFragmentByTag(TAG_LIBRARY) as? LocalLibraryFragment

    private fun findToolsFragment(): LocalToolsFragment? =
        supportFragmentManager.findFragmentByTag(TAG_TOOLS) as? LocalToolsFragment

    companion object {
        private const val STATE_TOOLS = 1
        private const val TAG_LIBRARY = "local_library"
        private const val TAG_TOOLS = "local_tools"
        private const val STATE_CURRENT_PAGE = "cn.partialy.pm.state.LOCAL_MAIN_TAB"
        private const val EXTRA_LOCAL_MODE_REASON = "cn.partialy.pm.extra.LOCAL_MODE_REASON"
        private const val BACK_EXIT_WINDOW_MS = 2_000L

        fun start(context: Context, localModeReason: String? = null) {
            val intent = Intent(context, LocalMainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (!localModeReason.isNullOrBlank()) {
                    putExtra(EXTRA_LOCAL_MODE_REASON, localModeReason)
                }
            }
            context.startActivity(intent)
        }
    }
}
