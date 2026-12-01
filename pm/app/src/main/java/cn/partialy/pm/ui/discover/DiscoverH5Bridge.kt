package cn.partialy.pm.ui.discover

import android.webkit.WebView
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.ui.web.WebHostApiPolicyManager
import cn.partialy.pm.ui.web.WebHostDataBridge
import cn.partialy.pm.ui.web.WebHostSystemApiProxy
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal class DiscoverH5Bridge(
    private val fragment: DiscoverFragment,
    private val webView: WebView,
    private val target: HttpUrl,
    apiProxy: WebHostSystemApiProxy,
    policy: WebHostApiPolicyManager,
) {
    private val data = WebHostDataBridge(
        fragment.requireContext(), webView, fragment.viewLifecycleOwner.lifecycleScope, apiProxy, policy,
        channel = "PisaDiscoverHost",
        restrictDocument = ::allowsUrl,
        legacyProfile = { allowsUrl(it) },
        active = { fragment.isDiscoverActive() },
        onBack = { if (webView.canGoBack()) webView.goBack() else fragment.closeDiscover() },
        onClose = { fragment.closeDiscover() },
    )

    fun allowsUrl(url: String): Boolean {
        val page = url.toHttpUrlOrNull() ?: return false
        return page.scheme == target.scheme && page.host == target.host && page.port == target.port &&
            page.username.isEmpty() && page.password.isEmpty() &&
            (page.encodedPath == "/h5" || page.encodedPath.startsWith("/h5/"))
    }
    fun attach() = data.attach()
    fun onPageStarted(url: String? = null) = data.onPageStarted(url)
    fun onPageCommitted(url: String?) = data.onPageCommitted(url)
    fun onPageCommittedIfUnset(url: String?) = data.onPageCommittedIfUnset(url)
    fun syncAuth() = data.syncAuth()
    fun detach() = data.detach()

    companion object {
        fun isSupported(): Boolean = WebHostDataBridge.isSupported()
    }
}
