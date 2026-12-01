package cn.partialy.pm.action

import android.os.SystemClock
import android.view.MotionEvent
import android.view.KeyEvent
import android.webkit.WebView
import android.webkit.WebSettings
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

/** The action channel is independent of legacy JavascriptInterface/data bridges. */
class WebActionBridge(
    private val activity: AppCompatActivity,
    private val webView: WebView,
    private val scope: CoroutineScope,
    private val readDynamicOrigins: suspend () -> Set<String>,
    private val isHostActive: () -> Boolean = { true },
) {
    private var attached = false
    private var allowedOrigins = emptySet<String>()
    private var committedOrigin: String? = null
    private var generation = 0L
    private val gesture = ActionGestureGate()
    private var pending: Job? = null
    private val ids = LinkedHashSet<String>()

    /** Must run before the initial navigation. Unsupported WebViews remain browsing-only. */
    suspend fun attach() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        val attachGeneration = generation
        val dynamic = withTimeoutOrNull(1500) { readDynamicOrigins() }.orEmpty()
        if (activity.isDestroyed || activity.isFinishing || attachGeneration != generation) return
        allowedOrigins = TrustedActionOrigins.builtin + dynamic
        webView.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        WebViewCompat.addWebMessageListener(webView, CHANNEL, allowedOrigins) { _, message, origin, mainFrame, reply ->
            val request = runCatching {
                val raw = message.data.orEmpty()
                require(raw.length <= 70000)
                JSONObject(raw)
            }.getOrNull() ?: return@addWebMessageListener
            val id = request.optString("id")
            if (!ID.matches(id)) return@addWebMessageListener
            fun respond(payload: Any) {
                runCatching { reply.postMessage(JSONObject().put("id", id).put("payload", payload).toString()) }
            }
            val actualOrigin = TrustedActionOrigins.normalizeOrigin(origin.toString())
            val epoch = generation
            fun valid(): Boolean = mainFrame && actualOrigin != null && actualOrigin in allowedOrigins &&
                actualOrigin == committedOrigin && actualOrigin == TrustedActionOrigins.documentOrigin(webView.url.orEmpty()) &&
                epoch == generation && active()
            if (!valid()) { respond(error("UNTRUSTED_SOURCE","动作来源未授权或已失效")); return@addWebMessageListener }
            if (!ids.add(id)) { respond(error("BUSY","重复请求")); return@addWebMessageListener }
            if (ids.size > 256) ids.remove(ids.first())
            val method = request.optString("method")
            if (method != "executeAction" && method != "getActionCapabilities") {
                respond(error("INVALID_PARAMS","未知调用方法")); return@addWebMessageListener
            }
            if (pending?.isActive == true) { respond(error("BUSY","已有动作正在执行")); return@addWebMessageListener }
            val protocol = request.optString("protocol")
            if (method == "executeAction") {
                // WebMessageListener proves frame/origin, but does not prove transient user activation.
                // Consume a recent native touch and require an explicit native confirmation.
                if (!gesture.consume(SystemClock.elapsedRealtime()) || !activity.hasWindowFocus()) {
                    respond(error("PERMISSION_DENIED","请通过点击触发此动作")); return@addWebMessageListener
                }
            }
            pending = scope.launch {
                try {
                    val result = withTimeoutOrNull(30000) {
                        suspend fun stillAuthorized(): Boolean {
                            if (!valid()) return false
                            val fresh = if (actualOrigin in TrustedActionOrigins.builtin) true
                                else actualOrigin in readDynamicOrigins()
                            return fresh && valid()
                        }
                        if (!stillAuthorized()) return@withTimeoutOrNull error("UNTRUSTED_SOURCE","动作来源未授权或已失效")
                        val context = PmActionDispatcher.Context(activity)
                        if (method == "getActionCapabilities") return@withTimeoutOrNull JSONArray(PmActionDispatcher.capabilities(context))
                        val action = try { PmActionProtocol.parse(protocol) } catch (e: PmActionException) {
                            return@withTimeoutOrNull error(e.code,"动作无效")
                        }
                        if (!PmActionDispatcher.supports(protocol,context)) return@withTimeoutOrNull error("UNSUPPORTED_PLATFORM","当前环境不支持该动作")
                        if (!confirm(actualOrigin.orEmpty(),action)) return@withTimeoutOrNull error("USER_CANCELLED","已取消操作")
                        if (!stillAuthorized()) return@withTimeoutOrNull error("UNTRUSTED_SOURCE","动作来源未授权或已失效")
                        val executed = PmActionDispatcher.execute(protocol,context)
                        JSONObject().put("success",executed.success).put("code",executed.code)
                            .put("message",executed.message ?: "")
                    } ?: error("TIMEOUT","动作执行超时")
                    if (epoch == generation && attached) respond(result)
                } catch (e: CancellationException) { throw e }
                  catch (_: Exception) { if (epoch == generation && attached) respond(error("EXECUTION_FAILED","动作执行失败")) }
            }
        }
        attached = true
        webView.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP && committedOrigin != null && active()) gesture.mark(SystemClock.elapsedRealtime())
            false
        }
        webView.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_UP && keyCode in setOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_SPACE) && committedOrigin != null && active()) gesture.mark(SystemClock.elapsedRealtime())
            false
        }
    }

    fun onPageStarted() {
        generation++
        committedOrigin = null
        gesture.clear()
        pending?.cancel()
        ids.clear()
    }

    fun onPageCommitted(url: String?) {
        if (!attached || url == null || url != webView.url) return
        committedOrigin = TrustedActionOrigins.documentOrigin(url)?.takeIf { it in allowedOrigins }
    }

    fun detach() {
        onPageStarted()
        if (attached) {
            WebViewCompat.removeWebMessageListener(webView, CHANNEL)
            webView.setOnTouchListener(null)
            webView.setOnKeyListener(null)
        }
        attached = false
        allowedOrigins = emptySet()
    }

    private fun active() = attached && !activity.isFinishing && !activity.isDestroyed &&
        activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && webView.isShown && isHostActive()

    private suspend fun confirm(origin: String, action: PmAction): Boolean = suspendCancellableCoroutine { continuation ->
        val target = PmActionProtocol.describeAction(action)
        val label = PmActionProtocol.actionLabel(action.operation)
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("网页请求执行动作")
            .setMessage("$origin\n$label" + if (target.isBlank()) "" else "\n" + target.take(500))
            .setNegativeButton("取消") { _, _ -> if (continuation.isActive) continuation.resume(false) }
            .setPositiveButton("允许") { _, _ -> if (continuation.isActive) continuation.resume(true) }
            .setOnDismissListener { if (continuation.isActive) continuation.resume(false) }
            .create()
        continuation.invokeOnCancellation { activity.runOnUiThread { dialog.dismiss() } }
        if (continuation.isActive) dialog.show()
    }

    private fun error(code: String, message: String) = JSONObject().put("success",false).put("code",code).put("message",message)
    companion object {
        const val CHANNEL = "PisaActionHost"
        private val ID = Regex("[A-Za-z0-9_-]{1,100}")
    }
}
