package cn.partialy.pm.ui.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import cn.partialy.pm.activity.SettingsActivity
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment

/** 设置内容和参数归属当前页面，系统窗口由设置宿主管理。 */
abstract class SettingsPageFragment : Fragment(), PmSecondaryPageFragment {
    protected val settingsHost: SettingsActivity get() = requireActivity() as SettingsActivity
    protected val pageArguments: Bundle get() = requireArguments()
    private var contentView: View? = null
    private var inForeground = false

    final override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        createPage(savedInstanceState)
        return checkNotNull(contentView)
    }

    protected open fun createPage(savedInstanceState: Bundle?) = Unit

    protected fun setPageContentView(view: View) {
        contentView = view
    }

    protected fun <T : View> findViewById(id: Int): T =
        checkNotNull(contentView?.findViewById(id)) { "Missing settings page view $id" }

    protected fun getColor(@ColorRes id: Int): Int = ContextCompat.getColor(requireContext(), id)

    protected fun getDrawable(@DrawableRes id: Int) = ContextCompat.getDrawable(requireContext(), id)

    protected fun closePage() = settingsHost.closePage(this)

    protected open fun onSettingsPageBecameActive() = Unit

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        inForeground = isForeground
        if (isForeground && isResumed) onSettingsPageBecameActive()
    }

    override fun onResume() {
        super.onResume()
        if (inForeground) onSettingsPageBecameActive()
    }

    override fun onDestroyView() {
        contentView = null
        super.onDestroyView()
    }
}
