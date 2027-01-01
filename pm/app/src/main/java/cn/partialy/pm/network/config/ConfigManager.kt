package cn.partialy.pm.network.config

import android.util.Log
import android.content.Context
import android.os.SystemClock
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.sync.SyncPrefs
import dagger.hilt.android.qualifiers.ApplicationContext
import cn.partialy.pm.utils.ServerDevicePrefs
import cn.partialy.pm.utils.DeviceIdentityKey
import cn.partialy.pm.util.DeviceInfoCollector
import cn.partialy.pm.model.AccountEmailCodeResult
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.model.AboutInfo
import cn.partialy.pm.model.AccountAuthResult
import cn.partialy.pm.model.AccountAvatarUploadToken
import cn.partialy.pm.model.AccountAvatarUploadTokenRequest
import cn.partialy.pm.model.AccountCodeLoginRequest
import cn.partialy.pm.model.AccountEmailCodeRequest
import cn.partialy.pm.model.AccountPhoneCodeRequest
import cn.partialy.pm.model.AccountProfilePhoneCodeRequest
import cn.partialy.pm.model.AccountPasswordLoginRequest
import cn.partialy.pm.model.AccountPasswordChangeRequest
import cn.partialy.pm.model.AccountPasswordResetRequest
import cn.partialy.pm.model.AccountProfileEmailCodeRequest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import cn.partialy.pm.network.auth.formatAccountBanMessage
import cn.partialy.pm.model.AccountRegisterRequest
import cn.partialy.pm.model.AccountUser
import cn.partialy.pm.model.AgreementInfo
import cn.partialy.pm.model.AndroidStartupData
import cn.partialy.pm.model.AndroidStartupRequest
import cn.partialy.pm.model.AndroidStartupResponse
import cn.partialy.pm.model.BatchDownloadPolicy
import cn.partialy.pm.model.BootstrapConfigData
import cn.partialy.pm.model.BootstrapEndpoints
import cn.partialy.pm.model.BootstrapUserPermissions
import cn.partialy.pm.model.DeviceReportRequest
import cn.partialy.pm.model.DeviceReportResult
import cn.partialy.pm.model.DynamicConfigInfo
import cn.partialy.pm.model.SyncChangeInput
import cn.partialy.pm.sync.pushWithSortParts
import cn.partialy.pm.model.SyncChangesResult
import cn.partialy.pm.model.SyncPushRequest
import cn.partialy.pm.model.SyncPushResult
import cn.partialy.pm.model.UpdateInfo
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.listening.ListeningBatchRequest
import cn.partialy.pm.listening.ListeningBatchResult
import cn.partialy.pm.listening.ListeningSummary
import cn.partialy.pm.network.discovery.ServiceDiscoveryManager
import cn.partialy.pm.network.discovery.ServiceDiscoverySnapshot
import cn.partialy.pm.network.gateway.GatewaySignRuntime
import cn.partialy.pm.ui.drawer.NoOpSidebarMenuCache
import cn.partialy.pm.ui.drawer.SidebarMenuRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import cn.partialy.pm.logging.LogPolicyMapper
import cn.partialy.pm.logging.LogPolicySnapshot
import cn.partialy.pm.model.BootstrapMusicSources
import cn.partialy.pm.player.source.PlaybackSourcePolicySnapshot
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.HttpException

@Singleton
class ConfigManager @Inject constructor(
    private val systemApiService: SystemApiService,
    private val serviceDiscoveryManager: ServiceDiscoveryManager,
    private val startupSnapshotStore: StartupSnapshotStore,
    private val bootstrapRuntimeCache: BootstrapRuntimeCache,
    private val sidebarMenuRepository: SidebarMenuRepository,
    @ApplicationContext private val appContext: Context? = null,
) {
    constructor(
        systemApiService: SystemApiService,
        serviceDiscoveryManager: ServiceDiscoveryManager,
        startupSnapshotStore: StartupSnapshotStore = StartupSnapshotStore(),
    ) : this(
        systemApiService,
        serviceDiscoveryManager,
        startupSnapshotStore,
        NoOpBootstrapRuntimeCache(),
        SidebarMenuRepository(NoOpSidebarMenuCache()),
    )

    constructor(
        systemApiService: SystemApiService,
        serviceDiscoveryManager: ServiceDiscoveryManager,
    ) : this(
        systemApiService,
        serviceDiscoveryManager,
        StartupSnapshotStore(),
        NoOpBootstrapRuntimeCache(),
        SidebarMenuRepository(NoOpSidebarMenuCache()),
    )
    class ApiException(
        val code: Int,
        override val message: String,
        val httpStatus: Int? = null,
        val errorKey: String = "",
        val retryAfterSeconds: Int = 0,
    ) : RuntimeException(message)

    data class RuntimeEndpoints(
        val kgBaseUrl: String,
        val wyBaseUrl: String,
        val proxyBaseUrl: String,
        val kwBaseUrl: String,
        val kgSongUrl: String,
        val wySongUrl: String,
        val wySongUrlV1: String,
        val msBaseUrl: String = UNAVAILABLE_MUSIC_BASE,
        val kgLiteBaseUrl: String = UNAVAILABLE_MUSIC_BASE,
    )

    data class RuntimeGatewaySign(
        val secret: String,
        val asValue: String,
    )

    data class RuntimeBootstrapState(
        val endpoints: RuntimeEndpoints,
        val gatewaySign: RuntimeGatewaySign,
        val gatewayEndpointPrefixes: Set<String>,
        val musicServiceSources: Set<String> = emptySet(),
        val musicSources: BootstrapMusicSources? = null,
        val batchDownloadPolicy: BatchDownloadPolicy = BatchDownloadPolicy.DEFAULT,
        val downloadProtocolVersion: Int = 2,
        val userPermissions: BootstrapUserPermissions = BootstrapUserPermissions(),
        val nonVipQualityCount: Int = 1,
        val lowestQualityRouteEnabled: Boolean = false,
        val wyRealIp: String = cn.partialy.pm.network.cookie.WyCookieRepository.WY_LOGIN_REAL_IP,
        val playbackSourceFallback: PlaybackSourcePolicySnapshot = PlaybackSourcePolicySnapshot.DISABLED,
        val loggingPolicy: LogPolicySnapshot = LogPolicySnapshot(),
        val clientRequestCache: cn.partialy.pm.model.ClientRequestCachePolicy? = null,
    )

    internal data class RuntimeUrlTarget(
        val url: String,
        val state: RuntimeBootstrapState,
    )

    private val bootstrapMutex = Mutex()
    private val runtimeStateLock = Any()
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runtimeGeneration = 0L

    @Volatile
    private var localMode = false

    @Volatile
    private var startupBootstrapActive = false

    @Volatile
    private var processFreshBootstrapCompleted = false

    private val runtimeBootstrapState = MutableStateFlow(
        createUnavailableState(),
    )

    internal val runtimeChanges = runtimeBootstrapState.asStateFlow()

    init {
        GatewaySignRuntime.bind { runtimeBootstrapState.value }
    }

    internal fun getEndpoints(): RuntimeEndpoints = runtimeBootstrapState.value.endpoints
    internal fun getGatewaySign(): RuntimeGatewaySign = runtimeBootstrapState.value.gatewaySign
    internal fun captureRuntimeState(): RuntimeBootstrapState {
        val current = runtimeBootstrapState.value
        if (current.endpoints.kgBaseUrl == UNAVAILABLE_MUSIC_BASE && !localMode && !startupBootstrapActive) {
            restoreCachedRuntimeIfNeeded()
            return runtimeBootstrapState.value
        }
        return current
    }
    internal fun getRuntimeBootstrapState(): RuntimeBootstrapState = captureRuntimeState()
    fun getBatchDownloadPolicy(): BatchDownloadPolicy = captureRuntimeState().batchDownloadPolicy
    fun isRuntimeAvailable(): Boolean =
        runtimeBootstrapState.value.endpoints.kgBaseUrl != UNAVAILABLE_MUSIC_BASE ||
            runtimeBootstrapState.value.musicSources != null
    fun hasFreshBootstrapInProcess(): Boolean = processFreshBootstrapCompleted

    internal fun kgSongTarget(): RuntimeUrlTarget = runtimeTarget(RuntimeEndpoints::kgSongUrl)
    internal fun wySongTarget(): RuntimeUrlTarget = runtimeTarget(RuntimeEndpoints::wySongUrl)
    internal fun wySongV1Target(): RuntimeUrlTarget = runtimeTarget(RuntimeEndpoints::wySongUrlV1)
    internal fun kgApiTarget(path: String): RuntimeUrlTarget = runtimePathTarget(RuntimeEndpoints::kgBaseUrl, path)
    internal fun wyApiTarget(path: String): RuntimeUrlTarget = runtimePathTarget(RuntimeEndpoints::wyBaseUrl, path)

    fun beginOnlineStartup() = synchronized(runtimeStateLock) {
        runtimeGeneration++
        localMode = false
        startupBootstrapActive = true
        processFreshBootstrapCompleted = false
        bootstrapRuntimeCache.setExplicitLocalMode(false)
        runtimeBootstrapState.value = createUnavailableState(runtimeBootstrapState.value.loggingPolicy)
        startupSnapshotStore.clear()
        sidebarMenuRepository.setLocalMode(false)
    }

    fun enterLocalMode() = synchronized(runtimeStateLock) {
        runtimeGeneration++
        localMode = true
        startupBootstrapActive = false
        processFreshBootstrapCompleted = false
        bootstrapRuntimeCache.setExplicitLocalMode(true)
        runtimeBootstrapState.value = createUnavailableState(runtimeBootstrapState.value.loggingPolicy)
        startupSnapshotStore.clear()
        sidebarMenuRepository.setLocalMode(true)
    }

    fun isLocalMode(): Boolean = localMode

    /**
     * 进程跳过启动页恢复（如系统内存回收后重建 Activity / 唤醒 Service）时，
     * 在非主动本地模式下 0ms 同步恢复上次已校验的 Bootstrap 运行时地址与签名配置。
     */
    fun restoreCachedRuntimeIfNeeded(): Boolean {
        synchronized(runtimeStateLock) {
            if (localMode || startupBootstrapActive) return false
            if (isRuntimeAvailable()) return true
            if (bootstrapRuntimeCache.readExplicitLocalMode()) {
                localMode = true
                runtimeBootstrapState.value = createUnavailableState(runtimeBootstrapState.value.loggingPolicy)
                return false
            }
            val cached = bootstrapRuntimeCache.readBootstrap() ?: return false
            val state = runCatching { cached.toRuntimeBootstrapState() }.getOrNull() ?: return false
            serviceDiscoveryManager.prepareCachedOriginSync()
            runtimeBootstrapState.value = state
            return true
        }
    }

    /**
     * 若当前非本地模式且运行时地址仍为占位地址，先尝试缓存恢复，无缓存时串行拉取一次最新配置。
     */
    suspend fun ensureBootstrapReadyIfNeeded() {
        if (localMode) return
        if (isRuntimeAvailable()) return
        if (restoreCachedRuntimeIfNeeded()) return
        bootstrapMutex.withLock {
            if (localMode) return
            if (isRuntimeAvailable() || restoreCachedRuntimeIfNeeded()) return
            refreshBootstrapConfigLocked()
        }
    }

    private suspend fun <T> systemCall(fallbackMessage: String, block: suspend () -> T): T {
        return try {
            block()
        } catch (e: HttpException) {
            throw e.toApiException(fallbackMessage)
        }
    }

    private fun HttpException.toApiException(fallbackMessage: String): ApiException {
        val httpStatus = code()
        val parsed = response()?.errorBody()?.string()
            ?.takeIf { it.isNotBlank() }
            ?.let { raw -> runCatching { JSONObject(raw) }.getOrNull() }
        val apiCode = parsed?.optInt("code", httpStatus) ?: httpStatus
        val apiMessage = parsed?.optString("msg").orEmpty()
        val details = parsed?.optJSONObject("data")
        val banned = httpStatus == 403 && details?.optString("reason") == "ACCOUNT_BANNED"
        val restrictionMessage = if (banned && appContext != null) {
            formatAccountBanMessage(appContext, details?.optLong("banExpiresAt")?.takeIf { it > 0 })
        } else null
        val message = restrictionMessage ?: apiMessage.ifBlank {
            message().takeIf { it.isNotBlank() } ?: fallbackMessage
        }
        val errorKey = if (banned) "ACCOUNT_BANNED" else parsed?.optString("errorKey").orEmpty()
        return ApiException(apiCode, message, httpStatus, errorKey, parsed?.optInt("retryAfterSeconds") ?: 0)
    }

    suspend fun refreshServiceDiscovery(): ServiceDiscoverySnapshot = serviceDiscoveryManager.refresh()

    /** 将服务端相对资源地址绑定到当前 discovery origin，拒绝明文或非法外部地址。 */
    fun resolveSystemUrl(raw: String): String? {
        val value = raw.trim()
        if (value.isBlank()) return null
        val absoluteUrl = value.toHttpUrlOrNull()
        if (absoluteUrl != null) {
            return when {
                absoluteUrl.isHttps -> absoluteUrl.toString()
                absoluteUrl.scheme == "http" -> {
                    if (BuildConfig.DEBUG) {
                        absoluteUrl.toString()
                    } else {
                        absoluteUrl.newBuilder()
                            .scheme("https")
                            .build()
                            .toString()
                    }
                }
                else -> null
            }
        }
        if (!value.startsWith('/')) return null
        return runCatching { serviceDiscoveryManager.resolveAssetUrl(value) }.getOrNull()
    }

    suspend fun refreshBootstrapConfig() = bootstrapMutex.withLock {
        refreshBootstrapConfigLocked()
    }

    private suspend fun refreshBootstrapConfigLocked() {
        val attemptGeneration = onlineRuntimeGeneration()
        val discoverySnapshot = refreshServiceDiscovery()
        val rawBootstrapPath = discoverySnapshot.document.desktop.bootstrapPath.trimStart('/')
        val bootstrapPath = if (rawBootstrapPath == "api/config/bootstrap") {
            "api/config/v2/bootstrap"
        } else {
            rawBootstrapPath
        }
        val response = systemCall("配置下发失败") {
            systemApiService.getBootstrapConfig(bootstrapPath)
        }
        if (BuildConfig.DEBUG) {
            runCatching {
                Log.d("ConfigManager", "获取到启动 bootstrap 配置:\n$response")
            }
        }
        if (!response.success || response.code != 0) {
            throw ApiException(response.code, response.msg.ifBlank { "配置下发失败" })
        }
        publishBootstrapData(discoverySnapshot, attemptGeneration, response.data)
    }

    /**
     * SWR 聚合冷启动：
     * 1. 优先使用缓存服务发现 origin 直接发起 POST /api/config/v2/startup（0ms 发现等待）；
     * 2. 若无缓存或请求在网络层失败，同步刷新服务发现选健康节点后重试；
     * 3. 原子发布 bootstrap 运行时配置，把聚合结果暂存到 [StartupSnapshotStore]，并后台静默刷新服务发现。
     */
    suspend fun executeStartupBootstrap(
        request: AndroidStartupRequest,
        bearerToken: String?,
        refreshDiscoveryInBackground: Boolean = true,
    ): AndroidStartupData = bootstrapMutex.withLock {
        executeStartupBootstrapLocked(
            request = request,
            bearerToken = bearerToken,
            refreshDiscoveryInBackground = refreshDiscoveryInBackground,
            saveSnapshotForNotices = true,
        )
    }

    /** 首页主动刷新直接消费返回值，沿用当前运行时配置直到新快照发布。 */
    suspend fun refreshStartupBootstrap(
        request: AndroidStartupRequest,
        bearerToken: String?,
    ): AndroidStartupData = bootstrapMutex.withLock {
        val attemptGeneration = onlineRuntimeGeneration()
        val discoverySnapshot = serviceDiscoveryManager.currentSnapshot()
        val account = permissionRequestAccount()
        val response = requestStartup(request, bearerToken)
        applyStartupResponse(discoverySnapshot, attemptGeneration, response, account, bearerToken)
    }

    /**
     * 进程跳过启动页恢复（如后台回收后直接重建 Activity）时的静默校验：
     * - 只在当前进程尚未完成新鲜校验、未处于主动本地模式且非启动页冷启动流程时执行；
     * - 更新最新 bootstrap 缓存，并返回 [AndroidStartupData] 供调用方校验设备封禁与 `-233` 停服状态；
     * - 不写入 [StartupSnapshotStore]，避免后台切回时重复弹出公告/更新引导。
     */
    suspend fun revalidateRestoredRuntimeIfNeeded(
        request: AndroidStartupRequest,
        bearerToken: String?,
        saveSnapshotForNotices: Boolean = false,
    ): AndroidStartupData? {
        if (localMode || startupBootstrapActive || processFreshBootstrapCompleted) return null
        val now = SystemClock.elapsedRealtime()
        if (lastRestoredRevalidateFailureAt != 0L && now - lastRestoredRevalidateFailureAt < 15_000L) {
            return null
        }
        return bootstrapMutex.withLock {
            if (localMode || startupBootstrapActive || processFreshBootstrapCompleted) {
                return@withLock null
            }
            val lockedNow = SystemClock.elapsedRealtime()
            if (lastRestoredRevalidateFailureAt != 0L && lockedNow - lastRestoredRevalidateFailureAt < 15_000L) {
                return@withLock null
            }
            try {
                val data = executeStartupBootstrapLocked(
                    request = request,
                    bearerToken = bearerToken,
                    refreshDiscoveryInBackground = true,
                    saveSnapshotForNotices = saveSnapshotForNotices,
                )
                lastRestoredRevalidateFailureAt = 0L
                data
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                lastRestoredRevalidateFailureAt = SystemClock.elapsedRealtime()
                throw error
            }
        }
    }

    private suspend fun executeStartupBootstrapLocked(
        request: AndroidStartupRequest,
        bearerToken: String?,
        refreshDiscoveryInBackground: Boolean,
        saveSnapshotForNotices: Boolean,
    ): AndroidStartupData {
        val attemptGeneration = onlineRuntimeGeneration()
        val account = permissionRequestAccount()
        val cachedSnapshot = serviceDiscoveryManager.prepareCachedOriginForStartup()
        var usedSnapshot = cachedSnapshot ?: refreshServiceDiscovery()
        var hitCache = cachedSnapshot != null

        val response = try {
            requestStartup(request, bearerToken)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            // 若命中了服务停用(-233)等明确业务错误，或本轮已使用最新 discovery，直接向上抛出。
            if (!hitCache || (error is ApiException && error.code == -233)) {
                throw error
            }
            usedSnapshot = refreshServiceDiscovery()
            hitCache = false
            requestStartup(request, bearerToken)
        }

        val data = applyStartupResponse(usedSnapshot, attemptGeneration, response, account, bearerToken)
        if (saveSnapshotForNotices) {
            startupSnapshotStore.save(data)
        }

        if (hitCache && refreshDiscoveryInBackground) {
            backgroundScope.launch {
                runCatching { serviceDiscoveryManager.refresh() }
            }
        }
        return data
    }

    private fun onlineRuntimeGeneration(): Long = synchronized(runtimeStateLock) {
        check(!localMode) { "本地模式禁止刷新在线配置" }
        runtimeGeneration
    }

    private suspend fun requestStartup(
        request: AndroidStartupRequest,
        bearerToken: String?,
    ): AndroidStartupResponse {
        val authorization = bearerToken?.trim()?.takeIf { it.isNotEmpty() }?.let { "Bearer $it" }
        val initial = systemCall("启动配置读取失败") { systemApiService.androidStartup(authorization, request) }
        val challenge = initial.data?.device?.identityChallenge
        if (!initial.success || initial.code != 0 || challenge.isNullOrBlank()) return initial
        val signed = request.copy(device = signDeviceReport(request.device, challenge))
        val verified = systemCall("设备身份验证失败") { systemApiService.androidStartup(authorization, signed) }
        if (verified.success && verified.code == 0) check(!verified.data.device.instanceId.isNullOrBlank()) { "设备身份验证未完成" }
        return verified
    }

    private suspend fun applyStartupResponse(
        discoverySnapshot: ServiceDiscoverySnapshot,
        attemptGeneration: Long,
        response: AndroidStartupResponse,
        requestAccount: PermissionRequestAccount,
        bearerToken: String?,
    ): AndroidStartupData {
        if (!response.success || response.code != 0) {
            throw ApiException(response.code, response.msg.ifBlank { "启动配置读取失败" })
        }
        val mergedBootstrap = response.data.userPermissions?.let {
            response.data.bootstrap.copy(userPermissions = it)
        } ?: response.data.bootstrap
        publishBootstrapData(discoverySnapshot, attemptGeneration, mergedBootstrap)
        val account = response.data.account
        if (requestAccount.token == bearerToken?.trim()?.takeIf(String::isNotEmpty)) {
            purgeKlAutoIfDenied(
                requestAccount,
                account?.takeIf { it.status == "refreshed" }?.session?.user?.id,
                mergedBootstrap.userPermissions,
            )
        }
        sidebarMenuRepository.updateFromServer(response.data.sidebarMenu)
        return response.data
    }

    private val playbackPolicyRefreshMutex = Mutex()

    internal fun musicApiRouteTicket(): MusicApiRouteTicket =
        MusicApiRoutePolicy.ticket(getRuntimeBootstrapState().musicSources)

    internal fun requireMusicApiRouteCurrent(ticket: MusicApiRouteTicket) {
        if (ticket != musicApiRouteTicket()) throw CancellationException("音乐接口路由已切换")
    }

    internal suspend fun refreshMusicConfigFromHome() {
        if (localMode || !isRuntimeAvailable()) return
        playbackPolicyRefreshMutex.withLock {
            try {
                refreshUserPermissionsLocked(cn.partialy.pm.network.auth.TokenManager.getToken(), fromHome = true)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Keep last valid route on refresh failure. */ }
        }
    }
    private val accountRefreshMutex = Mutex()
    private val deviceReportMutex = Mutex()
    @Volatile
    private var lastRestoredRevalidateFailureAt = 0L

    internal suspend fun refreshPlaybackPolicyIfDue(token: String?, force: Boolean = false) {
        if (!force || localMode || !isRuntimeAvailable()) return
        playbackPolicyRefreshMutex.withLock {
            if (localMode || !isRuntimeAvailable()) return@withLock
            try { refreshUserPermissionsLocked(token) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { /* Keep last known policy; server still checks each request. */ }
        }
    }

    suspend fun refreshUserPermissions(bearerToken: String?) {
        if (localMode || !isRuntimeAvailable()) return
        playbackPolicyRefreshMutex.withLock {
            refreshUserPermissionsLocked(bearerToken)
        }
    }

    private suspend fun refreshUserPermissionsLocked(
        bearerToken: String?,
        fromHome: Boolean = false,
        requestAccount: PermissionRequestAccount = permissionRequestAccount(),
    ): BootstrapUserPermissions? {
        if (localMode || !isRuntimeAvailable()) return null
        val attemptGeneration = synchronized(runtimeStateLock) {
            if (localMode || !isRuntimeAvailable()) return null
            runtimeGeneration
        }
        val token = bearerToken?.trim()?.takeIf(String::isNotEmpty)
        if (requestAccount.token != token) return null
        val authorization = token?.let { "Bearer $it" }
        val response = systemCall("用户权限读取失败") {
            systemApiService.getUserPermissions(authorization)
        }
        if (!response.success || response.code != 0 || response.data == null) {
            throw ApiException(response.code, response.msg.ifBlank { "用户权限读取失败" })
        }
        val payload = response.data
        val nextPermissions = BootstrapUserPermissions(
            policyRevision = payload.policyRevision,
            playEnabled = payload.playEnabled,
            downloadEnabled = payload.downloadEnabled,
            modules = payload.modules,
            vipPrivileges = payload.vipPrivileges,
        )
        val nextFallback = payload.playbackSourceFallback?.let {
            PlaybackSourcePolicySnapshot.fromDto(it)
        }
        synchronized(AccountSessionStore.libraryBoundary) {
            if (requestAccount != permissionRequestAccount()) return null
            synchronized(runtimeStateLock) {
                if (localMode || runtimeGeneration != attemptGeneration) return null
                val current = runtimeBootstrapState.value
                val nextSources = payload.musicSources?.let { sources ->
                    if (fromHome) sources else sources.copy(
                        apiRouteMode = current.musicSources?.apiRouteMode,
                        apiRouteRevision = current.musicSources?.apiRouteRevision,
                    )
                } ?: current.musicSources
                val nextKgLiteBase = MusicSourceRuntime.serviceBaseUrl(
                    nextSources?.sources?.get("kg-lite")?.serviceBaseUrl,
                ) ?: UNAVAILABLE_MUSIC_BASE
                val nextEndpoints = current.endpoints.copy(kgLiteBaseUrl = nextKgLiteBase)
                runtimeBootstrapState.value = current.copy(
                    endpoints = nextEndpoints,
                    gatewayEndpointPrefixes = nextEndpoints.asUrlList()
                        .map(String::trim)
                        .filter(String::isNotEmpty)
                        .toSet(),
                    userPermissions = nextPermissions,
                    musicSources = nextSources,
                    nonVipQualityCount = payload.playbackQuality?.nonVipQualityCount?.takeIf { it in 1..5 } ?: current.nonVipQualityCount,
                    lowestQualityRouteEnabled = payload.playbackQuality?.lowestQualityRouteEnabled ?: current.lowestQualityRouteEnabled,
                    wyRealIp = payload.playbackQuality?.wyRealIp?.trim() ?: current.wyRealIp,
                    playbackSourceFallback = nextFallback ?: current.playbackSourceFallback,
                )
                bootstrapRuntimeCache.readBootstrap()?.let { cached ->
                    bootstrapRuntimeCache.saveBootstrap(
                        cached.copy(
                            userPermissions = nextPermissions,
                            musicSources = nextSources ?: cached.musicSources,
                            playbackQuality = payload.playbackQuality ?: cached.playbackQuality,
                            playbackSourceFallback = payload.playbackSourceFallback ?: cached.playbackSourceFallback,
                        ),
                    )
                }
            }
        }
        purgeKlAutoIfDenied(requestAccount, requestAccount.userId, nextPermissions)
        return nextPermissions
    }

    private fun permissionRequestAccount(): PermissionRequestAccount =
        synchronized(AccountSessionStore.libraryBoundary) {
            val session = appContext?.let(AccountSessionStore::read)?.takeIf { it.loggedIn }
            PermissionRequestAccount(AccountSessionStore.libraryGeneration, session?.user?.id, session?.token)
        }

    private suspend fun purgeKlAutoIfDenied(
        request: PermissionRequestAccount,
        confirmedUserId: String?,
        permissions: BootstrapUserPermissions?,
    ) {
        val enabled = permissions?.modules?.get("kl_auto")
        if (enabled != false || confirmedUserId == null) return
        val context = appContext ?: return
        withContext(Dispatchers.IO) {
            synchronized(AccountSessionStore.libraryBoundary) {
                if (request.shouldPurgeKlAuto(permissionRequestAccount(), confirmedUserId, enabled)) {
                    cn.partialy.pm.conceptvip.ConceptVipService.purgeAutoData(context)
                }
            }
        }
    }

    enum class KlAutoLiveCheckResult {
        ALLOWED,
        UNAUTHENTICATED,
        DENIED,
        UNKNOWN,
    }

    suspend fun verifyKlAutoLivePermission(bearerToken: String?): KlAutoLiveCheckResult {
        val clean = bearerToken?.trim().orEmpty()
        if (clean.isEmpty()) return KlAutoLiveCheckResult.UNAUTHENTICATED
        if (localMode || !isRuntimeAvailable()) return KlAutoLiveCheckResult.UNKNOWN
        return try {
            val requestAccount = permissionRequestAccount()
            val permissions = playbackPolicyRefreshMutex.withLock {
                refreshUserPermissionsLocked(clean, requestAccount = requestAccount)
            }
            when {
                permissions == null || requestAccount != permissionRequestAccount() -> KlAutoLiveCheckResult.UNKNOWN
                permissions.modules?.get("kl_auto") == false -> KlAutoLiveCheckResult.DENIED
                else -> KlAutoLiveCheckResult.ALLOWED
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: ApiException) {
            if (error.code == 401) KlAutoLiveCheckResult.UNAUTHENTICATED else KlAutoLiveCheckResult.UNKNOWN
        } catch (_: Exception) {
            KlAutoLiveCheckResult.UNKNOWN
        }
    }

    fun refreshUserPermissionsInBackground(bearerToken: String?) {
        if (localMode) return
        backgroundScope.launch {
            runCatching { refreshUserPermissions(bearerToken) }
        }
    }

    suspend fun refreshSidebarMenu() {
        if (localMode) return
        val account = permissionRequestAccount()
        val response = systemCall("侧栏菜单读取失败") {
            systemApiService.getSidebarMenu(account.token?.let { "Bearer $it" })
        }
        if (localMode || account != permissionRequestAccount()) return
        if (!response.success || response.code != 0) {
            throw ApiException(response.code, response.msg.ifBlank { "侧栏菜单读取失败" })
        }
        sidebarMenuRepository.updateFromServer(response.data)
    }

    private suspend fun publishBootstrapData(
        discoverySnapshot: ServiceDiscoverySnapshot,
        attemptGeneration: Long,
        bootstrapData: BootstrapConfigData,
    ) {
        val nextState = bootstrapData.toRuntimeBootstrapState()
        var generationAccepted = false
        val discoveryAccepted = serviceDiscoveryManager.publishIfCurrent(discoverySnapshot) {
            synchronized(runtimeStateLock) {
                if (!localMode && runtimeGeneration == attemptGeneration) {
                    runtimeBootstrapState.value = nextState
                    processFreshBootstrapCompleted = true
                    startupBootstrapActive = false
                    bootstrapRuntimeCache.saveBootstrap(bootstrapData)
                    generationAccepted = true
                }
            }
        }
        check(discoveryAccepted && generationAccepted) { "启动状态已更新，拒绝应用过期配置" }
    }

    private fun BootstrapConfigData.toRuntimeBootstrapState(): RuntimeBootstrapState {
        val kgLiteBase = MusicSourceRuntime.serviceBaseUrl(
            musicSources?.sources?.get("kg-lite")?.serviceBaseUrl,
        ) ?: UNAVAILABLE_MUSIC_BASE
        val endpoints = endpoints.toRuntimeEndpoints(kgLiteBase)
        val sign = RuntimeGatewaySign(
            secret = gatewaySign.secret.ifBlank { DEFAULT_GATEWAY_SIGN.secret },
            asValue = gatewaySign.`as`.ifBlank { DEFAULT_GATEWAY_SIGN.asValue },
        )
        return RuntimeBootstrapState(
            endpoints = endpoints,
            gatewaySign = sign,
            gatewayEndpointPrefixes = endpoints.asUrlList()
                .map(String::trim)
                .filter(String::isNotEmpty)
                .toSet(),
            musicSources = musicSources,
            musicServiceSources = if (endpoints.msBaseUrl == UNAVAILABLE_MUSIC_BASE) emptySet() else
                musicService?.enabledSources.orEmpty().toSet().intersect(
                    MusicServiceSource.entries.map { it.platform }.toSet(),
                ),
            batchDownloadPolicy = BatchDownloadPolicy.fromConfig(batchDownload),
            downloadProtocolVersion = if (downloadProtocolVersion == 3) 3 else 2,
            userPermissions = userPermissions ?: BootstrapUserPermissions(),
            nonVipQualityCount = playbackQuality?.nonVipQualityCount?.takeIf { it in 1..5 } ?: 1,
            lowestQualityRouteEnabled = playbackQuality?.lowestQualityRouteEnabled ?: false,
            wyRealIp = playbackQuality?.wyRealIp?.trim() ?: cn.partialy.pm.network.cookie.WyCookieRepository.WY_LOGIN_REAL_IP,
            playbackSourceFallback = PlaybackSourcePolicySnapshot.fromDto(playbackSourceFallback),
            loggingPolicy = LogPolicyMapper.fromDto(loggingPolicy),
            clientRequestCache = clientRequestCache,
        )
    }

    suspend fun getUpdateInfo(): UpdateInfo {
        val response = systemCall("更新信息获取失败") { systemApiService.getCheckUpdate(BuildConfig.VERSION_NAME) }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "更新信息获取失败" })
        return response.data
    }

    suspend fun resolveBackupDownloadUrl(updateInfo: UpdateInfo): String {
        val resolveUrl = updateInfo.backupDownloadResolveUrl?.trim().orEmpty()
        if (resolveUrl.startsWith("http://") || resolveUrl.startsWith("https://")) {
            val response = systemCall("加速下载地址获取失败") {
                systemApiService.resolveBackupDownloadUrl(resolveUrl)
            }
            if (!response.success || response.code != 0) {
                throw ApiException(response.code, response.msg.ifBlank { "加速下载地址获取失败" })
            }
            val signedUrl = response.data?.url?.trim().orEmpty()
            if (signedUrl.startsWith("http://") || signedUrl.startsWith("https://")) {
                return signedUrl
            }
        }
        val fallbackUrl = updateInfo.backupDownloadUrl?.trim().orEmpty()
        if (fallbackUrl.startsWith("http://") || fallbackUrl.startsWith("https://")) {
            return fallbackUrl
        }
        throw ApiException(-1, "加速下载地址不可用")
    }

    suspend fun getAgreementInfo(): AgreementInfo {
        val response = systemCall("用户协议获取失败") { systemApiService.getAgreement() }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "用户协议获取失败" })
        return response.data
    }

    suspend fun getAboutInfo(): AboutInfo {
        val response = systemCall("关于信息获取失败") { systemApiService.getAbout() }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "关于信息获取失败" })
        return response.data
    }

    suspend fun getDynamicConfigInfo(id: String): DynamicConfigInfo {
        val response = systemCall("动态配置获取失败") { systemApiService.getDynamicConfig(id) }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "动态配置获取失败" })
        return response.data
    }

    private fun signDeviceReport(body: DeviceReportRequest, challenge: String): DeviceReportRequest {
        val installation = requireNotNull(body.installationId) { "设备实例标识不可用" }
        return body.copy(identityChallenge = challenge, identitySignature = DeviceIdentityKey.sign(installation, challenge))
    }

    suspend fun reportDevice(body: DeviceReportRequest): DeviceReportResult {
        val token = appContext?.let { AccountSessionStore.read(it) }?.takeIf { it.loggedIn }?.token?.takeIf { it.isNotBlank() }?.let { "Bearer $it" }
        var response = systemCall("设备信息上报失败") { systemApiService.reportDevice(body, token) }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "设备信息上报失败" })
        val challenge = response.data.identityChallenge
        if (!challenge.isNullOrBlank()) {
            response = systemCall("设备身份验证失败") { systemApiService.reportDevice(signDeviceReport(body, challenge), token) }
            if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "设备身份验证失败" })
            check(!response.data.instanceId.isNullOrBlank()) { "设备身份验证未完成" }
        }
        return response.data
    }

    private val authDeviceMutex = Mutex()

    private suspend fun authDeviceToken(force: Boolean = false): String = authDeviceMutex.withLock {
        val context = checkNotNull(appContext) { "设备身份不可用" }
        val cached = ServerDevicePrefs.getMessageToken(context)
        if (!force && cached.isNotBlank() && ServerDevicePrefs.getDeviceId(context).isNotBlank()) return@withLock cached
        val report = reportDevice(DeviceInfoCollector.build(context))
        check(!report.locked || (report.lockEndTime != null && report.lockEndTime <= System.currentTimeMillis())) { "当前设备不可用" }
        check(report.id.isNotBlank() && report.messageToken.isNotBlank()) { "设备身份不可用" }
        ServerDevicePrefs.saveReportIdentity(context, report.id, report.messageToken)
        report.messageToken
    }

    private suspend fun <T> authDeviceCall(fallback: String, block: suspend (String) -> T): T {
        val token = authDeviceToken()
        return try {
            systemCall(fallback) { block(token) }
        } catch (error: ApiException) {
            if (error.errorKey != "DEVICE_IDENTITY_INVALID") throw error
            val refreshed = authDeviceToken(force = true)
            systemCall(fallback) { block(refreshed) }
        }
    }

    suspend fun sendAccountEmailCode(email: String, purpose: String): AccountEmailCodeResult {
        val response = authDeviceCall("验证码发送失败") { deviceToken ->
            systemApiService.sendAccountEmailCode(deviceToken, AccountEmailCodeRequest(email, purpose))
        }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "验证码发送失败" })
        return response.data
    }

    suspend fun sendAccountPhoneCode(phone: String, purpose: String): AccountEmailCodeResult {
        val response = authDeviceCall("验证码发送失败") { deviceToken ->
            systemApiService.sendAccountPhoneCode(deviceToken, AccountPhoneCodeRequest(phone, purpose))
        }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "验证码发送失败" })
        return response.data
    }

    suspend fun registerAccount(email: String?, username: String, password: String, code: String, phone: String? = null): AccountAuthResult {
        val response = authDeviceCall("注册失败") { deviceToken ->
            systemApiService.registerAccount(deviceToken, AccountRegisterRequest(email, username, password, code, phone))
        }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "注册失败" })
        return response.data
    }

    suspend fun loginAccountByPassword(identifier: String, password: String): AccountAuthResult {
        val response = authDeviceCall("登录失败") { deviceToken ->
            systemApiService.loginAccountByPassword(deviceToken, AccountPasswordLoginRequest(identifier, password))
        }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "登录失败" })
        return response.data
    }

    suspend fun loginAccountByCode(email: String?, code: String, phone: String? = null): AccountAuthResult {
        val response = authDeviceCall("登录失败") { deviceToken ->
            systemApiService.loginAccountByCode(deviceToken, AccountCodeLoginRequest(email, code, phone))
        }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "登录失败" })
        return response.data
    }

    suspend fun resetAccountPassword(email: String?, code: String, password: String, phone: String? = null) {
        val response = authDeviceCall("密码重置失败") { deviceToken ->
            systemApiService.resetAccountPassword(deviceToken, AccountPasswordResetRequest(email, code, password, phone))
        }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "密码重置失败" })
    }

    suspend fun changeAccountPassword(token: String, currentPassword: String, newPassword: String) {
        val response = systemCall("密码修改失败") {
            systemApiService.changeAccountPassword("Bearer $token", AccountPasswordChangeRequest(currentPassword, newPassword))
        }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "密码修改失败" })
    }

    suspend fun refreshAccountToken(token: String): AccountAuthResult {
        val response = systemCall("刷新登录失败") {
            systemApiService.refreshAccountToken("Bearer $token")
        }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "刷新登录失败" })
        return response.data
    }

    /**
     * 全局单飞刷新账号 Token：入锁后若发现当前本地 Token 已与失败时传入的 [failedToken] 不同，
     * 说明已被其他并发请求刷新过，直接复用当前会话而不重复请求服务端。
     */
    suspend fun refreshAccountTokenSingleFlight(
        context: Context,
        failedToken: String?,
        expectedUserId: String? = null,
        expectedLibraryGeneration: Long? = null,
        clearOnAuthExpired: Boolean = false,
    ): AccountAuthResult? = accountRefreshMutex.withLock {
        val current = AccountSessionStore.read(context)
        if (expectedLibraryGeneration != null && AccountSessionStore.libraryGeneration != expectedLibraryGeneration) {
            throw IllegalStateException("账号状态已变更，请重试")
        }
        if (expectedUserId != null && current.user.id != expectedUserId) {
            throw IllegalStateException("账号状态已变更，请重试")
        }
        if (!current.loggedIn || current.token.isBlank()) {
            return@withLock null
        }
        if (failedToken != null && current.token != failedToken) {
            return@withLock AccountAuthResult(
                token = current.token,
                expiresAt = current.expiresAt,
                user = current.user,
            )
        }
        val refreshed = try {
            refreshAccountToken(current.token)
        } catch (error: Throwable) {
            if (error is ApiException && (error.errorKey == "ACCOUNT_BANNED" ||
                    (clearOnAuthExpired && (error.code == 401 || error.httpStatus == 401)))) {
                synchronized(AccountSessionStore.libraryBoundary) {
                    val latest = AccountSessionStore.read(context)
                    if (latest.token == current.token) {
                        SyncPrefs.clearAccountState(context)
                        AccountSessionStore.clear(context)
                    }
                }
            }
            throw error
        }
        synchronized(AccountSessionStore.libraryBoundary) {
            if (expectedLibraryGeneration != null && AccountSessionStore.libraryGeneration != expectedLibraryGeneration) {
                throw IllegalStateException("账号状态已变更，请重试")
            }
            val latest = AccountSessionStore.read(context)
            if (expectedUserId != null && (latest.user.id != expectedUserId || refreshed.user.id != expectedUserId)) {
                throw IllegalStateException("账号状态已变更，请重试")
            }
            if (latest.loggedIn && latest.user.id != refreshed.user.id) {
                SyncPrefs.clearAccountState(context)
            }
            AccountSessionStore.save(context, refreshed)
        }
        refreshed
    }

    /**
     * 全局单飞刷新设备凭证：若当前设备消息 Token 已与 [failedMessageToken] 不同且非空，直接复用。
     */
    suspend fun refreshDeviceIdentitySingleFlight(
        context: Context,
        failedMessageToken: String? = null,
        expectedUserId: String? = null,
        expectedLibraryGeneration: Long? = null,
    ) = deviceReportMutex.withLock {
        if (expectedLibraryGeneration != null && AccountSessionStore.libraryGeneration != expectedLibraryGeneration) {
            throw IllegalStateException("账号状态已变更，请重试")
        }
        if (expectedUserId != null && AccountSessionStore.read(context).user.id != expectedUserId) {
            throw IllegalStateException("账号状态已变更，请重试")
        }
        val currentToken = ServerDevicePrefs.getMessageToken(context)
        val currentDeviceId = ServerDevicePrefs.getDeviceId(context)
        if (failedMessageToken != null && currentToken.isNotBlank() && currentDeviceId.isNotBlank() && currentToken != failedMessageToken) {
            return@withLock
        }
        val report = reportDevice(DeviceInfoCollector.build(context))
        if (expectedLibraryGeneration != null && AccountSessionStore.libraryGeneration != expectedLibraryGeneration) {
            throw IllegalStateException("账号状态已变更，请重试")
        }
        if (expectedUserId != null && AccountSessionStore.read(context).user.id != expectedUserId) {
            throw IllegalStateException("账号状态已变更，请重试")
        }
        check(!report.locked) { "当前设备不可用" }
        require(report.id.isNotBlank() && report.messageToken.isNotBlank()) { "设备凭证无效" }
        ServerDevicePrefs.saveReportIdentity(context, report.id, report.messageToken)
    }

    suspend fun getAccountMe(token: String): AccountUser {
        val response = systemCall("账号信息获取失败") { systemApiService.getAccountMe("Bearer $token") }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "账号信息获取失败" })
        return response.data
    }

    suspend fun requestAccountAvatarUploadToken(
        token: String,
        fileName: String,
        fileSize: Long,
        mimeType: String?,
    ): AccountAvatarUploadToken {
        val response = systemCall("头像上传凭证获取失败") {
            systemApiService.getAccountAvatarUploadToken(
                authorization = "Bearer $token",
                body = AccountAvatarUploadTokenRequest(
                    fileName = fileName,
                    fileSize = fileSize,
                    mimeType = mimeType,
                ),
            )
        }
        if (!response.success || response.code != 0) {
            throw ApiException(response.code, response.msg.ifBlank { "头像上传凭证获取失败" })
        }
        return response.data
    }

    suspend fun sendAccountProfileEmailCode(token: String, email: String): AccountEmailCodeResult {
        val response = authDeviceCall("验证码发送失败") { deviceToken ->
            systemApiService.sendAccountProfileEmailCode(
                deviceToken = deviceToken,
                authorization = "Bearer $token",
                body = AccountProfileEmailCodeRequest(email),
            )
        }
        if (!response.success || response.code != 0) {
            throw ApiException(response.code, response.msg.ifBlank { "验证码发送失败" })
        }
        return response.data
    }

    suspend fun sendAccountProfilePhoneCode(token: String, phone: String): AccountEmailCodeResult {
        val response = authDeviceCall("验证码发送失败") { deviceToken ->
            systemApiService.sendAccountProfilePhoneCode(
                deviceToken = deviceToken,
                authorization = "Bearer $token",
                body = AccountProfilePhoneCodeRequest(phone),
            )
        }
        if (!response.success || response.code != 0) {
            throw ApiException(response.code, response.msg.ifBlank { "验证码发送失败" })
        }
        return response.data
    }

    suspend fun updateAccountProfile(
        token: String,
        username: String?,
        email: String?,
        code: String?,
        avatarKey: String?,
        phone: String? = null,
        avatarSessionId: String? = null,
        profileFields: Map<String, String?> = emptyMap(),
        nickname: String? = null,
    ): AccountAuthResult {
        val response = systemCall("资料更新失败") {
            systemApiService.updateAccountProfile(
                authorization = "Bearer $token",
                body = JSONObject().apply {
                    put("username", username)
                    put("nickname", nickname)
                    put("email", email)
                    put("code", code)
                    put("avatarKey", avatarKey)
                    put("phone", phone)
                    put("avatarSessionId", avatarSessionId)
                    for (key in listOf("gender", "birthday", "bio")) {
                        if (profileFields.containsKey(key)) put(key, profileFields[key] ?: JSONObject.NULL)
                    }
                }.toString().toRequestBody("application/json; charset=utf-8".toMediaType()),
            )
        }
        if (!response.success || response.code != 0) {
            throw ApiException(response.code, response.msg.ifBlank { "资料更新失败" })
        }
        return response.data
    }

    suspend fun getSyncChanges(token: String, deviceId: String, since: Long, snapshotVersion: Long? = null, cursor: String? = null): SyncChangesResult {
        val response = systemCall("拉取同步变更失败") {
            systemApiService.getSyncChanges("Bearer $token", deviceId, since, 2, snapshotVersion, cursor)
        }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "拉取同步变更失败" })
        return response.data
    }

    suspend fun pushSyncChanges(token: String, deviceId: String, changes: List<SyncChangeInput>): SyncPushResult =
        pushWithSortParts(changes) { batch -> pushSyncBatch(token, deviceId, batch) }

    private suspend fun pushSyncBatch(token: String, deviceId: String, changes: List<SyncChangeInput>): SyncPushResult {
        val response = systemCall("推送同步变更失败") {
            systemApiService.pushSyncChanges("Bearer $token", deviceId, SyncPushRequest(changes))
        }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "推送同步变更失败" })
        return response.data
    }

    suspend fun uploadListeningFragments(token: String, deviceId: String, body: ListeningBatchRequest): ListeningBatchResult {
        val response = systemCall("听歌时长上报失败") {
            systemApiService.uploadListeningFragments("Bearer $token", deviceId, body)
        }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "听歌时长上报失败" })
        return response.data
    }

    suspend fun getListeningSummary(token: String): ListeningSummary {
        val response = systemCall("听歌时长获取失败") {
            systemApiService.getListeningSummary("Bearer $token")
        }
        if (!response.success || response.code != 0) throw ApiException(response.code, response.msg.ifBlank { "听歌时长获取失败" })
        return response.data
    }

    private fun BootstrapEndpoints.toRuntimeEndpoints(
        kgLiteBase: String = UNAVAILABLE_MUSIC_BASE,
    ): RuntimeEndpoints {
        val kgBase = normalizeBaseUrl(kgBaseUrl)
        val wyBase = normalizeBaseUrl(wyBaseUrl)
        val proxyBase = normalizeBaseUrl(proxyBaseUrl)
        val kwBase = normalizeBaseUrl(kwBaseUrl)
        val kgSong = normalizeAbsoluteUrl(kgSongUrl)
        val wySong = normalizeAbsoluteUrl(wySongUrl)
        val wySongV1 = normalizeAbsoluteUrl(wySongUrlV1)
        return RuntimeEndpoints(
            kgBaseUrl = kgBase,
            wyBaseUrl = wyBase,
            proxyBaseUrl = proxyBase,
            kwBaseUrl = kwBase,
            kgSongUrl = kgSong,
            wySongUrl = wySong,
            wySongUrlV1 = wySongV1,
            msBaseUrl = MusicSourceRuntime.serviceBaseUrl(msBaseUrl) ?: UNAVAILABLE_MUSIC_BASE,
            kgLiteBaseUrl = kgLiteBase,
        )
    }

    private fun RuntimeEndpoints.asUrlList(): List<String> = listOf(
        kgBaseUrl,
        wyBaseUrl,
        proxyBaseUrl,
        kwBaseUrl,
        kgSongUrl,
        wySongUrl,
        wySongUrlV1,
    ) + listOfNotNull(
        msBaseUrl.takeUnless { it == UNAVAILABLE_MUSIC_BASE },
        kgLiteBaseUrl.takeUnless { it == UNAVAILABLE_MUSIC_BASE },
    )

    private fun runtimeTarget(
        urlSelector: (RuntimeEndpoints) -> String,
    ): RuntimeUrlTarget {
        val state = captureRuntimeState()
        return RuntimeUrlTarget(urlSelector(state.endpoints), state)
    }

    private fun runtimePathTarget(
        baseSelector: (RuntimeEndpoints) -> String,
        path: String,
    ): RuntimeUrlTarget {
        require(path.isNotBlank() && !path.startsWith("//") && '\\' !in path) {
            "非法运行时相对路径: $path"
        }
        val state = captureRuntimeState()
        val base = normalizeBaseUrl(baseSelector(state.endpoints))
        val url = "$base${path.trimStart('/')}"
        return RuntimeUrlTarget(url, state)
    }

    private fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim()
        require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            "非法 baseUrl: $raw"
        }
        return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
    }

    private fun normalizeAbsoluteUrl(raw: String): String {
        val trimmed = raw.trim()
        require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            "非法 URL: $raw"
        }
        return trimmed
    }

    companion object {
        private const val UNAVAILABLE_MUSIC_BASE = "https://music-runtime.invalid/"

        internal fun createUnavailableEndpoints(): RuntimeEndpoints {
            return RuntimeEndpoints(
                kgBaseUrl = UNAVAILABLE_MUSIC_BASE,
                wyBaseUrl = UNAVAILABLE_MUSIC_BASE,
                proxyBaseUrl = UNAVAILABLE_MUSIC_BASE,
                kwBaseUrl = UNAVAILABLE_MUSIC_BASE,
                kgSongUrl = UNAVAILABLE_MUSIC_BASE,
                wySongUrl = UNAVAILABLE_MUSIC_BASE,
                wySongUrlV1 = UNAVAILABLE_MUSIC_BASE,
            )
        }

        private fun createUnavailableState(
            loggingPolicy: LogPolicySnapshot = LogPolicySnapshot(),
        ): RuntimeBootstrapState = RuntimeBootstrapState(
            endpoints = createUnavailableEndpoints(),
            gatewaySign = DEFAULT_GATEWAY_SIGN,
            gatewayEndpointPrefixes = emptySet(),
            loggingPolicy = loggingPolicy,
        )

        private val DEFAULT_GATEWAY_SIGN = RuntimeGatewaySign(
            secret = "",
            asValue = "",
        )
    }
}
