package cn.partialy.pm.network.cookie

import android.content.Context
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.cookie.model.WyAccountResponse
import cn.partialy.pm.utils.localdata.AppConfigStore
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

internal sealed interface QqSessionImportOutcome {
    data class Saved(val sessionKey: String, val hasProfile: Boolean) : QqSessionImportOutcome
    data object Expired : QqSessionImportOutcome
    data object Unavailable : QqSessionImportOutcome
    data object SaveFailed : QqSessionImportOutcome
    data object Superseded : QqSessionImportOutcome
}

/** 管理页与侧栏共享最后一次校验结果；查询不能改写 Cookie 或自动注销。 */
@Singleton
class ThirdPartyAccountsRepository @Inject constructor(
    private val manager: MusicCookieManager,
    private val kg: KugouCookieRepository,
    private val wy: WyCookieRepository,
    private val qq: QqAccountRepository,
    private val qqStore: QqMusicSessionStore,
    private val configManager: ConfigManager,
    @ApplicationContext context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val refreshMutex = Mutex()
    private val settingsMutex = Mutex()
    private val config = AppConfigStore.shared(context)
    private val mutableRefreshState = MutableStateFlow(readRefreshState())
    val refreshState = mutableRefreshState.asStateFlow()
    private val checking = ConcurrentHashMap<String, String>()
    private val publishLock = Any()
    private val gson = Gson()
    private val qqState = MutableStateFlow(ThirdPartyAccountState(QQ, null, false, ThirdPartyLoginValidity.UNCHECKED))
    private val mutableStates = MutableStateFlow((MusicCookieManager.sources + QQ).map {
        ThirdPartyAccountState(it, null, false, ThirdPartyLoginValidity.UNCHECKED)
    })
    val states = mutableStates.asStateFlow()

    /** 只暴露不含凭证的会话标识，供页面判断重建期间是否发生重新登录。 */
    fun sessionKeys(): List<String> = MusicCookieManager.sources.map(::sessionKey) + qqStore.sessionKey()

    fun sessionKey(source: String): String = if (source == QQ) qqStore.sessionKey() else manager.snapshot(source).sessionKey

    init {
        scope.launch { manager.changes.collect { publish() } }
        scope.launch { qqState.collect { publish() } }
        scope.launch { qqStore.changes.collect { syncQqState(qqStore.snapshot()) } }
    }

    private fun publish() = synchronized(publishLock) {
        mutableStates.value = (manager.accountStates() + qqState.value).map {
            it.copy(checking = checking[it.source] == it.sessionKey)
        }
    }

    /** true 表示本轮无网络/协议错误；明确过期属于成功取得校验结果。 */
    suspend fun validateAll(skipSource: String? = null): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            val sessions = MusicCookieManager.sources.filterNot { it == skipSource }
                .map(manager::snapshot).filter { it.cookie.isNotBlank() }
            coroutineScope {
                val jobs = sessions.map { session -> async { validate(session) } }
                val qqJob = if (skipSource == QQ) null else async { validateQq(qqStore.snapshot()) }
                (jobs + listOfNotNull(qqJob)).awaitAll().all { it }
            }
        }
    }

    suspend fun validateFreshLogin(source: String, expectedKey: String): ThirdPartyAccountState? = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (sessionKey(source) != expectedKey) return@withContext null
            val ok = when (source) {
                QQ -> validateQq(qqStore.snapshot())
                in MusicCookieManager.sources -> manager.snapshot(source).let { it.cookie.isNotBlank() && validate(it) }
                else -> false
            }
            if (!ok || sessionKey(source) != expectedKey) return@withContext null
            (if (source == QQ) qqState.value else manager.accountStates().first { it.source == source })
                .takeIf { it.sessionKey == expectedKey && it.validity == ThirdPartyLoginValidity.VALID && it.profile?.isVip == true }
        }
    }

    internal suspend fun importQqSession(
        attempt: QqMusicSessionStore.Attempt,
        session: QqMusicSession,
    ): QqSessionImportOutcome = withContext(Dispatchers.IO) {
        if (!qqStore.isCurrent(attempt)) return@withContext QqSessionImportOutcome.Superseded
        val profile = try {
            if (qq.isExpired(session)) return@withContext QqSessionImportOutcome.Expired
            readQqDetails(session).first
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withContext QqSessionImportOutcome.Unavailable
        }
        currentCoroutineContext().ensureActive()
        val sessionKey = try {
            qqStore.withCurrent(attempt) {
                if (!qqStore.save(attempt, session)) return@withCurrent null
                val key = qqStore.sessionKey()
                qqState.value = ThirdPartyAccountState(QQ, profile, true, ThirdPartyLoginValidity.VALID, sessionKey = key)
                key
            }
        } catch (_: Exception) {
            return@withContext QqSessionImportOutcome.SaveFailed
        } ?: return@withContext QqSessionImportOutcome.Superseded
        publish()
        QqSessionImportOutcome.Saved(sessionKey, profile.nickname.isNotBlank() && profile.avatarUrl.isNotBlank())
    }

    suspend fun vipInviteText(): String? = try {
        val raw = configManager.getDynamicConfigInfo("ask_for_vip_account").content
        val value = JSONObject(raw)
        if (value.opt("show")?.toString() == "1") (value.opt("text") as? String).orEmpty().trim() else null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun validate(session: MusicSessionSnapshot): Boolean {
        if (!ThirdPartyCookiePolicy.hasValidSessionCredentials(session.source, session.cookie)) {
            manager.applyValidation(session, ThirdPartyLoginValidity.EXPIRED)
            return true
        }
        checking[session.source] = session.sessionKey
        publish()
        try {
            if (session.source == MusicCookieManager.SOURCE_KG) {
                val response = kg.getUserDetailRaw(session = session)
                currentCoroutineContext().ensureActive()
                val validity = when {
                    response.code == 502 || (response.isSuccessful && runCatching { JSONObject(response.body).optInt("error_code") == 20017 }.getOrDefault(false)) -> ThirdPartyLoginValidity.EXPIRED
                    response.isSuccessful -> ThirdPartyLoginValidity.VALID
                    else -> error("账号状态查询失败")
                }
                val profile = session.profile
                if (validity == ThirdPartyLoginValidity.VALID) {
                    val json = JSONObject(response.body)
                    val data = json.optJSONObject("data") ?: error("酷狗会员资料为空")
                    check(json.optInt("status", -1) == 1 && json.optInt("error_code", 0) == 0) { "酷狗会员响应无效" }
                    val uid = ThirdPartyCookiePolicy.extractValidKgCredentials(session.cookie)?.second
                    check(data.optString("userid").let { it.isBlank() || it == uid }) { "酷狗账号不匹配" }
                    val isVip = MusicMembershipPolicy.flagWithExpiry(data.opt("is_vip")?.toString(), data.opt("vip_end_time")?.toString())
                    manager.applyValidation(session, validity, (profile ?: MusicLoginProfile(userId = uid.orEmpty())).copy(isVip = isVip))
                } else {
                    manager.applyValidation(session, validity)
                }
            } else {
                val response = wy.getAccountRaw(session)
                currentCoroutineContext().ensureActive()
                check(response.isSuccessful) { "账号状态查询失败" }
                val account = gson.fromJson(response.body, WyAccountResponse::class.java)
                    ?: error("账号状态响应为空")
                check(account.code == 200) { "账号状态响应无效" }
                val uid = wy.resolveUid(account)?.takeIf { it > 0 }
                val storedUid = session.profile?.userId.orEmpty().trim()
                if (uid == null || (storedUid.isNotBlank() && storedUid.toLongOrNull() != uid)) {
                    manager.applyValidation(session, ThirdPartyLoginValidity.EXPIRED)
                } else {
                    val previous = session.profile ?: MusicLoginProfile()
                    val refreshed = previous.copy(
                        userId = uid.toString(),
                        username = previous.username.ifBlank { account.account?.userName.orEmpty() },
                        nickname = previous.nickname.ifBlank { account.profile?.nickname.orEmpty() },
                        avatarUrl = previous.avatarUrl.ifBlank { account.profile?.avatarUrl.orEmpty() },
                        backgroundUrl = previous.backgroundUrl.ifBlank { account.profile?.backgroundUrl.orEmpty() },
                    )
                    val isVip = try {
                        wy.getMusicVip(session, uid)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        currentCoroutineContext().ensureActive()
                        // 登录态和会员状态独立，查询异常不展示可能已过期的 VIP。
                        return !manager.applyValidation(session, ThirdPartyLoginValidity.VALID, refreshed.copy(isVip = null))
                    }
                    currentCoroutineContext().ensureActive()
                    manager.applyValidation(session, ThirdPartyLoginValidity.VALID, refreshed.copy(isVip = isVip))
                }
            }
            return true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // 会话已更换时只丢弃旧结果，不对新账号提示错误。
            return manager.withCurrentSession(session) { false } ?: true
        } finally {
            checking.remove(session.source, session.sessionKey)
            publish()
        }
    }

    private fun syncQqState(snapshot: Pair<QqMusicSessionStore.Attempt, QqMusicSession?>) {
        val (attempt, session) = snapshot
        qqStore.withCurrent(attempt) {
            qqState.update { previous ->
                if (previous.sessionKey == attempt.sessionKey) previous else
                    ThirdPartyAccountState(QQ, null, session != null, ThirdPartyLoginValidity.UNCHECKED, sessionKey = attempt.sessionKey)
            }
        }
    }

    private suspend fun validateQq(
        snapshot: Pair<QqMusicSessionStore.Attempt, QqMusicSession?>,
        alreadyConfirmed: Boolean = false,
    ): Boolean {
        syncQqState(snapshot)
        val (attempt, session) = snapshot
        if (session == null) return true
        checking[QQ] = attempt.sessionKey
        publish()
        return try {
            val expired = !alreadyConfirmed && qq.isExpired(session)
            qqStore.withCurrent(attempt) {
                qqState.update { it.copy(validity = if (expired) ThirdPartyLoginValidity.EXPIRED else ThirdPartyLoginValidity.VALID) }
            }
            if (expired) true else {
                val previous = qqState.value.takeIf { it.sessionKey == attempt.sessionKey }?.profile
                val (updated, vipKnown) = readQqDetails(session, previous)
                qqStore.withCurrent(attempt) { qqState.update { it.copy(profile = updated) } }
                vipKnown
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            !qqStore.isCurrent(attempt)
        } finally {
            checking.remove(QQ, attempt.sessionKey)
            publish()
        }
    }

    private suspend fun readQqDetails(session: QqMusicSession, previous: MusicLoginProfile? = null): Pair<MusicLoginProfile, Boolean> =
        coroutineScope {
            val profile = async { qq.getProfile(session, previous) }
            val isVip = try {
                qq.isVip(session)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            val updated = profile.await()
            updated.copy(isVip = isVip) to (isVip != null)
        }

    suspend fun setAutoRefresh(enabled: Boolean) = settingsMutex.withLock {
        withContext(Dispatchers.IO) {
            config.write(REFRESH_SETTINGS, JSONObject().put("enabled", enabled).toString(), namespace = "third_party_login")
            mutableRefreshState.update { it.copy(autoRefresh = enabled) }
        }
    }

    /** 手动及自动刷新共用凭证校验和落库流程；失败也记录尝试时间，避免进页面反复重试。 */
    suspend fun refresh(expected: List<ThirdPartyAccountState>, onlyIfDue: Boolean = false): ThirdPartyRefreshResult {
        if (!refreshMutex.tryLock()) return ThirdPartyRefreshResult.SKIPPED
        try {
            val state = refreshState.value
            val elapsed = System.currentTimeMillis() - state.lastAttemptAt
            if (onlyIfDue && (!state.autoRefresh || (state.lastAttemptAt > 0 && elapsed <= REFRESH_INTERVAL))) {
                return ThirdPartyRefreshResult.SKIPPED
            }
            val accounts = if (onlyIfDue) manager.accountStates() else expected
            val sessions = accounts.filter { it.loggedIn && it.source in MusicCookieManager.sources }.mapNotNull { account ->
                manager.snapshot(account.source).takeIf { it.cookie.isNotBlank() && it.sessionKey == account.sessionKey }
            }
            val qqSnapshot = withContext(Dispatchers.IO) { qqStore.snapshot() }.takeIf { (attempt, session) ->
                session != null && (onlyIfDue || expected.any { it.source == QQ && it.loggedIn && it.sessionKey == attempt.sessionKey })
            }
            if (sessions.isEmpty() && qqSnapshot == null) return ThirdPartyRefreshResult.SKIPPED
            mutableRefreshState.update { it.copy(refreshing = true) }
            return mutex.withLock {
                withContext(Dispatchers.IO) {
                    val results = coroutineScope {
                        val jobs = sessions.map { session -> async { session.source to refreshOne(session) } }
                        val qqJob = qqSnapshot?.let { async { QQ to refreshQq(it) } }
                        (jobs + listOfNotNull(qqJob)).awaitAll()
                    }
                        .filter { it.second != null }
                    if (results.isEmpty()) return@withContext ThirdPartyRefreshResult.SKIPPED
                    val failedSources = results.filter { it.second == false }.map { it.first }
                    val succeeded = failedSources.isEmpty()
                    val completedAt = System.currentTimeMillis()
                    config.write(REFRESH_RESULT, JSONObject().put("time", completedAt).put("success", succeeded).toString(),
                        namespace = "third_party_login")
                    mutableRefreshState.update { it.copy(lastAttemptAt = completedAt, lastSucceeded = succeeded) }
                    if (succeeded) ThirdPartyRefreshResult.SUCCESS else ThirdPartyRefreshResult.Failed(failedSources)
                }
            }
        } finally {
            mutableRefreshState.update { it.copy(refreshing = false) }
            refreshMutex.unlock()
        }
    }

    private suspend fun refreshQq(snapshot: Pair<QqMusicSessionStore.Attempt, QqMusicSession?>): Boolean? {
        val (attempt, session) = snapshot
        if (session == null || !qqStore.isCurrent(attempt)) return null
        try {
            val updated = qq.refresh(session)
            currentCoroutineContext().ensureActive()
            val saved = qqStore.withCurrent(attempt) {
                if (qqStore.save(attempt, updated)) qqStore.snapshot() else null
            } ?: return null
            validateQq(saved, alreadyConfirmed = true)
            return qqStore.withCurrent(saved.first) { qqState.value.validity != ThirdPartyLoginValidity.EXPIRED }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (!qqStore.isCurrent(attempt)) return null
            // 续期失败仍校验原凭证，好让已登录账号继续显示资料与状态。
            validateQq(snapshot)
            return qqStore.withCurrent(attempt) { false }
        }
    }

    private suspend fun refreshOne(session: MusicSessionSnapshot): Boolean? {
        if (manager.withCurrentSession(session) { true } != true) return null
        try {
            val (cookie, profile) = if (session.source == MusicCookieManager.SOURCE_KG) {
                kg.refreshSession(session).let { it.cookie to it.profile }
            } else {
                wy.refreshCookie(session) to (session.profile ?: MusicLoginProfile())
            }
            currentCoroutineContext().ensureActive()
            val updated = manager.replaceSessionIfCurrent(session, cookie, profile) ?: return null
            validate(updated)
            val current = manager.snapshot(session.source)
            if (current.revision != updated.revision) return null
            // 校验网络异常不回滚已轮换的凭证；明确失效则不能提示刷新成功。
            return manager.withCurrentSession(current) {
                manager.accountStates().first { it.source == session.source }.validity != ThirdPartyLoginValidity.EXPIRED
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return manager.withCurrentSession(session) { false }
        } finally {
            publish()
        }
    }

    private fun readRefreshState(): ThirdPartyRefreshState {
        fun read(key: String) = config.read(key)?.valueJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        val settings = read(REFRESH_SETTINGS)
        val result = read(REFRESH_RESULT)
        return ThirdPartyRefreshState(
            autoRefresh = settings?.optBoolean("enabled", false) ?: false,
            lastAttemptAt = result?.optLong("time", 0L) ?: 0L,
            lastSucceeded = result?.takeIf { it.has("success") }?.optBoolean("success"),
        )
    }

    suspend fun clear(source: String, sessionKey: String): Boolean = withContext(Dispatchers.IO) {
        if (source == QQ) {
            val snapshot = qqStore.snapshot()
            if (snapshot.first.sessionKey != sessionKey) return@withContext false
            qqStore.withCurrent(snapshot.first) { qqStore.clear(); true } ?: false
        } else {
            manager.clearIfCurrent(source, sessionKey).also { publish() }
        }
    }

    suspend fun clearAll(expected: List<ThirdPartyAccountState>): Boolean = withContext(Dispatchers.IO) {
        manager.clearAllIfCurrent(expected).also { publish() }
    }

    private companion object {
        val QQ = WebMusicLoginSource.QQ.sourceKey
        const val REFRESH_SETTINGS = "third_party_login.refresh_settings"
        const val REFRESH_RESULT = "third_party_login.refresh_result"
        const val REFRESH_INTERVAL = 24L * 60 * 60 * 1000
    }
}
