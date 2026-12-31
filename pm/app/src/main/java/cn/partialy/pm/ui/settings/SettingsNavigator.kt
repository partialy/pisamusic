package cn.partialy.pm.ui.settings

import cn.partialy.pm.activity.SettingsActivity
import android.app.Activity
import android.view.View
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.AudioEffectModuleFragment
import cn.partialy.pm.activity.PlayerSettingsFragment

internal object SettingsNavigator {
    fun open(activity: Activity, entry: SettingsSearchIndex.Entry, home: View? = null) {
        if (entry.homeRow != null) {
            home?.findViewById<View>(entry.homeRow)?.performClick()
            return
        }
        val destination = entry.destination ?: return
        val target = SettingsActivity.pageIntent(activity, destination).putExtra(SettingsSearchIndex.EXTRA_ITEM, entry.itemId)
        entry.targetView?.let { target.putExtra(SettingsSearchIndex.EXTRA_VIEW, it) }
        entry.dspPage?.let { target.putExtra(AudioEffectModuleFragment.EXTRA_PAGE, it) }
        entry.sheetTarget?.let { target.putExtra(PlayerSettingsFragment.EXTRA_SHEET_TARGET, it) }
        AppActivityTransitions.startConfiguredPage(activity, target)
    }
}
