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
    val source: String = "kg",
    val method: String = "qr",
    val session: ContributionLoginSession? = null,
    val busy: Boolean = false,
    val loginRequired: Boolean = false,
    val error: String? = null,
    val consentAccepted: Boolean = false,
)

@HiltViewModel
class CredentialContributionViewModel @Inject constructor(private val repo: ContributionLoginRepository) : ViewModel() {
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
    fun load(force: Boolean = false) {
        val next = repo.owner()
        if (!force && next == owner && mutable.value.capabilities != null) return
        if (next == owner && action?.isActive == true) return
        generation++; action?.cancel(); owner = next; refreshedSession = null; updateCredentialId = null
        mutable.value = ContributionLoginUiState(loginRequired = next == null, busy = next != null)
        if (next == null) return
        val g = generation
        action = viewModelScope.launch {
            try {
                val cap = repo.capabilities(next)
                if (g == generation && repo.current(next)) {
                    val available = cap.sources.firstOrNull { it.qr || it.sms }
                    mutable.value = ContributionLoginUiState(
                        capabilities = cap,
                        source = available?.source ?: "kg",
                        method = if (available?.qr == false && available.sms) "sms" else "qr",
                    )
                }
            } catch (c: CancellationException) { throw c }
            catch (e: Exception) { if (g == generation) mutable.value = mutable.value.copy(busy=false,error=e.message ?: "加载失败") }
        }
    }
    fun choose(source: String, method: String = "qr") {
        val cap = mutable.value.capabilities?.sources?.firstOrNull { it.source == source } ?: return
        if (mutable.value.busy || (method=="qr" && !cap.qr) || (method=="sms" && !cap.sms)) return
        if (mutable.value.source == source && mutable.value.method == method) return
        abandon()
        if (mutable.value.source != source) updateCredentialId = null
        mutable.value = mutable.value.copy(source=source,method=method,session=null,error=null)
    }
    fun prepareUpdate(source: String, credentialId: String?) {
        val cap = mutable.value.capabilities?.sources?.firstOrNull { it.source == source } ?: return
        choose(source, if (cap.qr) "qr" else "sms")
        updateCredentialId = credentialId?.takeIf { mutable.value.source == source }
    }
    fun acceptConsent(version: String) { if (mutable.value.capabilities?.consentVersion == version) mutable.value = mutable.value.copy(consentAccepted=true) }
    private fun abandon() {
        val previous = mutable.value.session
        val oldOwner = owner
        generation++
        action?.cancel()
        if (previous != null && oldOwner != null && previous.state != "COMPLETED") {
            viewModelScope.launch { repo.cancel(oldOwner, previous.sessionId) }
        }
    }
    fun start() {
        val current = mutable.value
        val cap = current.capabilities ?: return
        if (!current.consentAccepted || current.busy) return
        abandon()
        mutable.value = current.copy(session=null,error=null)
        val o = owner ?: return
        val g = generation
        mutable.value = mutable.value.copy(busy=true)
        action = viewModelScope.launch {
            try {
                val latest = repo.capabilities(o)
                if (g != generation || !repo.current(o)) return@launch
                if (latest.consentVersion != cap.consentVersion) {
                    mutable.value = mutable.value.copy(capabilities=latest,consentAccepted=false,error="授权规则已更新，请查看萤火计划规则后重新确认")
                    return@launch
                }
                val result = repo.start(o, ContributionLoginStart(current.source,current.method,cap.consentVersion, updateCredentialId = updateCredentialId))
                if (g == generation && repo.current(o)) update(result,o)
            } catch (c: CancellationException) { throw c }
            catch (e: Exception) {
                if (g == generation && repo.current(o)) mutable.value = mutable.value.copy(consentAccepted=false,error=e.message ?: "操作失败")
            } finally { if (g == generation) mutable.value = mutable.value.copy(busy=false) }
        }
    }
    fun send(phone: String) {
        val session = mutable.value.session ?: return
        if (session.state != "READY" || !phone.matches(Regex("1\\d{10}"))) return
        perform { repo.send(it, session.sessionId, phone) }
    }
    fun verify(code: String) {
        val session = mutable.value.session ?: return
        if (session.state != "SMS_SENT" || !code.matches(Regex("\\d{4,8}"))) return
        perform { repo.verify(it, session.sessionId, code) }
    }
    private fun perform(block: suspend (ContributionLoginRepository.Owner) -> ContributionLoginSession) {
        val o = owner ?: return
        if (mutable.value.busy || !repo.current(o)) return
        val g = generation
        mutable.value = mutable.value.copy(busy=true,error=null)
        action = viewModelScope.launch {
            try {
                val session = block(o)
                if (g == generation && repo.current(o)) update(session,o)
            } catch (c: CancellationException) { throw c }
            catch (e: Exception) { if (g == generation && repo.current(o)) mutable.value = mutable.value.copy(error=e.message ?: "操作失败") }
            finally { if (g == generation) mutable.value = mutable.value.copy(busy=false) }
        }
    }
    suspend fun pollOnce() {
        val s = mutable.value.session ?: return
        val o = owner ?: return
        if (pollInFlight || mutable.value.busy || !repo.current(o) || s.state !in setOf("WAIT_SCAN","WAIT_CONFIRM","VALIDATING","AUTHORIZED")) return
        val g = generation
        pollInFlight = true
        try {
            val result = repo.poll(o,s.sessionId)
            if (g == generation && repo.current(o)) update(result,o)
        } catch (c: CancellationException) { throw c }
        catch (e: Exception) {
            if (g == generation && repo.current(o)) mutable.value=mutable.value.copy(error=e.message ?: "查询失败")
        } finally { pollInFlight=false }
    }
    private suspend fun update(session: ContributionLoginSession, o: ContributionLoginRepository.Owner) {
        mutable.value = mutable.value.copy(session=session,error=session.reason)
        if (session.state=="COMPLETED" && refreshedSession != session.sessionId) {
            refreshedSession=session.sessionId
            repo.refreshIdentity(o)
        }
    }
    fun leave() {
        updateCredentialId = null
        abandon()
        mutable.value = mutable.value.copy(session=null,busy=false,consentAccepted=false)
    }
    override fun onCleared() {
        AccountSessionStore.removeLibraryAccountChangedListener(accountListener)
        super.onCleared()
    }
}
