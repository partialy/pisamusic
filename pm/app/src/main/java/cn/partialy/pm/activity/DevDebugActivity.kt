package cn.partialy.pm.activity

import android.os.Bundle
import androidx.annotation.StringRes
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityDevDebugBinding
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

    private lateinit var binding: ActivityDevDebugBinding
    private var loadingPreviewJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        binding = ActivityDevDebugBinding.inflate(layoutInflater)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.btnPreviewLightLoading.setOnClickListener { previewLoading(fullscreen = false) }
        binding.btnPreviewFullscreenLoading.setOnClickListener { previewLoading(fullscreen = true) }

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
                PmLoadingDialog.show(this@DevDebugActivity, useBrandAnimation = true)::dismiss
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
