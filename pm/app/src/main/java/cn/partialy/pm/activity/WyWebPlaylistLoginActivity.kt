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
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityWyWebPlaylistLoginBinding
import cn.partialy.pm.network.cookie.WyCookieRepository
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.web.WebPageErrorOverlayController
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.Profile
import cn.partialy.pm.network.cookie.QqMusicSessionStore
import cn.partialy.pm.network.cookie.QqWebLoginPolicy
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.model.SongType
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 在 WebView 中打开网易云移动站登录，用户登录后通过工具栏「导入 Cookie」写入 [WyCookieRepository]。
 */
@AndroidEntryPoint
class WyWebPlaylistLoginActivity : BaseActivity() {

    @Inject
    lateinit var wyCookieRepository: WyCookieRepository
    @Inject lateinit var qqSessionStore: QqMusicSessionStore
    private var qqMode = false
    private var qqProfile: Profile? = null
    private var qqAttempt: QqMusicSessionStore.Attempt? = null
    private var ownsQqProfile = false

    private lateinit var binding: ActivityWyWebPlaylistLoginBinding
    private var errorOverlayController: WebPageErrorOverlayController? = null

    private fun currentIsDarkMode(): Boolean {
        return (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        qqMode = intent.getBooleanExtra(EXTRA_QQ, false)
        binding = ActivityWyWebPlaylistLoginBinding.inflate(layoutInflater)
        if (qqMode && MusicSourceRuntime.can(SongType.QQ, MusicCapability.ACCOUNT_LOGIN) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) && qqProfileInUse.compareAndSet(false, true)) {
            ownsQqProfile = true
            qqProfile = runCatching {
                WebViewCompat.setProfile(binding.wyWebView, QQ_PROFILE)
                WebViewCompat.getProfile(binding.wyWebView)
            }.getOrNull()
        }
        setContentView(binding.root)
        super.onCreate(savedInstanceState)
        if (qqMode && qqProfile == null) {
            PmMessage.warning(this, R.string.qq_web_login_unavailable)
            finish()
            return
        }
        if (qqMode) qqAttempt = qqSessionStore.begin()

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
        binding.wyWebToolbar.title = getString(if (qqMode) R.string.qq_web_login_title else R.string.drawer_wy_web_login_title)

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

        val cookieManager = if (qqMode) requireNotNull(qqProfile).cookieManager else CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            cookieManager.setAcceptThirdPartyCookies(wv, true)
        }
        if (qqMode) {
            wv.settings.allowFileAccess = false
            wv.settings.allowContentAccess = false
            wv.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean =
                if (qqMode) !QqWebLoginPolicy.isAllowedNavigation(request.url.toString()) else super.shouldOverrideUrlLoading(view, request)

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
        val loginUrl = if (qqMode) QqWebLoginPolicy.LOGIN_URL else WY_LOGIN_URL
        errorOverlayController?.trackUrl(loginUrl)
        if (qqMode) {
            qqProfile?.webStorage?.deleteAllData()
            cookieManager.removeAllCookies {
                if (!isFinishing && !isDestroyed && qqAttempt?.let(qqSessionStore::isCurrent) == true) wv.loadUrl(loginUrl)
            }
        } else wv.loadUrl(loginUrl)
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
        if (qqMode) { importQqSession(); return }
        val cm = CookieManager.getInstance()
        val chunks = listOf(
            cm.getCookie("https://music.163.com"),
            cm.getCookie("https://interface.music.163.com"),
        ).mapNotNull { it?.trim()?.takeIf { s -> s.isNotEmpty() } }
        if (chunks.isEmpty()) {
            PmMessage.warning(this, R.string.drawer_wy_web_cookie_empty)
            return
        }
        completingImport = true
        lifecycleScope.launch {
            wyCookieRepository.saveLoginSession(chunks.joinToString("; "))
                .onSuccess {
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

    private fun importQqSession() {
        val attempt = qqAttempt ?: return
        if (!MusicSourceRuntime.can(SongType.QQ, MusicCapability.ACCOUNT_LOGIN) || !qqSessionStore.isCurrent(attempt)) {
            PmMessage.warning(this, R.string.qq_web_login_unavailable); finish(); return
        }
        val page = binding.wyWebView.url.orEmpty()
        val host = runCatching { java.net.URI(page).host }.getOrNull().orEmpty()
        if (!QqWebLoginPolicy.isAllowedNavigation(page) || !(host == "y.qq.com" || host.endsWith(".y.qq.com"))) {
            PmMessage.warning(this, R.string.qq_web_login_missing); return
        }
        val candidate = QqWebLoginPolicy.pick(qqProfile?.cookieManager?.getCookie(QqWebLoginPolicy.LOGIN_URL).orEmpty())
        if (candidate == null) { PmMessage.warning(this, R.string.qq_web_login_missing); return }
        completingImport = true
        if (runCatching { qqSessionStore.save(attempt, candidate) }.getOrDefault(false)) {
            cn.partialy.pm.ui.message.PmMessageFlow.showSuccessThenFinish(this, R.string.qq_web_login_saved)
        } else {
            completingImport = false
            PmMessage.error(this, R.string.qq_web_login_save_failed)
        }
    }

    override fun finish() {
        super.finish()
        PlaylistLoginNavTransitions.applyCloseAfterFinish(this)
    }

    override fun onDestroy() {
        if (::binding.isInitialized && qqMode) binding.wyWebView.stopLoading()
        qqAttempt?.let(qqSessionStore::cancel)
        qqAttempt = null
        if (ownsQqProfile) {
            val profile = qqProfile
            if (profile != null) {
                runCatching {
                    profile.webStorage.deleteAllData()
                    profile.cookieManager.removeAllCookies { qqProfileInUse.set(false) }
                }.onFailure { qqProfileInUse.set(false) }
            } else qqProfileInUse.set(false)
            ownsQqProfile = false
        }
        qqProfile = null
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

    companion object {
        private const val EXTRA_QQ = "qq_web_login"
        private const val QQ_PROFILE = "pisa-qq-web-login"
        private val qqProfileInUse = AtomicBoolean(false)
        private const val WY_LOGIN_URL = "https://music.163.com/m/login"

        fun startQq(context: Context) {
            context.startActivity(Intent(context, WyWebPlaylistLoginActivity::class.java).putExtra(EXTRA_QQ, true))
            PlaylistLoginNavTransitions.applyOpenFromCaller(context)
        }

        fun start(context: Context) {
            context.startActivity(Intent(context, WyWebPlaylistLoginActivity::class.java))
            PlaylistLoginNavTransitions.applyOpenFromCaller(context)
        }
    }
}
