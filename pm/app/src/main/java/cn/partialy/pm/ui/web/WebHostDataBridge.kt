package cn.partialy.pm.ui.web

import android.content.Context
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.network.auth.AccountSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject

/** 数据通道与 UI JavascriptInterface、原生动作通道完全独立。 */
internal class WebHostDataBridge(
    private val context: Context,
    private val webView: WebView,
    private val scope: CoroutineScope,
    private val proxy: WebHostSystemApiProxy,
    private val policy: WebHostApiPolicyManager,
    private val channel: String = CHANNEL,
    private val restrictDocument: (String) -> Boolean = { true },
    private val legacyProfile: (suspend (String) -> Boolean)? = null,
    private val active: () -> Boolean = { true },
    private val onBack: (() -> Unit)? = null,
    private val onClose: (() -> Unit)? = null,
) {
    private var attached = false
    @Volatile private var generation = 0L
    private var startedOrigin: String? = null
    private var committedOrigin: String? = null
    private var pageJob = SupervisorJob(scope.coroutineContext[Job])
    private var replyToPage: JavaScriptReplyProxy? = null
    private var authSnapshot = WebHostAccountQuotaBridge.authSnapshot(context)
    private val ids = LinkedHashSet<String>()
    private var pending = 0

    fun attach() {
        if (attached || !isSupported()) return
        attached = true
        // Listener 可能出现在任意 Frame，但每次调用由系统提供实际来源及主 Frame 标记，
        // 仅已提交且满足独立动态授权的文档才可访问业务数据，HTTP 限开发构建。
        WebViewCompat.addWebMessageListener(webView, channel, setOf("*")) { _, message, source, mainFrame, reply ->
            if (!mainFrame || !active()) return@addWebMessageListener
            val origin = WebHostApiRules.documentOrigin(source.toString()) ?: return@addWebMessageListener
            val url = webView.url.orEmpty()
            val urlOrigin = WebHostApiRules.documentOrigin(url)
            if (committedOrigin == null && startedOrigin != null && origin == startedOrigin && origin == urlOrigin && restrictDocument(url)) {
                // 部分设备上 SPA 首屏脚本在 onPageCommitVisible 回调之前就已发起桥接调用，此时 source 与已加载 URL 来源一致即视为已提交。
                committedOrigin = origin
            }
            if (origin != committedOrigin || origin != urlOrigin || !restrictDocument(url)) return@addWebMessageListener
            val raw = message.data.orEmpty()
            if (raw.length > 70_000) return@addWebMessageListener
            val request = runCatching { JSONObject(raw) }.getOrNull() ?: return@addWebMessageListener
            val id = request.optString("id")
            if (!ID.matches(id)) return@addWebMessageListener
            if (!ids.add(id)) return@addWebMessageListener
            if (ids.size > 256) ids.remove(ids.first())
            if (pending >= 12) {
                respond(reply, id, failure("BUSY", "请求过多，请稍后重试"))
                return@addWebMessageListener
            }
            val epoch = generation
            val identity = AccountSessionStore.libraryGeneration
            fun valid() = epoch == generation && AccountSessionStore.libraryGeneration == identity
            fun validOnMain() = valid() && attached && active() && origin == committedOrigin &&
                origin == WebHostApiRules.documentOrigin(webView.url.orEmpty()) && restrictDocument(webView.url.orEmpty())
            pending++
            scope.launch(pageJob) {
                try {
                    if (!validOnMain()) return@launch
                    suspend fun legacyAllowed() =
                        WebHostApiRules.documentOrigin(url, allowHttp = BuildConfig.DEBUG) != null &&
                            (legacyProfile?.invoke(url) ?: policy.allowsLegacyProfile(url)) &&
                            validOnMain()
                    val payload = when (request.optString("method")) {
                        "verifyHostAccess" -> {
                            if (legacyAllowed()) {
                                replyToPage = reply
                                WebHostBridgeSecurity.signChallenge(request.optString("nonce"))
                            } else ""
                        }
                        "getUserProfile" -> if (legacyAllowed()) {
                            replyToPage = reply
                            WebHostAccountQuotaBridge.buildUserProfileJson(context)
                        } else "{}"
                        "fetchDownloadQuota" -> WebHostAccountQuotaBridge.quotaPayload(proxy.execute(
                            origin, "GET", "/api/song-downloads/quota", null, identity, ::valid))
                        "requestSystemApi" -> WebHostAccountQuotaBridge.systemApiPayload(proxy.execute(
                            origin, request.optString("httpMethod"), request.optString("path"),
                            request.opt("bodyJson") as? String, identity, ::valid))
                        "navigateBack" -> { if (legacyAllowed()) onBack?.invoke(); return@launch }
                        "close" -> { if (legacyAllowed()) onClose?.invoke(); return@launch }
                        else -> failure("INVALID_PARAMS", "未知调用方法")
                    }
                    if (validOnMain()) respond(reply, id, payload)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    if (validOnMain()) respond(reply, id, failure("NETWORK_ERROR", "宿主请求失败"))
                } finally { if (epoch == generation) pending-- }
            }
        }
        scope.launch { try { policy.read() } catch (e: CancellationException) { throw e } catch (_: Exception) {} }
    }

    fun onPageStarted(url: String? = null) {
        generation++
        startedOrigin = url?.takeIf(restrictDocument)?.let { WebHostApiRules.documentOrigin(it) }
        committedOrigin = null
        pageJob.cancel()
        pageJob = SupervisorJob(scope.coroutineContext[Job])
        ids.clear()
        pending = 0
        replyToPage = null
    }

    fun onPageCommitted(url: String?) {
        committedOrigin = url?.takeIf(restrictDocument)?.let { WebHostApiRules.documentOrigin(it) }
    }

    fun onPageCommittedIfUnset(url: String?) {
        if (committedOrigin == null) {
            onPageCommitted(url)
        }
    }

    fun syncAuth() {
        val next = WebHostAccountQuotaBridge.authSnapshot(context)
        if (next == authSnapshot) return
        authSnapshot = next
        if (attached && active() && committedOrigin != null && committedOrigin == WebHostApiRules.documentOrigin(webView.url.orEmpty())) {
            runCatching { replyToPage?.postMessage("""{"event":"pmAuthChanged"}""") }
        }
    }

    fun detach() {
        if (!attached) return
        attached = false
        generation++
        pageJob.cancel()
        replyToPage = null
        startedOrigin = null
        committedOrigin = null
        WebViewCompat.removeWebMessageListener(webView, channel)
    }

    private fun respond(reply: JavaScriptReplyProxy, id: String, payload: String) {
        runCatching { reply.postMessage(JSONObject().put("id", id).put("payload", payload).toString()) }
    }

    private fun failure(code: String, message: String) =
        JSONObject().put("ok", false).put("errorCode", code).put("error", message).toString()

    companion object {
        private const val CHANNEL = "PisaHostData"
        private val ID = Regex("^[A-Za-z0-9_-]{1,100}$")
        fun isSupported() = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
    }
}
