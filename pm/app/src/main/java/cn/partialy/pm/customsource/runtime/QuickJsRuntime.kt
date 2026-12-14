package cn.partialy.pm.customsource.runtime

import cn.partialy.pm.customsource.bridge.ScriptHttpBridge
import cn.partialy.pm.customsource.bridge.ScriptHttpOptions
import cn.partialy.pm.customsource.bridge.ScriptRequestTransport
import cn.partialy.pm.customsource.bridge.ScriptToolBridge
import cn.partialy.pm.customsource.model.CustomSourceLimits
import cn.partialy.pm.customsource.model.SourceCapability
import cn.partialy.pm.customsource.protocol.LxProtocolAdapter
import cn.partialy.pm.customsource.security.ScriptNetworkPolicy
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsInterruptedException
import com.dokar.quickjs.binding.define
import com.dokar.quickjs.binding.function
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.evaluate
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class LxRuntimeRequest(val source:String,val quality:String,val musicInfoJson:String)
data class LxRuntimeResult(val capabilities:List<SourceCapability>,val url:String?=null)

/** 单次 Native Runtime。只供隔离服务或可信测试使用，不在 UI/播放进程直接执行用户脚本。 */
class QuickJsRuntime(private val preload:String,http:ScriptHttpBridge?=null,private val transport:ScriptRequestTransport?=http?.let{client->ScriptRequestTransport{url,options->client.request(url,options)}}) {
    private val gson=Gson()
    suspend fun run(script:String,request:LxRuntimeRequest?=null,timeoutMs:Long=CustomSourceLimits.TIMEOUT_MS):LxRuntimeResult =
        withContext(Dispatchers.Default) {
            require(script.toByteArray(Charsets.UTF_8).size<=CustomSourceLimits.MAX_SCRIPT_BYTES){"SCRIPT_TOO_LARGE"}
            val metadata=LxProtocolAdapter.parseMetadata(script)
            require(preload.length<=128*1024){"INVALID_PRELOAD"}
            val timeout=timeoutMs.coerceIn(1,CustomSourceLimits.TIMEOUT_MS)
            val binding="__pisa_"+UUID.randomUUID().toString().replace("-","")
            val secret=UUID.randomUUID().toString()+UUID.randomUUID().toString()
            fun authenticate(args:Array<Any?>) { require(args.firstOrNull()==secret){"HOST_ACCESS_DENIED"} }
            val jobs=ConcurrentHashMap<Int,Job>()
            val toolCount=AtomicInteger();val httpCount=AtomicInteger();val timerCount=AtomicInteger()
            var capabilities:List<SourceCapability>?=null
            var resultUrl:String?=null
            val completed=CompletableDeferred<Unit>()
            val js=QuickJs.create(Dispatchers.IO)
            try {
                js.memoryLimit=32L*1024*1024
                js.maxStackSize=1024L*1024
                js.evaluationTimeoutMillis=timeout
                js.define(binding) {
                    function("emit") { args ->
                        authenticate(args);
                        val event=args[1] as? String?:error("INVALID_EVENT")
                        val raw=args[2] as? String?:error("INVALID_EVENT")
                        require(raw.length<=65536){"INVALID_EVENT"}
                        if(event=="inited"){
                            check(capabilities==null){"INVALID_CAPABILITY"}
                            capabilities=LxProtocolAdapter.parseCapabilities(JsonParser.parseString(raw).asJsonObject)
                        } else if(event=="result"){
                            if(request!=null){
                                val value=JsonParser.parseString(raw)
                                require(value.isJsonPrimitive&&value.asJsonPrimitive.isString){"INVALID_MEDIA_URL"}
                                resultUrl=ScriptNetworkPolicy.parseUrl(value.asString).toString()
                            }
                            completed.complete(Unit)
                        }
                        Unit
                    }
                    function("checkRequest") { args ->
                        authenticate(args)
                        val caps=capabilities?:error("NOT_INITIALIZED")
                        if(request!=null)require(caps.any{it.source==request.source&&request.quality in it.qualities}){"SOURCE_UNSUPPORTED"}
                        true
                    }
                    function("tool") { args ->
                        authenticate(args);
                        require(toolCount.incrementAndGet()<=128){"TOOL_LIMIT"}
                        ScriptToolBridge.callJson(args[1] as String,args[2] as String)
                    }
                    asyncFunction("request") { args ->
                        authenticate(args);
                        val id=(args[1] as Number).toInt()
                        val activeJob=currentCoroutineContext()[Job] ?: error("INVALID_REQUEST")
                        require(id>0 && httpCount.incrementAndGet()<=32){"HTTP_BUSY"}
                        check(jobs.putIfAbsent(id,activeJob)==null){"INVALID_REQUEST"}
                        try {
                            require(jobs.keys.count{it>0}<=4){"HTTP_BUSY"}
                            val url=args[2] as String;val raw=args[3] as String
                            require(url.length<=8192&&raw.length<=1024*1024+65536){"INVALID_REQUEST"}
                            val json=JsonParser.parseString(raw).asJsonObject
                            require(json.keySet().all{it in setOf("method","headers","body","timeout","form")}){"INVALID_REQUEST"}
                            val opts=gson.fromJson(raw,ScriptHttpOptions::class.java)
                            // Gson 缺失字段可能得到 null/0；显式处理 LX 参数。
                            val method=json.get("method")?.asString ?: "GET"
                            val headers=json.getAsJsonObject("headers")?.entrySet()?.associate{it.key to it.value.asString}.orEmpty()
                            val form=json.getAsJsonObject("form")?.entrySet()?.associate{it.key to it.value.asString}
                            val timeoutValue=json.get("timeout")?.asLong ?: CustomSourceLimits.TIMEOUT_MS
                            val response=(transport?:error("BRIDGE_UNAVAILABLE")).request(url,ScriptHttpOptions(method,headers,opts.body,form,timeoutValue))
                            gson.toJson(mapOf("ok" to true,"response" to response))
                        }catch(e:CancellationException){throw e}
                        catch(e:Exception){
                            val code=e.message?.takeIf{it in setOf("SECURITY_VIOLATION","INVALID_URL","INVALID_HEADERS","INVALID_METHOD","INVALID_BODY","RESPONSE_TOO_LARGE","REDIRECT_BLOCKED","UNSUPPORTED_ENCODING","BRIDGE_UNAVAILABLE","HTTP_TIMEOUT")} ?: "HTTP_NETWORK_ERROR"
                            gson.toJson(mapOf("ok" to false,"code" to code))
                        }finally{jobs.remove(id,activeJob)}
                    }
                    asyncFunction("sleep") { args ->
                        authenticate(args);
                        val id=(args[1] as Number).toInt();val ms=(args[2] as Number).toDouble()
                        require(id<0&&ms.isFinite()&&timerCount.incrementAndGet()<=128){"TIMER_LIMIT"}
                        val job=currentCoroutineContext()[Job]?:error("INVALID_TIMER")
                        check(jobs.putIfAbsent(id,job)==null){"INVALID_TIMER"}
                        try {require(jobs.keys.count{it<0}<=16){"TIMER_LIMIT"};delay(ms.toLong().coerceIn(0,CustomSourceLimits.TIMEOUT_MS));true}
                        finally{jobs.remove(id,job)}
                    }
                    function("cancel") { args -> authenticate(args); jobs[(args[1] as Number).toInt()]?.cancel();Unit }
                }
                val info=gson.toJson(mapOf("name" to metadata.name,"description" to metadata.description,"version" to metadata.version,"author" to metadata.author,"homepage" to metadata.homepage,"rawScript" to script))
                val payload=request?.let{
                    require(it.source in CustomSourceLimits.platforms&&it.quality in CustomSourceLimits.qualities&&it.musicInfoJson.length<=65536){"INVALID_REQUEST"}
                    gson.toJson(mapOf("source" to it.source,"action" to "musicUrl","info" to mapOf("type" to it.quality,"musicInfo" to JsonParser.parseString(it.musicInfoJson))))
                }
                // 模块词法作用域隐藏控制器；用户脚本通过间接 eval 在全局作用域执行。
                val setup="""
                    const native=globalThis[${gson.toJson(binding)}];
                                        const secret=${gson.toJson(secret)};
                    // 库的全局绑定不可删除。只保留已绑定的原生函数；所有入口强制验证模块私有 token。
                    const emitNative=native.emit.bind(native), toolNative=native.tool.bind(native), checkNative=native.checkRequest.bind(native);
                    const requestNative=native.request.bind(native), sleepNative=native.sleep.bind(native), cancelNative=native.cancel.bind(native);
                    Object.freeze(native);
                    const parse=JSON.parse.bind(JSON), stringify=JSON.stringify.bind(JSON);
                    const pending=new Map();
                    let api, initialized=false;
                    function schedule(id,promise){
                      const task=Promise.resolve(promise).then(
                        raw=>{if(pending.delete(id)) api.deliver(id,typeof raw==="string"?raw:'{"ok":false,"code":"TIMER"}');},
                        ()=>{if(pending.delete(id)) api.deliver(id,'{"ok":false,"code":"HTTP_NETWORK_ERROR"}');}
                      );
                      pending.set(id,task);
                    }
                    const host={
                      emit:(event,data)=>{emitNative(secret,event,data);if(event==="inited")initialized=true;},
                      tool:(name,args)=>toolNative(secret,name,args),
                      startRequest:(id,url,options)=>schedule(id,requestNative(secret,id,url,options)),
                      startTimer:(id,ms)=>schedule(id,sleepNative(secret,id,ms)),
                      cancelRequest:id=>{pending.delete(id);cancelNative(secret,id);}
                    };
                    api=($preload)(host,$info,"mobile","0.0.0-preview");
                    try {
                      (0,eval)(${gson.toJson(script)});
                      // LX inited marks readiness; unrelated background checks must not delay import.
                      while(!initialized && pending.size) await Promise.race(Array.from(pending.values()));
                      checkNative(secret);
                      const result=${if(payload==null)"null" else "await api.dispatch("+gson.toJson(payload)+")"};
                      emitNative(secret,"result",stringify(result));
                    } finally {
                      for(const id of Array.from(pending.keys())) host.cancelRequest(id);
                    }
                """.trimIndent()
                withTimeoutOrNull(timeout) {
                    supervisorScope {
                        val evaluation=async { js.evaluate<Any?>(setup,filename="lx-entry",asModule=true) }
                        try {
                            // The binding also waits for its own async-job queue. Once the trusted
                            // entry has emitted a validated result, cancel unrelated remaining work.
                            select<Unit> {
                                completed.onAwait { }
                                evaluation.onAwait { }
                            }
                        } finally {
                            evaluation.cancelAndJoin()
                        }
                    }
                    true
                } ?: error("SCRIPT_TIMEOUT")
                val caps=capabilities?:error("NOT_INITIALIZED")
                if(request!=null){
                    require(caps.any{it.source==request.source&&request.quality in it.qualities}){"SOURCE_UNSUPPORTED"}
                    require(resultUrl!=null){"INVALID_MEDIA_URL"}
                }
                LxRuntimeResult(caps,resultUrl)
            }catch(e:QuickJsInterruptedException){throw IllegalStateException("SCRIPT_TIMEOUT")}
            finally{jobs.values.forEach{it.cancel()};js.close()}
        }
}
