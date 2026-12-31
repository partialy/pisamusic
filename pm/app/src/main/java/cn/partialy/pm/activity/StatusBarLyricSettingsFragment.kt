package cn.partialy.pm.activity

import cn.partialy.pm.ui.settings.SettingsPageFragment
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.LayoutStatusBarLyricControlsBinding
import cn.partialy.pm.statusbarlyric.StatusBarLyricOverlayController
import cn.partialy.pm.statusbarlyric.StatusBarLyricEffectConfigRepository
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.SettingsHeaderController
import cn.partialy.pm.ui.settings.StatusBarLyricControls
import cn.partialy.pm.utils.SettingsPrefs
import com.google.android.material.appbar.MaterialToolbar
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class StatusBarLyricSettingsFragment : SettingsPageFragment() {
    @Inject lateinit var statusBarLyricOverlayController: StatusBarLyricOverlayController

    private lateinit var controls: StatusBarLyricControls
    private var header: SettingsHeaderController? = null

    override fun createPage(savedInstanceState: Bundle?) {
        val root = layoutInflater.inflate(R.layout.activity_status_bar_lyric_settings_refreshed, null) as ViewGroup
        setPageContentView(root)
        super.createPage(savedInstanceState)
        val scroll = root.findViewById<NestedScrollView>(R.id.statusLyricScroll)
        val spacer = root.findViewById<View>(R.id.statusBarSpacer)
        val toolbar = root.findViewById<MaterialToolbar>(R.id.toolbar)
        header = SettingsHeaderController(settingsHost, root, scroll, statusSpacer = spacer)
        toolbar.setNavigationOnClickListener { closePage() }
        controls = StatusBarLyricControls(
            settingsHost, LayoutStatusBarLyricControlsBinding.bind(root.findViewById(R.id.statusBarLyricContent)),
            true, ::openOverlayPermission, statusBarLyricOverlayController::showWidthBounds,
        )
        controls.restoreTab(savedInstanceState?.getBoolean(KEY_PRESET_TAB) == true)
    }

    override fun onResume() {
        super.onResume()
        header?.refresh()
        controls.refresh()
        statusBarLyricOverlayController.showSettingsPreview()
    }

    override fun onPause() {
        StatusBarLyricEffectConfigRepository.flush(settingsHost)
        statusBarLyricOverlayController.hideSettingsPreview()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_PRESET_TAB, controls.isPresetTab)
        super.onSaveInstanceState(outState)
    }

    private fun openOverlayPermission() {
        runCatching {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${settingsHost.packageName}")))
        }.onFailure { PmMessage.error(settingsHost, R.string.status_lyric_open_settings_failed) }
    }

    override fun onDestroyView() {
        header?.release()
        super.onDestroyView()
    }

    companion object {
        private const val KEY_PRESET_TAB = "status_lyric_preset_tab"

        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                SettingsActivity.pageIntent(context, StatusBarLyricSettingsFragment::class.java),
            )
        }
    }
}
