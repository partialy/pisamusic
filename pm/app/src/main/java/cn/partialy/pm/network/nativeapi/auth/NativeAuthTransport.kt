package cn.partialy.pm.network.nativeapi.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class NativeAuthJsonReply(
    val body: JsonObject,
    val ssaCode: String? = null,
) {
    override fun toString() = "NativeAuthJsonReply(ssaCode=${ssaCode != null})"
}

/**
 * 独立官方认证网络传输层：仅允许 HTTPS、禁用重定向与重试、不挂载任何诊断/请求体日志拦截器。
 */
internal class NativeAuthTransport(
    private val maxResponseBytes: Long = 512L * 1024L,
) {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun executeJson(request: Request): NativeAuthJsonReply = withContext(Dispatchers.IO) {
        val bytes = executeBytes(request)
        val body = try {
            Json.parseToJsonElement(bytes.data.toString(Charsets.UTF_8)) as JsonObject
        } catch (_: Exception) {
            throw NativeAuthTransportException("官方接口响应格式异常")
        }
        NativeAuthJsonReply(body = body, ssaCode = bytes.ssaCode)
    }

    suspend fun executeBinary(request: Request): ByteArray = withContext(Dispatchers.IO) {
        executeBytes(request).data
    }

    private data class RawReply(val data: ByteArray, val ssaCode: String?)

    private suspend fun executeBytes(request: Request): RawReply {
        require(request.url.isHttps && request.url.username.isEmpty() && request.url.password.isEmpty()) {
            "官方认证请求仅允许 HTTPS"
        }
        return try {
            suspendCancellableCoroutine { continuation ->
                val call = client.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(NativeAuthTransportException("官方接口请求失败"))
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        try {
                            val reply = response.use { res ->
                                check(res.isSuccessful) { "HTTP ${res.code}" }
                                val ssaCode = res.header("ssa-code")?.takeIf { it.isNotBlank() }
                                val source = requireNotNull(res.body).source()
                                check(!source.request(maxResponseBytes + 1)) { "上游响应过大" }
                                RawReply(source.readByteArray(), ssaCode)
                            }
                            if (continuation.isActive) continuation.resume(reply)
                        } catch (_: Exception) {
                            if (continuation.isActive) {
                                continuation.resumeWithException(NativeAuthTransportException("官方接口响应异常"))
                            }
                        }
                    }
                })
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: NativeAuthTransportException) {
            throw e
        } catch (_: Exception) {
            throw NativeAuthTransportException("官方接口请求失败，请稍后重试")
        }
    }
}

internal class NativeAuthTransportException(message: String) : IOException(message)
