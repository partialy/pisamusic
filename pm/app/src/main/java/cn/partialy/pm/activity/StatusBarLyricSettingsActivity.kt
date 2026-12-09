package cn.partialy.pm.activity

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
import cn.partialy.pm.activity.base.BaseActivity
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
class StatusBarLyricSettingsActivity : BaseActivity() {
    @Inject lateinit var statusBarLyricOverlayController: StatusBarLyricOverlayController

    private lateinit var layoutMode: SettingsPrefs.LayoutMode
    private lateinit var controls: StatusBarLyricControls
    private var header: SettingsHeaderController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        layoutMode = SettingsPrefs.getLayoutMode(this)
        val refreshed = layoutMode == SettingsPrefs.LayoutMode.Refreshed
        val root = layoutInflater.inflate(
            if (refreshed) R.layout.activity_status_bar_lyric_settings_refreshed
            else R.layout.activity_status_bar_lyric_settings, null,
        ) as ViewGroup
        setContentView(root)
        super.onCreate(savedInstanceState)
        val scroll = root.findViewById<NestedScrollView>(R.id.statusLyricScroll)
        val spacer = root.findViewById<View>(R.id.statusBarSpacer)
        val toolbar = root.findViewById<MaterialToolbar>(R.id.toolbar)
        if (refreshed) {
            header = SettingsHeaderController(this, root, scroll, statusSpacer = spacer)
        } else {
            val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
            root.applySystemBarsInsets { insets ->
                spacer.layoutParams = spacer.layoutParams.apply { height = insets.top }
                scroll.updatePadding(bottom = insets.bottom)
            }
            setSupportActionBar(toolbar)
            supportActionBar?.setDisplayHomeAsUpEnabled(true)
        }
        toolbar.setNavigationOnClickListener { finish() }
        controls = StatusBarLyricControls(
            this, LayoutStatusBarLyricControlsBinding.bind(root.findViewById(R.id.statusBarLyricContent)),
            refreshed, ::openOverlayPermission, statusBarLyricOverlayController::showWidthBounds,
        )
        controls.restoreTab(savedInstanceState?.getBoolean(KEY_PRESET_TAB) == true)
    }

    override fun onResume() {
        super.onResume()
        if (layoutMode != SettingsPrefs.getLayoutMode(this)) {
            recreate()
            return
        }
        header?.refresh()
        controls.refresh()
        statusBarLyricOverlayController.showSettingsPreview()
    }

    override fun onPause() {
        StatusBarLyricEffectConfigRepository.flush(this)
        statusBarLyricOverlayController.hideSettingsPreview()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_PRESET_TAB, controls.isPresetTab)
        super.onSaveInstanceState(outState)
    }

    private fun openOverlayPermission() {
        runCatching {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${packageName}")))
        }.onFailure { PmMessage.error(this, R.string.status_lyric_open_settings_failed) }
    }

    override fun onDestroy() {
        header?.release()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        AppActivityTransitions.applyBack(this)
    }

    companion object {
        private const val KEY_PRESET_TAB = "status_lyric_preset_tab"

        fun start(context: Context) {
            context.startActivity(Intent(context, StatusBarLyricSettingsActivity::class.java))
            AppActivityTransitions.applyForward(context)
        }
    }
}
