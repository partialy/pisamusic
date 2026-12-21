package cn.partialy.pm.activity

import cn.partialy.pm.ui.message.PmMessage

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.webkit.Profile
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityWyWebPlaylistLoginBinding
import cn.partialy.pm.network.cookie.QqMusicSessionStore
import cn.partialy.pm.network.cookie.QqSessionImportOutcome
import cn.partialy.pm.network.cookie.QqWebLoginPolicy
import cn.partialy.pm.network.cookie.ThirdPartyAccountsRepository
import cn.partialy.pm.network.cookie.ThirdPartyCookiePolicy
import cn.partialy.pm.network.cookie.WebMusicLoginPolicy
import cn.partialy.pm.network.cookie.WebMusicLoginSource
import cn.partialy.pm.network.cookie.WebMusicSessionStore
import cn.partialy.pm.network.cookie.WyCookieRepository
import cn.partialy.pm.ui.dialog.PmLoadingDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.web.WebPageErrorOverlayController
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/**
 * 在 WebView 中打开三方音乐网页登录（网易移动站，或 QQ / 咪咕 / 5sing / 千千桌面站），
 * 用户登录后通过工具栏「导入 Cookie」写入本地安全存储。
 */
@AndroidEntryPoint
class WyWebPlaylistLoginActivity : BaseActivity() {

    @Inject
    lateinit var wyCookieRepository: WyCookieRepository
    @Inject lateinit var qqSessionStore: QqMusicSessionStore
    @Inject lateinit var thirdPartyAccounts: ThirdPartyAccountsRepository
    @Inject lateinit var webSessionStore: WebMusicSessionStore

    private var webSource: WebMusicLoginSource? = null
    private var isolatedProfile: Profile? = null
    private var isolatedProfileKey: String? = null
    private var qqAttempt: QqMusicSessionStore.Attempt? = null
    private var webAttempt: WebMusicSessionStore.Attempt? = null
    private var ownsProfile = false

    private lateinit var binding: ActivityWyWebPlaylistLoginBinding
    private var errorOverlayController: WebPageErrorOverlayController? = null

    private fun currentIsDarkMode(): Boolean {
        return (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        webSource = resolveWebSource(intent)
        val source = webSource
        val profileKey = source?.profileName ?: WY_PROFILE_NAME
        binding = ActivityWyWebPlaylistLoginBinding.inflate(layoutInflater)
        val multiProfileSupported = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        if (multiProfileSupported && profilesInUse.add(profileKey)) {
            ownsProfile = true
            isolatedProfileKey = profileKey
            isolatedProfile = runCatching {
                WebViewCompat.setProfile(binding.wyWebView, profileKey)
                WebViewCompat.getProfile(binding.wyWebView)
            }.onFailure {
                profilesInUse.remove(profileKey)
                ownsProfile = false
                isolatedProfileKey = null
            }.getOrNull()
        }
        setDrawerContentView(binding.root, savedInstanceState)
        super.onCreate(savedInstanceState)
        if ((source != null || multiProfileSupported) && isolatedProfile == null) {
            PmMessage.warning(this, R.string.qq_web_login_unavailable)
            finish()
            return
        }
        if (source == WebMusicLoginSource.QQ) {
            qqAttempt = qqSessionStore.begin()
        } else if (source != null) {
            webAttempt = webSessionStore.begin(source)
        }

        val isNight = currentIsDarkMode()
        enableEdgeToEdgeSystemBars(
            lightStatusBarIcons = !isNight,
            lightNavigationBarIcons = !isNight,
        )
        binding.wyWebPlaylistLoginRoot.applySystemBarsInsets { insets ->
            val lp = binding.wyWebLoginStatusBarSpacer.layoutParams
            lp.height = insets.top
            binding.wyWebLoginStatusBarSpacer.layoutParams = lp
            binding.wyWebContainer.updatePadding(bottom = insets.bottom)
        }

        setSupportActionBar(binding.wyWebToolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.wyWebToolbar.setNavigationOnClickListener { navigateBackInWebOrFinish() }
        binding.wyWebToolbar.title = getString(source?.titleRes ?: R.string.drawer_wy_web_login_title)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    navigateBackInWebOrFinish()
                }
            },
        )

        val wv = binding.wyWebView
        errorOverlayController = WebPageErrorOverlayController(
            contentContainer = binding.wyWebContainer,
            contentWebView = wv,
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

        val cookieManager = isolatedProfile?.cookieManager ?: CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            cookieManager.setAcceptThirdPartyCookies(wv, true)
        }
        if (source != null) {
            wv.settings.allowFileAccess = false
            wv.settings.allowContentAccess = false
            wv.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (source.desktopMode) {
                // 强制电脑网页并开启宽视口与缩放，方便左右滚动扫码/账密登录
                wv.settings.userAgentString = WebMusicLoginPolicy.DESKTOP_USER_AGENT
                wv.settings.useWideViewPort = true
                wv.settings.loadWithOverviewMode = true
                wv.settings.setSupportZoom(true)
                wv.settings.builtInZoomControls = true
                wv.settings.displayZoomControls = false
                wv.isHorizontalScrollBarEnabled = true
                wv.isVerticalScrollBarEnabled = true
            }
        }
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean =
                if (source != null) !WebMusicLoginPolicy.isAllowedNavigation(source, request.url.toString())
                else super.shouldOverrideUrlLoading(view, request)

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                errorOverlayController?.onMainPageStarted(url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                errorOverlayController?.onMainPageFinished(url)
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
        val loginUrl = source?.loginUrl ?: WY_LOGIN_URL
        errorOverlayController?.trackUrl(loginUrl)
        isolatedProfile?.webStorage?.deleteAllData()
        cookieManager.removeAllCookies {
            runCatching { cookieManager.flush() }
            if (isFinishing || isDestroyed) return@removeAllCookies
            val active = when (source) {
                null -> true
                WebMusicLoginSource.QQ -> qqAttempt?.let(qqSessionStore::isCurrent) == true
                else -> webAttempt?.let(webSessionStore::isCurrent) == true
            }
            if (active) wv.loadUrl(loginUrl)
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_wy_web_login, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_import_cookie) {
            importCookiesFromWebView()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    /** 系统返回键与 Toolbar 返回：错误页展示时直接关闭，否则优先 WebView 历史。 */
    private fun navigateBackInWebOrFinish() {
        if (!::binding.isInitialized || errorOverlayController?.isErrorVisible == true) {
            finish()
            return
        }
        val wv = binding.wyWebView
        if (wv.canGoBack()) {
            wv.goBack()
        } else {
            finish()
        }
    }

    private var completingImport = false

    private fun importCookiesFromWebView() {
        if (completingImport) return
        val source = webSource
        if (source != null) {
            importIsolatedWebSession(source)
            return
        }
        val cm = isolatedProfile?.cookieManager ?: CookieManager.getInstance()
        val chunks = listOf(
            cm.getCookie("https://music.163.com"),
            cm.getCookie("https://y.music.163.com"),
            cm.getCookie("https://interface.music.163.com"),
        ).mapNotNull { it?.trim()?.takeIf { s -> s.isNotEmpty() } }
        val sanitizedWyCookie = ThirdPartyCookiePolicy.buildSanitizedWyCookie(chunks.joinToString("; "))
        if (sanitizedWyCookie == null) {
            PmMessage.warning(this, R.string.drawer_wy_web_cookie_empty)
            return
        }
        completingImport = true
        lifecycleScope.launch {
            wyCookieRepository.saveLoginSession(sanitizedWyCookie)
                .onSuccess {
                    setResult(RESULT_OK, Intent().putExtra(ThirdPartyAccountsActivity.EXTRA_LOGGED_IN_SOURCE, "wy"))
                    cn.partialy.pm.ui.message.PmMessageFlow.showSuccessThenFinish(
                        this@WyWebPlaylistLoginActivity,
                        getString(R.string.playlist_import_cookie_saved),
                    )
                }
                .onFailure { e ->
                    completingImport = false
                    PmMessage.error(
                        this@WyWebPlaylistLoginActivity,
                        e.message ?: getString(R.string.drawer_wy_web_cookie_empty),
                    )
                }
        }
    }

    private fun importIsolatedWebSession(source: WebMusicLoginSource) {
        val page = binding.wyWebView.url.orEmpty()
        if (!WebMusicLoginPolicy.isAllowedNavigation(source, page) || !WebMusicLoginPolicy.isTargetOrigin(source, page)) {
            showMissingLoginWarning(source)
            return
        }
        val cm = isolatedProfile?.cookieManager ?: return
        val chunks = source.cookieUrls
            .mapNotNull { url -> cm.getCookie(url)?.trim()?.takeIf { it.isNotEmpty() } }
        if (source == WebMusicLoginSource.QIANQIAN) {
            binding.wyWebView.evaluateJavascript(
                "(function(){try{return JSON.stringify({access_token:localStorage.getItem('access_token')||'',uid:localStorage.getItem('uid')||''});}catch(e){return '{}';}})()"
            ) { rawJson ->
                if (isFinishing || isDestroyed) return@evaluateJavascript
                val extra = parseQianqianStorage(rawJson)
                finalizeIsolatedImport(source, chunks, extra)
            }
        } else {
            finalizeIsolatedImport(source, chunks, emptyMap())
        }
    }

    private fun parseQianqianStorage(rawJsResult: String?): Map<String, String> = runCatching {
        val unquoted = rawJsResult?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: return emptyMap()
        val jsonText = if (unquoted.startsWith("\"")) org.json.JSONTokener(unquoted).nextValue().toString() else unquoted
        val obj = JSONObject(jsonText)
        buildMap {
            obj.optString("access_token").trim().takeIf { it.isNotEmpty() && it != "null" }?.let { put("access_token", it) }
            obj.optString("uid").trim().takeIf { it.isNotEmpty() && it != "null" }?.let { put("uid", it) }
        }
    }.getOrDefault(emptyMap())

    private fun finalizeIsolatedImport(
        source: WebMusicLoginSource,
        chunks: List<String>,
        extraPairs: Map<String, String>,
    ) {
        val merged = WebMusicLoginPolicy.mergeFullCookies(chunks, extraPairs)
        if (source == WebMusicLoginSource.QQ) {
            val attempt = qqAttempt ?: return
            if (!qqSessionStore.isCurrent(attempt)) {
                PmMessage.warning(this, R.string.qq_web_login_unavailable)
                finish()
                return
            }
            val candidate = QqWebLoginPolicy.pick(merged)
            if (candidate == null) {
                showMissingLoginWarning(source)
                return
            }
            completingImport = true
            val loading = PmLoadingDialog.show(this, getString(R.string.qq_web_login_checking), timeoutMs = null)
            lifecycleScope.launch {
                val outcome = try {
                    withTimeoutOrNull(25_000L) { thirdPartyAccounts.importQqSession(attempt, candidate) }
                        ?: QqSessionImportOutcome.Unavailable
                } finally {
                    loading.dismiss()
                }
                if (isFinishing || isDestroyed) return@launch
                when (outcome) {
                    is QqSessionImportOutcome.Saved -> {
                        setResult(RESULT_OK, Intent()
                            .putExtra(ThirdPartyAccountsActivity.EXTRA_LOGGED_IN_SOURCE, source.sourceKey)
                            .putExtra(ThirdPartyAccountsActivity.EXTRA_CHECKED_SESSION_KEY, outcome.sessionKey))
                        val message = if (outcome.hasProfile) R.string.qq_web_login_verified else R.string.qq_web_login_profile_unavailable
                        cn.partialy.pm.ui.message.PmMessageFlow.showSuccessThenFinish(this@WyWebPlaylistLoginActivity, message)
                    }
                    QqSessionImportOutcome.Expired -> PmMessage.warning(this@WyWebPlaylistLoginActivity, R.string.qq_web_login_expired)
                    QqSessionImportOutcome.Unavailable -> PmMessage.error(this@WyWebPlaylistLoginActivity, R.string.qq_web_login_check_failed)
                    QqSessionImportOutcome.SaveFailed -> PmMessage.error(this@WyWebPlaylistLoginActivity, R.string.qq_web_login_save_failed)
                    QqSessionImportOutcome.Superseded -> {
                        PmMessage.warning(this@WyWebPlaylistLoginActivity, R.string.qq_web_login_session_changed)
                        finish()
                    }
                }
                if (outcome !is QqSessionImportOutcome.Saved) completingImport = false
            }
            return
        }

        val attempt = webAttempt ?: return
        if (!webSessionStore.isCurrent(attempt)) {
            PmMessage.warning(this, R.string.qq_web_login_unavailable)
            finish()
            return
        }
        val candidate = WebMusicLoginPolicy.parseSession(source, merged)
        if (candidate == null) {
            showMissingLoginWarning(source)
            return
        }
        completingImport = true
        if (runCatching { webSessionStore.save(attempt, candidate) }.getOrDefault(false)) {
            cn.partialy.pm.ui.message.PmMessageFlow.showSuccessThenFinish(this, R.string.qq_web_login_saved)
        } else {
            completingImport = false
            PmMessage.error(this, R.string.qq_web_login_save_failed)
        }
    }

    private fun showMissingLoginWarning(source: WebMusicLoginSource) {
        if (source == WebMusicLoginSource.QQ) {
            PmMessage.warning(this, R.string.qq_web_login_missing)
        } else {
            PmMessage.warning(this, getString(R.string.web_music_login_missing, getString(source.platformNameRes)))
        }
    }

    override fun applyFinishTransition() {
        PlaylistLoginNavTransitions.applyCloseAfterFinish(this)
    }

    override fun onDestroy() {
        val source = webSource
        val profileKey = isolatedProfileKey
        if (::binding.isInitialized && (source != null || profileKey != null)) {
            binding.wyWebView.stopLoading()
        }
        qqAttempt?.let(qqSessionStore::cancel)
        qqAttempt = null
        webAttempt?.let(webSessionStore::cancel)
        webAttempt = null
        if (ownsProfile && profileKey != null) {
            val profile = isolatedProfile
            if (profile != null) {
                runCatching {
                    profile.webStorage.deleteAllData()
                    profile.cookieManager.removeAllCookies {
                        runCatching { profile.cookieManager.flush() }
                        profilesInUse.remove(profileKey)
                    }
                }.onFailure { profilesInUse.remove(profileKey) }
            } else {
                profilesInUse.remove(profileKey)
            }
            ownsProfile = false
        }
        isolatedProfileKey = null
        isolatedProfile = null
        errorOverlayController?.destroy()
        errorOverlayController = null
        if (::binding.isInitialized) {
            binding.wyWebView.apply {
                stopLoading()
                loadUrl("about:blank")
                removeAllViews()
                destroy()
            }
        }
        super.onDestroy()
    }

    private fun resolveWebSource(intent: Intent): WebMusicLoginSource? {
        WebMusicLoginSource.fromKey(intent.getStringExtra(EXTRA_WEB_SOURCE))?.let { return it }
        return if (intent.getBooleanExtra(EXTRA_QQ, false)) WebMusicLoginSource.QQ else null
    }

    companion object {
        private const val EXTRA_QQ = "qq_web_login"
        private const val EXTRA_WEB_SOURCE = "web_music_source"
        private val profilesInUse = ConcurrentHashMap.newKeySet<String>()
        private const val WY_PROFILE_NAME = "pisa-wy-web-login"
        private const val WY_LOGIN_URL = "https://music.163.com/m/login"

        fun startQq(context: Context) {
            startWebSource(context, WebMusicLoginSource.QQ)
        }

        fun startWebSource(context: Context, source: WebMusicLoginSource) {
            val intent = loginIntent(context, source)
            if (AppActivityTransitions.canOpenDrawer(context)) {
                AppActivityTransitions.startDrawerPage(context, intent)
            } else {
                context.startActivity(intent)
                PlaylistLoginNavTransitions.applyOpenFromCaller(context)
            }
        }

        fun start(context: Context) {
            val intent = loginIntent(context)
            if (AppActivityTransitions.canOpenDrawer(context)) {
                AppActivityTransitions.startDrawerPage(context, intent)
            } else {
                context.startActivity(intent)
                PlaylistLoginNavTransitions.applyOpenFromCaller(context)
            }
        }

        internal fun loginIntent(context: Context, source: WebMusicLoginSource? = null): Intent =
            Intent(context, WyWebPlaylistLoginActivity::class.java).apply {
                source?.let { putExtra(EXTRA_WEB_SOURCE, it.sourceKey) }
            }
    }
}
