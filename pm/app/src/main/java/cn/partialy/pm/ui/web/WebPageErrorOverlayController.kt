package cn.partialy.pm.ui.web

import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import cn.partialy.pm.ui.widget.PmPageErrorView
import cn.partialy.pm.ui.widget.PmStateKind

/** 主框架失败时在同一容器中覆盖原网页，重试成功后再显示网页。 */
class WebPageErrorOverlayController(
    private val contentContainer: FrameLayout,
    private val contentWebView: WebView,
    private val onRetryRequest: (targetUrl: String) -> Unit,
    private val onClosePage: () -> Unit,
) {
    private var overlay: PmPageErrorView? = null
    private var lastRequestedUrl: String? = null
    private var failedUrl: String? = null
    private var attemptFailed = false
    private var released = false
    private var topInset = 0
    private var bottomInset = 0

    val isErrorVisible: Boolean
        get() = overlay != null

    fun trackUrl(url: String?) {
        val clean = url?.trim().orEmpty()
        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
            lastRequestedUrl = clean
        }
    }

    fun onMainPageStarted(url: String?) {
        if (released || url.isNullOrBlank() || url == "about:blank") return
        trackUrl(url)
        attemptFailed = false
    }

    fun onMainPageFinished(url: String?) {
        if (released || url.isNullOrBlank() || url == "about:blank" || attemptFailed || overlay == null) return
        removeOverlay()
        contentWebView.visibility = View.VISIBLE
    }

    fun onMainReceivedError(request: WebResourceRequest, error: WebResourceError) {
        if (!request.isForMainFrame || error.description.toString().contains("ERR_ABORTED", ignoreCase = true)) return
        showFailure(request.url.toString(), webFailureKind(error.errorCode))
    }

    fun onMainReceivedHttpError(request: WebResourceRequest, errorResponse: WebResourceResponse) {
        if (!request.isForMainFrame || errorResponse.statusCode < 400) return
        showFailure(request.url.toString(), PmStateKind.ERROR)
    }

    fun onMainSslError(failedUrl: String?) {
        if (failedUrl != null && failedUrl != lastRequestedUrl && failedUrl != contentWebView.url) return
        showFailure(failedUrl, PmStateKind.ERROR)
    }

    fun updateInsets(top: Int, bottom: Int) {
        topInset = top
        bottomInset = bottom
        overlay?.updatePadding(top = top, bottom = bottom)
    }

    fun destroy() {
        released = true
        removeOverlay()
    }

    private fun showFailure(url: String?, kind: PmStateKind) {
        if (released) return
        attemptFailed = true
        trackUrl(url)
        failedUrl = lastRequestedUrl
        contentWebView.visibility = View.INVISIBLE
        val panel = overlay ?: PmPageErrorView(contentContainer.context).apply {
            setBackgroundResource(R.color.home_page_bg)
            updatePadding(top = topInset, bottom = bottomInset)
            setActions(
                onRetry = {
                    val target = failedUrl ?: return@setActions
                    setRetrying()
                    onRetryRequest(target)
                },
                secondaryLabel = R.string.feedback_detail_close,
                onSecondary = onClosePage,
            )
            contentContainer.addView(
                this,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
            )
            this@WebPageErrorOverlayController.overlay = this
        }
        panel.showFailure(kind)
    }

    private fun removeOverlay() {
        overlay?.let(contentContainer::removeView)
        overlay = null
    }
}

internal fun webFailureKind(errorCode: Int): PmStateKind = when (errorCode) {
    WebViewClient.ERROR_HOST_LOOKUP,
    WebViewClient.ERROR_CONNECT,
    WebViewClient.ERROR_TIMEOUT,
    WebViewClient.ERROR_IO -> PmStateKind.NETWORK
    else -> PmStateKind.ERROR
}
