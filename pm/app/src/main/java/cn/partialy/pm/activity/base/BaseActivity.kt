package cn.partialy.pm.activity.base

import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.PlaybackSettingsActivity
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
import cn.partialy.pm.ui.player.PlayerBehindScaleCoordinator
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
    protected open val allowGlobalLandscapeImmersive: Boolean = true
    private var lastGlobalLandscapeImmersiveApplied: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoredActivity = savedInstanceState != null
        miniPlayerPageId = savedInstanceState?.getString(STATE_MINI_PLAYER_PAGE)
        syncLandscapeImmersiveFullscreen()
        observePlaybackUiEvents()
        observePlaybackSourceLoading()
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
    }

    override fun onResume() {
        super.onResume()
        syncLandscapeImmersiveFullscreen()
        PlayerBehindScaleCoordinator.onHostActivityResumed(this)
        revalidateRestoredRuntimeIfNeeded()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            syncLandscapeImmersiveFullscreen()
        }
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
        activityDrawer?.cancelAnimations()
        activityDrawer = null
        miniPlayerPage?.release()
        miniPlayerPage = null
        super.onDestroy()
    }

    private fun revalidateRestoredRuntimeIfNeeded() {
        if (this is ServiceInterceptActivity) return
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

    private fun observePlaybackSourceLoading() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                musicController.playbackSourceLoading.collectLatest { request ->
                    if (request == null) return@collectLatest
                    delay(200L)
                    if (musicController.playbackSourceLoading.value?.id != request.id) return@collectLatest
                    val handle = cn.partialy.pm.ui.message.PmMessage.loading(
                        this@BaseActivity, getText(R.string.pm_source_loading_message),
                    )
                    try {
                        awaitCancellation()
                    } finally {
                        handle.dismiss()
                    }
                }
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
            onConfirm = { PlaybackSettingsActivity.start(this, highlightFailureHandling = true) },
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
    }
}
