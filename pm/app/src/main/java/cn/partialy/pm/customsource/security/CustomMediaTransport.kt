package cn.partialy.pm.customsource.security

import okhttp3.*
import java.io.Closeable
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** Dedicated byte transport: no business headers, cookies, proxy, redirects or shared URL cache. */
object CustomMediaTransport {
    const val MAX_BYTES = 1024L * 1024 * 1024
    data class Range(val start: Long, val endInclusive: Long? = null) {
        init { require(start in 0 until MAX_BYTES && (endInclusive == null || endInclusive in start until MAX_BYTES)) }
        fun header() = "bytes=$start-${endInclusive ?: ""}"
    }
    data class Representation(val start: Long, val length: Long, val total: Long)
    fun validate(status: Int, length: String?, contentRange: String?, encoding: String?, type: String?, range: Range?): Representation {
        fun reject(): Nothing = throw IOException("INVALID_MEDIA_RESPONSE")
        if (encoding != null && !encoding.equals("identity",true)) reject()
        val mime = type?.substringBefore(';')?.trim()?.lowercase()
        if (mime == null || !(mime.startsWith("audio/") || mime in setOf("application/octet-stream","application/ogg","video/mp4"))) reject()
        val size=length?.toLongOrNull()?.takeIf{it in 1..MAX_BYTES}?:reject()
        if (range == null) {
            if (status != 200 || contentRange != null) reject()
            return Representation(0,size,size)
        }
        if(status!=206)reject()
        val match=Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)").matchEntire(contentRange.orEmpty())?:reject()
        val start=match.groupValues[1].toLongOrNull()?:reject()
        val end=match.groupValues[2].toLongOrNull()?:reject()
        val total=match.groupValues[3].toLongOrNull()?:reject()
        if(total !in 1..MAX_BYTES||start!=range.start||end<start||end>=total||end-start+1!=size||end!=(range.endInclusive?.coerceAtMost(total-1)?:total-1))reject()
        return Representation(start,size,total)
    }
    private val client=OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY).dns(ScriptNetworkPolicy.guardedDns())
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .cookieJar(CookieJar.NO_COOKIES).authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
        .connectionPool(ConnectionPool(0,1,TimeUnit.SECONDS))
        .connectTimeout(10,TimeUnit.SECONDS).readTimeout(20,TimeUnit.SECONDS).build()
    private val downloadClient=client.newBuilder().addInterceptor { chain ->
        var url=ScriptNetworkPolicy.parseUrl(chain.request().url.toString())
        for(hop in 0..5){
            val res=chain.proceed(Request.Builder().url(url).header("Accept-Encoding","identity").build())
            try {
                if(res.code in setOf(301,302,303,307,308)){
                    check(hop<5){"REDIRECT_BLOCKED"}
                    val next=ScriptNetworkPolicy.parseUrl(url.resolve(res.header("Location")?:error("REDIRECT_BLOCKED"))?.toString()?:error("REDIRECT_BLOCKED"))
                    check(!url.isHttps||next.isHttps){"REDIRECT_BLOCKED"}
                    res.close();url=next
                }else{
                    if(res.isSuccessful)validate(res.code,res.header("Content-Length"),res.header("Content-Range"),res.header("Content-Encoding"),res.header("Content-Type"),null)
                    return@addInterceptor res
                }
            }catch(e:Exception){res.close();throw IOException("INVALID_MEDIA_RESPONSE")}
        }
        throw IOException("REDIRECT_BLOCKED")
    }.build()
    /** Existing download kernel owns the Call, cancellation and file validation. Local retries restart at zero. */
    fun newFullDownloadCall(raw:String):Call =
        downloadClient.newCall(Request.Builder().url(ScriptNetworkPolicy.parseUrl(raw)).header("Accept-Encoding","identity").build())
    class Opened internal constructor(val representation:Representation, private val response:Response, val stream:InputStream):Closeable {
        val contentType:String get()=response.header("Content-Type")?:"application/octet-stream"
        val etag:String? get()=response.header("ETag")
        override fun close(){response.close()}
    }
    /** Blocking open for a worker/data-source thread. Caller owns and closes the returned response. */
    fun open(raw:String,range:Range?=null):Opened {
        var url=ScriptNetworkPolicy.parseUrl(raw)
        repeat(6){ hop->
            val request=Request.Builder().url(url).header("Accept-Encoding","identity").apply{range?.let{header("Range",it.header())}}.build()
            val res=client.newCall(request).execute()
            try{
                if(res.code in setOf(301,302,303,307,308)){
                    check(hop<5){"REDIRECT_BLOCKED"}
                    val next=ScriptNetworkPolicy.parseUrl(url.resolve(res.header("Location")?:error("REDIRECT_BLOCKED"))?.toString()?:error("REDIRECT_BLOCKED"))
                    check(!url.isHttps||next.isHttps){"REDIRECT_BLOCKED"}
                    res.close();url=next
                }else{
                    val rep=validate(res.code,res.header("Content-Length"),res.header("Content-Range"),res.header("Content-Encoding"),res.header("Content-Type"),range)
                    val input=res.body?.byteStream()?:error("INVALID_MEDIA_RESPONSE")
                    val checked=object:FilterInputStream(input){
                        private var remaining=rep.length
                        override fun read():Int {
                            val b=super.read()
                            if(b<0){if(remaining!=0L)throw IOException("PREMATURE_EOF");return -1}
                            if(remaining--<=0)throw IOException("INVALID_MEDIA_RESPONSE")
                            return b
                        }
                        override fun read(b:ByteArray,off:Int,len:Int):Int{
                            val n=super.read(b,off,len)
                            if(n<0){if(remaining!=0L)throw IOException("PREMATURE_EOF");return -1}
                            remaining-=n
                            if(remaining<0)throw IOException("INVALID_MEDIA_RESPONSE")
                            return n
                        }
                        override fun skip(n:Long):Long=0
                    }
                    return Opened(rep,res,checked)
                }
            }catch(e:Exception){res.close();throw e}
        }
        error("REDIRECT_BLOCKED")
    }
}
