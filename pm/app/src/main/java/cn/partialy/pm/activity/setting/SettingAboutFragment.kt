package cn.partialy.pm.activity.setting

import cn.partialy.pm.ui.settings.SettingsPageFragment
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.action.PmActionProtocol
import cn.partialy.pm.pmdoc.PmDocParser
import cn.partialy.pm.pmdoc.PmDocRenderer
import cn.partialy.pm.databinding.ActivitySettingAboutNativeBinding
import cn.partialy.pm.model.AboutInfo
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.SettingsHeaderController
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 关于我们（纯原生重构）：
 * 首屏即刻渲染本地图标、品牌字标、版本号与 4 项官方/协议入口；
 * 后台异步拉取 [ConfigManager.getAboutInfo]（合并下发联系我们、服务协议与隐私政策），
 * 点击对应入口直接复用既有 PmBottomSheet（PmSheetLayout 固定底栏、仅内容滚动）弹出展示。
 */
@AndroidEntryPoint
class SettingAboutFragment : SettingsPageFragment() {

    @Inject
    lateinit var configManager: ConfigManager

    private lateinit var binding: ActivitySettingAboutNativeBinding
    private var header: SettingsHeaderController? = null
    private var aboutInfo: AboutInfo? = null
    private var aboutLoadDeferred: Deferred<AboutInfo?>? = null
    private var localVersionDisplay: String = ""
    private var logoTapCount: Int = 0

    override fun createPage(savedInstanceState: Bundle?) {
        binding = ActivitySettingAboutNativeBinding.inflate(layoutInflater)
        setPageContentView(binding.root)
        super.createPage(savedInstanceState)

        header = SettingsHeaderController(settingsHost, binding.root, binding.aboutScrollView)
        binding.toolbar.setTitle(R.string.about)
        binding.toolbar.setNavigationOnClickListener { closePage() }

        bindLocalDefaults()
        setupListeners()
        if (!configManager.isLocalMode()) {
            loadAboutInfoAsync()
        }
    }

    override fun onResume() {
        super.onResume()
        header?.refresh()
    }

    override fun onDestroyView() {
        header?.release()
        super.onDestroyView()
    }

    private fun bindLocalDefaults() {
        val (verName, verCode) = readLocalVersion()
        localVersionDisplay = if (verName.isNotBlank() && verCode > 0L) {
            "Version $verName ($verCode)"
        } else if (verName.isNotBlank()) {
            "Version $verName"
        } else {
            "Version -"
        }
        binding.aboutVersionText.text = localVersionDisplay
        renderBrandTitle("pisamusic")
        binding.aboutCopyrightText.text = "Copyright © 2024–2026 PisaMusic. All rights reserved."
    }

    private fun setupListeners() {
        binding.aboutAppIcon.setOnClickListener {
            logoTapCount += 1
            if (logoTapCount >= 5) {
                logoTapCount = 0
                val ver = readLocalVersion().first.ifBlank { "V2" }
                PmMessage.info(settingsHost, getString(R.string.settings_about_easter_egg, ver))
            }
        }

        binding.aboutVersionPill.setOnClickListener {
            val clipboard = settingsHost.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("version", localVersionDisplay))
                PmMessage.success(settingsHost, getString(R.string.settings_about_version_copied, localVersionDisplay))
            } else {
                PmMessage.error(settingsHost, R.string.common_copy_failed)
            }
        }

        binding.rowOfficialWebsite.setOnClickListener {
            val url = aboutInfo?.websiteUrl?.trim().orEmpty()
            if (!(url.startsWith("http://") || url.startsWith("https://"))) {
                PmMessage.info(settingsHost, R.string.settings_about_website_unavailable)
                return@setOnClickListener
            }
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
            }.onFailure {
                PmMessage.error(settingsHost, R.string.common_open_link_failed)
            }
        }

        binding.rowContactUs.setOnClickListener { openContactSheet() }
        binding.rowServiceAgreement.setOnClickListener { openPlainTextDocumentSheet(isPrivacy = false) }
        binding.rowPrivacyPolicy.setOnClickListener { openPlainTextDocumentSheet(isPrivacy = true) }
    }

    private fun loadAboutInfoAsync(): Deferred<AboutInfo?> {
        val active = aboutLoadDeferred
        if (active != null && active.isActive) return active
        val task = viewLifecycleOwner.lifecycleScope.async {
            val about = runCatching { configManager.getAboutInfo() }.getOrElse {
                if (it is CancellationException) throw it
                return@async null
            }
            if (settingsHost.isFinishing || settingsHost.isDestroyed) return@async null
            aboutInfo = about
            applyRemoteAboutInfo(about)
            about
        }
        aboutLoadDeferred = task
        return task
    }

    private suspend fun ensureAboutInfo(): AboutInfo? {
        aboutInfo?.let { return it }
        if (configManager.isLocalMode()) return null
        val loading = PmMessage.loading(settingsHost)
        return try {
            loadAboutInfoAsync().await()
        } finally {
            loading.dismiss()
        }
    }

    private fun openContactSheet() {
        viewLifecycleOwner.lifecycleScope.launch {
            val info = ensureAboutInfo()
            if (settingsHost.isFinishing || settingsHost.isDestroyed) return@launch
            if (info == null) {
                PmMessage.error(settingsHost, R.string.page_contact_load_failed)
                return@launch
            }
            val content = info.contact?.takeIf { it.blocks.isNotEmpty() }
                ?: PmDocParser.plainTextDoc("暂无联系方式")
            showAboutSheet(
                title = getString(R.string.page_contact_title),
            ) { container, dialog ->
                PmDocRenderer.render(
                    container = container,
                    doc = content,
                    onAction = { bindingAction ->
                        val uri = bindingAction.select("android") ?: return@render
                        val parsed = runCatching { PmActionProtocol.parse(uri) }.getOrNull() ?: return@render
                        if (parsed.operation == "copy_text") {
                            val copyValue = parsed.params["text"].orEmpty()
                            if (copyValue.isNotBlank()) {
                                val cm = settingsHost.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                if (cm != null) {
                                    cm.setPrimaryClip(ClipData.newPlainText("contact", copyValue))
                                    PmMessage.success(settingsHost, R.string.log_center_copied, dialog = dialog)
                                } else {
                                    PmMessage.error(settingsHost, R.string.common_copy_failed, dialog = dialog)
                                }
                            }
                        } else {
                            cn.partialy.pm.action.PmActionDispatcher.execute(
                                uri,
                                cn.partialy.pm.action.PmActionDispatcher.Context(activity = settingsHost),
                            )
                        }
                    },
                )
            }
        }
    }

    private fun openPlainTextDocumentSheet(isPrivacy: Boolean) {
        viewLifecycleOwner.lifecycleScope.launch {
            val info = ensureAboutInfo()
            if (settingsHost.isFinishing || settingsHost.isDestroyed) return@launch
            val doc = if (isPrivacy) info?.privacy else info?.agreement
            if (doc == null) {
                PmMessage.error(
                    settingsHost,
                    if (isPrivacy) R.string.page_privacy_load_failed else R.string.page_service_agreement_load_failed,
                )
                return@launch
            }
            val fallbackTitle = getString(
                if (isPrivacy) R.string.page_privacy_title else R.string.page_service_agreement_title,
            )
            val title = doc.title.ifBlank { fallbackTitle }
            val bodyText = doc.content.replace("\r\n", "\n").ifBlank { "暂无内容" }

            showAboutSheet(title = title) { container, _ ->
                container.removeAllViews()
                val textColor = MaterialColors.getColor(
                    settingsHost,
                    com.google.android.material.R.attr.colorOnSurface,
                    ContextCompat.getColor(settingsHost, R.color.pm_dialog_message),
                )
                val density = resources.displayMetrics.density
                val textView = TextView(settingsHost).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    text = bodyText
                    setTextColor(textColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setLineSpacing(4f * density, 1.2f)
                    setTextIsSelectable(true)
                }
                container.addView(textView)
            }
        }
    }

    private fun showAboutSheet(
        title: String,
        bindContent: (container: ViewGroup, dialog: BottomSheetDialog) -> Unit,
    ) {
        val sheet = PmBottomSheet.createDialog(settingsHost, cancelable = true, draggable = true)
        val root = layoutInflater.inflate(R.layout.layout_announcement_bottom_sheet, null)
        sheet.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)

        root.findViewById<TextView>(R.id.announcementTitle)?.text = title
        root.findViewById<View>(R.id.announcementMeta)?.visibility = View.GONE
        root.findViewById<View>(R.id.gotoButton)?.visibility = View.GONE
        root.findViewById<View>(R.id.buttonSpacer)?.visibility = View.GONE

        root.findViewById<TextView>(R.id.confirmButton)?.apply {
            setText(R.string.announcement_confirm_default)
            setOnClickListener { sheet.dismiss() }
        }

        root.findViewById<ViewGroup>(R.id.announcementContentContainer)?.let { container ->
            bindContent(container, sheet)
        }

        sheet.setOnShowListener {
            PmBottomSheet.configureExpanded(sheet, maxHeightFraction = 0.85f)
        }
        sheet.show()
        PmMessage.register(sheet)
    }

    private fun applyRemoteAboutInfo(about: AboutInfo) {
        if (about.appName.isNotBlank()) {
            renderBrandTitle(about.appName.trim())
        }
        if (about.description.isNotBlank()) {
            binding.aboutDescText.text = about.description.trim()
        }
        val websiteLabel = about.websiteLabel.trim()
        if (websiteLabel.isNotEmpty()) {
            binding.aboutWebsiteLabel.text = websiteLabel
            binding.aboutWebsiteLabel.visibility = View.VISIBLE
        } else {
            binding.aboutWebsiteLabel.visibility = View.GONE
        }
        if (about.team.isNotBlank()) {
            binding.aboutTeamText.text = about.team.trim()
        }
        if (about.copyright.isNotBlank()) {
            binding.aboutCopyrightText.text = about.copyright.trim()
        }
    }

    private fun renderBrandTitle(rawName: String) {
        val lower = rawName.lowercase()
        val musicIdx = lower.indexOf("music")
        if (musicIdx > 0) {
            val brandColor = ContextCompat.getColor(settingsHost, R.color.search_brand)
            val span = SpannableStringBuilder(rawName).apply {
                setSpan(
                    ForegroundColorSpan(brandColor),
                    musicIdx,
                    rawName.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            binding.aboutBrandName.text = span
        } else {
            binding.aboutBrandName.text = rawName
        }
    }

    private fun readLocalVersion(): Pair<String, Long> = runCatching {
        val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            settingsHost.packageManager.getPackageInfo(settingsHost.packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            settingsHost.packageManager.getPackageInfo(settingsHost.packageName, 0)
        }
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pi.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pi.versionCode.toLong()
        }
        pi.versionName.orEmpty() to code
    }.getOrDefault("" to 0L)
}
