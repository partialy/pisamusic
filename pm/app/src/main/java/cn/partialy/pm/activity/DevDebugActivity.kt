package cn.partialy.pm.activity

import android.os.Bundle
import androidx.annotation.StringRes
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import android.view.ViewGroup
import android.widget.TextView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import cn.partialy.pm.ui.settings.SettingsHeaderController
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.network.CookieHttpResult
import cn.partialy.pm.network.cookie.KugouCookieRepository
import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.cookie.WyCookieRepository
import cn.partialy.pm.ui.dialog.PmLoadingDialog
import cn.partialy.pm.ui.message.PmMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * 设置页底部的开发专用入口，支持加载提示预览、SQLite Cookie 和接口调试。
 */
@AndroidEntryPoint
class DevDebugActivity : BaseActivity() {

    @Inject
    lateinit var kugouCookieRepository: KugouCookieRepository

    @Inject
    lateinit var wyCookieRepository: WyCookieRepository

    @Inject
    lateinit var musicCookieManager: MusicCookieManager

    private lateinit var binding: DebugViews
    private lateinit var mode: SettingsPrefs.LayoutMode
    private var header: SettingsHeaderController? = null

    private class DebugViews(val root: ViewGroup) {
        val toolbar: MaterialToolbar = root.findViewById(R.id.toolbar)
        val btnPreviewLightLoading: MaterialButton = root.findViewById(R.id.btnPreviewLightLoading)
        val btnPreviewFullscreenLoading: MaterialButton = root.findViewById(R.id.btnPreviewFullscreenLoading)
        val btnShowKgStoreCookie: MaterialButton = root.findViewById(R.id.btnShowKgStoreCookie)
        val btnShowWyStoreCookie: MaterialButton = root.findViewById(R.id.btnShowWyStoreCookie)
        val btnTestKgUserDetail: MaterialButton = root.findViewById(R.id.btnTestKgUserDetail)
        val btnTestWyAccount: MaterialButton = root.findViewById(R.id.btnTestWyAccount)
        val apiResultOutput: TextView = root.findViewById(R.id.apiResultOutput)
    }
    private var loadingPreviewJob: Job? = null
    private var bannerPreview: cn.partialy.pm.ui.banner.BannerPreviewController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        mode = SettingsPrefs.getLayoutMode(this)
        val layout = if (mode == SettingsPrefs.LayoutMode.Refreshed) R.layout.activity_dev_debug_refreshed else R.layout.activity_dev_debug
        binding = DebugViews(layoutInflater.inflate(layout, null) as ViewGroup)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)

        if (mode == SettingsPrefs.LayoutMode.Refreshed) {
            header = SettingsHeaderController(this, binding.root, binding.root.findViewById(R.id.scrollView), protectIme = true)
        }
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.btnPreviewLightLoading.setOnClickListener { previewLoading(fullscreen = false) }
        binding.btnPreviewFullscreenLoading.setOnClickListener { previewLoading(fullscreen = true) }
        bannerPreview = cn.partialy.pm.ui.banner.BannerPreviewController(this, binding.root).also { it.bind(binding.root) }

        binding.btnShowKgStoreCookie.setOnClickListener {
            showCookieState(
                titleRes = R.string.dev_debug_show_kg_store_cookie,
                source = MusicCookieManager.SOURCE_KG,
            )
        }
        binding.btnShowWyStoreCookie.setOnClickListener {
            showCookieState(
                titleRes = R.string.dev_debug_show_wy_store_cookie,
                source = MusicCookieManager.SOURCE_WY,
            )
        }

        binding.btnTestKgUserDetail.setOnClickListener {
            runCookieApiTest { kugouCookieRepository.getUserDetailRaw() }
        }
        binding.btnTestWyAccount.setOnClickListener {
            runCookieApiTest { wyCookieRepository.getAccountRaw() }
        }
    }

    override fun onResume() {
        super.onResume()
        if (mode != SettingsPrefs.getLayoutMode(this)) { recreate(); return }
        header?.refresh()
    }

    override fun onDestroy() {
        bannerPreview?.release()
        bannerPreview = null
        header?.release()
        super.onDestroy()
    }

    override fun onStop() {
        loadingPreviewJob?.cancel()
        super.onStop()
    }

    private fun previewLoading(fullscreen: Boolean) {
        if (isFinishing || isDestroyed || loadingPreviewJob?.isActive == true) return
        loadingPreviewJob = lifecycleScope.launch {
            binding.btnPreviewLightLoading.isEnabled = false
            binding.btnPreviewFullscreenLoading.isEnabled = false
            val dismiss = if (fullscreen) {
                PmLoadingDialog.show(this@DevDebugActivity)::dismiss
            } else {
                PmMessage.loading(this@DevDebugActivity)::dismiss
            }
            try {
                delay(3_000L)
            } finally {
                dismiss()
                binding.btnPreviewLightLoading.isEnabled = true
                binding.btnPreviewFullscreenLoading.isEnabled = true
            }
        }
    }

    private fun showCookieState(@StringRes titleRes: Int, source: String) {
        val title = getString(titleRes)
        val state = musicCookieManager.getCookie(source)
        val profile = musicCookieManager.getProfile(source)
        val body = buildString {
            appendLine(title)
            appendLine()
            appendLine("exist=${state.exist}")
            appendLine("userId=${profile?.userId.orEmpty()}")
            appendLine("username=${profile?.username.orEmpty()}")
            appendLine("nickname=${profile?.nickname.orEmpty()}")
            appendLine("isVip=${profile?.isVip ?: false}")
            appendLine("avatarUrl=${profile?.avatarUrl.orEmpty()}")
            appendLine()
            appendLine("--- cookie ---")
            append(state.cookie.trim().ifEmpty { getString(R.string.dev_debug_cookie_empty) })
        }
        binding.apiResultOutput.setText(body)
    }

    private fun runCookieApiTest(block: suspend () -> CookieHttpResult) {
        binding.apiResultOutput.setText(getString(R.string.dev_debug_api_requesting))
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { block() }
                    .fold(
                        onSuccess = { formatHttpResult(it) },
                        onFailure = { e ->
                            getString(
                                R.string.dev_debug_error_detail,
                                e.message.orEmpty(),
                                e.stackTraceToString(),
                            )
                        },
                    )
            }
            binding.apiResultOutput.setText(text)
        }
    }

    private fun formatHttpResult(r: CookieHttpResult): String = buildString {
        appendLine("HTTP ${r.code}  isSuccessful=${r.isSuccessful}")
        appendLine("--- body ---")
        append(r.body)
        if (r.cookieHeaderForNextRequest.isNotBlank()) {
            appendLine()
            appendLine("--- cookieHeaderForNextRequest ---")
            append(r.cookieHeaderForNextRequest)
        }
    }

}
