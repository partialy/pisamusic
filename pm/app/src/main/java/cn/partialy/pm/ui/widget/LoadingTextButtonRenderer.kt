package cn.partialy.pm.ui.widget

import android.widget.TextView
import androidx.core.view.isVisible

/** 文本操作按钮的统一等待态，复用品牌 Lottie。 */
class LoadingTextButtonRenderer(
    private val button: TextView,
    private val loadingIcon: PmLoadingAnimationView,
) {
    private var textBeforeLoading: CharSequence = button.text

    fun setLoading(loading: Boolean) {
        if (loading) {
            if (!loadingIcon.isVisible) textBeforeLoading = button.text
            button.text = ""
            button.isEnabled = false
            loadingIcon.isVisible = true
            loadingIcon.start()
        } else {
            loadingIcon.isVisible = false
            button.text = textBeforeLoading
            button.isEnabled = true
        }
    }

    fun syncText() {
        if (!loadingIcon.isVisible) textBeforeLoading = button.text
    }

    fun release() = setLoading(false)
}
