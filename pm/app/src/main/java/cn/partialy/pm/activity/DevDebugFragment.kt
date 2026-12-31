package cn.partialy.pm.activity

import cn.partialy.pm.ui.settings.SettingsPageFragment
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import androidx.annotation.StringRes
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import android.view.ViewGroup
import android.widget.TextView
import cn.partialy.pm.ui.dev.SwipeSpeedMeterView
import cn.partialy.pm.ui.dev.SwipeSpeedResult
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import cn.partialy.pm.ui.settings.SettingsHeaderController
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
class DevDebugFragment : SettingsPageFragment() {

    @Inject
    lateinit var kugouCookieRepository: KugouCookieRepository

    @Inject
    lateinit var wyCookieRepository: WyCookieRepository

    @Inject
    lateinit var musicCookieManager: MusicCookieManager

    private lateinit var binding: DebugViews
    private var header: SettingsHeaderController? = null

    private class DebugViews(val root: ViewGroup) {
        val toolbar: MaterialToolbar = root.findViewById(R.id.toolbar)
        val btnPreviewLightLoading: MaterialButton = root.findViewById(R.id.btnPreviewLightLoading)
        val btnPreviewFullscreenLoading: MaterialButton = root.findViewById(R.id.btnPreviewFullscreenLoading)
        val btnPreviewFeatureGuideSingle: MaterialButton = root.findViewById(R.id.btnPreviewFeatureGuideSingle)
        val btnPreviewFeatureGuideMulti: MaterialButton = root.findViewById(R.id.btnPreviewFeatureGuideMulti)
        val btnResetFeatureGuides: MaterialButton = root.findViewById(R.id.btnResetFeatureGuides)
        val btnShowKgStoreCookie: MaterialButton = root.findViewById(R.id.btnShowKgStoreCookie)
        val btnShowWyStoreCookie: MaterialButton = root.findViewById(R.id.btnShowWyStoreCookie)
        val btnTestKgUserDetail: MaterialButton = root.findViewById(R.id.btnTestKgUserDetail)
        val btnTestWyAccount: MaterialButton = root.findViewById(R.id.btnTestWyAccount)
        val apiResultOutput: TextView = root.findViewById(R.id.apiResultOutput)
        val swipeSpeedMeterView: SwipeSpeedMeterView = root.findViewById(R.id.swipeSpeedMeterView)
        val swipeSpeedResultOutput: TextView = root.findViewById(R.id.swipeSpeedResultOutput)
        val btnCopyLatestSwipeSpeed: MaterialButton = root.findViewById(R.id.btnCopyLatestSwipeSpeed)
        val btnCopyAllSwipeSpeed: MaterialButton = root.findViewById(R.id.btnCopyAllSwipeSpeed)
        val btnClearSwipeSpeed: MaterialButton = root.findViewById(R.id.btnClearSwipeSpeed)
    }
    private var loadingPreviewJob: Job? = null
    private var bannerPreview: cn.partialy.pm.ui.banner.BannerPreviewController? = null
    private var coverFlowPreview: cn.partialy.pm.ui.dev.CoverFlowPreviewController? = null
    private val swipeHistory = ArrayList<SwipeSpeedResult>(MAX_SWIPE_HISTORY)

    override fun createPage(savedInstanceState: Bundle?) {
        binding = DebugViews(layoutInflater.inflate(R.layout.activity_dev_debug_refreshed, null) as ViewGroup)
        setPageContentView(binding.root)
        super.createPage(savedInstanceState)

        header = SettingsHeaderController(settingsHost, binding.root, binding.root.findViewById(R.id.scrollView), protectIme = true)
        binding.toolbar.setNavigationIcon(R.drawable.ic_chevron_left_24)
        binding.toolbar.setNavigationOnClickListener { closePage() }

        binding.btnPreviewLightLoading.setOnClickListener { previewLoading(fullscreen = false) }
        binding.btnPreviewFullscreenLoading.setOnClickListener { previewLoading(fullscreen = true) }
        bannerPreview = cn.partialy.pm.ui.banner.BannerPreviewController(settingsHost, binding.root).also { it.bind(binding.root) }
        coverFlowPreview = cn.partialy.pm.ui.dev.CoverFlowPreviewController(settingsHost, binding.root).also { it.bind() }
        setupFeatureGuidePreview()
        setupSwipeSpeedMeter()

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
        header?.refresh()
    }

    override fun onDestroyView() {
        coverFlowPreview?.release()
        coverFlowPreview = null
        bannerPreview?.release()
        bannerPreview = null
        header?.release()
        super.onDestroyView()
    }

    override fun onPause() {
        loadingPreviewJob?.cancel()
        super.onPause()
    }

    private fun setupFeatureGuidePreview() {
        binding.btnPreviewFeatureGuideSingle.setOnClickListener { targetBtn ->
            if (cn.partialy.pm.ui.guide.PmFeatureGuide.isShowing(settingsHost, "dev_guide_single")) {
                cn.partialy.pm.ui.guide.PmFeatureGuide.complete(
                    settingsHost,
                    "dev_guide_single",
                    cn.partialy.pm.ui.guide.GuideShowPolicy.Manual,
                )
                PmMessage.info(settingsHost, "已命中高亮透传点击并关闭引导")
                return@setOnClickListener
            }
            cn.partialy.pm.ui.guide.PmFeatureGuide.show(
                activity = settingsHost,
                spec = cn.partialy.pm.ui.guide.FeatureGuideSpec(
                    id = "dev_guide_single",
                    title = getString(R.string.dev_feature_guide_preview_single_title),
                    message = getString(R.string.dev_feature_guide_preview_single_msg),
                    targets = listOf(
                        cn.partialy.pm.ui.guide.GuideTarget(
                            view = targetBtn,
                            shape = cn.partialy.pm.ui.guide.GuideShape.Pill,
                            paddingDp = 4f,
                        ),
                    ),
                    placement = cn.partialy.pm.ui.guide.GuidePlacement.Auto,
                    interaction = cn.partialy.pm.ui.guide.GuideInteraction.PassThroughTarget,
                    showPolicy = cn.partialy.pm.ui.guide.GuideShowPolicy.Manual,
                    confirmText = getString(R.string.guide_action_confirm_default),
                ),
            )
        }
        binding.btnPreviewFeatureGuideMulti.setOnClickListener {
            cn.partialy.pm.ui.guide.PmFeatureGuide.show(
                activity = settingsHost,
                spec = cn.partialy.pm.ui.guide.FeatureGuideSpec(
                    id = "dev_guide_multi",
                    title = getString(R.string.dev_feature_guide_preview_multi_title),
                    message = getString(R.string.dev_feature_guide_preview_multi_msg),
                    targets = listOf(
                        cn.partialy.pm.ui.guide.GuideTarget(
                            view = binding.btnPreviewFeatureGuideSingle,
                            shape = cn.partialy.pm.ui.guide.GuideShape.RoundedRect(14f),
                            paddingDp = 4f,
                        ),
                        cn.partialy.pm.ui.guide.GuideTarget(
                            view = binding.btnPreviewFeatureGuideMulti,
                            shape = cn.partialy.pm.ui.guide.GuideShape.RoundedRect(14f),
                            paddingDp = 4f,
                        ),
                    ),
                    placement = cn.partialy.pm.ui.guide.GuidePlacement.Auto,
                    interaction = cn.partialy.pm.ui.guide.GuideInteraction.BlockAll,
                    showPolicy = cn.partialy.pm.ui.guide.GuideShowPolicy.Manual,
                    confirmText = getString(R.string.guide_action_confirm_default),
                ),
            )
        }
        binding.btnResetFeatureGuides.setOnClickListener {
            cn.partialy.pm.ui.guide.PmFeatureGuide.resetAll(settingsHost)
            PmMessage.success(settingsHost, R.string.dev_feature_guide_reset_done)
        }
    }

    private fun previewLoading(fullscreen: Boolean) {
        if (settingsHost.isFinishing || settingsHost.isDestroyed || loadingPreviewJob?.isActive == true) return
        loadingPreviewJob = viewLifecycleOwner.lifecycleScope.launch {
            binding.btnPreviewLightLoading.isEnabled = false
            binding.btnPreviewFullscreenLoading.isEnabled = false
            val dismiss = if (fullscreen) {
                PmLoadingDialog.show(settingsHost)::dismiss
            } else {
                PmMessage.loading(settingsHost)::dismiss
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
            appendLine("isVip=${profile?.isVip ?: "unknown"}")
            appendLine("avatarUrl=${profile?.avatarUrl.orEmpty()}")
            appendLine()
            appendLine("--- cookie ---")
            append(state.cookie.trim().ifEmpty { getString(R.string.dev_debug_cookie_empty) })
        }
        binding.apiResultOutput.setText(body)
    }

    private fun runCookieApiTest(block: suspend () -> CookieHttpResult) {
        binding.apiResultOutput.setText(getString(R.string.dev_debug_api_requesting))
        viewLifecycleOwner.lifecycleScope.launch {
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

    private fun setupSwipeSpeedMeter() {
        updateSwipeAllButtonText()
        binding.swipeSpeedMeterView.onLiveUpdate = { liveText ->
            binding.swipeSpeedResultOutput.text = liveText
        }
        binding.swipeSpeedMeterView.onMeasurementCompleted = { result ->
            if (swipeHistory.size >= MAX_SWIPE_HISTORY) {
                swipeHistory.removeAt(0)
            }
            swipeHistory.add(result)
            binding.swipeSpeedResultOutput.text = result.formatDisplayText()
            updateSwipeAllButtonText()
        }
        binding.btnCopyLatestSwipeSpeed.setOnClickListener {
            val latest = swipeHistory.lastOrNull()
            if (latest == null) {
                PmMessage.info(settingsHost, R.string.dev_swipe_speed_need_swipe)
                return@setOnClickListener
            }
            copyToClipboard("swipe_speed_latest", latest.formatCopyText(swipeHistory.size))
            PmMessage.success(settingsHost, R.string.dev_swipe_speed_copied_latest)
        }
        binding.btnCopyAllSwipeSpeed.setOnClickListener {
            if (swipeHistory.isEmpty()) {
                PmMessage.info(settingsHost, R.string.dev_swipe_speed_need_swipe)
                return@setOnClickListener
            }
            val payload = swipeHistory.mapIndexed { idx, item ->
                item.formatCopyText(idx + 1)
            }.joinToString(separator = "\n\n")
            copyToClipboard("swipe_speed_all", payload)
            PmMessage.success(settingsHost, getString(R.string.dev_swipe_speed_copied_all_fmt, swipeHistory.size))
        }
        binding.btnClearSwipeSpeed.setOnClickListener {
            swipeHistory.clear()
            binding.swipeSpeedMeterView.clearDisplay()
            binding.swipeSpeedResultOutput.text = getString(R.string.dev_swipe_speed_empty_output)
            updateSwipeAllButtonText()
        }
    }

    private fun updateSwipeAllButtonText() {
        binding.btnCopyAllSwipeSpeed.text = if (swipeHistory.isEmpty()) {
            getString(R.string.dev_swipe_speed_copy_all_zero)
        } else {
            getString(R.string.dev_swipe_speed_copy_all_fmt, swipeHistory.size)
        }
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = settingsHost.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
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

    private companion object {
        const val MAX_SWIPE_HISTORY = 10
    }

}
