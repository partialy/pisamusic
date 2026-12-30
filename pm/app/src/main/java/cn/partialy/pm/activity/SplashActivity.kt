package cn.partialy.pm.activity

import android.animation.ValueAnimator
import android.app.Activity
import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.view.animation.DecelerateInterpolator
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivitySplashRefreshedBinding
import cn.partialy.pm.model.AndroidStartupRequest
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.home.MainStartupCoordinator.Companion.isCurrentlyLocked
import cn.partialy.pm.ui.home.MainStartupCoordinator.Companion.isServiceUnavailable
import cn.partialy.pm.ui.home.MainStartupCoordinator.Companion.lockedMessage
import cn.partialy.pm.ui.home.StartupAgreementPrefs
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.splash.RefreshedSplashViewController
import cn.partialy.pm.ui.splash.SplashThemePalettes
import cn.partialy.pm.util.DeviceInfoCollector
import cn.partialy.pm.utils.ServerDevicePrefs
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.loveUtil.LoveManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import javax.inject.Inject

/**
 * 原生启动页：焕新 Lottie 品牌区 + 三层椭圆柔光背景，状态栏隐藏。
 * 结合 SWR 服务发现缓存优先，在单次 `POST /api/config/v2/startup` 内完成必须配置拉取与启动上下文聚合：
 * - 若返回 `-233` 或设备封禁 `locked`，立即跳转全屏 [ServiceInterceptActivity]；
 * - 否则立即进入 [MainActivity]，由 [MainStartupCoordinator] 消费内存快照零等待按需弹窗。
 */
@SuppressLint("CustomSplashScreen")
@AndroidEntryPoint
class SplashActivity : AppCompatActivity() {

    private var refreshedController: RefreshedSplashViewController? = null
    private var refreshedShownAtElapsedMs = 0L
    private var hasNavigated = false
    private var bootstrapRequested = false
    private var bootstrapJob: Job? = null
    private var pendingScanLink: String? = null
    private var localModeButtonJob: Job? = null
    private var openingMain = false

    @Inject
    lateinit var configManager: ConfigManager

    @Inject
    lateinit var loveManager: LoveManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        captureScanLink(intent)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideStatusBar()

        setupRefreshedSplash()

        val isReconnect = intent.getBooleanExtra(EXTRA_RECONNECT, false)
        if (!isReconnect && SettingsPrefs.isLocalModePriorityEnabled(this)) {
            enterLocalModeImmediately(localModeReason = null, skipMinDisplay = true)
        } else {
            tryBootstrap()
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (intent.getBooleanExtra(EXTRA_RECONNECT, false)) {
                        enterLocalModeImmediately(
                            localModeReason = getString(R.string.splash_local_mode_manual_reason),
                            skipMinDisplay = true,
                        )
                    } else {
                        finish()
                    }
                }
            },
        )
    }

    private fun setupRefreshedSplash() {
        refreshedShownAtElapsedMs = SystemClock.elapsedRealtime()
        val binding = ActivitySplashRefreshedBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val scheme = SettingsPrefs.getSplashColorScheme(this)
        val palette = SplashThemePalettes.forScheme(scheme)
        val session = AccountSessionStore.read(this)
        val avatarUrl = if (session.loggedIn) {
            val raw = session.user.avatarUrl.ifBlank { session.user.avatar }.trim()
            configManager.resolveSystemUrl(raw)
        } else {
            null
        }
        refreshedController = RefreshedSplashViewController(
            binding = binding,
            palette = palette,
            isNight = isNightMode(),
            session = session,
            avatarUrl = avatarUrl,
            onEnterLocalModeClick = {
                enterLocalModeImmediately(
                    localModeReason = getString(R.string.splash_local_mode_manual_reason),
                    skipMinDisplay = true,
                )
            },
        ).also { it.startAnimations() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureScanLink(intent)
    }

    override fun onDestroy() {
        localModeButtonJob?.cancel()
        refreshedController?.release()
        refreshedController = null
        super.onDestroy()
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun hideStatusBar() {
        val isNight = isNightMode()
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.statusBars())
            isAppearanceLightNavigationBars = !isNight
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun tryBootstrap() {
        if (bootstrapRequested || hasNavigated) return
        bootstrapRequested = true

        bootstrapJob = lifecycleScope.launch {
            if (hasNavigated) return@launch
            configManager.beginOnlineStartup()
            scheduleLocalModeButtonIfNeeded()

            runCatching {
                withTimeout(SPLASH_BOOTSTRAP_TIMEOUT_MS) {
                    withContext(Dispatchers.IO) {
                        val session = AccountSessionStore.read(this@SplashActivity)
                        val request = AndroidStartupRequest(
                            device = DeviceInfoCollector.build(this@SplashActivity),
                            agreementVersion = StartupAgreementPrefs.readAcceptedVersion(this@SplashActivity),
                        )
                        configManager.executeStartupBootstrap(
                            request = request,
                            bearerToken = session.token.takeIf { session.loggedIn },
                        )
                    }
                }
            }.onSuccess { startupData ->
                if (hasNavigated) return@onSuccess
                ServerDevicePrefs.saveReportIdentity(
                    this@SplashActivity,
                    startupData.device.id,
                    startupData.device.messageToken,
                )
                if (startupData.device.isCurrentlyLocked()) {
                    hasNavigated = true
                    cancelLocalModeButton()
                    ServiceInterceptActivity.startForDeviceLocked(
                        activity = this@SplashActivity,
                        report = startupData.device,
                        message = startupData.device.lockedMessage(this@SplashActivity),
                    )
                    return@onSuccess
                }
                hasNavigated = true
                cancelLocalModeButton()
                startMainActivity()
            }.onFailure { error ->
                if (hasNavigated) return@onFailure
                when {
                    error.isServiceUnavailable() -> {
                        hasNavigated = true
                        cancelLocalModeButton()
                        val apiError = error as? ConfigManager.ApiException
                        ServiceInterceptActivity.startForServiceUnavailable(
                            activity = this@SplashActivity,
                            message = error.message ?: getString(R.string.startup_unavailable_title),
                            code = apiError?.code ?: -233,
                        )
                    }

                    error is TimeoutCancellationException -> {
                        enterLocalModeImmediately(getString(R.string.splash_server_connection_failed))
                    }

                    else -> {
                        enterLocalModeImmediately(
                            error.message ?: getString(R.string.splash_server_connection_failed),
                        )
                    }
                }
            }
        }
    }

    private fun scheduleLocalModeButtonIfNeeded() {
        if (hasNavigated) return
        if (localModeButtonJob?.isActive == true) return
        localModeButtonJob = lifecycleScope.launch {
            delay(LOCAL_MODE_BUTTON_DELAY_MS)
            if (!hasNavigated && !isFinishing && !isDestroyed) {
                showLocalModeBox(true)
            }
        }
    }

    private fun cancelLocalModeButton() {
        localModeButtonJob?.cancel()
        localModeButtonJob = null
        showLocalModeBox(false)
    }

    private fun showLocalModeBox(show: Boolean) {
        refreshedController?.showLocalModeBox(show)
    }

    private fun enterLocalModeImmediately(
        localModeReason: String?,
        skipMinDisplay: Boolean = false,
    ) {
        if (hasNavigated) return
        hasNavigated = true
        cancelLocalModeButton()
        // 立即失效本轮配置，防止取消/超时后的迟到请求恢复在线状态。
        configManager.enterLocalMode()
        bootstrapJob?.cancel()
        if (!isFinishing && !isDestroyed) {
            startLocalMainActivity(localModeReason, skipMinDisplay = skipMinDisplay)
        }
    }

    private fun startLocalMainActivity(
        localModeReason: String?,
        skipMinDisplay: Boolean = false,
    ) {
        if (openingMain) return
        openingMain = true
        lifecycleScope.launch {
            try {
                loveManager.awaitPreloaded()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                openingMain = false
                hasNavigated = false
                showErrorDialog(e.message ?: "收藏数据读取失败")
                return@launch
            }
            if (!skipMinDisplay && ValueAnimator.areAnimatorsEnabled()) {
                val elapsedMs = SystemClock.elapsedRealtime() - refreshedShownAtElapsedMs
                val remainingMs = REFRESHED_MIN_DISPLAY_MS - elapsedMs
                if (remainingMs > 0L) {
                    delay(remainingMs)
                }
            }
            LocalMainActivity.start(
                context = this@SplashActivity,
                localModeReason = localModeReason,
            )
            pendingScanLink = null
            finish()
        }
    }

    private fun showErrorDialog(message: String) {
        if (isFinishing || isDestroyed) return
        PmMinimalDialog.show(
            context = this,
            title = getString(R.string.startup_error_title),
            message = message,
            confirmText = getString(R.string.dialog_ok),
            singleButton = true,
            cancelable = false,
            onConfirm = { finishAffinity() },
        )
    }

    private fun captureScanLink(intent: Intent?) {
        intent?.dataString?.trim()?.takeIf { it.isNotEmpty() }?.let { pendingScanLink = it }
    }

    private fun startMainActivity(
        localModeReason: String? = null,
        skipMinDisplay: Boolean = false,
    ) {
        if (openingMain) return
        openingMain = true
        lifecycleScope.launch {
            try {
                loveManager.awaitPreloaded()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                openingMain = false
                hasNavigated = false
                showErrorDialog(e.message ?: "收藏数据读取失败")
                return@launch
            }
            if (!skipMinDisplay && ValueAnimator.areAnimatorsEnabled()) {
                val elapsedMs = SystemClock.elapsedRealtime() - refreshedShownAtElapsedMs
                val remainingMs = REFRESHED_MIN_DISPLAY_MS - elapsedMs
                if (remainingMs > 0L) {
                    delay(remainingMs)
                }
            }
            MainActivity.start(
                context = this@SplashActivity,
                localModeReason = localModeReason,
                scanLink = pendingScanLink,
            )
            pendingScanLink = null
            finish()
        }
    }

    companion object {
        private const val EXTRA_RECONNECT = "cn.partialy.pm.extra.RECONNECT"

        fun startReconnect(activity: Activity) {
            activity.startActivity(Intent(activity, SplashActivity::class.java).apply {
                putExtra(EXTRA_RECONNECT, true)
            })
        }

        private const val LOCAL_MODE_BUTTON_DELAY_MS = 3_000L
        private const val SPLASH_BOOTSTRAP_TIMEOUT_MS = 10_000L
        private const val REFRESHED_MIN_DISPLAY_MS = 1_400L
    }
}
