package cn.partialy.pm.activity.setting

import android.content.res.Configuration
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.network.config.ConfigManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import javax.inject.Inject

@AndroidEntryPoint
class SettingContactUsActivity : BaseSettingWebActivity() {

    @Inject
    lateinit var configManager: ConfigManager

    private var pageReady = false
    private var htmlContent: String? = null

    override fun headerTitle(): String = getString(R.string.page_contact_title)

    override fun initialUrl(): String {
        val isDark =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        return "file:///android_asset/setting/policy.html?theme=${if (isDark) "dark" else "light"}"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadPageData()
    }

    private fun loadPageData() {
        lifecycleScope.launch {
            htmlContent = runCatching {
                configManager.getDynamicConfigInfo(CONTACT_CONFIG_ID).content
            }.getOrElse {
                if (it is CancellationException) throw it
                showContentFailure(getString(R.string.page_contact_load_failed), it, ::loadPageData)
                return@launch
            }
            showWebContent()
            render()
        }
    }

    override fun onWebViewPageFinished(url: String?) {
        pageReady = true
        render()
    }

    private fun render() {
        if (!pageReady) return
        val content = htmlContent ?: return
        val json = JSONObject().apply {
            put("content", content)
        }
        binding.webContentWebView.evaluateJavascript(
            "window.PM_POLICY && window.PM_POLICY.render($json);",
            null,
        )
    }

    companion object {
        private const val CONTACT_CONFIG_ID = "pm-contact-us"
    }
}
