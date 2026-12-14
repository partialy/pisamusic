package cn.partialy.pm.customsource.runtime

import cn.partialy.pm.customsource.CustomSourceDiagnostics
import cn.partialy.pm.customsource.model.CustomSourceLimits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.security.MessageDigest

/** Client owns the isolated-process slot; this layer tracks versions and circuit health. */
class RuntimeScheduler(private val runner:suspend (String,LxRuntimeRequest?,Long,Boolean)->LxRuntimeResult) {
    private data class State(val failures:Int,val until:Long)
    private val guard=Any()
    private val clockOrigin=System.nanoTime()
    private fun nowMs()=(System.nanoTime()-clockOrigin)/1_000_000
    private val breaker=LinkedHashMap<String,State>()
    private val active=mutableMapOf<String,MutableSet<Job>>()
    private val recoverable=setOf("SCRIPT_TIMEOUT","SCRIPT_RUNTIME_ERROR","HTTP_NETWORK_ERROR","HTTP_TIMEOUT","RUNTIME_EXITED","RUNTIME_START_FAILED","BRIDGE_UNAVAILABLE","INVALID_MEDIA_URL","NO_RESOURCE")
    companion object {
        fun fingerprint(script:String):String=MessageDigest.getInstance("SHA-256").digest(script.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    fun cancelVersion(sha:String) {
        val jobs=synchronized(guard){active[sha]?.toList().orEmpty()}
        jobs.forEach{it.cancel(CancellationException("ROUTE_CHANGED"))}
    }
    fun onRegistryChanged(previous:cn.partialy.pm.customsource.model.CustomSourceRegistry,next:cn.partialy.pm.customsource.model.CustomSourceRegistry){
        val now=next.scripts.associateBy{it.id}
        previous.scripts.filter{old->
            val current=now[old.id]
            current==null||current.sha256!=old.sha256||(old.enabled&&!current.enabled)||
                (previous.enabled&&!next.enabled)||(previous.playbackMode!=cn.partialy.pm.customsource.model.ProviderMode.builtin&&next.playbackMode==cn.partialy.pm.customsource.model.ProviderMode.builtin)||(previous.downloadMode!=cn.partialy.pm.customsource.model.ProviderMode.builtin&&next.downloadMode==cn.partialy.pm.customsource.model.ProviderMode.builtin)
        }.forEach{cancelVersion(it.sha256)}
    }
    suspend fun run(script:String,request:LxRuntimeRequest?=null,timeoutMs:Long=CustomSourceLimits.TIMEOUT_MS,network:Boolean=false):LxRuntimeResult{
        val key=fingerprint(script)
        return CustomSourceDiagnostics.track(if(request==null)"script_init" else "script_resolve",key,request?.source){coroutineScope{
        val job=currentCoroutineContext()[Job]?:error("RUNTIME_START_FAILED")
        synchronized(guard){
            val now=nowMs()
            breaker.entries.removeAll{it.value.until>0&&it.value.until<=now}
            check((breaker[key]?.until?:0)<=now){"CIRCUIT_OPEN"}
            check(active.values.sumOf{it.size}<5){"RUNTIME_BUSY"}
            active.getOrPut(key){mutableSetOf()}.add(job)
        }
        try{
            val result=runner(script,request,timeoutMs.coerceIn(1,CustomSourceLimits.TIMEOUT_MS),network)
            currentCoroutineContext().ensureActive()
            synchronized(guard){breaker.remove(key)}
            result
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            if(e.message in recoverable)synchronized(guard){
                if(breaker.size>=200&&key !in breaker)breaker.remove(breaker.keys.first())
                val failures=(breaker[key]?.failures?:0)+1
                breaker[key]=State(failures,if(failures>=3)nowMs()+60_000 else 0)
            }
            throw e
        }finally{synchronized(guard){active[key]?.let{jobs->jobs.remove(job);if(jobs.isEmpty())active.remove(key)}}}
        }}
    }
}
