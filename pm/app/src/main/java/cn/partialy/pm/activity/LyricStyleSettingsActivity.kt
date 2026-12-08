package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.view.doOnLayout
import androidx.lifecycle.Lifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.BottomSheetLyricSettingsBinding
import cn.partialy.pm.ui.player.LyricSettingsContent
import cn.partialy.pm.ui.player.LyricSettingsContentBinder
import cn.partialy.pm.ui.settings.SettingsHeaderController
import cn.partialy.pm.ui.settings.SettingsSearchIndex
import cn.partialy.pm.ui.settings.SettingsTargetPulse
import cn.partialy.pm.utils.SettingsPrefs
import com.google.android.material.appbar.MaterialToolbar
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class LyricStyleSettingsActivity : BaseActivity() {
    private lateinit var content: LyricSettingsContent
    private lateinit var mode: SettingsPrefs.LayoutMode
    private var header: SettingsHeaderController? = null
    private val pulse = SettingsTargetPulse()

    override fun onCreate(savedInstanceState: Bundle?) {
        mode = SettingsPrefs.getLayoutMode(this)
        val root = layoutInflater.inflate(if (mode == SettingsPrefs.LayoutMode.Refreshed)
            R.layout.activity_lyric_style_settings_refreshed else R.layout.activity_lyric_style_settings, null) as ViewGroup
        val host = root.findViewById<FrameLayout>(R.id.lyricStyleContent)
        val binding = BottomSheetLyricSettingsBinding.inflate(layoutInflater, host, false)
        binding.lyricSettingsHeader.visibility = View.GONE
        binding.root.background = null
        binding.lyricSettingsScroll.layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        host.addView(binding.root, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        super.onCreate(savedInstanceState)
        root.findViewById<MaterialToolbar>(R.id.toolbar).apply {
            setTitle(R.string.lyric_settings_title)
            setNavigationOnClickListener { finish() }
        }
        if (mode == SettingsPrefs.LayoutMode.Refreshed) {
            header = SettingsHeaderController(this, root, binding.lyricSettingsScroll, protectIme = true,
                applyContentInsets = { top, bottom -> binding.root.setPadding(0, top, 0, bottom) })
        }
        content = LyricSettingsContentBinder.bind(this, binding,
            { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }) {}
        val targetId = intent.getIntExtra(SettingsSearchIndex.EXTRA_VIEW, 0)
        intent.removeExtra(SettingsSearchIndex.EXTRA_VIEW)
        if (targetId != 0) binding.lyricSettingsScroll.doOnLayout {
            binding.lyricSettingsScroll.post {
                val target = binding.root.findViewById<View>(targetId) ?: return@post
                if (target.visibility != View.VISIBLE) return@post
                val rect = android.graphics.Rect()
                target.getDrawingRect(rect)
                binding.lyricSettingsScroll.offsetDescendantRectToMyCoords(target, rect)
                binding.lyricSettingsScroll.smoothScrollTo(0, rect.top)
                pulse.show(target)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (mode != SettingsPrefs.getLayoutMode(this)) { recreate(); return }
        header?.refresh()
        content.resume()
    }
    override fun onStop() {
        content.stop()
        super.onStop()
    }
    override fun onDestroy() {
        pulse.cancel()
        header?.release()
        content.release()
        super.onDestroy()
    }

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, LyricStyleSettingsActivity::class.java))
            AppActivityTransitions.applyForward(context)
        }
    }
}
