package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.audioeffect.AudioEffectsManager
import cn.partialy.pm.ui.settings.SettingsHeaderController
import cn.partialy.pm.utils.SettingsPrefs
import com.google.android.material.appbar.MaterialToolbar
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

@AndroidEntryPoint
class AudioEffectModuleActivity : BaseActivity() {
    @Inject lateinit var manager: AudioEffectsManager
    private lateinit var mode: SettingsPrefs.LayoutMode
    private var header: SettingsHeaderController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        mode = SettingsPrefs.getLayoutMode(this)
        val root = layoutInflater.inflate(if (mode == SettingsPrefs.LayoutMode.Refreshed)
            R.layout.activity_audio_effect_module_refreshed else R.layout.activity_audio_effect_module, null) as ViewGroup
        setContentView(root)
        super.onCreate(savedInstanceState)
        val page = DspControlPage.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_PAGE) && it != DspControlPage.HOME }
            ?: DspControlPage.BASIC
        root.findViewById<MaterialToolbar>(R.id.toolbar).apply {
            title = page.label
            setNavigationOnClickListener { finish() }
        }
        if (mode == SettingsPrefs.LayoutMode.Refreshed) {
            header = SettingsHeaderController(this, root, root.findViewById<NestedScrollView>(R.id.dspModuleScroll))
        }
        val controls = DspAdvancedControls(this, manager, root.findViewById<LinearLayout>(R.id.dspModuleContent), page)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                manager.stateV2.collect { controls.render(it) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (mode != SettingsPrefs.getLayoutMode(this)) recreate() else header?.refresh()
    }

    override fun onStop() {
        manager.flushPendingSave()
        super.onStop()
    }

    override fun onDestroy() {
        header?.release()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PAGE = "dsp_control_page"
        fun start(context: Context, page: DspControlPage) {
            context.startActivity(Intent(context, AudioEffectModuleActivity::class.java).putExtra(EXTRA_PAGE, page.name))
            AppActivityTransitions.applyForward(context)
        }
    }
}
