package cn.partialy.pm.activity.setting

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
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivitySettingAboutNativeBinding
import cn.partialy.pm.model.AboutInfo
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.SettingsHeaderController
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 关于我们（纯原生重构，移除 WebView）：
 * 首屏即刻渲染本地图标、品牌字标、版本号与 4 项官方/协议入口；
 * 后台异步拉取 [ConfigManager.getAboutInfo] 无感更新简介、官网标签与版权文案。
 */
@AndroidEntryPoint
class SettingAboutActivity : BaseActivity() {

    @Inject
    lateinit var configManager: ConfigManager

    private lateinit var binding: ActivitySettingAboutNativeBinding
    private var header: SettingsHeaderController? = null
    private var aboutInfo: AboutInfo? = null
    private var localVersionDisplay: String = ""
    private var logoTapCount: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        binding = ActivitySettingAboutNativeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)

        header = SettingsHeaderController(this, binding.root, binding.aboutScrollView)
        binding.toolbar.setTitle(R.string.about)
        binding.toolbar.setNavigationOnClickListener { finish() }

        bindLocalDefaults()
        setupListeners()
        loadAboutInfoAsync()
    }

    override fun onResume() {
        super.onResume()
        header?.refresh()
    }

    override fun onDestroy() {
        header?.release()
        super.onDestroy()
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
                PmMessage.info(this, getString(R.string.settings_about_easter_egg, ver))
            }
        }

        binding.aboutVersionPill.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("version", localVersionDisplay))
                PmMessage.success(this, getString(R.string.settings_about_version_copied, localVersionDisplay))
            } else {
                PmMessage.error(this, R.string.common_copy_failed)
            }
        }

        binding.rowOfficialWebsite.setOnClickListener {
            val url = aboutInfo?.websiteUrl?.trim().orEmpty()
            if (!(url.startsWith("http://") || url.startsWith("https://"))) {
                PmMessage.info(this, R.string.settings_about_website_unavailable)
                return@setOnClickListener
            }
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
            }.onFailure {
                PmMessage.error(this, R.string.common_open_link_failed)
            }
        }

        binding.rowContactUs.setOnClickListener {
            startActivity(Intent(this, SettingContactUsActivity::class.java))
            AppActivityTransitions.applyForward(this)
        }

        binding.rowServiceAgreement.setOnClickListener {
            startActivity(Intent(this, SettingServiceAgreementActivity::class.java))
            AppActivityTransitions.applyForward(this)
        }

        binding.rowPrivacyPolicy.setOnClickListener {
            startActivity(Intent(this, SettingPrivacyPolicyActivity::class.java))
            AppActivityTransitions.applyForward(this)
        }
    }

    private fun loadAboutInfoAsync() {
        lifecycleScope.launch {
            val about = runCatching { configManager.getAboutInfo() }.getOrElse {
                if (it is CancellationException) throw it
                // 失败时不阻塞本地基础信息与协议入口展示
                return@launch
            }
            if (isFinishing || isDestroyed) return@launch
            aboutInfo = about
            applyRemoteAboutInfo(about)
        }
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
            val brandColor = ContextCompat.getColor(this, R.color.search_brand)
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
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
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
