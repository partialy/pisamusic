package cn.partialy.pm.ui.player

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import cn.partialy.pm.R
import cn.partialy.pm.activity.LyricColorPresetsActivity
import cn.partialy.pm.activity.StatusBarLyricSettingsActivity
import cn.partialy.pm.databinding.BottomSheetLyricSettingsBinding
import cn.partialy.pm.lyric.SecondaryLyricMode
import cn.partialy.pm.statusbarlyric.StatusBarLyricPrefs
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.player.lyricstyle.LyricColorPresetRegistry
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectConfigRepository
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectStyleId
import cn.partialy.pm.ui.player.lyricstyle.LyricRenderFps
import cn.partialy.pm.ui.player.lyricstyle.LyricStyleParamsBottomSheet
import cn.partialy.pm.ui.player.lyricstyle.LyricStyleParamsMeta
import cn.partialy.pm.utils.LyricDisplayPrefs
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal fun Dialog.installLyricComposeOwners() {
    // Sheet 有独立窗口，Compose 的窗口重组器从窗口内容根查找宿主。
    val owner = this as? androidx.lifecycle.LifecycleOwner ?: return
    val registryOwner = this as? androidx.savedstate.SavedStateRegistryOwner ?: return
    window?.decorView?.apply {
        setViewTreeLifecycleOwner(owner)
        setViewTreeSavedStateRegistryOwner(registryOwner)
    }
}

object LyricSettingsSheet {

    fun show(
        activity: ComponentActivity,
        scope: LyricSettingsScope = LyricSettingsScope.CLASSIC,
        onChanged: () -> Unit,
    ) = show(activity, null, scope, onChanged)

    fun show(
        activity: ComponentActivity,
        onDismiss: (() -> Unit)? = null,
        scope: LyricSettingsScope = LyricSettingsScope.CLASSIC,
        onChanged: () -> Unit,
    ) {
        val binding = BottomSheetLyricSettingsBinding.inflate(activity.layoutInflater)
        val dialog = cn.partialy.pm.ui.dialog.PmBottomSheet.createAdaptiveDialog(activity)
        dialog.setContentView(binding.root)
        dialog.installLyricComposeOwners()

        val content = LyricSettingsContentBinder.bind(activity, binding, { dialog.isShowing }, onChanged, scope)
        LyricSettingsSheetWindow(activity, dialog, binding, content.preview, content.steppers, content.reload, onDismiss, scope).show()
    }
}
