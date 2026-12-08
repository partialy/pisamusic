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
    val deviceIdLabelTextView = view<TextView>(R.id.deviceIdLabelTextView)

    private fun row(id: Int) = ItemSettingsRowBinding.bind(view<View>(id))
    private fun <T : View> view(id: Int): T = checkNotNull(root.findViewById<T>(id))
}
