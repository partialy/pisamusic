package cn.partialy.pm.ui.settings

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import cn.partialy.pm.R
import com.google.android.material.appbar.MaterialToolbar

/** Holds shared root views for the settings home screen. */
internal class SettingsHomeViews(val root: ViewGroup) {
    val toolbar = view<MaterialToolbar>(R.id.toolbar)
    val deviceIdLabelTextView = view<TextView>(R.id.deviceIdLabelTextView)

    private fun <T : View> view(id: Int): T = checkNotNull(root.findViewById<T>(id))
}
