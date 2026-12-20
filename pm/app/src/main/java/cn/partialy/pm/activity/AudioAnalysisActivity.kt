package cn.partialy.pm.activity

import android.os.Bundle
import android.os.PowerManager
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.audioanalysis.model.AudioAnalysisCapability
import cn.partialy.pm.ui.audioanalysis.AudioAnalysisContentBinder
import cn.partialy.pm.ui.settings.SettingsHeaderController
import cn.partialy.pm.utils.SettingsPrefs
import com.google.android.material.appbar.MaterialToolbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Experimental real PCM diagnostics. Uses the same page shell as DSP settings. */
@AndroidEntryPoint
class AudioAnalysisActivity : BaseActivity() {
    private lateinit var mode: SettingsPrefs.LayoutMode
    private lateinit var controls: AudioAnalysisContentBinder
    private var header: SettingsHeaderController? = null
    private var subscription: AutoCloseable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        mode = SettingsPrefs.getLayoutMode(this)
        val refreshed = mode == SettingsPrefs.LayoutMode.Refreshed
        val root = layoutInflater.inflate(if (refreshed) R.layout.activity_audio_effect_module_refreshed
            else R.layout.activity_audio_effect_module, null) as ViewGroup
        setDrawerContentView(root, savedInstanceState)
        super.onCreate(savedInstanceState)
        root.findViewById<MaterialToolbar>(R.id.toolbar).apply {
            setTitle(R.string.audio_analysis_title)
            setNavigationOnClickListener { finish() }
        }
        if (refreshed) header = SettingsHeaderController(this, root,
            root.findViewById<NestedScrollView>(R.id.dspModuleScroll))
        val manager = musicController.audioAnalysisManager
        controls = AudioAnalysisContentBinder(this, root.findViewById<LinearLayout>(R.id.dspModuleContent),
            mode, manager, musicController, savedInstanceState?.getString("spectrum_mode"))
        val power = getSystemService(PowerManager::class.java)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    launch { musicController.currentSong.collect { controls.bindSong(it) } }
                    launch { musicController.isPlaying.collect { controls.bindPlaying(it) } }
                    while (isActive) {
                        if (power?.isInteractive != false) {
                            if (subscription == null) subscription = manager.subscribe(AudioAnalysisCapability.entries.toSet())
                            controls.render(manager.currentFrame(), manager.status.value)
                        } else {
                            stopAnalysis()
                            controls.clearPlots()
                        }
                        delay(if (power?.isInteractive != false && musicController.isPlaying.value) 16L else 200L)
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
        if (mode != SettingsPrefs.getLayoutMode(this)) recreate() else header?.refresh()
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

    override fun onDestroy() {
        stopAnalysis()
        if (::controls.isInitialized) controls.release()
        header?.release()
        super.onDestroy()
    }

    companion object {
        fun start(context: android.content.Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                android.content.Intent(context, AudioAnalysisActivity::class.java),
            )
        }
    }
}
