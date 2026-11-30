package cn.partialy.pm.activity

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.annotation.Keep
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.action.WebActionBridge
import cn.partialy.pm.action.readTrustedActionOrigins
import kotlinx.coroutines.launch
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityWebContentBinding
import cn.partialy.pm.download.quota.SongDownloadQuotaRepository
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.web.WebHostAccountQuotaBridge
import cn.partialy.pm.ui.web.WebHostBridgeSecurity
import cn.partialy.pm.ui.web.WebHostSystemApiProxy
import cn.partialy.pm.ui.web.WebPageErrorOverlayController
import dagger.hilt.android.AndroidEntryPoint
import java.lang.ref.WeakReference
import javax.inject.Inject

/**
 * 带原生顶栏 WebView：H5 可调用 `AndroidWebHost.navigateBack()` / `close()` / `setTitle()`：
 * 若 WebView 有历史则 [WebView.goBack]，否则关闭 Activity。
 * 启动：[start] 传入 http(s) 链接，用于公告、活动等。
 */
@AndroidEntryPoint
class WebContentActivity : BaseActivity() {

    @Inject
    lateinit var songDownloadQuotaRepository: SongDownloadQuotaRepository

    @Inject
    lateinit var webHostSystemApiProxy: WebHostSystemApiProxy

    private lateinit var binding: ActivityWebContentBinding
    private var errorOverlayController: WebPageErrorOverlayController? = null
    private var jsCustomTitleLocked = false
    private var actionBridge: WebActionBridge? = null
    private var lastAuthSnapshot: Pair<Boolean, String>? = null

    private fun currentIsDarkMode(): Boolean {
        return (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        binding = ActivityWebContentBinding.inflate(layoutInflater)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)

        val isNight = currentIsDarkMode()
        enableEdgeToEdgeSystemBars(
            lightStatusBarIcons = !isNight,
            lightNavigationBarIcons = !isNight,
        )
        binding.webContentRoot.applySystemBarsInsets { insets ->
            val lp = binding.statusBarSpacer.layoutParams
            lp.height = insets.top
            binding.statusBarSpacer.layoutParams = lp
            binding.webContentContainer.updatePadding(bottom = insets.bottom)
        }
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
            ?: getString(R.string.app_name)
        binding.toolbar.setNavigationOnClickListener { navigateBackOrFinish() }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    navigateBackOrFinish()
                }
            },
        )

        val url = intent.getStringExtra(EXTRA_URL)?.trim().orEmpty()
        val uri = urlToHttpUri(url)
        if (uri == null) {
            PmMessage.warning(this, R.string.web_content_invalid_url)
            finish()
            return
        }

        val wv = binding.webContentWebView
        errorOverlayController = WebPageErrorOverlayController(
            contentContainer = binding.webContentContainer,
            contentWebView = wv,
            hasNativeHeaderBar = true,
            isDarkModeProvider = { currentIsDarkMode() },
            onRetryRequest = { targetUrl ->
                if (!isFinishing && !isDestroyed) {
                    wv.loadUrl(targetUrl)
                }
            },
            onClosePage = {
                if (!isFinishing && !isDestroyed) {
                    finish()
                }
            },
        )

        CookieManager.getInstance().setAcceptCookie(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        }
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, title: String?) {
                super.onReceivedTitle(view, title)
                val clean = title?.trim().orEmpty()
                if (!jsCustomTitleLocked &&
                    clean.isNotEmpty() &&
                    clean != "about:blank" &&
                    !clean.startsWith("http://", ignoreCase = true) &&
                    !clean.startsWith("https://", ignoreCase = true)
                ) {
                    supportActionBar?.title = clean
                }
            }
        }
        wv.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                actionBridge?.onPageStarted()
                jsCustomTitleLocked = false
                errorOverlayController?.onMainPageStarted(url)
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                actionBridge?.onPageCommitted(url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                injectAppThemeState()
                errorOverlayController?.onMainPageFinished(url)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                return !(u.scheme == "http" || u.scheme == "https")
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                super.onReceivedError(view, request, error)
                errorOverlayController?.onMainReceivedError(request, error)
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse,
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                errorOverlayController?.onMainReceivedHttpError(request, errorResponse)
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?,
            ) {
                handler?.cancel()
                errorOverlayController?.onMainSslError(error?.url)
            }
        }
        wv.addJavascriptInterface(WebContentJsBridge(this), JS_INTERFACE_NAME)
        lastAuthSnapshot = WebHostAccountQuotaBridge.authSnapshot(this)
        val initialUrl = uri.toString()
        errorOverlayController?.trackUrl(initialUrl)
        lifecycleScope.launch {
            val bridge = WebActionBridge(this@WebContentActivity, wv, lifecycleScope, { readTrustedActionOrigins(runtimeConfigManager) })
            actionBridge = bridge
            bridge.attach()
            if (!isFinishing && !isDestroyed) wv.loadUrl(initialUrl)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::binding.isInitialized) return
        val current = WebHostAccountQuotaBridge.authSnapshot(this)
        if (lastAuthSnapshot != null && lastAuthSnapshot != current) {
            lastAuthSnapshot = current
            WebHostAccountQuotaBridge.dispatchAuthChanged(this, binding.webContentWebView)
        } else {
            lastAuthSnapshot = current
        }
    }

    internal fun setPageTitleFromJs(title: String?) {
        val clean = title?.trim().orEmpty()
        if (clean.isEmpty()) return
        jsCustomTitleLocked = true
        supportActionBar?.title = clean
    }

    internal fun navigateBackOrFinish() {
        if (!::binding.isInitialized || errorOverlayController?.isErrorVisible == true) {
            finish()
            return
        }
        val wv = binding.webContentWebView
        if (wv.canGoBack()) {
            wv.goBack()
        } else {
            finish()
        }
    }

    internal fun getUserProfileJson(): String = WebHostAccountQuotaBridge.buildUserProfileJson(this)

    internal fun fetchDownloadQuotaAsync(callbackId: String?) {
        if (!::binding.isInitialized) return
        WebHostAccountQuotaBridge.fetchQuotaAsync(this, binding.webContentWebView, songDownloadQuotaRepository, callbackId)
    }

    internal fun requestSystemApiAsync(callbackId: String?, method: String?, path: String?, bodyJson: String?) {
        if (!::binding.isInitialized) return
        WebHostAccountQuotaBridge.requestSystemApiAsync(
            this,
            binding.webContentWebView,
            webHostSystemApiProxy,
            callbackId,
            method,
            path,
            bodyJson,
        )
    }

    internal fun isDarkMode(): Boolean = currentIsDarkMode()

    private fun injectAppThemeState() {
        if (!::binding.isInitialized) return
        val dark = currentIsDarkMode()
        val js = """
            (function() {
              if (typeof window.pmApplyAppTheme === 'function') {
                window.pmApplyAppTheme($dark);
              }
              window.dispatchEvent(new CustomEvent('pmThemeChanged', {
                detail: { isDark: $dark }
              }));
            })();
        """.trimIndent()
        binding.webContentWebView.post {
            if (!isFinishing && !isDestroyed) {
                binding.webContentWebView.evaluateJavascript(js, null)
            }
        }
    }

    override fun onDestroy() {
        actionBridge?.detach()
        actionBridge = null
        errorOverlayController?.destroy()
        errorOverlayController = null
        if (::binding.isInitialized) {
            binding.webContentWebView.removeJavascriptInterface(JS_INTERFACE_NAME)
            binding.webContentWebView.apply {
                stopLoading()
                loadUrl("about:blank")
                removeAllViews()
                destroy()
            }
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "cn.partialy.pm.extra.WEB_CONTENT_URL"
        const val EXTRA_TITLE = "cn.partialy.pm.extra.WEB_CONTENT_TITLE"

        private const val JS_INTERFACE_NAME = "AndroidWebHost"

        /**
         * @param url 仅支持 `http` / `https`
         */
        fun start(context: Context, url: String) {
            context.startActivity(
                Intent(context, WebContentActivity::class.java).putExtra(EXTRA_URL, url),
            )
            AppActivityTransitions.applyForward(context)
        }

        fun start(context: Context, url: String, title: String) {
            context.startActivity(
                Intent(context, WebContentActivity::class.java)
                    .putExtra(EXTRA_URL, url)
                    .putExtra(EXTRA_TITLE, title),
            )
            AppActivityTransitions.applyForward(context)
        }

        private fun urlToHttpUri(raw: String): Uri? {
            if (raw.isEmpty()) return null
            val uri = Uri.parse(raw)
            val scheme = uri.scheme?.lowercase()
            return if (scheme == "http" || scheme == "https") uri else null
        }
    }
}

@Keep
private class WebContentJsBridge(activity: WebContentActivity) {
    private val ref = WeakReference(activity)

    @JavascriptInterface
    fun navigateBack() {
        val a = ref.get() ?: return
        a.runOnUiThread {
            if (!a.isFinishing && !a.isDestroyed) a.navigateBackOrFinish()
        }
    }

    @JavascriptInterface
    fun close() {
        val a = ref.get() ?: return
        a.runOnUiThread {
            if (!a.isFinishing && !a.isDestroyed) a.finish()
        }
    }

    @JavascriptInterface
    fun hasHeaderBar(): Boolean = true

    @JavascriptInterface
    fun isDarkMode(): Boolean = ref.get()?.isDarkMode() ?: false

    @JavascriptInterface
    fun verifyHostAccess(nonce: String?): String = WebHostBridgeSecurity.signChallenge(nonce)

    @JavascriptInterface
    fun setTitle(title: String?) {
        val a = ref.get() ?: return
        a.runOnUiThread {
            if (!a.isFinishing && !a.isDestroyed) a.setPageTitleFromJs(title)
        }
    }

    @JavascriptInterface
    fun getUserProfile(): String {
        return ref.get()?.getUserProfileJson() ?: "{}"
    }

    @JavascriptInterface
    fun fetchDownloadQuota(callbackId: String?) {
        ref.get()?.fetchDownloadQuotaAsync(callbackId)
    }

    @JavascriptInterface
    fun requestSystemApi(callbackId: String?, method: String?, path: String?, bodyJson: String?) {
        ref.get()?.requestSystemApiAsync(callbackId, method, path, bodyJson)
    }


}
