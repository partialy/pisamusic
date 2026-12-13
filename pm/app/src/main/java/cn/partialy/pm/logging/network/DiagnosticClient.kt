package cn.partialy.pm.logging.network

import android.content.Context
import okhttp3.OkHttpClient

/** Add diagnostics without changing the caller's timeouts, redirects or security policy. */
fun OkHttpClient.Builder.diagnostic(clientName: String, context: Context? = null): OkHttpClient.Builder {
    val timings = NetworkLogEventListenerFactory()
    return eventListenerFactory(timings)
        .addInterceptor(NetworkLogInterceptor(context, clientName, timings))
}

/** Shared with Coil loaders; image bodies are never peeked. */
val imageDiagnosticClient: OkHttpClient by lazy { OkHttpClient.Builder().diagnostic("image_loader").build() }
