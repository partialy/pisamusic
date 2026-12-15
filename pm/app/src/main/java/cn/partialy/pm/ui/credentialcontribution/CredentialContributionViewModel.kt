package cn.partialy.pm.ui.credentialcontribution

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.credentialcontribution.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ContributionLoginUiState(
    val capabilities: ContributionLoginCapabilities? = null,
    val loginMode: String = "local",
    val source: String = "kg",
    val method: String = "qr",
    val session: ContributionLoginSession? = null,
    val busy: Boolean = false,
    val loginRequired: Boolean = false,
    val error: String? = null,
    val consentAccepted: Boolean = false,
)

@HiltViewModel
class CredentialContributionViewModel @Inject internal constructor(
    private val repo: ContributionLoginRepository,
    private val localEngine: LocalContributionLoginEngine,
    private val remoteEngine: RemoteContributionLoginEngine,
    private val savedStore: SavedContributionCredentialStore,
) : ViewModel() {
    val savedCredentials = savedStore.items
    private val mutable = MutableStateFlow(ContributionLoginUiState())
    val state = mutable.asStateFlow()
    private var owner: ContributionLoginRepository.Owner? = null
    private var generation = 0L
    private var action: Job? = null
    private var pollInFlight = false
    private var refreshedSession: String? = null
    private var updateCredentialId: String? = null
    private val accountListener: () -> Unit = { viewModelScope.launch { load() } }

    init { AccountSessionStore.onLibraryAccountChanged(accountListener) }

    fun deleteSavedCredential(id: String): Boolean = savedStore.delete(id)

    internal suspend fun resubmitSavedCredential(id: String): SavedResubmitResult {
        val currentOwner = repo.owner() ?: error("请先登录 Pisa Music")
        val caps = mutable.value.capabilities ?: repo.capabilities(currentOwner)
        return localEngine.resubmitSaved(currentOwner, id, caps.consentVersion)
    }

    private fun engineFor(mode: String): ContributionLoginEngine =
        if (mode == "local") localEngine else remoteEngine

    private fun isLocalAvailable(cap: ContributionSourceCapability?): Boolean =
        cap != null && cap.clientLogin && cap.clientMethods.isNotEmpty()

    fun load(force: Boolean = false) {
        val next = repo.owner()
        if (!force && next == owner && mutable.value.capabilities != null) return
        if (next == owner && action?.isActive == true) return
        generation++; action?.cancel(); owner = next; refreshedSession = null; updateCredentialId = null
        mutable.value = ContributionLoginUiState(loginMode = "local", loginRequired = next == null, busy = next != null)
        if (next == null) return
        val g = generation
        action = viewModelScope.launch {
            try {
                val cap = repo.capabilities(next)
                if (g == generation && repo.current(next)) {
                    val localPreferred = cap.sources.firstOrNull { isLocalAvailable(it) }
                    val remoteFallback = cap.sources.firstOrNull { it.qr || it.sms }
                    val defaultSource = localPreferred?.source ?: remoteFallback?.source ?: "kg"
                    val defaultMethod = if (localPreferred != null) "qr" else if (remoteFallback?.qr == false && remoteFallback.sms) "sms" else "qr"
                    mutable.value = ContributionLoginUiState(
                        capabilities = cap,
                        loginMode = "local",
                        source = defaultSource,
                        method = defaultMethod,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (g == generation) mutable.value = mutable.value.copy(busy = false, error = e.message ?: "加载失败")
            }
        }
    }

    fun chooseLoginMode(mode: String) {
        if (mode != "local" && mode != "remote") return
        val current = mutable.value
        if (current.busy || current.loginMode == mode) return
        abandon()
        val sources = current.capabilities?.sources.orEmpty()
        var nextSource = current.source
        if (mode == "local" && updateCredentialId == null) {
            val currentCap = sources.firstOrNull { it.source == nextSource }
            if (!isLocalAvailable(currentCap)) {
                nextSource = sources.firstOrNull { isLocalAvailable(it) }?.source ?: nextSource
            }
        }
        val cap = sources.firstOrNull { it.source == nextSource }
        val nextMethod = if (mode == "local") {
            current.method
        } else {
            if (current.method == "sms" && cap?.sms == true) "sms"
            else if (cap?.qr == true) "qr"
            else if (cap?.sms == true) "sms"
            else "qr"
        }
        mutable.value = current.copy(
            loginMode = mode,
            source = nextSource,
            method = nextMethod,
            session = null,
            error = null,
        )
    }

    fun choose(source: String, method: String = "qr") {
        val current = mutable.value
        val cap = current.capabilities?.sources?.firstOrNull { it.source == source } ?: return
        if (current.busy) return
        if (current.loginMode == "local") {
            if (!isLocalAvailable(cap)) return
        } else {
            if ((method == "qr" && !cap.qr) || (method == "sms" && !cap.sms)) return
        }
        if (current.source == source && current.method == method) return
        abandon()
        if (current.source != source) updateCredentialId = null
        mutable.value = current.copy(source = source, method = method, session = null, error = null)
    }

    fun prepareUpdate(source: String, credentialId: String?) {
        val current = mutable.value
        val cap = current.capabilities?.sources?.firstOrNull { it.source == source } ?: return
        abandon()
        val nextMethod = if (current.loginMode == "local") {
            "qr"
        } else {
            if (cap.qr) "qr" else "sms"
        }
        updateCredentialId = credentialId
        mutable.value = current.copy(source = source, method = nextMethod, session = null, error = null)
    }

    fun acceptConsent(version: String) {
        if (mutable.value.capabilities?.consentVersion == version) {
            mutable.value = mutable.value.copy(consentAccepted = true)
        }
    }

    private fun abandon() {
        val previous = mutable.value.session
        val oldOwner = owner
        generation++
        action?.cancel()
        if (previous != null && oldOwner != null && previous.state != "COMPLETED") {
            val engine = engineFor(previous.loginMode)
            viewModelScope.launch { engine.cancel(oldOwner, previous.sessionId) }
        }
    }

    fun start() {
        val current = mutable.value
        val cap = current.capabilities ?: return
        if (!current.consentAccepted || current.busy) return
        abandon()
        mutable.value = current.copy(session = null, error = null)
        val o = owner ?: return
        val g = generation
        val mode = current.loginMode
        mutable.value = mutable.value.copy(busy = true)
        action = viewModelScope.launch {
            try {
                val latest = repo.capabilities(o)
                if (g != generation || !repo.current(o)) return@launch
                if (latest.consentVersion != cap.consentVersion) {
                    mutable.value = mutable.value.copy(
                        capabilities = latest,
                        consentAccepted = false,
                        error = "授权规则已更新，请查看萤火计划规则后重新确认",
                    )
                    return@launch
                }
                val sourceCap = latest.sources.firstOrNull { it.source == current.source }
                if (mode == "local" && !isLocalAvailable(sourceCap)) {
                    mutable.value = mutable.value.copy(
                        capabilities = latest,
                        error = if (sourceCap?.clientLogin == true) "本地登录模式已关闭，请切换远程登录" else "本地登录暂不支持该音源，请切换远程登录",
                    )
                    return@launch
                }
                val result = engineFor(mode).start(
                    o,
                    ContributionLoginStart(current.source, current.method, cap.consentVersion, updateCredentialId = updateCredentialId),
                )
                if (g == generation && repo.current(o)) update(result, o)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (g == generation && repo.current(o)) {
                    mutable.value = mutable.value.copy(consentAccepted = false, error = e.message ?: "操作失败")
                }
            } finally {
                if (g == generation) mutable.value = mutable.value.copy(busy = false)
            }
        }
    }

    fun send(phone: String) {
        val session = mutable.value.session ?: return
        if (session.state !in setOf("READY", "SMS_SENT", "SELECT_ACCOUNT") || !phone.matches(Regex("1\\d{10}"))) return
        perform { o -> engineFor(session.loginMode).sendSms(o, session.sessionId, phone) }
    }

    fun verify(code: String) {
        val session = mutable.value.session ?: return
        if (session.state !in setOf("SMS_SENT", "SELECT_ACCOUNT") || !code.matches(Regex("\\d{4,8}"))) return
        perform { o -> engineFor(session.loginMode).verifySms(o, session.sessionId, code) }
    }

    fun selectSmsAccount(userid: String) {
        val session = mutable.value.session ?: return
        if (session.state != "SELECT_ACCOUNT" || session.loginMode != "local") return
        perform { o -> localEngine.verifySms(o, session.sessionId, "", selectedUserid = userid) }
    }

    fun retryDeviceRegistration() {
        val session = mutable.value.session ?: return
        if (session.state != "DEVICE_REGISTRATION_FAILED" || session.loginMode != "local") return
        perform { o -> localEngine.retryDeviceRegistration(o, session.sessionId) }
    }

    fun retrySubmit() {
        val session = mutable.value.session ?: return
        if (session.state != "SUBMISSION_FAILED" || session.loginMode != "local") return
        perform { o -> localEngine.retrySubmit(o, session.sessionId) }
    }

    private fun perform(block: suspend (ContributionLoginRepository.Owner) -> ContributionLoginSession) {
        val o = owner ?: return
        if (mutable.value.busy || !repo.current(o)) return
        val g = generation
        mutable.value = mutable.value.copy(busy = true, error = null)
        action = viewModelScope.launch {
            try {
                val session = block(o)
                if (g == generation && repo.current(o)) update(session, o)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (g == generation && repo.current(o)) mutable.value = mutable.value.copy(error = e.message ?: "操作失败")
            } finally {
                if (g == generation) mutable.value = mutable.value.copy(busy = false)
            }
        }
    }

    suspend fun pollOnce() {
        val s = mutable.value.session ?: return
        val o = owner ?: return
        if (pollInFlight || mutable.value.busy || !repo.current(o) || s.state !in setOf("WAIT_SCAN", "WAIT_CONFIRM", "VALIDATING", "AUTHORIZED")) return
        val g = generation
        pollInFlight = true
        try {
            val result = engineFor(s.loginMode).poll(o, s.sessionId)
            if (g == generation && repo.current(o)) update(result, o)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (g == generation && repo.current(o)) mutable.value = mutable.value.copy(error = e.message ?: "查询失败")
        } finally {
            pollInFlight = false
        }
    }

    private suspend fun update(session: ContributionLoginSession, o: ContributionLoginRepository.Owner) {
        mutable.value = mutable.value.copy(session = session, error = session.reason)
        if (session.state == "COMPLETED" && refreshedSession != session.sessionId) {
            refreshedSession = session.sessionId
            repo.refreshIdentity(o)
        }
    }

    fun leave() {
        updateCredentialId = null
        abandon()
        mutable.value = mutable.value.copy(session = null, busy = false, consentAccepted = false)
    }

    override fun onCleared() {
        AccountSessionStore.removeLibraryAccountChangedListener(accountListener)
        super.onCleared()
    }
}
