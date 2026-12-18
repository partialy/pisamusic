package cn.partialy.pm.customsource.runtime

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import cn.partialy.pm.customsource.bridge.ScriptHttpOptions
import cn.partialy.pm.customsource.bridge.ScriptHttpResponse
import cn.partialy.pm.customsource.bridge.ScriptRequestTransport
import cn.partialy.pm.customsource.model.CustomSourceLimits
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicInteger

/** Isolated UID: no app storage access or Internet permission. HTTP is brokered by the owning app. */
class CustomSourceRuntimeService : Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val gson=Gson()
    private var active:Session?=null
    private val handler=Handler(Looper.getMainLooper(),::receive)
    private val inbox=Messenger(handler)
    private class Session(val id:String,val uid:Int,val peer:Messenger) {
        val waiting=mutableMapOf<Int,CompletableDeferred<String>>()
        val sequence=AtomicInteger()
        var job:Job?=null
    }
    override fun onBind(intent:Intent?):IBinder {
        check(android.os.Process.isIsolated()){"SECURITY_VIOLATION"}
        return inbox.binder
    }
    private fun receive(message:Message):Boolean {
        val data=message.data
        val id=data.getString(RuntimeWire.SESSION).orEmpty()
        if(message.what==RuntimeWire.RUN){
            val peer=message.replyTo
            if(active!=null||peer==null||id.length!=36){
                RuntimeWire.closePayload(data)
                if(peer!=null)runCatching{RuntimeWire.send(peer,RuntimeWire.ERROR,id,Bundle().apply{putString("code","RUNTIME_BUSY")})}
                return true
            }
            val memory=RuntimeWire.takeMemory(data) ?: return true
            val session=Session(id,message.sendingUid,peer)
            active=session
            session.job=scope.launch(start=CoroutineStart.UNDISPATCHED){
                try{
                    val script=withContext(Dispatchers.IO){RuntimeWire.read(memory,CustomSourceLimits.MAX_SCRIPT_BYTES)}
                    val request=data.getString("request")?.let{gson.fromJson(it,LxRuntimeRequest::class.java)}
                    val timeout=data.getLong("timeout",CustomSourceLimits.TIMEOUT_MS).coerceIn(1,CustomSourceLimits.TIMEOUT_MS)
                    val preload=withContext(Dispatchers.IO){assets.open("lx-preload.js").bufferedReader().use{it.readText()}}
                    val transport=if(data.getBoolean("network")) ScriptRequestTransport{url,options->broker(session,url,options)} else null
                    val result=QuickJsRuntime(preload,transport=transport).run(script,request,timeout)
                    RuntimeWire.send(peer,RuntimeWire.RESULT,id,Bundle().apply{putString("result",gson.toJson(result))})
                }catch(e:CancellationException){
                    runCatching{RuntimeWire.send(peer,RuntimeWire.ERROR,id,Bundle().apply{putString("code","SCRIPT_TIMEOUT")})}
                }catch(e:Exception){
                    runCatching{RuntimeWire.send(peer,RuntimeWire.ERROR,id,Bundle().apply{putString("code",RuntimeWire.errorCode(e))})}
                }finally{
                    runCatching{memory.close()}
                    session.waiting.values.forEach{it.cancel()};session.waiting.clear()
                    if(active===session)active=null
                }
            }
            return true
        }
        val session=active
        if(session==null||session.id!=id||session.uid!=message.sendingUid){RuntimeWire.closePayload(data);return true}
        if(message.what==RuntimeWire.HTTP_RESULT){
            val memory=RuntimeWire.takeMemory(data)
            val deferred=session.waiting[data.getInt("requestId")]
            if(memory==null){deferred?.completeExceptionally(IllegalStateException(data.getString("code")?:"HTTP_NETWORK_ERROR"))}
            else if(deferred==null)memory.close()
            else scope.launch(start=CoroutineStart.UNDISPATCHED){
                try{deferred.complete(withContext(Dispatchers.IO){RuntimeWire.read(memory,RuntimeWire.MAX_HTTP_RESULT)})}
                catch(e:Exception){deferred.completeExceptionally(e)}
                finally{runCatching{memory.close()}}
            }
        }else RuntimeWire.closePayload(data)
        return true
    }
    private suspend fun broker(session:Session,url:String,options:ScriptHttpOptions):ScriptHttpResponse=withContext(Dispatchers.Main.immediate){
        check(active===session){"CANCELLED"}
        require(session.waiting.size<4){"HTTP_BUSY"}
        val requestId=session.sequence.incrementAndGet()
        require(requestId<=32){"HTTP_BUSY"}
        val deferred=CompletableDeferred<String>()
        session.waiting[requestId]=deferred
        try{
            val json=gson.toJson(mapOf("url" to url,"options" to options))
            RuntimeWire.withPayload(json,RuntimeWire.MAX_OPTIONS){memory->
                RuntimeWire.send(session.peer,RuntimeWire.HTTP,session.id,Bundle().apply{
                    putInt("requestId",requestId);putParcelable(RuntimeWire.MEMORY,memory)
                })
            }
            val raw=deferred.await()
            val obj=JsonParser.parseString(raw).asJsonObject
            gson.fromJson(obj,ScriptHttpResponse::class.java)
        }finally{
            session.waiting.remove(requestId)
            runCatching{RuntimeWire.send(session.peer,RuntimeWire.HTTP_CANCEL,session.id,Bundle().apply{putInt("requestId",requestId)})}
        }
    }
    override fun onUnbind(intent:Intent?):Boolean {
        active?.job?.cancel()
        return false
    }
    override fun onDestroy(){scope.cancel();super.onDestroy()}
}
