package cn.partialy.pm.customsource

import kotlinx.coroutines.CancellationException
import java.util.UUID

data class CustomSourceDiagnosticEvent(
    val traceId:String,val action:String,val outcome:String,val durationMs:Long,
    val versionFingerprint:String?,val source:String?,val errorCode:String?,
)

/** Only allowlisted metadata can cross the diagnostic boundary. No raw errors, URLs or JS. */
object CustomSourceDiagnostics {
    private val actions=setOf("script_init","script_resolve","script_import","script_update","script_test","script_delete","script_enable","script_reorder","script_configure")
    private val codes=setOf("CANCELLED","SCRIPT_TIMEOUT","SCRIPT_RUNTIME_ERROR","HTTP_NETWORK_ERROR","HTTP_TIMEOUT","IMPORT_TIMEOUT","RUNTIME_EXITED","RUNTIME_START_FAILED","BRIDGE_UNAVAILABLE","INVALID_MEDIA_URL","NO_RESOURCE","RUNTIME_BUSY","CIRCUIT_OPEN","SECURITY_VIOLATION","HOST_ACCESS_DENIED","IMPORT_STALE","IMPORT_EXPIRED","AUTHORIZATION_REQUIRED","ACCESS_DENIED","QUOTA_EXHAUSTED","METADATA_INCOMPLETE","SOURCE_UNSUPPORTED","QUALITY_UNSUPPORTED","ROUTE_CHANGED","DUPLICATE_SCRIPT","SCRIPT_TOO_LARGE","INVALID_METADATA","NOT_INITIALIZED")
    @Volatile private var sinkFactory:(()->(CustomSourceDiagnosticEvent)->Unit)?=null
    fun bind(factory:()->(CustomSourceDiagnosticEvent)->Unit){sinkFactory=factory}
    suspend fun <T> track(action:String,sha:String?=null,source:String?=null,block:suspend ()->T):T {
        val sink=runCatching{sinkFactory?.invoke()}.getOrNull()
        val started=System.nanoTime()
        val trace=UUID.randomUUID().toString()
        fun finish(outcome:String,code:String?=null){
            if(action !in actions)return
            val event=CustomSourceDiagnosticEvent(trace,action,outcome,(System.nanoTime()-started).coerceAtLeast(0)/1_000_000,
                sha?.takeIf{it.matches(Regex("[a-f0-9]{64}"))}?.take(16),
                source?.takeIf{it in setOf("kg","wy","kw","tx","mg")},
                code?.let{if(it in codes)it else "SCRIPT_RUNTIME_ERROR"})
            runCatching{sink?.invoke(event)}
        }
        return try{block().also{finish("ok")}}
        catch(e:CancellationException){finish("cancelled","CANCELLED");throw e}
        catch(e:Exception){finish("failed",e.message?:"SCRIPT_RUNTIME_ERROR");throw e}
    }
}
