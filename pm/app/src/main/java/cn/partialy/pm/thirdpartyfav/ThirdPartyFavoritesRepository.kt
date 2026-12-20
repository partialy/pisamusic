package cn.partialy.pm.thirdpartyfav

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.cookie.MusicSessionSnapshot
import cn.partialy.pm.network.cookie.QqMusicSession
import cn.partialy.pm.network.cookie.QqMusicSessionStore
import cn.partialy.pm.network.cookie.ThirdPartyAccountsRepository
import cn.partialy.pm.network.cookie.ThirdPartyCookiePolicy
import cn.partialy.pm.network.cookie.ThirdPartyLoginValidity
import cn.partialy.pm.network.musicservice.MusicServiceApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 三方红心收藏统一仓库：本地 SQLite 读取、24 小时后台增量刷新、手动刷新与按平台单飞调度。
 */
@Singleton
class ThirdPartyFavoritesRepository @Inject constructor(
    private val api: MusicServiceApi,
    private val configManager: ConfigManager,
    private val musicCookieManager: MusicCookieManager,
    private val qqSessionStore: QqMusicSessionStore,
    private val thirdPartyAccountsRepository: ThirdPartyAccountsRepository,
    private val store: ThirdPartyFavoriteStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightLock = Any()
    private val inFlight = ConcurrentHashMap<ThirdPartyFavoriteSource, CompletableDeferred<Result<ThirdPartyFavoriteRefreshResult>>>()

    private val sourceFlows: Map<ThirdPartyFavoriteSource, MutableStateFlow<ThirdPartyFavoriteSnapshot>> =
        ThirdPartyFavoriteSource.entries.associateWith { source ->
            MutableStateFlow(emptySnapshot(source))
        }

    private val _summariesFlow = MutableStateFlow(buildInitialSummaries())
    val summariesFlow: StateFlow<Map<ThirdPartyFavoriteSource, ThirdPartyFavoriteSummary>> =
        _summariesFlow.asStateFlow()

    init {
        scope.launch {
            refreshSummariesFromDisk()
            ThirdPartyFavoriteSource.entries.forEach { reloadSourceFlow(it) }
        }
        scope.launch {
            musicCookieManager.changes.collect {
                reloadSourceFlow(ThirdPartyFavoriteSource.KG)
                reloadSourceFlow(ThirdPartyFavoriteSource.WY)
                refreshSummariesFromDisk()
            }
        }
        scope.launch {
            qqSessionStore.changes.collect {
                reloadSourceFlow(ThirdPartyFavoriteSource.QQ)
                refreshSummariesFromDisk()
            }
        }
        scope.launch {
            thirdPartyAccountsRepository.states.collect {
                refreshSummariesFromDisk()
            }
        }
    }

    fun observeSource(source: ThirdPartyFavoriteSource): StateFlow<ThirdPartyFavoriteSnapshot> {
        scope.launch { reloadSourceFlow(source) }
        return sourceFlows.getValue(source).asStateFlow()
    }

    fun isLoggedIn(source: ThirdPartyFavoriteSource): Boolean = when (source) {
        ThirdPartyFavoriteSource.KG, ThirdPartyFavoriteSource.WY -> {
            val state = musicCookieManager.getCookie(source.wire)
            state.exist && ThirdPartyCookiePolicy.hasValidSessionCredentials(source.wire, state.cookie)
        }
        ThirdPartyFavoriteSource.QQ -> qqSessionStore.hasSession()
    }

    fun resolveCacheScope(source: ThirdPartyFavoriteSource): String? = when (source) {
        ThirdPartyFavoriteSource.KG -> ThirdPartyFavoriteSource.KG.wire
        ThirdPartyFavoriteSource.WY -> ThirdPartyFavoriteSource.WY.wire
        ThirdPartyFavoriteSource.QQ -> qqSessionStore.snapshot().second?.let(qqSessionStore::playlistCacheSource)
    }

    suspend fun readCachedSongs(source: ThirdPartyFavoriteSource): List<SongInfo> =
        withContext(Dispatchers.IO) {
            val cacheScope = resolveCacheScope(source) ?: return@withContext emptyList()
            store.readSnapshot(cacheScope, source).songs
        }

    suspend fun refreshSummariesFromDisk() = withContext(Dispatchers.IO) {
        val accountStates = thirdPartyAccountsRepository.states.value.associateBy { it.source }
        val next = LinkedHashMap<ThirdPartyFavoriteSource, ThirdPartyFavoriteSummary>(ThirdPartyFavoriteSource.entries.size)
        for (source in ThirdPartyFavoriteSource.entries) {
            val loggedIn = isLoggedIn(source)
            val expired = loggedIn && accountStates[source.wire]?.validity == ThirdPartyLoginValidity.EXPIRED
            val cacheScope = if (loggedIn) resolveCacheScope(source) else null
            val meta = cacheScope?.let { store.readMeta(it, source) }
            next[source] = ThirdPartyFavoriteSummary(
                source = source,
                loggedIn = loggedIn,
                expired = expired,
                hasSynced = meta != null && meta.lastRefreshedAt > 0L,
                songCount = meta?.songCount ?: 0,
                lastRefreshedAt = meta?.lastRefreshedAt ?: 0L,
            )
        }
        _summariesFlow.value = next
    }

    /**
     * 若从未刷新或距上次成功刷新已满 24 小时，则触发增量刷新；否则返回 null 不发网络请求。
     */
    suspend fun refreshIfDue(source: ThirdPartyFavoriteSource): Result<ThirdPartyFavoriteRefreshResult>? =
        withContext(Dispatchers.IO) {
            val cacheScope = resolveCacheScope(source)
                ?: return@withContext Result.failure(ThirdPartyFavoriteAuthException("请先登录对应平台账号"))
            val meta = store.readMeta(cacheScope, source)
            val lastRefreshedAt = meta?.lastRefreshedAt ?: 0L
            if (!ThirdPartyFavoriteMapper.shouldAutoRefresh(lastRefreshedAt, System.currentTimeMillis())) {
                reloadSourceFlow(source)
                return@withContext null
            }
            refreshNow(source)
        }

    /**
     * 立即执行一次全量拉取与增量比对刷新；同一平台并发请求自动合并（单飞）。
     */
    suspend fun refreshNow(source: ThirdPartyFavoriteSource): Result<ThirdPartyFavoriteRefreshResult> {
        val existing: CompletableDeferred<Result<ThirdPartyFavoriteRefreshResult>>?
        val created: CompletableDeferred<Result<ThirdPartyFavoriteRefreshResult>>?
        synchronized(inFlightLock) {
            val running = inFlight[source]
            if (running != null && !running.isCompleted) {
                existing = running
                created = null
            } else {
                val deferred = CompletableDeferred<Result<ThirdPartyFavoriteRefreshResult>>()
                inFlight[source] = deferred
                existing = null
                created = deferred
            }
        }
        if (existing != null) {
            return existing.await()
        }
        val deferred = checkNotNull(created)
        return try {
            val result = executeRefresh(source)
            deferred.complete(result)
            result
        } catch (cancelled: CancellationException) {
            deferred.cancel(cancelled)
            throw cancelled
        } catch (error: Throwable) {
            val wrapped = Result.failure<ThirdPartyFavoriteRefreshResult>(error)
            deferred.complete(wrapped)
            wrapped
        } finally {
            synchronized(inFlightLock) {
                if (inFlight[source] === deferred) {
                    inFlight.remove(source)
                }
            }
        }
    }

    private suspend fun executeRefresh(
        source: ThirdPartyFavoriteSource,
    ): Result<ThirdPartyFavoriteRefreshResult> = withContext(Dispatchers.IO) {
        try {
            val session = captureSession(source)
                ?: return@withContext Result.failure(ThirdPartyFavoriteAuthException("请先登录对应平台账号"))
            val runtime = resolveRuntime(source)
            val songs = fetchAllFavoriteSongs(source, runtime, session)
            currentCoroutineContext().ensureActive()

            val refreshedAt = System.currentTimeMillis()
            val updateResult = saveIfSessionCurrent(source, session, songs, refreshedAt)
                ?: return@withContext Result.failure(IllegalStateException("账号已变更，本次同步已取消"))

            reloadSourceFlow(source)
            refreshSummariesFromDisk()
            Result.success(updateResult)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    private sealed interface SessionTicket {
        val cookie: String
        val accountId: String
        val cacheScope: String

        data class Standard(
            val snapshot: MusicSessionSnapshot,
            override val cacheScope: String,
        ) : SessionTicket {
            override val cookie: String get() = snapshot.cookie
            override val accountId: String get() = snapshot.profile?.userId.orEmpty()
        }

        data class Qq(
            val attempt: QqMusicSessionStore.Attempt,
            val session: QqMusicSession,
            override val cacheScope: String,
        ) : SessionTicket {
            override val cookie: String get() = session.cookie
            override val accountId: String get() = session.userId
        }
    }

    private fun captureSession(source: ThirdPartyFavoriteSource): SessionTicket? = when (source) {
        ThirdPartyFavoriteSource.KG, ThirdPartyFavoriteSource.WY -> {
            val snap = musicCookieManager.snapshot(source.wire)
            if (snap.cookie.isBlank() || !ThirdPartyCookiePolicy.hasValidSessionCredentials(source.wire, snap.cookie)) {
                null
            } else {
                SessionTicket.Standard(snap, source.wire)
            }
        }
        ThirdPartyFavoriteSource.QQ -> {
            val (attempt, qq) = qqSessionStore.snapshot()
            qq?.let { SessionTicket.Qq(attempt, it, qqSessionStore.playlistCacheSource(it)) }
        }
    }

    private fun isSessionCurrent(ticket: SessionTicket): Boolean = when (ticket) {
        is SessionTicket.Standard -> musicCookieManager.withCurrentSession(ticket.snapshot) { true } == true
        is SessionTicket.Qq -> qqSessionStore.isCurrent(ticket.attempt)
    }

    private fun saveIfSessionCurrent(
        source: ThirdPartyFavoriteSource,
        ticket: SessionTicket,
        songs: List<SongInfo>,
        refreshedAt: Long,
    ): ThirdPartyFavoriteRefreshResult? = when (ticket) {
        is SessionTicket.Standard -> musicCookieManager.withCurrentSession(ticket.snapshot) {
            store.applyIncrementalUpdate(
                cacheScope = ticket.cacheScope,
                source = source,
                accountId = ticket.accountId,
                newSongs = songs,
                refreshedAt = refreshedAt,
            )
        }
        is SessionTicket.Qq -> qqSessionStore.withCurrent(ticket.attempt) {
            store.applyIncrementalUpdate(
                cacheScope = ticket.cacheScope,
                source = source,
                accountId = ticket.accountId,
                newSongs = songs,
                refreshedAt = refreshedAt,
            )
        }
    }

    private suspend fun resolveRuntime(source: ThirdPartyFavoriteSource): ConfigManager.RuntimeBootstrapState {
        check(!configManager.isLocalMode()) { "当前处于本地模式，无法拉取在线收藏" }
        configManager.ensureBootstrapReadyIfNeeded()
        val state = configManager.captureRuntimeState()
        val base = MusicSourceRuntime.serviceBaseUrl(state.musicSources?.sources?.get(source.wire)?.serviceBaseUrl)
            ?: MusicSourceRuntime.serviceBaseUrl(state.endpoints.msBaseUrl)
            ?: error("音乐网关暂不可用，请稍后重试")
        return state.copy(
            endpoints = state.endpoints.copy(msBaseUrl = base),
            gatewayEndpointPrefixes = state.gatewayEndpointPrefixes + base,
        )
    }

    private suspend fun fetchAllFavoriteSongs(
        source: ThirdPartyFavoriteSource,
        runtime: ConfigManager.RuntimeBootstrapState,
        ticket: SessionTicket,
    ): List<SongInfo> {
        val dedup = LinkedHashMap<String, SongInfo>()
        val seenPages = HashSet<List<String>>()
        var offset = 0
        var page = 0

        while (page < MAX_PAGES) {
            currentCoroutineContext().ensureActive()
            check(isSessionCurrent(ticket)) { "账号已变更，本次同步已取消" }

            val response = try {
                api.getUserFavoriteSongs(
                    runtime = runtime,
                    source = source.wire,
                    cookie = ticket.cookie,
                    offset = offset,
                    limit = PAGE_LIMIT,
                )
            } catch (http: HttpException) {
                if (http.code() == 401) {
                    throw ThirdPartyFavoriteAuthException("登录凭证已过期，请前往三方账号页重新登录")
                }
                throw http
            }

            if (response.code == 401) {
                throw ThirdPartyFavoriteAuthException("登录凭证已过期，请前往三方账号页重新登录")
            }
            check(response.code == 0 && response.success == true && response.data != null) {
                response.msg?.takeIf { it.isNotBlank() } ?: "拉取红心收藏失败"
            }

            val data = response.data
            val rawList = data.list.orEmpty()
            if (rawList.isEmpty()) break

            val pageIds = rawList.mapNotNull { it.id?.trim()?.takeIf(String::isNotEmpty) }
            if (pageIds.isNotEmpty() && !seenPages.add(pageIds)) {
                error("红心收藏分页响应异常（重复页）")
            }

            for (dto in rawList) {
                val song = ThirdPartyFavoriteMapper.toSongInfo(source, dto) ?: continue
                dedup.putIfAbsent(song.id, song)
            }

            offset += rawList.size
            val total = data.total ?: -1
            if (data.hasMore != true || (total > 0 && offset >= total)) {
                break
            }
            page++
        }
        if (page >= MAX_PAGES) {
            error("红心收藏数量超过分页上限")
        }
        return dedup.values.toList()
    }

    private fun reloadSourceFlow(source: ThirdPartyFavoriteSource) {
        val cacheScope = if (isLoggedIn(source)) resolveCacheScope(source) else null
        val snapshot = if (cacheScope != null) {
            store.readSnapshot(cacheScope, source)
        } else {
            emptySnapshot(source)
        }
        sourceFlows.getValue(source).value = snapshot
    }

    private fun emptySnapshot(source: ThirdPartyFavoriteSource) = ThirdPartyFavoriteSnapshot(
        source = source,
        songs = emptyList(),
        lastRefreshedAt = 0L,
        hasSynced = false,
    )

    private fun buildInitialSummaries(): Map<ThirdPartyFavoriteSource, ThirdPartyFavoriteSummary> =
        ThirdPartyFavoriteSource.entries.associateWith { source ->
            ThirdPartyFavoriteSummary(
                source = source,
                loggedIn = false,
                expired = false,
                hasSynced = false,
                songCount = 0,
                lastRefreshedAt = 0L,
            )
        }

    private companion object {
        const val PAGE_LIMIT = 100
        const val MAX_PAGES = 500
    }
}
