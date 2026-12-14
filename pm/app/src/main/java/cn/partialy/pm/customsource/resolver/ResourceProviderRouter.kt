package cn.partialy.pm.customsource.resolver

import cn.partialy.pm.customsource.model.CustomSourceRegistry
import cn.partialy.pm.customsource.model.CustomSourceLimits
import cn.partialy.pm.customsource.model.ResourcePurpose
import cn.partialy.pm.customsource.model.modeFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import cn.partialy.pm.customsource.security.ScriptNetworkPolicy

data class ResourceResolveInput(val source: String?, val quality: String?, val musicInfoJson: String, val purpose: ResourcePurpose = ResourcePurpose.PLAY)
enum class ResourceQuotaAccounting { LOCAL_EXEMPT, BUILTIN_MANAGED }
data class ResolvedResource(val url: String, val provider: ResourceCandidate, val revision: Long) {
    val quotaAccounting: ResourceQuotaAccounting get() = if (provider is ResourceCandidate.Custom) ResourceQuotaAccounting.LOCAL_EXEMPT else ResourceQuotaAccounting.BUILTIN_MANAGED
}
data class ResourceAttempt(val provider: ResourceCandidate, val outcome: String, val code: String?, val elapsedMs: Long)
class ResourceResolveException(val code: String): Exception(code)

/** 本地脚本不申请 Server 取链配额。授权仅检查可信业务层的资源访问策略，不使用配额作为本地授权条件。 */
class ResourceProviderRouter(
    private val snapshot: () -> CustomSourceRegistry,
    private val authorizeExternal: suspend (ResourceResolveInput) -> Boolean,
    private val builtin: suspend (ResourceResolveInput) -> String,
    private val custom: suspend (ResourceCandidate.Custom, ResourceResolveInput, Long) -> String,
    private val onAttempt: (ResourceAttempt) -> Unit = {},
) {
    private fun stillEnabled(candidate: ResourceCandidate.Custom, purpose: ResourcePurpose): Boolean {
        val current = snapshot()
        return current.enabled && current.modeFor(purpose).name != "builtin" && current.scripts.any {
            it.id == candidate.id && it.sha256 == candidate.sha256 && it.enabled
        }
    }
    private fun validateUrl(raw: String): String {
        return try { ScriptNetworkPolicy.parseUrl(raw).toString() } catch(e: Exception) {
            throw ResourceResolveException(if(e.message=="SECURITY_VIOLATION") "SECURITY_VIOLATION" else "INVALID_MEDIA_URL")
        }
    }
    suspend fun resolve(input: ResourceResolveInput, totalMs: Long = CustomSourceLimits.TIMEOUT_MS): ResolvedResource {
        val initial = snapshot()
        val started = System.nanoTime()
        val budget = totalMs.coerceIn(1,CustomSourceLimits.TIMEOUT_MS)
        fun remaining() = budget - (System.nanoTime() - started) / 1_000_000
        suspend fun allowed(): Boolean {
            val ms = remaining()
            if(ms <= 0) throw ResourceResolveException("SCRIPT_TIMEOUT")
            return try { withTimeout(ms) { authorizeExternal(input) } } catch(e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                throw ResourceResolveException("SCRIPT_TIMEOUT")
            }
        }
        val authorized = initial.enabled && initial.modeFor(input.purpose).name != "builtin" && input.source != null && allowed()
        val candidates = CustomSourceCandidatePlanner.plan(initial,input.source,input.quality,authorized,input.purpose)
        if(candidates.isEmpty()) throw ResourceResolveException(if(authorized) "NO_RESOURCE" else "AUTHORIZATION_REQUIRED")
        var proxyQuotaDenied = false
        for(candidate in candidates) {
            currentCoroutineContext().ensureActive()
            if(remaining() <= 0) throw ResourceResolveException("SCRIPT_TIMEOUT")
            val attemptStarted=System.nanoTime()
            fun report(outcome:String, code:String?=null) {
                runCatching { onAttempt(ResourceAttempt(candidate,outcome,code,(System.nanoTime()-attemptStarted)/1_000_000)) }
            }
            try {
                val url = when(candidate) {
                    ResourceCandidate.Builtin -> withTimeout(remaining().coerceAtLeast(1)) { builtin(input) }.takeIf { it.isNotBlank() && it!="error" } ?: throw ResourceResolveException("NO_RESOURCE")
                    is ResourceCandidate.Custom -> {
                        if(!stillEnabled(candidate,input.purpose)) { report("skipped","ROUTE_CHANGED"); continue }
                        if(!allowed()) throw ResourceResolveException("AUTHORIZATION_REQUIRED")
                        val timeout=remaining().coerceAtMost(CustomSourceLimits.TIMEOUT_MS)
                        if(timeout<=0) throw ResourceResolveException("SCRIPT_TIMEOUT")
                        val result=withTimeout(timeout) { custom(candidate,input,timeout) }
                        if(!stillEnabled(candidate,input.purpose)) throw ResourceResolveException("ROUTE_CHANGED")
                        if(!allowed()) throw ResourceResolveException("AUTHORIZATION_REQUIRED")
                        validateUrl(result)
                    }
                }
                currentCoroutineContext().ensureActive()
                report("success")
                return ResolvedResource(url,candidate,initial.revision)
            } catch(e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                report("failed","SCRIPT_TIMEOUT")
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) {
                val code=(e as? ResourceResolveException)?.code ?: "SCRIPT_RUNTIME_ERROR"
                report("failed",code)
                // 仅明确标记的 Server 代理配额不足允许尝试剩余本地候选；不吞掉全局权限拒绝。
                if (candidate == ResourceCandidate.Builtin && code == "SERVER_PROXY_QUOTA_EXHAUSTED") {
                    proxyQuotaDenied = true
                    continue
                }
                if(code in CustomSourceCandidatePlanner.terminalErrors || code == "SERVER_PROXY_QUOTA_EXHAUSTED") throw ResourceResolveException(code)
            }
        }
        throw ResourceResolveException(if(remaining()<=0) "SCRIPT_TIMEOUT" else if(proxyQuotaDenied) "SERVER_PROXY_QUOTA_EXHAUSTED" else "NO_RESOURCE")
    }
}
