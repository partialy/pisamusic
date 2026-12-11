package cn.partialy.pm.logging.network

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.logging.trace.LogTrace
import cn.partialy.pm.logging.trace.LogTraceTag
import cn.partialy.pm.logging.trace.RequestTraceContext
import java.io.IOException
import java.net.URI

/** Wrap only the origin HTTP factory, not the physical cache. No changes to DataSpec or reads. */
@UnstableApi
class Media3DiagnosticDataSource private constructor(
    private val delegate: DataSource,
    private val parent: LogTraceTag?,
) : DataSource by delegate {
    private var tag: LogTraceTag? = null
    private var spec: DataSpec? = null
    private var started = 0L
    private var bytes = 0L
    private var emitted = false

    override fun open(dataSpec: DataSpec): Long {
        val root = parent ?: LogTraceTag(LogTrace.newTrace(), LogCategory.PLAYBACK,
            accountScope = PmLoggerRuntime.currentAccountScopeOrGuest())
        tag = root.copy(context = LogTrace.childSpan(root.context))
        spec = dataSpec
        started = System.nanoTime()
        bytes = 0
        emitted = false
        return try { delegate.open(dataSpec) } catch (e: IOException) {
            emit("open", e)
            throw e
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        try { delegate.read(buffer, offset, length).also { if (it > 0) bytes += it } }
        catch (e: IOException) { emit("read", e); throw e }

    // Java default interface methods are not forwarded reliably by Kotlin delegation.
    // Range validation must see the actual origin response headers and URI.
    override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders

    override fun getUri(): android.net.Uri? = delegate.uri

    override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) =
        delegate.addTransferListener(transferListener)

    override fun close() {
        try { delegate.close(); emit("close", null) }
        catch (e: IOException) { emit("close", e); throw e }
        finally { tag = null; spec = null }
    }

    private fun emit(stage: String, error: IOException?) {
        val context = tag ?: return
        if (emitted) return
        emitted = true
        runCatching {
            val host = spec?.uri?.toString()?.let { URI(it).host }
            val code = (error as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            PmLoggerRuntime.getOrNull()?.log(
                category = LogCategory.PLAYBACK, level = if (error == null) LogLevel.INFO else LogLevel.ERROR,
                eventName = if (error == null) "media_cdn_response" else "media_cdn_failed",
                trace = context.context, source = context.source, accountScope = context.accountScope ?: "guest",
                outcome = if (error == null) "closed" else "failed",
                durationMs = (System.nanoTime() - started) / 1_000_000L,
                errorCode = code?.let { "HTTP_" + it } ?: error?.javaClass?.simpleName,
                fields = mapOf("client" to "media3_cdn", "host" to host, "status" to code,
                    "failure_stage" to stage, "error_type" to error?.javaClass?.simpleName, "bytes_read" to bytes),
            )
        }
    }

    companion object {
        fun factory(delegate: DataSource.Factory, parent: LogTraceTag? = RequestTraceContext.snapshot()): DataSource.Factory =
            DataSource.Factory { Media3DiagnosticDataSource(delegate.createDataSource(), parent) }
    }
}
