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
import java.io.IOException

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
        val call = chain.call()
        val tag = request.tag(LogTraceTag::class.java) ?: timingFactory?.traceFor(call)
        val trace = tag?.context ?: LogTrace.newTrace()
        val source = HttpFailureDetails.source(request) ?: tag?.source
        val accountScope = tag?.accountScope ?: runCatching(accountScopeProvider).getOrDefault(LogEvent.ACCOUNT_SCOPE_GUEST)
        val started = System.nanoTime()
        val generation = logger.captureGeneration()
        val outboundRequest = if (
            (clientName == "system" || clientName == "h5_system") &&
            request.header("X-PM-Trace-Id").isNullOrBlank() &&
            trace.traceId.isNotBlank()
        ) {
            request.newBuilder().header("X-PM-Trace-Id", trace.traceId).build()
        } else {
            request
        }

        fun record(response: Response?, error: IOException?) {
            if (response != null && (response.networkResponse == null ||
                    NetworkLogPolicy.isStreamingMedia(response.body?.contentType()) ||
                    NetworkLogPolicy.shouldSkipRequest(response.request))) return
            val status = response?.networkResponse?.code ?: response?.code
            val serverRequestId = (response?.headers?.get("X-Request-Id")
                ?: response?.networkResponse?.headers?.get("X-Request-Id"))
                ?.trim()
                ?.takeIf { it.isNotBlank() && it.length <= 64 }
            val httpFailed = status != null && status >= 400
            val cancelled = error != null && call.isCanceled()
            val transportFailed = error != null && !cancelled
            val failed = httpFailed || transportFailed
            val duration = (System.nanoTime() - started) / 1_000_000L
            val outcome = when {
                httpFailed -> "http_$status"
                cancelled -> "cancelled"
                transportFailed -> "transport_failed"
                else -> "http_$status"
            }
            runCatching {
                val timing = timingFactory?.takeSnapshot(call)
                logger.log(
                    category = LogCategory.NETWORK,
                    level = if (failed) LogLevel.ERROR else LogLevel.INFO,
                    eventName = "http_request",
                    message = "${request.method} ${request.url.host}${request.url.encodedPath} · $outcome",
                    trace = trace,
                    outcome = outcome,
                    source = source,
                    durationMs = duration,
                    errorCode = if (httpFailed) "HTTP_$status" else error?.javaClass?.simpleName,
                    accountScope = accountScope,
                    captureGeneration = generation,
                    fields = buildMap {
                        put("method", request.method)
                        put("host", request.url.host)
                        put("path", request.url.encodedPath)
                        put("status", status)
                        put("client", clientName)
                        if (serverRequestId != null) {
                            put("server_request_id", serverRequestId)
                        }
                        if (httpFailed) {
                            response?.let { HttpFailureDetails.responseBody(it) }?.let { put("response_body", it) }
                        }
                        put("ttfb_ms", timing?.ttfbMs)
                        put("failure_stage", if (error == null) null else timing?.stage)
                    },
                )
            }
        }

        val response = try {
            chain.proceed(outboundRequest)
        } catch (error: IOException) {
            record(null, error)
            throw error
        }
        record(response, null)
        return response
    }
}
