package cn.partialy.pm.customsource.bridge

import cn.partialy.pm.customsource.security.ScriptNetworkPolicy
import com.google.gson.JsonParser
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import cn.partialy.pm.customsource.model.CustomSourceLimits
import okhttp3.*
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ScriptHttpOptions(
    val method:String="GET",val headers:Map<String,String> = emptyMap(),
    val body:String?=null,val form:Map<String,String>?=null,val timeoutMs:Long=CustomSourceLimits.TIMEOUT_MS,
)
data class ScriptHttpResponse(val statusCode:Int,val headers:Map<String,List<String>>,val body:Any)
fun interface ScriptRequestTransport { suspend fun request(url:String,options:ScriptHttpOptions):ScriptHttpResponse }

/** 独立网络原语；暂不注入 Native Runtime。禁止复用带账号或签名的业务客户端。 */
class ScriptHttpBridge {
    private val client=OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY).dns(ScriptNetworkPolicy.guardedDns())
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .cookieJar(CookieJar.NO_COOKIES).authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
        .connectionPool(ConnectionPool(0,1,TimeUnit.SECONDS))
        .connectTimeout(CustomSourceLimits.TIMEOUT_MS,TimeUnit.MILLISECONDS)
        .readTimeout(CustomSourceLimits.TIMEOUT_MS,TimeUnit.MILLISECONDS)
        .writeTimeout(CustomSourceLimits.TIMEOUT_MS,TimeUnit.MILLISECONDS)
        .callTimeout(CustomSourceLimits.TIMEOUT_MS,TimeUnit.MILLISECONDS)
        .build()
    private val blocked=Regex("^(host|cookie|authorization|proxy-.*|connection|transfer-encoding|content-length|upgrade|te|trailer|expect|x-pm-.*)$",RegexOption.IGNORE_CASE)
    private val methods=setOf("GET","POST","HEAD","PUT","DELETE","PATCH","OPTIONS")
    private data class Wire(val status:Int,val headers:Headers,val text:String)
    private suspend fun execute(request:Request, responseLimit:Int, strictUtf8:Boolean):Wire=suspendCancellableCoroutine { continuation ->
        val call=client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object:Callback {
            override fun onFailure(call:Call,e:IOException) {
                if(continuation.isActive) continuation.resumeWithException(IllegalStateException(
                    if(e is java.io.InterruptedIOException) "HTTP_TIMEOUT"
                    else if(e.message=="SECURITY_VIOLATION") "SECURITY_VIOLATION" else "HTTP_NETWORK_ERROR"))
            }
            override fun onResponse(call:Call,response:Response) {
                try {
                    val result=response.use { res ->
                        if(res.code in 300..399) Wire(res.code,res.headers,"")
                        else {
                            require(res.header("Content-Encoding").let { it==null||it.equals("identity",true) }) { "UNSUPPORTED_ENCODING" }
                            val output=ByteArrayOutputStream()
                            res.body?.byteStream()?.use { input ->
                                val buf=ByteArray(8192)
                                while(true) {
                                    val count=input.read(buf);if(count<0) break
                                    require(output.size()+count<=responseLimit) { "RESPONSE_TOO_LARGE" }
                                    output.write(buf,0,count)
                                }
                            }
                            val text=if(strictUtf8) Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(output.toByteArray())).toString() else output.toString(Charsets.UTF_8.name())
                            Wire(res.code,res.headers,text)
                        }
                    }
                    if(continuation.isActive) continuation.resume(result)
                } catch(e:Exception) {
                    if(continuation.isActive) continuation.resumeWithException(IllegalStateException(
                        if(e is java.io.InterruptedIOException) "HTTP_TIMEOUT" else e.message?.takeIf { it in setOf("RESPONSE_TOO_LARGE","UNSUPPORTED_ENCODING") } ?: "HTTP_NETWORK_ERROR"))
                }
            }
        })
    }
    suspend fun request(raw:String, options:ScriptHttpOptions=ScriptHttpOptions(), httpsOnly:Boolean=false):ScriptHttpResponse =
        withTimeoutOrNull(options.timeoutMs.coerceIn(1,CustomSourceLimits.TIMEOUT_MS)) {
            val method=options.method.uppercase(java.util.Locale.ROOT)
            require(method in methods) { "INVALID_METHOD" }
            require(options.headers.size<=32) { "INVALID_HEADERS" }
            val headers=Headers.Builder()
            options.headers.forEach { (k,v)->
                if(!k.equals("Accept-Encoding",true)) {
                    require(!blocked.matches(k)&&v.length<=4096) { "INVALID_HEADERS" }
                    headers.add(k,v)
                }
            }
            headers.set("Accept-Encoding","identity")
            require(options.body==null||options.form==null) { "INVALID_BODY" }
            require(method !in setOf("GET","HEAD")||options.body==null&&options.form==null) { "INVALID_BODY" }
            require(options.body?.toByteArray(Charsets.UTF_8)?.size?.let { it<=1024*1024 }!=false) { "INVALID_BODY" }
            val body=when {
                options.form!=null -> {
                    require(options.form.size<=128&&options.form.entries.sumOf{it.key.length.toLong()+it.value.length}<=262144) { "INVALID_BODY" }
                    FormBody.Builder().apply { options.form.forEach { (k,v)->add(k,v) } }.build().also {
                        require(it.contentLength()<=1024*1024) { "INVALID_BODY" }
                    }
                }
                options.body!=null -> options.body.toRequestBody(headers["Content-Type"]?.toMediaTypeOrNull())
                method in setOf("POST","PUT","PATCH") -> ByteArray(0).toRequestBody(null)
                else -> null
            }
            var url=ScriptNetworkPolicy.parseUrl(raw,httpsOnly)
            repeat(6) { hop ->
                val res=execute(Request.Builder().url(url).headers(headers.build()).method(method,body).build(),if(httpsOnly)5*1024*1024 else 4*1024*1024,httpsOnly)
                val location=res.headers["Location"]
                if(res.status in setOf(301,302,303,307,308)&&location!=null) {
                    require(hop<5&&method in setOf("GET","HEAD")) { "REDIRECT_BLOCKED" }
                    val next=ScriptNetworkPolicy.parseUrl(url.resolve(location)?.toString() ?: error("INVALID_URL"),httpsOnly)
                    require(!url.isHttps||next.isHttps) { "REDIRECT_BLOCKED" }
                    if(url.scheme!=next.scheme||url.host!=next.host||url.port!=next.port) {
                        headers.build().names().filterNot{it.equals("Accept-Encoding",true)}.forEach{headers.removeAll(it)}
                    }
                    url=next
                } else {
                    val safeHeaders=res.headers.toMultimap().filterKeys { !it.equals("Set-Cookie",true) }
                    val parsed=if(httpsOnly) res.text else runCatching { JsonParser.parseString(res.text) }.getOrNull() ?: res.text
                    return@withTimeoutOrNull ScriptHttpResponse(res.status,safeHeaders,parsed)
                }
            }
            error("REDIRECT_BLOCKED")
        } ?: error("HTTP_TIMEOUT")
}
