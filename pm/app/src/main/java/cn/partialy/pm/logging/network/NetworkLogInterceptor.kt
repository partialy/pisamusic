package cn.partialy.pm.logging.network

import android.content.Context
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogEvent
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.PmLogger
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.logging.privacy.LogSanitizer
import cn.partialy.pm.logging.trace.LogTraceTag
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.CancellationException

/**
 * 统一网络诊断拦截器：
 * - 不消费、不缓冲请求/响应流。
 * - 不记录 Cookie、Authorization、签名、明文请求体/响应体。
 * - 区分主动取消与真实网络失败。
 */
class NetworkLogInterceptor(
    private val context: Context? = null,
    private val clientName: String,
    private val timingFactory: NetworkLogEventListenerFactory? = null,
    private val loggerProvider: () -> PmLogger? = { PmLoggerRuntime.getOrNull() },
    private val accountScopeProvider: () -> String = {
        context?.let { PmLoggerRuntime.currentAccountScope(it) } ?: LogEvent.ACCOUNT_SCOPE_GUEST
    },
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (NetworkLogPolicy.shouldSkipRequest(request)) {
            return chain.proceed(request)
        }

        val startNs = System.nanoTime()
        val tag = request.tag(LogTraceTag::class.java)
        val safeUrl = LogSanitizer.sanitizeUrl(request.url.toString())
        val method = request.method
        val call = chain.call()

        try {
            val response = chain.proceed(request)
            val durationMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            val timing = timingFactory?.takeSnapshot(call)
            val code = response.code
            val contentLength = response.body?.contentLength()?.takeIf { it >= 0L }
            val contentType = response.body?.contentType()
            val streaming = NetworkLogPolicy.isStreamingMedia(contentType)

            val level = when {
                code >= 500 -> LogLevel.ERROR
                code >= 400 -> LogLevel.WARN
                else -> LogLevel.INFO
            }
            val outcome = if (code in 200..299) "http_ok" else "http_$code"
            emitLog(
                level = level,
                eventName = "http_response",
                outcome = outcome,
                durationMs = durationMs,
                errorCode = if (code >= 400) "HTTP_$code" else null,
                message = "$method $safeUrl -> $code (${durationMs}ms)",
                tag = tag,
                fields = buildMap {
                    put("client", clientName)
                    put("method", method)
                    put("host", request.url.host)
                    put("url", safeUrl)
                    put("status", code)
                    put("streaming", streaming)
                    contentLength?.let { put("content_length", it) }
                    contentType?.let { put("content_type", "${it.type}/${it.subtype}") }
                    timing?.dnsMs?.let { put("dns_ms", it) }
                    timing?.connectMs?.let { put("connect_ms", it) }
                    timing?.tlsMs?.let { put("tls_ms", it) }
                    timing?.ttfbMs?.let { put("ttfb_ms", it) }
                    timing?.protocol?.let { put("protocol", it) }
                },
            )
            return response
        } catch (error: Throwable) {
            val durationMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            val timing = timingFactory?.takeSnapshot(call)
            val cancelled = error is CancellationException ||
                call.isCanceled() ||
                (error is IOException && error.message?.contains("Canceled", ignoreCase = true) == true)

            emitLog(
                level = if (cancelled) LogLevel.INFO else LogLevel.ERROR,
                eventName = if (cancelled) "http_cancelled" else "http_failed",
                outcome = if (cancelled) "cancelled" else "failed",
                durationMs = durationMs,
                errorCode = if (cancelled) "CANCELLED" else error::class.java.simpleName,
                message = "$method $safeUrl -> ${if (cancelled) "cancelled" else error::class.java.simpleName} (${durationMs}ms)",
                tag = tag,
                fields = buildMap {
                    put("client", clientName)
                    put("method", method)
                    put("host", request.url.host)
                    put("url", safeUrl)
                    put("cancelled", cancelled)
                    put("error_type", error::class.java.simpleName)
                    put("error_message", LogSanitizer.sanitizeThrowableMessage(error))
                    timing?.dnsMs?.let { put("dns_ms", it) }
                    timing?.connectMs?.let { put("connect_ms", it) }
                    timing?.tlsMs?.let { put("tls_ms", it) }
                },
            )
            throw error
        }
    }

    private fun emitLog(
        level: LogLevel,
        eventName: String,
        outcome: String,
        durationMs: Long,
        errorCode: String?,
        message: String,
        tag: LogTraceTag?,
        fields: Map<String, Any?>,
    ) {
        val logger = loggerProvider() ?: return
        logger.log(
            category = tag?.category ?: LogCategory.NETWORK,
            level = level,
            eventName = eventName,
            message = message,
            fields = fields,
            trace = tag?.context,
            outcome = outcome,
            durationMs = durationMs,
            errorCode = errorCode,
            accountScope = accountScopeProvider(),
        )
    }
}
