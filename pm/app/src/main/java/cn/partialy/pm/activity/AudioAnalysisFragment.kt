package cn.partialy.pm.activity

import cn.partialy.pm.ui.settings.SettingsPageFragment
import android.os.Bundle
import android.os.PowerManager
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.audioanalysis.model.AudioAnalysisCapability
import cn.partialy.pm.ui.audioanalysis.AudioAnalysisContentBinder
import cn.partialy.pm.ui.settings.SettingsHeaderController
import com.google.android.material.appbar.MaterialToolbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Experimental real PCM diagnostics. Uses the same page shell as DSP settings. */
@AndroidEntryPoint
class AudioAnalysisFragment : SettingsPageFragment() {
    private lateinit var controls: AudioAnalysisContentBinder
    private var header: SettingsHeaderController? = null
    private var subscription: AutoCloseable? = null

    override fun createPage(savedInstanceState: Bundle?) {
        val root = layoutInflater.inflate(R.layout.activity_audio_effect_module_refreshed, null) as ViewGroup
        setPageContentView(root)
        super.createPage(savedInstanceState)
        root.findViewById<MaterialToolbar>(R.id.toolbar).apply {
            setTitle(R.string.audio_analysis_title)
            setNavigationOnClickListener { closePage() }
        }
        header = SettingsHeaderController(settingsHost, root,
            root.findViewById<NestedScrollView>(R.id.dspModuleScroll))
        val manager = settingsHost.musicController.audioAnalysisManager
        controls = AudioAnalysisContentBinder(settingsHost, viewLifecycleOwner.lifecycleScope, root.findViewById<LinearLayout>(R.id.dspModuleContent),
            manager, settingsHost.musicController, savedInstanceState?.getString("spectrum_mode"))
        val power = settingsHost.getSystemService(PowerManager::class.java)
        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    launch { settingsHost.musicController.currentSong.collect { controls.bindSong(it) } }
                    launch { settingsHost.musicController.isPlaying.collect { controls.bindPlaying(it) } }
                    while (isActive) {
                        if (power?.isInteractive != false) {
                            if (subscription == null) subscription = manager.subscribe(AudioAnalysisCapability.entries.toSet())
                            controls.render(manager.currentFrame(), manager.status.value)
                        } else {
                            stopAnalysis()
                            controls.clearPlots()
                        }
                        delay(if (power?.isInteractive != false && settingsHost.musicController.isPlaying.value) 16L else 200L)
                    }
                } finally {
                    stopAnalysis()
                    controls.clearPlots()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        header?.refresh()
    }

    override fun onPause() {
        if (::controls.isInitialized) controls.commitOffset()
        stopAnalysis()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::controls.isInitialized) outState.putString("spectrum_mode", controls.spectrumModeName)
        super.onSaveInstanceState(outState)
    }

    private fun stopAnalysis() {
        subscription?.close()
        subscription = null
    }

    override fun onDestroyView() {
        stopAnalysis()
        if (::controls.isInitialized) controls.release()
        header?.release()
        super.onDestroyView()
    }

    companion object {
        fun start(context: android.content.Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                SettingsActivity.pageIntent(context, AudioAnalysisFragment::class.java),
            )
        }
    }
}
