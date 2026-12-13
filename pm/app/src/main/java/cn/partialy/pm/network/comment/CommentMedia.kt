package cn.partialy.pm.network.comment

import android.content.Context
import coil.ImageLoader
import okhttp3.CookieJar
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import okhttp3.ResponseBody
import okio.BufferedSource
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.IOException
import okhttp3.OkHttpClient
import cn.partialy.pm.logging.network.diagnostic
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit

/** Dedicated anonymous transport; never follows redirects or uses music/session cookies. */
object CommentMedia {
    private val imageHosts = setOf("cmtimgbssdl.cloud.kugou.com", "cmtimgbssdl.kugou.com")
    private val voiceHosts = setOf("commentaudio.music.126.net")
    private val client = OkHttpClient.Builder().diagnostic("comment_media")
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false).followSslRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request()
            val voice = request.url.host in voiceHosts
            if (normalize(request.url.toString(), voice) == null) throw IOException("Invalid media URL")
            val response = chain.proceed(request.newBuilder().removeHeader("Cookie").removeHeader("Authorization").build())
            val body = response.body
            if (!response.isSuccessful || body == null) {
                response.close()
                throw IOException("Media request failed")
            }
            val limit = if (voice) 12L * 1024 * 1024 else 16L * 1024 * 1024
            val mediaType = body.contentType()
            if (body.contentLength() > limit || (!voice && mediaType?.type != "image")) {
                response.close()
                throw IOException("Unsupported comment media")
            }
            val bounded = object : ResponseBody() {
                private val input = object : ForwardingSource(body.source()) {
                    private var total = 0L
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        val n = super.read(sink, byteCount)
                        if (n > 0) {
                            total += n
                            if (total > limit) throw IOException("Comment media too large")
                        }
                        return n
                    }
                }.buffer()
                override fun contentType() = body.contentType()
                override fun contentLength() = body.contentLength()
                override fun source(): BufferedSource = input
            }
            response.newBuilder().body(bounded).build()
        }
        .build()
    @Volatile private var images: ImageLoader? = null

    fun normalize(value: String, voice: Boolean): String? {
        if (value.isBlank() || value.any { it <= ' ' || it == '\\' || it == '\u007f' }) return null
        val url = if (value.startsWith("http://", true)) "https://" + value.substring(7) else value
        val parsed = runCatching { URI(url) }.getOrNull() ?: return null
        return url.takeIf {
            parsed.scheme.equals("https", true) && parsed.host?.lowercase(java.util.Locale.ROOT) in
                (if (voice) voiceHosts else imageHosts) && parsed.rawUserInfo == null && parsed.port == -1
        }
    }

    fun imageLoader(context: Context): ImageLoader = images ?: synchronized(this) {
        images ?: ImageLoader.Builder(context.applicationContext).okHttpClient(client).build().also { images = it }
    }

    /** Short voice resources are bounded and held only in memory. */
    suspend fun loadVoice(url: String): ByteArray = suspendCancellableCoroutine { continuation ->
        val safe = normalize(url, true)
        if (safe == null) {
            continuation.resumeWith(Result.failure(IOException("Invalid voice URL")))
            return@suspendCancellableCoroutine
        }
        val call = client.newCall(Request.Builder().url(safe).build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWith(Result.failure(e))
            }
            override fun onResponse(call: Call, response: Response) {
                continuation.resumeWith(runCatching {
                    response.use {
                        val body = checkNotNull(it.body)
                        val type = body.contentType()
                        check(type?.type == "audio" || type?.toString()?.startsWith("application/octet-stream") == true)
                        val out = ByteArrayOutputStream()
                        body.byteStream().use { input -> input.copyTo(out) }
                        out.toByteArray().also { bytes -> check(bytes.isNotEmpty()) }
                    }
                })
            }
        })
    }
}
