package cn.partialy.pm.ui.discover

import android.webkit.WebView
import androidx.lifecycle.lifecycleScope
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.download.quota.SongDownloadQuotaRepository
import cn.partialy.pm.ui.web.WebHostAccountQuotaBridge
import cn.partialy.pm.ui.web.WebHostBridgeSecurity
import cn.partialy.pm.ui.web.WebHostSystemApiProxy
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

internal class DiscoverH5Bridge(
    private val fragment: DiscoverFragment,
    private val webView: WebView,
    private val target: HttpUrl,
    private val quotaRepository: SongDownloadQuotaRepository,
    private val apiProxy: WebHostSystemApiProxy,
) {
    private val origin = target.newBuilder().encodedPath("/").query(null).fragment(null)
        .build().toString().removeSuffix("/")
    private var replyToPage: JavaScriptReplyProxy? = null
    private var authSnapshot = WebHostAccountQuotaBridge.authSnapshot(fragment.requireContext())
    private val pageJob = Job(fragment.viewLifecycleOwner.lifecycleScope.coroutineContext[Job])

    fun allowsUrl(url: String): Boolean {
        val page = url.toHttpUrlOrNull() ?: return false
        return page.scheme == target.scheme && page.host == target.host && page.port == target.port &&
            page.username.isEmpty() && page.password.isEmpty() &&
            (page.encodedPath == "/h5" || page.encodedPath.startsWith("/h5/"))
    }

    fun attach() {
        WebViewCompat.addWebMessageListener(webView, CHANNEL, setOf(origin)) { _, message, _, mainFrame, reply ->
            if (mainFrame && allowsUrl(webView.url.orEmpty())) {
                val request = runCatching { JSONObject(message.data.orEmpty()) }.getOrNull()
                if (request != null) handleMessage(request, reply)
            }
        }
    }

    private fun handleMessage(request: JSONObject, reply: JavaScriptReplyProxy) {
        val activity = fragment.activity ?: return
        val id = request.optString("id")
        if (id.isBlank()) return
        fragment.viewLifecycleOwner.lifecycleScope.launch(pageJob) {
            val payload = when (request.optString("method")) {
                "verifyHostAccess" -> {
                    replyToPage = reply
                    WebHostBridgeSecurity.signChallenge(request.optString("nonce"))
                }
                "getUserProfile" -> WebHostAccountQuotaBridge.buildUserProfileJson(activity)
                "fetchDownloadQuota" -> WebHostAccountQuotaBridge.queryQuotaPayload(quotaRepository)
                "requestSystemApi" -> WebHostAccountQuotaBridge.requestSystemApiPayload(
                    apiProxy, request.optString("httpMethod"), request.optString("path"),
                    request.optString("bodyJson").takeIf(String::isNotEmpty),
                )
                "openLogin" -> {
                    if (fragment.isDiscoverActive()) LoginActivity.start(activity)
                    return@launch
                }
                "navigateBack" -> {
                    if (webView.canGoBack()) webView.goBack() else fragment.closeDiscover()
                    return@launch
                }
                "close" -> {
                    fragment.closeDiscover()
                    return@launch
                }
                else -> return@launch
            }
            reply.postMessage(JSONObject().put("id", id).put("payload", payload).toString())
        }
    }

    fun syncAuth() {
        val current = WebHostAccountQuotaBridge.authSnapshot(fragment.requireContext())
        if (current == authSnapshot) return
        authSnapshot = current
        replyToPage?.postMessage("""{"event":"pmAuthChanged"}""")
    }

    fun detach() {
        pageJob.cancel()
        replyToPage = null
        WebViewCompat.removeWebMessageListener(webView, CHANNEL)
    }

    companion object {
        private const val CHANNEL = "PisaDiscoverHost"

        fun isSupported(): Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
    }
}
