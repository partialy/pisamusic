package cn.partialy.pm.ui.widget

import android.content.Context
import android.net.ConnectivityManager
import android.util.AttributeSet
import android.view.LayoutInflater
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.LayoutPmPageErrorBinding
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class PmPageErrorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : NestedScrollView(context, attrs) {
    private val binding = LayoutPmPageErrorBinding.inflate(LayoutInflater.from(context), this, true)

    init {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
    }

    fun setActions(
        onRetry: () -> Unit,
        @StringRes secondaryLabel: Int = 0,
        onSecondary: (() -> Unit)? = null,
    ) = with(binding) {
        retryAction.setOnClickListener { onRetry() }
        secondaryAction.isVisible = onSecondary != null && secondaryLabel != 0
        if (secondaryLabel != 0) secondaryAction.setText(secondaryLabel)
        secondaryAction.setOnClickListener(onSecondary?.let { action -> OnClickListener { action() } })
    }

    fun showFailure(kind: PmStateKind, detail: CharSequence? = null) = with(binding) {
        illustration.stateKind = kind
        val network = kind == PmStateKind.NETWORK
        title.setText(if (network) R.string.pm_state_network_title else R.string.pm_state_error_title)
        message.text = detail ?: context.getText(if (network) R.string.pm_state_network_hint else R.string.pm_state_error_hint)
        retryAction.isEnabled = true
        retryAction.setText(R.string.retry)
        isVisible = true
    }

    fun setRetrying() {
        binding.retryAction.isEnabled = false
        binding.retryAction.setText(R.string.pm_loading_message)
    }
}

/** 业务异常走通用错误态，只有可确认的连接故障才使用网络插画。 */
fun pmPageFailureKind(context: Context, error: Throwable? = null): PmStateKind {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val offline = connectivity != null && connectivity.activeNetwork == null
    val transportFailure = generateSequence(error) { it.cause }.take(8).any {
        it is UnknownHostException || it is ConnectException ||
            it is NoRouteToHostException || it is SocketTimeoutException
    }
    return if (offline || transportFailure) PmStateKind.NETWORK else PmStateKind.ERROR
}
