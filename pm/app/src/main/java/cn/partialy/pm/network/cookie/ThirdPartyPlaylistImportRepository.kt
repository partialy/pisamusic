package cn.partialy.pm.network.cookie

import cn.partialy.pm.network.auth.AccountSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

sealed class ThirdPartyPullOutcome {
    abstract val snapshot: ThirdPartyCandidateSnapshot

    data class NoLogin(
        override val snapshot: ThirdPartyCandidateSnapshot,
    ) : ThirdPartyPullOutcome()

    data class Success(
        override val snapshot: ThirdPartyCandidateSnapshot,
        val succeededSources: List<String>,
    ) : ThirdPartyPullOutcome()

    data class PartialFailure(
        override val snapshot: ThirdPartyCandidateSnapshot,
        val succeededSources: List<String>,
        val failedSources: List<String>,
    ) : ThirdPartyPullOutcome()

    data class AllFailed(
        override val snapshot: ThirdPartyCandidateSnapshot,
        val failedSources: List<String>,
        val errorMessage: String?,
    ) : ThirdPartyPullOutcome()
}

/**
 * 三方平台歌单候选拉取与缓存协调器。
 */
@Singleton
class ThirdPartyPlaylistImportRepository @Inject constructor(
    private val musicCookieManager: MusicCookieManager,
    private val kugouCookieRepository: KugouCookieRepository,
    private val wyCookieRepository: WyCookieRepository,
    private val qqAccountRepository: QqAccountRepository,
    private val qqStore: QqMusicSessionStore,
    private val candidateStore: ThirdPartyPlaylistCandidateStore,
) {
    internal val qqSessionChanges = qqStore.changes

    fun loggedInSources(): List<String> =
        MusicCookieManager.sources
            .filter { source ->
                val state = musicCookieManager.getCookie(source)
                state.exist && ThirdPartyCookiePolicy.hasValidSessionCredentials(source, state.cookie)
            } + listOfNotNull("qq".takeIf { qqStore.hasSession() })

    fun hasAnyThirdPartyLogin(): Boolean = loggedInSources().isNotEmpty()

    suspend fun readSnapshot(): ThirdPartyCandidateSnapshot = withContext(Dispatchers.IO) {
        readCurrentSnapshot()
    }

    private fun readCurrentSnapshot(): ThirdPartyCandidateSnapshot =
        synchronized(AccountSessionStore.libraryBoundary) {
            val (attempt, session) = qqStore.snapshot()
            candidateStore.getAll(session?.let(qqStore::playlistCacheSource), session?.let { attempt.sessionKey })
        }

    internal fun <T> withCurrentQqCandidates(sessionKey: String?, action: () -> T): T =
        synchronized(AccountSessionStore.libraryBoundary) {
            check(sessionKey == qqStore.sessionKey()) { "QQ 账号已变化，请重新拉取歌单" }
            action()
        }

    suspend fun pullCandidates(
        targetSources: List<String> = loggedInSources(),
    ): ThirdPartyPullOutcome = withContext(Dispatchers.IO) {
        val sessions = targetSources.distinct()
            .filter { it == MusicCookieManager.SOURCE_KG || it == MusicCookieManager.SOURCE_WY }
            .associateWith(musicCookieManager::snapshot)
            .filterValues {
                it.cookie.isNotBlank() &&
                    ThirdPartyCookiePolicy.hasValidSessionCredentials(it.source, it.cookie)
            }
        val (qqAttempt, qqSession) = qqStore.snapshot()
        val qq = qqSession?.takeIf { "qq" in targetSources }
        val sources = sessions.keys.toList() + listOfNotNull("qq".takeIf { qq != null })
        if (sources.isEmpty()) {
            return@withContext ThirdPartyPullOutcome.NoLogin(readCurrentSnapshot())
        }

        val results = coroutineScope {
            sources.map { source ->
                async {
                    source to runCatching {
                        when (source) {
                            MusicCookieManager.SOURCE_KG -> fetchKgCandidates(sessions.getValue(source))
                            MusicCookieManager.SOURCE_WY -> fetchWyCandidates(sessions.getValue(source))
                            "qq" -> qqAccountRepository.fetchPlaylistCandidates(checkNotNull(qq)) {
                                check(qqStore.isCurrent(qqAttempt)) { "QQ 账号已变化，请重新拉取歌单" }
                            }
                            else -> emptyList()
                        }
                    }.onFailure { if (it is CancellationException) throw it }
                }
            }.awaitAll()
        }

        val succeeded = ArrayList<String>()
        val failed = ArrayList<String>()
        var firstError: String? = null
        val now = System.currentTimeMillis()
        for ((source, result) in results) {
            result.fold(
                onSuccess = { items ->
                    val saved = if (source == "qq") {
                        qqStore.withCurrent(qqAttempt) {
                            candidateStore.replaceSource(qqStore.playlistCacheSource(checkNotNull(qq)), items, now)
                            true
                        }
                    } else {
                        musicCookieManager.withCurrentSession(sessions.getValue(source)) {
                            candidateStore.replaceSource(source, items, now)
                            true
                        }
                    }
                    if (saved == true) succeeded.add(source) else failed.add(source)
                },
                onFailure = { err ->
                    failed.add(source)
                    if (firstError == null) {
                        firstError = err.message
                    }
                },
            )
        }

        val snapshot = readCurrentSnapshot()
        when {
            failed.isEmpty() -> ThirdPartyPullOutcome.Success(snapshot, succeeded)
            succeeded.isNotEmpty() -> ThirdPartyPullOutcome.PartialFailure(snapshot, succeeded, failed)
            else -> ThirdPartyPullOutcome.AllFailed(snapshot, failed, firstError)
        }
    }

    private suspend fun fetchKgCandidates(session: MusicSessionSnapshot): List<ThirdPartyPlaylistCandidate> {
        val items = kugouCookieRepository.fetchAllUserPlaylists(session = session).getOrThrow()
        val now = System.currentTimeMillis()
        val seenIds = HashSet<String>()
        val out = ArrayList<ThirdPartyPlaylistCandidate>(items.size)
        for (item in items) {
            val id = item.globalCollectionId?.takeIf { it.isNotBlank() }
                ?: item.listid?.takeIf { it > 0 }?.toString()
                ?: continue
            val name = item.name?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            if (!seenIds.add(id)) continue
            val rawCover = item.pic?.takeIf { it.isNotBlank() }
                ?: item.createUserPic?.takeIf { it.isNotBlank() }
                ?: ""
            out.add(
                ThirdPartyPlaylistCandidate(
                    source = MusicCookieManager.SOURCE_KG,
                    id = id,
                    name = name,
                    intro = "",
                    cover = rawCover,
                    songCount = item.count ?: 0,
                    updatedAt = now,
                ),
            )
        }
        return out
    }

    private suspend fun fetchWyCandidates(session: MusicSessionSnapshot): List<ThirdPartyPlaylistCandidate> {
        val uid = session.profile?.userId?.toLongOrNull()
            ?: run {
                val account = wyCookieRepository.getAccount(session).getOrThrow()
                wyCookieRepository.resolveUid(account)
            }
            ?: error("网易云账号信息缺失")
        val items = wyCookieRepository.fetchAllUserPlaylists(uid, session = session).getOrThrow()
        val now = System.currentTimeMillis()
        val seenIds = HashSet<String>()
        val out = ArrayList<ThirdPartyPlaylistCandidate>(items.size)
        for (item in items) {
            val id = item.id?.takeIf { it > 0 }?.toString() ?: continue
            val name = item.name?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            if (!seenIds.add(id)) continue
            out.add(
                ThirdPartyPlaylistCandidate(
                    source = MusicCookieManager.SOURCE_WY,
                    id = id,
                    name = name,
                    intro = item.description?.trim().orEmpty(),
                    cover = item.coverImgUrl?.trim().orEmpty(),
                    songCount = item.trackCount ?: 0,
                    updatedAt = now,
                ),
            )
        }
        return out
    }
}
