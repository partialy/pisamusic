package cn.partialy.pm.customsource.resolver

import cn.partialy.pm.customsource.model.CustomSourceRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import cn.partialy.pm.customsource.security.ScriptNetworkPolicy

data class ResourceResolveInput(val source: String?, val quality: String?, val musicInfoJson: String)
data class ResolvedResource(val url: String, val provider: ResourceCandidate, val revision: Long)
data class ResourceAttempt(val provider: ResourceCandidate, val outcome: String, val code: String?, val elapsedMs: Long)
class ResourceResolveException(val code: String): Exception(code)

/** 仅逻辑路由，不直接接入播放器。授权由可信业务层注入，禁止用 UI 开关代替。 */
class ResourceProviderRouter(
    private val snapshot: () -> CustomSourceRegistry,
    private val authorizeExternal: suspend (ResourceResolveInput) -> Boolean,
    private val builtin: suspend (ResourceResolveInput) -> String,
    private val custom: suspend (ResourceCandidate.Custom, ResourceResolveInput, Long) -> String,
    private val onAttempt: (ResourceAttempt) -> Unit = {},
) {
    private fun stillEnabled(candidate: ResourceCandidate.Custom): Boolean {
        val current = snapshot()
        return current.enabled && current.playbackMode.name != "builtin" && current.scripts.any {
            it.id == candidate.id && it.sha256 == candidate.sha256 && it.enabled
        }
    }
    private fun validateUrl(raw: String): String {
        return try { ScriptNetworkPolicy.parseUrl(raw).toString() } catch(e: Exception) {
            throw ResourceResolveException(if(e.message=="SECURITY_VIOLATION") "SECURITY_VIOLATION" else "INVALID_MEDIA_URL")
        }
    }
    suspend fun resolve(input: ResourceResolveInput, totalMs: Long = 20_000): ResolvedResource {
        val initial = snapshot()
        val started = System.nanoTime()
        val budget = totalMs.coerceIn(1,20_000)
        fun remaining() = budget - (System.nanoTime() - started) / 1_000_000
        suspend fun allowed(): Boolean {
            val ms = remaining()
            if(ms <= 0) throw ResourceResolveException("SCRIPT_TIMEOUT")
            return try { withTimeout(ms) { authorizeExternal(input) } } catch(e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                throw ResourceResolveException("SCRIPT_TIMEOUT")
            }
        }
        val authorized = initial.enabled && initial.playbackMode.name != "builtin" && input.source != null && allowed()
        val candidates = CustomSourceCandidatePlanner.plan(initial,input.source,input.quality,authorized)
        if(candidates.isEmpty()) throw ResourceResolveException(if(authorized) "NO_RESOURCE" else "AUTHORIZATION_REQUIRED")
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
                        if(!stillEnabled(candidate)) { report("skipped","ROUTE_CHANGED"); continue }
                        if(!allowed()) throw ResourceResolveException("AUTHORIZATION_REQUIRED")
                        val timeout=remaining().coerceAtMost(8000)
                        if(timeout<=0) throw ResourceResolveException("SCRIPT_TIMEOUT")
                        val result=withTimeout(timeout) { custom(candidate,input,timeout) }
                        if(!stillEnabled(candidate)) throw ResourceResolveException("ROUTE_CHANGED")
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
                if(code in CustomSourceCandidatePlanner.terminalErrors) throw ResourceResolveException(code)
            }
        }
        throw ResourceResolveException(if(remaining()<=0) "SCRIPT_TIMEOUT" else "NO_RESOURCE")
    }
}
