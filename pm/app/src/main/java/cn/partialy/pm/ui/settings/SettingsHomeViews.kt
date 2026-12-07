package cn.partialy.pm.ui.settings

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemSettingsRowBinding
import com.google.android.material.appbar.MaterialToolbar

/** Both classic and refreshed home layouts share the original entry handlers. */
internal class SettingsHomeViews(val root: ViewGroup) {
    val toolbar = view<MaterialToolbar>(R.id.toolbar)
    val playbackSettings = row(R.id.playbackSettings)
    val lyricSettings = row(R.id.lyricSettings)
    val downloadSettings = row(R.id.downloadSettings)
    val themeMode = row(R.id.themeMode)
    val appearanceSettings = row(R.id.appearanceSettings)
    val dataManagement = row(R.id.dataManagement)
    val moreSettings = row(R.id.moreSettings)
    val devDebugEntry = row(R.id.devDebugEntry)
    val devDebugDivider = view<View>(R.id.devDebugDivider)
    val feedbackEntry = row(R.id.feedbackEntry)
    val announcementEntry = row(R.id.announcementEntry)
    val checkUpdateEntry = row(R.id.checkUpdateEntry)
    val aboutEntry = row(R.id.aboutEntry)
    val appShareEntry = row(R.id.appShareEntry)
    val deviceIdLabelTextView = view<TextView>(R.id.deviceIdLabelTextView)

    private fun row(id: Int) = ItemSettingsRowBinding.bind(view<View>(id))
    private fun <T : View> view(id: Int): T = checkNotNull(root.findViewById<T>(id))
}
