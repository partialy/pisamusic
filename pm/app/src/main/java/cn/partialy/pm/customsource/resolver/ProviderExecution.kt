package cn.partialy.pm.customsource.resolver

import cn.partialy.pm.customsource.model.ProviderMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

sealed interface ProviderResult<out L,out B>{
    data class Local<L>(val value:L):ProviderResult<L,Nothing>
    data class Builtin<B>(val value:B):ProviderResult<Nothing,B>
}
/** Never race a side-effecting server operation against another provider. */
suspend fun <L:Any,B> executeProviderOrder(mode:ProviderMode,local:suspend ()->L?,builtin:suspend ()->B,canFallback:(Throwable)->Boolean):ProviderResult<L,B>{
    suspend fun callLocal():ProviderResult.Local<L>?{
        currentCoroutineContext().ensureActive()
        val value=local()
        currentCoroutineContext().ensureActive()
        return value?.let{ProviderResult.Local(it)}
    }
    suspend fun callBuiltin():ProviderResult.Builtin<B>{
        currentCoroutineContext().ensureActive()
        val value=builtin()
        currentCoroutineContext().ensureActive()
        return ProviderResult.Builtin(value)
    }
    if(mode==ProviderMode.builtin)return callBuiltin()
    if(mode==ProviderMode.builtin_first){
        try{return callBuiltin()}catch(e:CancellationException){throw e}catch(e:Exception){
            if(!canFallback(e))throw e
            return callLocal()?:throw e
        }
    }
    return callLocal()?:if(mode==ProviderMode.custom_only)throw ResourceResolveException("NO_RESOURCE")else callBuiltin()
}
