package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.audioeffect.AudioEffectsManager
import cn.partialy.pm.databinding.ActivityAudioEffectAdvancedTabsRefreshedBinding
import cn.partialy.pm.ui.audioeffect.DspAdvancedTabsHost
import cn.partialy.pm.ui.audioeffect.DspBasicTuningBinder
import cn.partialy.pm.ui.audioeffect.DspPeqTuningBinder
import cn.partialy.pm.ui.settings.SettingsHeaderController
import cn.partialy.pm.utils.SettingsPrefs
import com.google.android.material.appbar.MaterialToolbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class AudioEffectModuleActivity : BaseActivity() {
    @Inject lateinit var manager: AudioEffectsManager

    private lateinit var mode: SettingsPrefs.LayoutMode
    private lateinit var page: DspControlPage
    private var header: SettingsHeaderController? = null
    private var advancedTabsHost: DspAdvancedTabsHost? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        mode = SettingsPrefs.getLayoutMode(this)
        page = DspControlPage.entries.firstOrNull {
            it.name == intent.getStringExtra(EXTRA_PAGE) && it != DspControlPage.HOME
        } ?: DspControlPage.BASIC

        if (mode == SettingsPrefs.LayoutMode.Refreshed && isAdvancedTabsPage(page)) {
            val advBinding = ActivityAudioEffectAdvancedTabsRefreshedBinding.inflate(layoutInflater)
            setContentView(advBinding.root)
            super.onCreate(savedInstanceState)
            val host = DspAdvancedTabsHost(this, manager, advBinding, page).also { advancedTabsHost = it }
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    manager.stateV2.collect { host.render(it) }
                }
            }
            return
        }

        val layoutRes = if (mode == SettingsPrefs.LayoutMode.Refreshed) {
            R.layout.activity_audio_effect_module_refreshed
        } else {
            R.layout.activity_audio_effect_module
        }
        val root = layoutInflater.inflate(layoutRes, null) as ViewGroup
        setContentView(root)
        super.onCreate(savedInstanceState)

        root.findViewById<MaterialToolbar>(R.id.toolbar).apply {
            title = page.label
            setNavigationOnClickListener { finish() }
        }

        if (mode == SettingsPrefs.LayoutMode.Refreshed) {
            val scroll = root.findViewById<NestedScrollView>(R.id.dspModuleScroll)
            val content = root.findViewById<LinearLayout>(R.id.dspModuleContent)
            header = SettingsHeaderController(this, root, scroll)
            when (page) {
                DspControlPage.BASIC -> {
                    val binder = DspBasicTuningBinder(
                        activity = this,
                        manager = manager,
                        parent = content,
                        abButton = root.findViewById<View>(R.id.moduleAbButton),
                        abDot = root.findViewById<View>(R.id.moduleAbDot),
                        abText = root.findViewById<TextView>(R.id.moduleAbText),
                    )
                    lifecycleScope.launch {
                        repeatOnLifecycle(Lifecycle.State.STARTED) {
                            manager.stateV2.collect { binder.render(it) }
                        }
                    }
                }
                DspControlPage.PEQ -> {
                    val binder = DspPeqTuningBinder(
                        activity = this,
                        manager = manager,
                        parent = content,
                        resetActionText = root.findViewById<TextView>(R.id.moduleActionText),
                    )
                    lifecycleScope.launch {
                        repeatOnLifecycle(Lifecycle.State.STARTED) {
                            manager.stateV2.collect { binder.render(it) }
                        }
                    }
                }
                else -> {
                    val controls = DspAdvancedControls(this, manager, content, page)
                    lifecycleScope.launch {
                        repeatOnLifecycle(Lifecycle.State.STARTED) {
                            manager.stateV2.collect { controls.render(it) }
                        }
                    }
                }
            }
        } else {
            val controls = DspAdvancedControls(
                this,
                manager,
                root.findViewById<LinearLayout>(R.id.dspModuleContent),
                page,
            )
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    manager.stateV2.collect { controls.render(it) }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (mode != SettingsPrefs.getLayoutMode(this)) {
            recreate()
            return
        }
        header?.refresh()
        advancedTabsHost?.onResume()
    }

    override fun onStop() {
        if (page == DspControlPage.BASIC) {
            manager.setAbBypass(false)
        }
        manager.flushPendingSave()
        super.onStop()
    }

    override fun onDestroy() {
        header?.release()
        super.onDestroy()
    }

    private fun isAdvancedTabsPage(target: DspControlPage): Boolean = when (target) {
        DspControlPage.REVERB,
        DspControlPage.SPATIAL,
        DspControlPage.TONE,
        DspControlPage.OUTPUT,
        -> true
        else -> false
    }

    companion object {
        const val EXTRA_PAGE = "dsp_control_page"
        fun start(context: Context, page: DspControlPage) {
            context.startActivity(Intent(context, AudioEffectModuleActivity::class.java).putExtra(EXTRA_PAGE, page.name))
            AppActivityTransitions.applyForward(context)
        }
    }
}
