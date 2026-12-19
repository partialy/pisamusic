package cn.partialy.pm.customsource.resolver

import cn.partialy.pm.customsource.model.ProviderMode
import cn.partialy.pm.customsource.model.ResourcePurpose
import cn.partialy.pm.customsource.model.modeFor
import cn.partialy.pm.customsource.runtime.LxRuntimeRequest
import cn.partialy.pm.customsource.runtime.RuntimeScheduler
import cn.partialy.pm.customsource.storage.CustomSourceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/** Not exposed to UI. The caller supplies trusted local access policy, not a Server quota reservation. */
class AuthorizedCustomSourceResolver(private val store:CustomSourceStore,private val scheduler:RuntimeScheduler){
    private fun current(candidate:ResourceCandidate.Custom,request:LxRuntimeRequest,purpose:ResourcePurpose):Boolean{
        val state=store.snapshot()
        return state.enabled&&state.modeFor(purpose)!=ProviderMode.builtin&&state.scripts.any{
            it.id==candidate.id&&it.sha256==candidate.sha256&&it.enabled&&it.capabilities.any{cap->cap.source==request.source&&request.quality in cap.qualities}
        }
    }
    suspend fun resolve(candidate:ResourceCandidate.Custom,request:LxRuntimeRequest,timeoutMs:Long,purpose:ResourcePurpose=ResourcePurpose.PLAY,authorized:suspend ()->Boolean):String {
        if(!authorized())throw ResourceResolveException("AUTHORIZATION_REQUIRED")
        if(!current(candidate,request,purpose))throw ResourceResolveException("ROUTE_CHANGED")
        val code=withContext(Dispatchers.IO){store.readCode(candidate.id)}
        if(RuntimeScheduler.fingerprint(code)!=candidate.sha256||!current(candidate,request,purpose))throw ResourceResolveException("ROUTE_CHANGED")
        val result=try{scheduler.run(code,request,timeoutMs,true)}
        catch(e:CancellationException){throw e}
        catch(e:Exception){throw ResourceResolveException(e.message?.takeIf{it.matches(Regex("[A-Z_]{3,50}"))}?:"SCRIPT_RUNTIME_ERROR")}
        if(!current(candidate,request,purpose))throw ResourceResolveException("ROUTE_CHANGED")
        if(!authorized())throw ResourceResolveException("AUTHORIZATION_REQUIRED")
        return result.url?:throw ResourceResolveException("NO_RESOURCE")
    }
}
