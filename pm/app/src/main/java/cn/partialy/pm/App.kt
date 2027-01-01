package cn.partialy.pm

import android.app.Application
import cn.partialy.pm.ui.banner.PmNotificationBanner
import cn.partialy.pm.ui.dialog.PmLoadingDialog
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.overlay.PmOverlayRuntime
import androidx.appcompat.app.AppCompatDelegate
import cn.partialy.pm.customsource.model.CustomSourceLimits
import cn.partialy.pm.logging.PmLogger
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.logging.cleanup.LogRetentionManager
import cn.partialy.pm.logging.migration.LegacyLogMigrator
import cn.partialy.pm.logging.upload.LogUploadRepository
import cn.partialy.pm.logging.upload.LogUploadScheduler
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.auth.TokenManager
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.player.source.PlaybackSourceStateStore.LoadingKind
import cn.partialy.pm.utils.DownloadManager
import cn.partialy.pm.utils.GlobalExceptionHandler
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jaudiotagger.tag.TagOptionSingleton
import javax.inject.Inject

@HiltAndroidApp
@androidx.media3.common.util.UnstableApi
class App : Application(), coil.ImageLoaderFactory {

    override fun newImageLoader(): coil.ImageLoader =
        cn.partialy.pm.utils.imagecache.PmImageCache.imageLoader(this)

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Inject
    lateinit var configManager: ConfigManager

    @Inject
    lateinit var serviceDiscoveryManager: cn.partialy.pm.network.discovery.ServiceDiscoveryManager

    @Inject lateinit var loveManager: cn.partialy.pm.utils.loveUtil.LoveManager
    @Inject lateinit var pmLogger: PmLogger
    @Inject lateinit var legacyLogMigrator: LegacyLogMigrator
    @Inject lateinit var logRetentionManager: LogRetentionManager
    @Inject lateinit var logUploadRepository: LogUploadRepository
    @Inject lateinit var requestCacheManager: cn.partialy.pm.network.cache.RequestCacheManager
    @Inject lateinit var kgRepository: KgRepository
    @Inject lateinit var localMediaMatchScheduler: cn.partialy.pm.localmedia.LocalMediaMatchScheduler
    @Inject lateinit var localMediaMaintenance: cn.partialy.pm.localmedia.LocalMediaMaintenance
    @Inject lateinit var imSessionCoordinator: cn.partialy.pm.im.ImSessionCoordinator
    @Inject lateinit var notificationRepository: cn.partialy.pm.notification.NotificationRepository
    @Inject lateinit var musicController: cn.partialy.pm.player.MusicController
    @Inject lateinit var songRecognitionFloatingOverlayController: cn.partialy.pm.recognition.SongRecognitionFloatingOverlayController

    private var startedActivityCount = 0
    private var appLaunchBroadcastRequested = false

    override fun onCreate() {
        // 隔离 UID 仅运行脚本 Service；禁止 Hilt 注入及任何主进程初始化。
        // Application.onCreate 本身为空；主进程仍正常调用 Hilt 生成的 super。
        if (android.os.Process.isIsolated()) return
        super.onCreate()
        cn.partialy.pm.ui.adaptive.PmActivityEmbedding.initialize(this)
        cn.partialy.pm.ui.adaptive.PmScreenOrientationController.install(this)
        TagOptionSingleton.getInstance().isAndroid = true
        MusicSourceRuntime.bind(configManager::getRuntimeBootstrapState, configManager::isLocalMode)
        serviceDiscoveryManager.prepareCachedOriginSync()
        configManager.restoreCachedRuntimeIfNeeded()
        loveManager.preloadFromDiskAsync()
        PmOverlayRuntime.init(this)
        PmMessage.init(this)
        PmNotificationBanner.init(this)
        PmLoadingDialog.init(this)
        songRecognitionFloatingOverlayController.init()
        registerPlaybackForegroundLifecycle()
        observePlaybackSourceLoading()
        cn.partialy.pm.conceptvip.ui.ConceptVipBannerDispatcher.install(this)
        cn.partialy.pm.ui.im.ImMessageBannerDispatcher.install(this, imSessionCoordinator)
        cn.partialy.pm.ui.player.theme.pkg.ThemePackageRepository.install(this)
        cn.partialy.pm.ui.dialog.GuestPlaybackQuotaDialog.install(this)
        TokenManager.init(this)
        imSessionCoordinator.initializeForCurrentAccount()
        AccountSessionStore.onLibraryAccountChanged {
            cn.partialy.pm.playlistcover.PlaylistCoverWork.request(this, replace = true)
            val session = AccountSessionStore.read(this)
            val token = session.token.ifBlank { null }
            imSessionCoordinator.onAccountChanged(session.user.id.takeIf { session.loggedIn })
            configManager.refreshUserPermissionsInBackground(token)
            if (session.loggedIn && !configManager.isLocalMode()) {
                appScope.launch {
                    runCatching { notificationRepository.refreshSummary() }
                }
            }
            logUploadRepository.cancelPendingForAccountSwitch()
            val policy = pmLogger.policyStore.current()
            logUploadRepository.syncAutoUploadWindow(session.loggedIn && policy.isAutoUploadEffective())
            LogUploadScheduler.syncWithPolicy(this, policy, session.loggedIn)
        }
        cn.partialy.pm.playlistcover.PlaylistCoverWork.request(this, replace = true)
        SettingsPrefs.applyAutoAudioCacheIfNeeded(this)
        AppCompatDelegate.setDefaultNightMode(
            SettingsPrefs.toNightMode(SettingsPrefs.getThemeMode(this)),
        )
        GlobalExceptionHandler.init(this, BuildConfig.DEBUG)
        PmLoggerRuntime.bind(pmLogger, this)
        cn.partialy.pm.customsource.CustomSourceDiagnostics.bind {
            val scope=PmLoggerRuntime.currentAccountScopeOrGuest()
            val sink:(cn.partialy.pm.customsource.CustomSourceDiagnosticEvent)->Unit={ event ->
                pmLogger.log(
                    category=cn.partialy.pm.logging.LogCategory.SYSTEM,
                    level=if(event.outcome=="failed")cn.partialy.pm.logging.LogLevel.WARN else cn.partialy.pm.logging.LogLevel.INFO,
                    eventName="custom_source_operation",
                    fields=mapOf("action" to event.action,"versionFingerprint" to event.versionFingerprint),
                    trace=cn.partialy.pm.logging.trace.TraceContext(event.traceId,event.traceId),
                    outcome=event.outcome,source=when(event.source){"tx"->"qq";"mg"->"migu";else->event.source},
                    durationMs=event.durationMs,errorCode=event.errorCode,accountScope=scope,
                )
            }
            sink
        }
        bindLoggingPolicyRuntime()
        legacyLogMigrator.startAsync()
        logRetentionManager.scheduleMaintenance()
        cn.partialy.pm.network.cache.RequestCacheMaintenanceScheduler.onAppStartup(
            this,
            requestCacheManager,
            appScope,
        )
        DownloadManager.getInstance(applicationContext)
        appScope.launch { kgRepository.fetchDfidOnStartup() }
        appScope.launch {
            try { localMediaMaintenance.collectOrphans(24L * 60 * 60 * 1000) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { android.util.Log.w("LocalMediaMatch","孤儿词图回收未完成") }
        }
        appScope.launch {
            runCatching { localMediaMatchScheduler.restore() }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                android.util.Log.w("LocalMediaMatch", "词图任务恢复调度失败: ${it.javaClass.simpleName}")
            }
        }
    }

    private fun observePlaybackSourceLoading() {
        appScope.launch(Dispatchers.Main.immediate) {
            val loading = musicController.playbackSourceLoading
            loading.distinctUntilChangedBy { it?.id }.collectLatest { request ->
                if (request == null) return@collectLatest
                suspend fun showLoading() {
                    delay(200L)
                    if (loading.value?.id != request.id) return
                    val initialText = if (request.usesCustomSource) {
                        R.string.pm_loading_message
                    } else {
                        R.string.pm_source_loading_message
                    }
                    val shown = CompletableDeferred<Unit>()
                    val handle = PmMessage.persistentLoading(initialText) { shown.complete(Unit) }
                    try {
                        loading.map { it?.takeIf { current -> current.id == request.id }?.phase }
                            .filterNotNull()
                            .distinctUntilChanged()
                            .collectLatest phaseChanged@{ phase ->
                                PmMessage.updatePersistentLoading(handle, initialText)
                                val slowText = when (phase.kind) {
                                    LoadingKind.CUSTOM_SOURCE -> {
                                        shown.await()
                                        delay(5_000L)
                                        R.string.pm_custom_source_slow_message
                                    }
                                    LoadingKind.KUGOU_FALLBACK -> {
                                        delay(3_000L - phase.startedAt.elapsedNow().inWholeMilliseconds)
                                        R.string.pm_kugou_fallback_slow_message
                                    }
                                    LoadingKind.SOURCE -> return@phaseChanged
                                }
                                val current = loading.value
                                if (current?.id == request.id && current.phase == phase) {
                                    PmMessage.updatePersistentLoading(handle, slowText)
                                }
                            }
                    } finally {
                        handle.dismiss()
                    }
                }
                if (request.usesCustomSource) {
                    withTimeoutOrNull(CustomSourceLimits.TIMEOUT_MS) { showLoading() }
                } else {
                    showLoading()
                }
            }
        }
    }

    @androidx.media3.common.util.UnstableApi
    private fun registerPlaybackForegroundLifecycle() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: android.app.Activity) {
                val previous = startedActivityCount
                startedActivityCount += 1
                if (previous == 0) {
                    val coldLaunch = !appLaunchBroadcastRequested
                    appLaunchBroadcastRequested = true
                    musicController.onAppForeground(isColdLaunch = coldLaunch)
                    songRecognitionFloatingOverlayController.onAppForegroundChanged(true)
                    if (!coldLaunch) {
                        cn.partialy.pm.network.cache.RequestCacheMaintenanceScheduler.onAppForeground(
                            requestCacheManager,
                            appScope,
                        )
                    }
                }
            }

            override fun onActivityStopped(activity: android.app.Activity) {
                startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
                if (startedActivityCount == 0) {
                    songRecognitionFloatingOverlayController.onAppForegroundChanged(false)
                    cn.partialy.pm.network.cache.RequestCacheMaintenanceScheduler.onAppBackground(
                        requestCacheManager,
                        appScope,
                    )
                }
            }

            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) = Unit
            override fun onActivityResumed(activity: android.app.Activity) = Unit
            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        })
    }

    private fun bindLoggingPolicyRuntime() {
        pmLogger.setOnEventEnqueuedListener { event ->
            val policy = pmLogger.policyStore.current()
            if (!policy.isAutoUploadEffective()) return@setOnEventEnqueuedListener
            val modPolicy = policy.policyFor(event.category)
            if (!modPolicy.enabled || !modPolicy.autoUploadEnabled) return@setOnEventEnqueuedListener
            if (event.level.priority < modPolicy.autoUploadMinLevel.priority) return@setOnEventEnqueuedListener
            if (modPolicy.trigger == "periodic") return@setOnEventEnqueuedListener
            val loggedIn = AccountSessionStore.read(this).loggedIn
            if (loggedIn) {
                LogUploadScheduler.scheduleErrorTriggered(this, policy, loggedIn = true)
            }
        }
        appScope.launch {
            configManager.runtimeChanges.collectLatest { state ->
                val policy = state.loggingPolicy
                pmLogger.policyStore.update(policy)
                val loggedIn = AccountSessionStore.read(this@App).loggedIn
                logUploadRepository.syncAutoUploadWindow(loggedIn && policy.isAutoUploadEffective())
                LogUploadScheduler.syncWithPolicy(this@App, policy, loggedIn)
                cn.partialy.pm.network.cache.RequestCacheMaintenanceScheduler.schedulePeriodic(
                    this@App,
                    requestCacheManager.currentCleanupIntervalMinutes(),
                )
            }
        }
    }
}
