package cn.partialy.pm.logging.network

import android.content.Context
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogEvent
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.PmLogger
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.logging.trace.LogTrace
import cn.partialy.pm.logging.trace.LogTraceTag
import okhttp3.Interceptor
import okhttp3.Response
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.ConnectException
import javax.net.ssl.SSLException
import java.util.concurrent.CancellationException

class NetworkLogInterceptor(
    private val context: Context? = null,
    private val clientName: String,
    private val timingFactory: NetworkLogEventListenerFactory? = null,
    private val loggerProvider: () -> PmLogger? = { PmLoggerRuntime.getOrNull() },
    private val accountScopeProvider: () -> String = {
        context?.let { PmLoggerRuntime.currentAccountScope(it) } ?: PmLoggerRuntime.currentAccountScopeOrGuest()
    },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (NetworkLogPolicy.shouldSkipRequest(request)) return chain.proceed(request)
        val logger = runCatching { loggerProvider() }.getOrNull() ?: return chain.proceed(request)
        val tag = request.tag(LogTraceTag::class.java) ?: timingFactory?.traceFor(chain.call()) ?: LogTraceTag(LogTrace.newTrace(), LogCategory.NETWORK)
        val accountScope = tag.accountScope ?: runCatching { accountScopeProvider() }.getOrDefault(LogEvent.ACCOUNT_SCOPE_GUEST)
        val source = HttpFailureDetails.source(request) ?: tag.source
        val start = System.nanoTime()
        val call = chain.call()

        fun emit(response: Response?, error: Exception?) {
            runCatching {
                val duration = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(0L)
                val timing = timingFactory?.takeSnapshot(call)
                val status = response?.code
                val timeout = error is SocketTimeoutException || error is InterruptedIOException &&
                    error.message?.contains("timeout", ignoreCase = true) == true
                val cancelled = error != null && !timeout && (error is CancellationException || call.isCanceled())
                val raw = response?.takeIf {
                    !it.isSuccessful && HttpFailureDetails.isPublic(request, clientName) ||
                        it.isSuccessful && it.body?.contentType()?.subtype?.contains("json", true) == true
                }?.let(HttpFailureDetails::peek)
                val business = HttpFailureDetails.business(raw, source, clientName)
                val decryptFailed = clientName in setOf("system", "h5_system", "feedback_api") && business?.encrypted == true
                val parseFailed = decryptFailed || status != null && status in 200..299 && HttpFailureDetails.isPublic(request, clientName) &&
                    raw != null && raw.toByteArray(Charsets.UTF_8).size < HttpFailureDetails.MAX_PEEK &&
                    runCatching { com.google.gson.JsonParser.parseString(raw); false }.getOrDefault(true)
                val failed = !cancelled && (error != null || status != null && status >= 400 || business?.failed == true || parseFailed)
                val outcome = when {
                    cancelled -> "cancelled"
                    timeout -> "timeout"
                    error != null -> "failed"
                    status != null && status >= 400 -> "http_$status"
                    business?.failed == true -> "business_failed"
                    parseFailed -> "parse_failed"
                    status != null && status in 200..299 -> "http_ok"
                    else -> "http_$status"
                }
                val fields = buildMap<String, Any?> {
                    put("client", clientName)
                    put("method", request.method)
                    put("host", request.url.host)
                    put("path", HttpFailureDetails.safePath(request))
                    put("url", if (HttpFailureDetails.isPublic(request, clientName)) HttpFailureDetails.safeUrl(request) else request.url.scheme + "://" + request.url.host + HttpFailureDetails.safePath(request))
                    put("total_ms", duration)
                    source?.let { put("source", it) }
                    status?.let { put("status", it) }
                    if (response != null) put("streaming", NetworkLogPolicy.isStreamingMedia(response.body?.contentType()))
                    response?.body?.contentLength()?.takeIf { it >= 0 }?.let { put("content_length", it) }
                    response?.body?.contentType()?.let { put("content_type", it.toString()) }
                    timing?.dnsMs?.let { put("dns_ms", it) }
                    timing?.connectMs?.let { put("connect_ms", it) }
                    timing?.tlsMs?.let { put("tls_ms", it) }
                    timing?.ttfbMs?.let { put("ttfb_ms", it) }
                    timing?.protocol?.let { put("protocol", it) }
                    if (failed) {
                        business?.code?.let { put("business_code", it) }
                        business?.success?.let { put("response_success", it) }
                        if (HttpFailureDetails.isPublic(request, clientName)) business?.message?.let { put("response_message", it) }
                        error?.let {
                            put("error_type", it.javaClass.simpleName)
                            put("error_message", if (HttpFailureDetails.isPublic(request, clientName)) HttpFailureDetails.message(it.message) else "[PRIVATE_ERROR]")
                        }
                        put("failure_stage", when {
                            error is UnknownHostException -> "dns"
                            error is SSLException -> "tls"
                            error is ConnectException -> "connect"
                            error != null -> timing?.stage ?: "transport"
                            status != null && status >= 400 -> "http"
                            decryptFailed -> "decrypt"
                            parseFailed -> "parse"
                            else -> "business"
                        })
                        putAll(HttpFailureDetails.collect(request, response, raw, clientName))
                    }
                    if (cancelled) put("cancelled", true)
                }
                logger.log(
                    category = tag.category,
                    level = when {
                        cancelled -> LogLevel.INFO
                        error != null || status != null && status >= 500 -> LogLevel.ERROR
                        failed -> LogLevel.WARN
                        else -> LogLevel.INFO
                    },
                    eventName = when {
                        cancelled -> "http_cancelled"
                        error != null -> "http_failed"
                        business?.failed == true && status != null && status in 200..299 -> "http_business_failed"
                        parseFailed -> "http_parse_failed"
                        else -> "http_response"
                    },
                    message = request.method + " " + request.url.host + HttpFailureDetails.safePath(request) + " -> " + outcome + " (" + duration + "ms)",
                    fields = fields, trace = tag.context, outcome = outcome, source = source,
                    durationMs = duration, errorCode = when {
                        cancelled -> "CANCELLED"
                        timeout -> "TIMEOUT"
                        error != null -> error.javaClass.simpleName
                        status != null && status >= 400 -> "HTTP_$status"
                        business?.failed == true -> "BUSINESS_" + (business.code ?: "FAILED")
                        decryptFailed -> "DECRYPT_FAILED"
                        parseFailed -> "INVALID_RESPONSE"
                        else -> null
                    },
                    accountScope = accountScope,
                )
            }
        }
        val response = try {
            chain.proceed(request)
        } catch (error: Exception) {
            emit(null, error)
            throw error
        }
        emit(response, null)
        timingFactory?.markHeadersLogged(call, clientName)
        return response
    }
}
