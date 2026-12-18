package cn.partialy.pm.ui.discover

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.graphics.Bitmap
import cn.partialy.pm.action.WebActionBridge
import cn.partialy.pm.action.readTrustedActionOrigins
import cn.partialy.pm.activity.base.BaseActivity
import kotlinx.coroutines.Job
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.R
import cn.partialy.pm.activity.FeedbackActivity
import cn.partialy.pm.activity.MainActivity
import cn.partialy.pm.activity.SearchActivity
import cn.partialy.pm.databinding.FragmentDiscoverBinding
import cn.partialy.pm.ui.web.WebHostApiPolicyManager
import cn.partialy.pm.model.DiscoverInfo
import cn.partialy.pm.network.repository.SystemRepository
import cn.partialy.pm.ui.drawer.SidebarMenuRepository
import cn.partialy.pm.ui.web.webFailureKind
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.ui.web.WebHostSystemApiProxy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject

@AndroidEntryPoint
class DiscoverFragment : Fragment() {

    @Inject
    lateinit var systemRepository: SystemRepository

    @Inject
    lateinit var sidebarMenuRepository: SidebarMenuRepository

    @Inject
    lateinit var apiPolicy: WebHostApiPolicyManager

    @Inject
    lateinit var apiProxy: WebHostSystemApiProxy

    private var _binding: FragmentDiscoverBinding? = null
    private val binding get() = _binding!!
    private var mainFrameFailed = false
    private var currentDiscover: DiscoverInfo? = null
    private var h5Bridge: DiscoverH5Bridge? = null
    private var actionBridge: WebActionBridge? = null
    private var actionAttachJob: Job? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentDiscoverBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupInsets(view)
        setupHeaderActions()
        observeSidebarMenuRedDot()
        setupWebView()
        loadDiscover()
    }

    private fun observeSidebarMenuRedDot() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                sidebarMenuRepository.state.collect { state ->
                    cn.partialy.pm.ui.drawer.SidebarMenuBadgeBinder.bind(
                        state = state,
                        redDot = _binding?.discoverMenuRedDot,
                        badgeView = _binding?.discoverMenuUnreadBadge,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (isDiscoverActive()) {
            applySystemBarIconStyle()
            h5Bridge?.syncAuth()
        }
    }

    private fun setupInsets(view: View) {
        val baseHeaderHeightPx = resources.getDimensionPixelSize(R.dimen.home_header_bar_height)
        ViewCompat.setOnApplyWindowInsetsListener(binding.discoverHeaderBar) { v, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.layoutParams = v.layoutParams.apply { height = baseHeaderHeightPx + top }
            binding.discoverHeaderContent.updatePadding(top = top)
            insets
        }
        ViewCompat.requestApplyInsets(view)
        applySystemBarIconStyle()
    }

    private fun applySystemBarIconStyle() {
        if ((activity as? MainActivity)?.isDiscoverContentActive() != true) return
        val isNight =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val controller = WindowInsetsControllerCompat(requireActivity().window, requireView())
        controller.isAppearanceLightStatusBars = !isNight
        controller.isAppearanceLightNavigationBars = !isNight
    }

    /** MainActivity 复用已创建的发现页时，显式恢复本页的系统栏样式。 */
    fun restoreSystemBarStyle() {
        if (_binding == null || view == null) return
        applySystemBarIconStyle()
        h5Bridge?.syncAuth()
    }

    internal fun isDiscoverActive(): Boolean =
        (activity as? MainActivity)?.isDiscoverContentActive() == true

    internal fun closeDiscover() {
        (activity as? MainActivity)?.closeDiscoverContent()
    }

    private fun setupHeaderActions() {
        binding.discoverMenuButton.setOnClickListener {
            (activity as? MainActivity)?.openMainDrawer()
        }
        binding.discoverSearchButton.setOnClickListener {
            SearchActivity.start(requireActivity())
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val pageBg = ContextCompat.getColor(requireContext(), R.color.home_page_bg)
        binding.discoverRoot.setBackgroundColor(pageBg)
        binding.discoverWebView.setBackgroundColor(pageBg)
        binding.discoverWebView.apply {
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                loadWithOverviewMode = true
                useWideViewPort = true
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            }
            CookieManager.getInstance().setAcceptCookie(true)
            webChromeClient = WebChromeClient()
            addJavascriptInterface(DiscoverBridge(), JS_INTERFACE_NAME)
        }
        binding.discoverErrorView.setActions(
            onRetry = {
                binding.discoverErrorView.setRetrying()
                loadDiscover(forceRefresh = true)
            },
            secondaryLabel = R.string.drawer_feedback,
            onSecondary = { FeedbackActivity.start(requireContext()) },
        )
    }

    private fun loadDiscover(forceRefresh: Boolean = false) {
        val cached = currentDiscover
        if (!forceRefresh && cached != null) {
            loadUrlOrShowError(cached)
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { systemRepository.getDiscover() }
            val config = result.getOrNull()?.takeIf { it.success && it.code == 0 }?.data
            if (config == null || config.url.isBlank()) {
                val error = result.exceptionOrNull()
                showErrorPage(if (error == null) PmStateKind.ERROR else pmPageFailureKind(requireContext(), error))
            } else {
                currentDiscover = config
                loadUrlOrShowError(config)
            }
        }
    }

    private fun loadUrlOrShowError(config: DiscoverInfo) {
        val url = config.url.trim()
        val targetUrl = if (url == USE_LOCAL_FILE) {
            LOCAL_DISCOVER_ASSET_URL
        } else {
            url
        }
        if (!isSupportedUrl(targetUrl)) {
            showErrorPage()
            return
        }
        val webView = binding.discoverWebView
        mainFrameFailed = false
        detachActionBridge()
        h5Bridge?.detach()
        h5Bridge = null
        val businessUrl = if (config.businessH5) targetUrl.toHttpUrlOrNull() else null
        if (businessUrl != null && (businessUrl.isHttps || BuildConfig.DEBUG)) {
            if (!DiscoverH5Bridge.isSupported()) {
                showErrorPage()
                return
            }
            h5Bridge = DiscoverH5Bridge(this, webView, businessUrl, apiProxy, apiPolicy).also { it.attach() }
        }
        webView.settings.mixedContentMode = if (h5Bridge != null) WebSettings.MIXED_CONTENT_NEVER_ALLOW
            else WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        webView.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.home_page_bg))
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view,url,favicon)
                actionBridge?.onPageStarted()
                h5Bridge?.onPageStarted(url)
            }
            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view,url)
                actionBridge?.onPageCommitted(url)
                h5Bridge?.onPageCommitted(url)
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                h5Bridge?.onPageCommittedIfUnset(url)
                if (!mainFrameFailed && url != "about:blank") {
                    binding.discoverErrorView.isVisible = false
                    webView.isVisible = true
                }
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val bridge = h5Bridge
                if (bridge != null && request.isForMainFrame) {
                    return !bridge.allowsUrl(request.url.toString())
                }
                val scheme = request.url.scheme?.lowercase()
                return scheme != "http" && scheme != "https" && scheme != "file"
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                super.onReceivedError(view, request, error)
                if (request.isForMainFrame && !error.description.toString().contains("ERR_ABORTED", ignoreCase = true)) {
                    showErrorPage(webFailureKind(error.errorCode))
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse,
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                    showErrorPage()
                }
            }
        }
        val host = activity as? BaseActivity
        if (host == null || businessUrl?.isHttps != true) { webView.loadUrl(targetUrl); return }
        actionAttachJob = viewLifecycleOwner.lifecycleScope.launch {
            val bridge = WebActionBridge(host,webView,viewLifecycleOwner.lifecycleScope, { readTrustedActionOrigins(host.runtimeConfigManager) }, { isDiscoverActive() })
            actionBridge = bridge
            bridge.attach()
            if (_binding?.discoverWebView == webView && actionBridge === bridge) webView.loadUrl(targetUrl)
        }
    }

    private fun detachActionBridge() {
        actionAttachJob?.cancel()
        actionAttachJob = null
        actionBridge?.detach()
        actionBridge = null
    }

    private fun showErrorPage(kind: PmStateKind = PmStateKind.ERROR) {
        val views = _binding ?: return
        mainFrameFailed = true
        detachActionBridge()
        h5Bridge?.detach()
        h5Bridge = null
        views.discoverWebView.stopLoading()
        views.discoverWebView.isVisible = false
        views.discoverErrorView.showFailure(kind)
    }

    private fun isSupportedUrl(raw: String): Boolean {
        val uri = Uri.parse(raw)
        val scheme = uri.scheme?.lowercase()
        return scheme == "http" || scheme == "https" || scheme == "file"
    }

    override fun onDestroyView() {
        detachActionBridge()
        h5Bridge?.detach()
        h5Bridge = null
        binding.discoverWebView.removeJavascriptInterface(JS_INTERFACE_NAME)
        binding.discoverWebView.apply {
            stopLoading()
            loadUrl("about:blank")
            removeAllViews()
            destroy()
        }
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val JS_INTERFACE_NAME = "AndroidDiscoverHost"
        private const val USE_LOCAL_FILE = "USE_LOCAL_FILE"
        private const val LOCAL_DISCOVER_ASSET_URL = "file:///android_asset/discover/index.html"
    }
}

@Keep
private class DiscoverBridge
