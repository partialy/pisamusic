package cn.partialy.pm.customsource.runtime

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import cn.partialy.pm.customsource.bridge.ScriptHttpBridge
import cn.partialy.pm.customsource.bridge.ScriptHttpOptions
import cn.partialy.pm.customsource.model.CustomSourceLimits
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** One isolated PM runtime at a time. A bounded, cancellable queue includes binding time. */
class IsolatedRuntimeClient(context:Context,private val http:ScriptHttpBridge=ScriptHttpBridge()) {
    private val app=context.applicationContext
    private val gson=Gson()
    private val slot=Semaphore(1)
    private val queued=AtomicInteger()
    suspend fun run(script:String,request:LxRuntimeRequest?=null,timeoutMs:Long=CustomSourceLimits.TIMEOUT_MS,network:Boolean=false):LxRuntimeResult {
        require(script.toByteArray(Charsets.UTF_8).size in 1..CustomSourceLimits.MAX_SCRIPT_BYTES){"SCRIPT_TOO_LARGE"}
        if(queued.incrementAndGet()>5){queued.decrementAndGet();error("RUNTIME_BUSY")}
        try{
            return withTimeout(timeoutMs.coerceIn(1,CustomSourceLimits.TIMEOUT_MS)){
                slot.withPermit{withContext(Dispatchers.Main.immediate){execute(script,request,timeoutMs,network)}}
            }
        }catch(e:TimeoutCancellationException){
            currentCoroutineContext().ensureActive()
            throw IllegalStateException("SCRIPT_TIMEOUT")
        }finally{queued.decrementAndGet()}
    }
    private fun parseOptions(raw:String):Pair<String,ScriptHttpOptions> {
        val obj=JsonParser.parseString(raw).asJsonObject
        require(obj.keySet()==setOf("url","options")){"INVALID_REQUEST"}
        val url=obj.get("url").asString
        require(url.length<=8192){"INVALID_REQUEST"}
        val options=obj.getAsJsonObject("options")
        require(options.keySet().all{it in setOf("method","headers","body","form","timeoutMs")}){"INVALID_REQUEST"}
        fun text(key:String):String?=options.get(key)?.takeUnless{it.isJsonNull}?.let{
            require(it.isJsonPrimitive&&it.asJsonPrimitive.isString){"INVALID_REQUEST"};it.asString
        }
        fun map(key:String):Map<String,String>?=options.get(key)?.takeUnless{it.isJsonNull}?.asJsonObject?.entrySet()?.associate{
            require(it.value.isJsonPrimitive&&it.value.asJsonPrimitive.isString){"INVALID_REQUEST"};it.key to it.value.asString
        }
        return url to ScriptHttpOptions(text("method")?:"GET",map("headers").orEmpty(),text("body"),map("form"),options.get("timeoutMs")?.asLong?:CustomSourceLimits.TIMEOUT_MS)
    }
    private suspend fun execute(script:String,request:LxRuntimeRequest?,timeoutMs:Long,network:Boolean):LxRuntimeResult=coroutineScope {
        val session=UUID.randomUUID().toString()
        val connected=CompletableDeferred<Messenger>()
        val result=CompletableDeferred<LxRuntimeResult>()
        val jobs=mutableMapOf<Int,Job>()
        val seen=mutableSetOf<Int>()
        var accepting=true
        var isolatedUid:Int?=null
        var peer:Messenger?=null
        fun error(code:String){result.completeExceptionally(IllegalStateException(code));connected.completeExceptionally(IllegalStateException(code))}
        val handler=Handler(Looper.getMainLooper()){message:Message->
            val data=message.data
            val uid=message.sendingUid
            if(!accepting||data.getString(RuntimeWire.SESSION)!=session||uid<0||uid==Process.myUid()||(isolatedUid!=null&&uid!=isolatedUid)){
                RuntimeWire.closePayload(data)
                if(accepting&&data.getString(RuntimeWire.SESSION)==session)error("SECURITY_VIOLATION")
                return@Handler true
            }
            isolatedUid=uid
            when(message.what){
                RuntimeWire.RESULT->{
                    val raw=data.getString("result").orEmpty()
                    runCatching{
                        require(raw.length in 1..65536){"INVALID_RUNTIME_REPLY"}
                        val value=gson.fromJson(raw,LxRuntimeResult::class.java)
                        require(value.capabilities.isNotEmpty()&&value.capabilities.size<=5&&value.capabilities.all{it.source in CustomSourceLimits.platforms&&it.qualities.isNotEmpty()&&it.qualities.all{q->q in CustomSourceLimits.qualities}}){"INVALID_RUNTIME_REPLY"}
                        result.complete(value)
                    }.onFailure{error("INVALID_RUNTIME_REPLY")}
                }
                RuntimeWire.ERROR->error(RuntimeWire.errorCode(IllegalStateException(data.getString("code"))))
                RuntimeWire.HTTP_CANCEL->jobs.remove(data.getInt("requestId"))?.cancel()
                RuntimeWire.HTTP->{
                    val key=data.getInt("requestId")
                    val memory=RuntimeWire.takeMemory(data)
                    val target=peer
                    if(!network||target==null||memory==null||key !in 1..32||!seen.add(key)||jobs.size>=4){
                        memory?.close()
                        if(target!=null)runCatching{RuntimeWire.send(target,RuntimeWire.HTTP_RESULT,session,Bundle().apply{putInt("requestId",key);putString("code","HTTP_BUSY")})}
                    }else{
                        val job=launch(start=CoroutineStart.LAZY){
                            try{
                                val (url,options)=withContext(Dispatchers.IO){parseOptions(RuntimeWire.read(memory,RuntimeWire.MAX_OPTIONS))}
                                val response=http.request(url,options)
                                withContext(Dispatchers.IO){
                                    RuntimeWire.withPayload(gson.toJson(response),RuntimeWire.MAX_HTTP_RESULT){payload->
                                        RuntimeWire.send(target,RuntimeWire.HTTP_RESULT,session,Bundle().apply{putInt("requestId",key);putParcelable(RuntimeWire.MEMORY,payload)})
                                    }
                                }
                            }catch(e:CancellationException){throw e}
                            catch(e:Exception){
                                runCatching{RuntimeWire.send(target,RuntimeWire.HTTP_RESULT,session,Bundle().apply{putInt("requestId",key);putString("code",RuntimeWire.errorCode(e))})}
                            }finally{runCatching{memory.close()};jobs.remove(key)}
                        }
                        jobs[key]=job;job.start()
                    }
                }
                else->RuntimeWire.closePayload(data)
            }
            true
        }
        val inbox=Messenger(handler)
        val connection=object:ServiceConnection{
            override fun onServiceConnected(name:ComponentName,service:IBinder){val target=Messenger(service);peer=target;connected.complete(target)}
            override fun onServiceDisconnected(name:ComponentName){error("RUNTIME_EXITED")}
            override fun onBindingDied(name:ComponentName){error("RUNTIME_EXITED")}
            override fun onNullBinding(name:ComponentName){error("RUNTIME_START_FAILED")}
        }
        val bound=app.bindIsolatedService(Intent(app,CustomSourceRuntimeService::class.java),Context.BIND_AUTO_CREATE,session.replace("-",""),app.mainExecutor,connection)
        check(bound){"RUNTIME_START_FAILED"}
        try{
            val target=connected.await()
            val payload=request?.let{gson.toJson(it)}
            require(payload==null||payload.length<=128*1024){"INVALID_REQUEST"}
            withContext(Dispatchers.IO){
                RuntimeWire.withPayload(script,CustomSourceLimits.MAX_SCRIPT_BYTES){memory->
                    RuntimeWire.send(target,RuntimeWire.RUN,session,Bundle().apply{
                        putParcelable(RuntimeWire.MEMORY,memory);putString("request",payload);putLong("timeout",timeoutMs);putBoolean("network",network)
                    },inbox)
                }
            }
            result.await()
        }finally{
            accepting=false
            jobs.values.toList().forEach{it.cancel()}
            jobs.clear()
            runCatching{app.unbindService(connection)}
        }
    }
}
