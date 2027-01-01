package cn.partialy.pm.activity.base

import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.PlaybackSettingsFragment
import cn.partialy.pm.activity.PlayerLaunchRequest
import cn.partialy.pm.activity.ServiceInterceptActivity
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.model.AndroidStartupRequest
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.PlaybackUiEvent
import cn.partialy.pm.ui.adaptive.PmActivityDrawer
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.home.MainStartupCoordinator.Companion.isCurrentlyLocked
import cn.partialy.pm.ui.home.MainStartupCoordinator.Companion.isServiceUnavailable
import cn.partialy.pm.ui.home.MainStartupCoordinator.Companion.lockedMessage
import cn.partialy.pm.ui.home.MiniPlayerPageTransition
import cn.partialy.pm.ui.home.StartupAgreementPrefs
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.player.PlayerOverlayFragment
import java.lang.ref.WeakReference
import cn.partialy.pm.util.DeviceInfoCollector
import cn.partialy.pm.utils.ServerDevicePrefs
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.loveUtil.LoveManager
import dagger.hilt.android.AndroidEntryPoint
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext

@AndroidEntryPoint
open class BaseActivity : AppCompatActivity() {

    @Inject
    lateinit var loveManager: LoveManager

    @Inject
    lateinit var musicController: MusicController

    @Inject
    lateinit var runtimeConfigManager: ConfigManager

    @Inject
    internal lateinit var baseListenTogetherManager: ListenTogetherManager

    internal var miniPlayerPage: MiniPlayerPageTransition? = null
        private set
    private var miniPlayerPageId: String? = null
    private var restoredActivity = false
    private var activityDrawer: PmActivityDrawer? = null
    protected val isInActivityDrawer: Boolean
        get() = activityDrawer != null
    internal fun isHostInActivityDrawer(): Boolean = isInActivityDrawer
    private var embeddedPlayerAnchorRef: WeakReference<View>? = null
    private var embeddedPlayerBackCallback: OnBackPressedCallback? = null
    private var embeddedPlayerOccluded: Boolean = false
    private var playerLaunchConsumed = false
    private val embeddedPlayerOcclusionListeners = LinkedHashSet<(Boolean) -> Unit>()
    protected open val allowGlobalLandscapeImmersive: Boolean = true
    private var lastGlobalLandscapeImmersiveApplied: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState?.getBoolean(STATE_PLAYER_LAUNCH_CONSUMED) == true) {
            consumePlayerLaunchIntent()
        }
        restoredActivity = savedInstanceState != null
        miniPlayerPageId = savedInstanceState?.getString(STATE_MINI_PLAYER_PAGE)
        syncLandscapeImmersiveFullscreen()
        observePlaybackUiEvents()
    }

    protected fun setDrawerContentView(
        view: View,
        savedInstanceState: Bundle?,
        drawerWidth: PmAdaptiveMetrics.ActivityDrawerWidth = PmAdaptiveMetrics.ActivityDrawerWidth.Default,
        onDrawerEntered: (() -> Unit)? = null,
    ) {
        if (!resources.getBoolean(R.bool.pm_activity_drawer)) {
            setContentView(view)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val still = R.anim.pm_drawer_window_still
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, still, still)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, still, still)
        }
        val shell = PmActivityDrawer(
            context = this,
            content = view,
            onDismissRequested = { onBackPressedDispatcher.onBackPressed() },
            widthSpec = drawerWidth,
        )
        activityDrawer = shell
        setContentView(shell)
        shell.enter(animate = savedInstanceState == null, onEntered = onDrawerEntered)
    }

    protected fun updateActivityDrawerWidth(drawerWidth: PmAdaptiveMetrics.ActivityDrawerWidth) {
        activityDrawer?.updateWidth(drawerWidth)
    }

    protected fun setSecondaryPageContentView(savedInstanceState: Bundle?, createPage: () -> Fragment) {
        val container = FrameLayout(this).apply { id = R.id.secondaryActivityFragmentContainer }
        setDrawerContentView(container, savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val page = supportFragmentManager.findFragmentById(container.id) as? PmSecondaryPageFragment
                if (page?.onSecondaryBackPressed() != true) finish()
            }
        })
        if (supportFragmentManager.findFragmentById(container.id) == null) {
            supportFragmentManager.beginTransaction().replace(container.id, createPage()).commitNow()
        }
    }

    internal fun bindMiniPlayerPage(
        card: View,
        companionsProvider: () -> List<MiniPlayerPageTransition.CompanionTarget> = { emptyList() },
        bounceOnEnter: Boolean = true,
        cardRestingYProvider: () -> Float = { card.translationY },
        cardVisibleProvider: () -> Boolean = { true },
    ): MiniPlayerPageTransition {
        val pageId = miniPlayerPageId ?: UUID.randomUUID().toString().also { miniPlayerPageId = it }
        return MiniPlayerPageTransition(
            activity = this,
            card = card,
            pageId = pageId,
            restored = restoredActivity,
            companionsProvider = companionsProvider,
            bounceOnEnter = bounceOnEnter,
            cardRestingYProvider = cardRestingYProvider,
            cardVisibleProvider = cardVisibleProvider,
        ).also {
            miniPlayerPage = it
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        miniPlayerPageId?.let { outState.putString(STATE_MINI_PLAYER_PAGE, it) }
        outState.putBoolean(STATE_PLAYER_LAUNCH_CONSUMED, playerLaunchConsumed)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        playerLaunchConsumed = false
    }

    protected fun openPlayerFromLaunchIntent() {
        if (!PlayerLaunchRequest.isPending(intent)) return
        if (openEmbeddedPlayer(listenTogetherRoomId = PlayerLaunchRequest.roomId(intent), commitImmediately = true)) {
            consumePlayerLaunchIntent()
        }
    }

    protected fun consumePlayerLaunchIntent() {
        PlayerLaunchRequest.clear(intent)
        playerLaunchConsumed = true
    }

    override fun onStart() {
        // 旋转屏幕或系统重建时，FragmentManager 会在 super.onStart() 内查找容器 View。
        val overlay = embeddedPlayerFragment()
        if (overlay != null) {
            val container = ensureEmbeddedPlayerContainer()
            val active = overlay.isExpandedOrMorphing()
            container.visibility = if (active) View.VISIBLE else View.GONE
            if (active) {
                attachEmbeddedPlayerBackCallback()
            } else {
                embeddedPlayerBackCallback?.isEnabled = false
            }
        }
        super.onStart()
    }

    override fun onResume() {
        super.onResume()
        syncLandscapeImmersiveFullscreen()
        revalidateRestoredRuntimeIfNeeded()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            syncLandscapeImmersiveFullscreen()
        }
        embeddedPlayerFragment()?.takeIf { it.isExpandedOrMorphing() }?.onHostWindowFocusChanged(hasFocus)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val overlay = embeddedPlayerFragment()
        if (overlay != null && overlay.isExpandedOrMorphing() && overlay.dispatchHostTouchEvent(ev)) {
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

    fun isEmbeddedPlayerOpen(): Boolean = embeddedPlayerFragment()?.isExpandedOrMorphing() == true

    internal fun isEmbeddedPlayerOccluded(): Boolean = embeddedPlayerOccluded

    internal fun addEmbeddedPlayerOcclusionListener(listener: (Boolean) -> Unit) {
        embeddedPlayerOcclusionListeners.add(listener)
        listener(embeddedPlayerOccluded)
    }

    internal fun removeEmbeddedPlayerOcclusionListener(listener: (Boolean) -> Unit) {
        embeddedPlayerOcclusionListeners.remove(listener)
    }

    internal fun notifyEmbeddedPlayerOcclusionChanged(occluded: Boolean) {
        if (embeddedPlayerOccluded == occluded) return
        embeddedPlayerOccluded = occluded
        onEmbeddedPlayerOcclusionChanged(occluded)
        for (listener in embeddedPlayerOcclusionListeners.toList()) {
            listener(occluded)
        }
    }

    protected open fun onEmbeddedPlayerOcclusionChanged(occluded: Boolean) = Unit

    fun dismissEmbeddedPlayer(immediate: Boolean = false): Boolean {
        val overlay = embeddedPlayerFragment() ?: return false
        if (!overlay.isExpandedOrMorphing()) return false
        overlay.requestDismiss(immediate = immediate)
        return true
    }

    internal fun temporaryScreenOrientation(): SettingsPrefs.ScreenOrientationMode? =
        embeddedPlayerFragment()?.activeScreenOrientation()

    protected open fun resolveDefaultEmbeddedPlayerAnchor(): View? =
        findViewById<View>(R.id.miniPlayerCard)?.takeIf { it.isShown }

    internal fun currentEmbeddedPlayerAnchor(): View? =
        embeddedPlayerAnchorRef?.get()?.takeIf {
            it.isAttachedToWindow && it.visibility != View.GONE && it.width > 0 && it.height > 0
        } ?: resolveDefaultEmbeddedPlayerAnchor()

    fun openEmbeddedPlayer(
        sourceAnchor: View? = null,
        listenTogetherRoomId: String? = null,
        commitImmediately: Boolean = false,
    ): Boolean {
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) return false
        val existing = embeddedPlayerFragment()
        if (sourceAnchor != null || existing?.isExpandedOrMorphing() != true) {
            embeddedPlayerAnchorRef = (sourceAnchor ?: resolveDefaultEmbeddedPlayerAnchor())?.let(::WeakReference)
        }
        val container = ensureEmbeddedPlayerContainer()
        container.visibility = View.VISIBLE
        container.bringToFront()
        attachEmbeddedPlayerBackCallback()
        if (existing != null) {
            existing.expandEmbedded(listenTogetherRoomId)
            return true
        }
        val transaction = supportFragmentManager.beginTransaction()
            .replace(
                R.id.pm_player_overlay_container,
                PlayerOverlayFragment.newEmbeddedInstance(listenTogetherRoomId),
                TAG_EMBEDDED_PLAYER,
            )
        if (commitImmediately) transaction.commitNow() else transaction.commit()
        return true
    }

    internal fun onEmbeddedPlayerCollapsed() {
        notifyEmbeddedPlayerOcclusionChanged(false)
        embeddedPlayerBackCallback?.isEnabled = false
        findViewById<View>(R.id.pm_player_overlay_container)?.visibility = View.GONE
    }

    internal fun onEmbeddedPlayerDismissed() {
        notifyEmbeddedPlayerOcclusionChanged(false)
        removeEmbeddedPlayerBackCallback()
        embeddedPlayerAnchorRef = null
        val fragment = embeddedPlayerFragment()
        if (fragment != null && !isDestroyed) {
            supportFragmentManager.beginTransaction()
                .remove(fragment)
                .commitAllowingStateLoss()
        }
        val contentRoot = findViewById<ViewGroup>(android.R.id.content) ?: return
        contentRoot.findViewById<View>(R.id.pm_player_overlay_container)?.let { container ->
            contentRoot.removeView(container)
        }
    }

    private fun embeddedPlayerFragment(): PlayerOverlayFragment? =
        supportFragmentManager.findFragmentByTag(TAG_EMBEDDED_PLAYER) as? PlayerOverlayFragment

    private fun ensureEmbeddedPlayerContainer(): FrameLayout {
        val contentRoot = findViewById<ViewGroup>(android.R.id.content)
        val existing = contentRoot.findViewById<FrameLayout>(R.id.pm_player_overlay_container)
        if (existing != null) {
            existing.bringToFront()
            return existing
        }
        return FrameLayout(this).apply {
            id = R.id.pm_player_overlay_container
            elevation = 64f * resources.displayMetrics.density
            isClickable = false
            isFocusable = false
            contentRoot.addView(
                this,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
    }

    private fun attachEmbeddedPlayerBackCallback() {
        val existing = embeddedPlayerBackCallback
        if (existing != null) {
            existing.isEnabled = true
            return
        }
        val callback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val overlay = embeddedPlayerFragment()
                if (overlay != null && overlay.isExpandedOrMorphing()) {
                    overlay.handleHostBackPressed()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        }
        embeddedPlayerBackCallback = callback
        onBackPressedDispatcher.addCallback(this, callback)
    }

    private fun removeEmbeddedPlayerBackCallback() {
        embeddedPlayerBackCallback?.remove()
        embeddedPlayerBackCallback = null
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncLandscapeImmersiveFullscreen()
    }

    internal fun isGlobalLandscapeImmersiveActive(): Boolean =
        allowGlobalLandscapeImmersive &&
            SettingsPrefs.isLandscapeImmersiveFullscreenEnabled(this) &&
            cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics.isLandscape(this) &&
            !cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics.isTablet(this)

    fun syncLandscapeImmersiveFullscreen() {
        if (!allowGlobalLandscapeImmersive || isDestroyed) return
        val shouldImmersive = isGlobalLandscapeImmersiveActive()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && shouldImmersive) {
            val lp = window.attributes
            if (lp.layoutInDisplayCutoutMode != WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES) {
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                window.attributes = lp
            }
        }

        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (shouldImmersive) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else if (lastGlobalLandscapeImmersiveApplied) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }

        val changed = lastGlobalLandscapeImmersiveApplied != shouldImmersive
        lastGlobalLandscapeImmersiveApplied = shouldImmersive
        if (changed) {
            ViewCompat.requestApplyInsets(window.decorView)
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        miniPlayerPage?.onResumed()
    }

    override fun onEnterAnimationComplete() {
        super.onEnterAnimationComplete()
        miniPlayerPage?.onWindowEntered()
    }

    override fun onPause() {
        miniPlayerPage?.onPaused()
        super.onPause()
    }

    override fun onDestroy() {
        embeddedPlayerOcclusionListeners.clear()
        removeEmbeddedPlayerBackCallback()
        embeddedPlayerAnchorRef = null
        activityDrawer?.cancelAnimations()
        activityDrawer = null
        miniPlayerPage?.release()
        miniPlayerPage = null
        super.onDestroy()
    }

    private fun revalidateRestoredRuntimeIfNeeded() {
        if (this is ServiceInterceptActivity || this is cn.partialy.pm.activity.LocalMainActivity) return
        if (runtimeConfigManager.isLocalMode() || runtimeConfigManager.hasFreshBootstrapInProcess()) return
        lifecycleScope.launch {
            val startupData = try {
                withContext(Dispatchers.IO) {
                    val session = AccountSessionStore.read(this@BaseActivity)
                    val request = AndroidStartupRequest(
                        device = DeviceInfoCollector.build(this@BaseActivity),
                        agreementVersion = StartupAgreementPrefs.readAcceptedVersion(this@BaseActivity),
                    )
                    runtimeConfigManager.revalidateRestoredRuntimeIfNeeded(
                        request = request,
                        bearerToken = session.token.takeIf { session.loggedIn },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (error.isServiceUnavailable() && !isFinishing && !isDestroyed) {
                    val apiError = error as? ConfigManager.ApiException
                    ServiceInterceptActivity.startForServiceUnavailable(
                        activity = this@BaseActivity,
                        message = error.message ?: getString(R.string.startup_unavailable_title),
                        code = apiError?.code ?: -233,
                    )
                }
                null
            } ?: return@launch

            ServerDevicePrefs.saveReportIdentity(
                this@BaseActivity,
                startupData.device.id,
                startupData.device.messageToken,
            )
            if (startupData.device.isCurrentlyLocked() && !isFinishing && !isDestroyed) {
                ServiceInterceptActivity.startForDeviceLocked(
                    activity = this@BaseActivity,
                    report = startupData.device,
                    message = startupData.device.lockedMessage(this@BaseActivity),
                )
            }
        }
    }

    private fun observePlaybackUiEvents() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                musicController.playbackEvents.collect { event ->
                    when (event) {
                        is PlaybackUiEvent.NetworkPoorPaused -> showNetworkPoorPausedDialog()
                        is PlaybackUiEvent.AutoSwitched -> showAutoSwitchedDialog(event)
                        is PlaybackUiEvent.NoAvailableSource -> cn.partialy.pm.ui.message.PmMessage.error(
                            this@BaseActivity,
                            event.message,
                        )
                    }
                }
            }
        }
    }

    private fun showNetworkPoorPausedDialog() {
        PmMinimalDialog.show(
            context = this,
            message = getString(R.string.playback_link_failed_message),
            cancelText = getString(R.string.dialog_i_know),
            confirmText = getString(R.string.playback_link_failed_open_settings),
            onConfirm = { PlaybackSettingsFragment.start(this, highlightFailureHandling = true) },
        )
    }

    private fun showAutoSwitchedDialog(event: PlaybackUiEvent.AutoSwitched) {
        val label = when (event.mode) {
            SettingsPrefs.AutoSwitchListMode.Local -> getString(R.string.network_list_local)
            SettingsPrefs.AutoSwitchListMode.Cached -> getString(R.string.network_list_cached)
            SettingsPrefs.AutoSwitchListMode.Downloaded -> getString(R.string.network_list_downloaded)
            SettingsPrefs.AutoSwitchListMode.Off -> getString(R.string.network_list_local)
        }
        PmMinimalDialog.show(
            context = this,
            message = getString(R.string.network_switched_list, label),
            confirmText = getString(R.string.dialog_i_know),
            singleButton = true,
        )
    }

    protected open val defaultActivityTransitionEnabled: Boolean = true

    override fun finish() {
        val shell = activityDrawer
        if (shell != null) {
            if (isFinishing || isDestroyed) return
            (currentFocus as? EditText)?.let { PmImeActions.hide(it) }
            shell.close(::finishWithTransition)
            return
        }
        if (miniPlayerPage?.finish(::finishWithTransition) != true) finishWithTransition()
    }

    @Suppress("DEPRECATION")
    private fun finishWithTransition() {
        super.finish()
        if (isInActivityDrawer) {
            overridePendingTransition(R.anim.pm_drawer_window_still, R.anim.pm_drawer_window_still)
        } else {
            applyFinishTransition()
        }
    }

    protected open fun applyFinishTransition() {
        if (defaultActivityTransitionEnabled) {
            AppActivityTransitions.applyBack(this)
        }
    }

    private companion object {
        const val STATE_MINI_PLAYER_PAGE = "cn.partialy.pm.state.MINI_PLAYER_PAGE"
        const val STATE_PLAYER_LAUNCH_CONSUMED = "cn.partialy.pm.state.PLAYER_LAUNCH_CONSUMED"
        const val TAG_EMBEDDED_PLAYER = "cn.partialy.pm.tag.EMBEDDED_PLAYER"
    }
}
