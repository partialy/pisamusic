package cn.partialy.pm.activity

import cn.partialy.pm.ui.settings.SettingsPageFragment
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
import cn.partialy.pm.audioeffect.AudioEffectsManager
import cn.partialy.pm.databinding.ActivityAudioEffectAdvancedTabsRefreshedBinding
import cn.partialy.pm.ui.audioeffect.DspAdvancedTabsHost
import cn.partialy.pm.ui.audioeffect.DspBasicTuningBinder
import cn.partialy.pm.ui.audioeffect.DspPeqTuningBinder
import cn.partialy.pm.ui.settings.SettingsHeaderController
import com.google.android.material.appbar.MaterialToolbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class AudioEffectModuleFragment : SettingsPageFragment() {
    @Inject lateinit var manager: AudioEffectsManager

    private lateinit var page: DspControlPage
    private var header: SettingsHeaderController? = null
    private var advancedTabsHost: DspAdvancedTabsHost? = null

    override fun createPage(savedInstanceState: Bundle?) {
        page = DspControlPage.entries.firstOrNull {
            it.name == pageArguments.getString(EXTRA_PAGE) && it != DspControlPage.HOME
        } ?: DspControlPage.BASIC

        if (isAdvancedTabsPage(page)) {
            val advBinding = ActivityAudioEffectAdvancedTabsRefreshedBinding.inflate(layoutInflater)
            setPageContentView(advBinding.root)
            super.createPage(savedInstanceState)
            val host = DspAdvancedTabsHost(settingsHost, manager, advBinding, page, ::closePage)
                .also { advancedTabsHost = it }
            viewLifecycleOwner.lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    manager.stateV2.collect { host.render(it) }
                }
            }
            return
        }

        val root = layoutInflater.inflate(R.layout.activity_audio_effect_module_refreshed, null) as ViewGroup
        setPageContentView(root)
        super.createPage(savedInstanceState)

        root.findViewById<MaterialToolbar>(R.id.toolbar).apply {
            title = page.label
            setNavigationOnClickListener { closePage() }
        }

        val scroll = root.findViewById<NestedScrollView>(R.id.dspModuleScroll)
        val content = root.findViewById<LinearLayout>(R.id.dspModuleContent)
        header = SettingsHeaderController(settingsHost, root, scroll)
        when (page) {
            DspControlPage.BASIC -> {
                val binder = DspBasicTuningBinder(
                    activity = settingsHost,
                    manager = manager,
                    parent = content,
                    abButton = root.findViewById<cn.partialy.pm.ui.widget.PmSegmentedControl>(R.id.moduleAbButton),
                )
                viewLifecycleOwner.lifecycleScope.launch {
                    repeatOnLifecycle(Lifecycle.State.STARTED) {
                        manager.stateV2.collect { binder.render(it) }
                    }
                }
            }
            DspControlPage.PEQ -> {
                val binder = DspPeqTuningBinder(
                    activity = settingsHost,
                    manager = manager,
                    parent = content,
                    resetActionText = root.findViewById<TextView>(R.id.moduleActionText),
                )
                viewLifecycleOwner.lifecycleScope.launch {
                    repeatOnLifecycle(Lifecycle.State.STARTED) {
                        manager.stateV2.collect { binder.render(it) }
                    }
                }
            }
            else -> {
                val controls = DspAdvancedControls(settingsHost, manager, content, page)
                viewLifecycleOwner.lifecycleScope.launch {
                    repeatOnLifecycle(Lifecycle.State.STARTED) {
                        manager.stateV2.collect { controls.render(it) }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        header?.refresh()
        advancedTabsHost?.onResume()
    }

    override fun onPause() {
        if (page == DspControlPage.BASIC) {
            manager.setAbBypass(false)
        }
        manager.flushPendingSave()
        super.onPause()
    }

    override fun onDestroyView() {
        header?.release()
        super.onDestroyView()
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
            AppActivityTransitions.startDrawerPage(
                context,
                SettingsActivity.pageIntent(context, AudioEffectModuleFragment::class.java).putExtra(EXTRA_PAGE, page.name),
            )
        }
    }
}
