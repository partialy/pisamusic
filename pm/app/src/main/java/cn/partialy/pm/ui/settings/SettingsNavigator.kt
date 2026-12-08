package cn.partialy.pm.ui.settings

import android.app.Activity
import android.content.Intent
import android.view.View
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.AudioEffectModuleActivity
import cn.partialy.pm.activity.PlayerSettingsActivity

internal object SettingsNavigator {
    fun open(activity: Activity, entry: SettingsSearchIndex.Entry) {
        if (entry.homeRow != null) {
            activity.findViewById<View>(entry.homeRow)?.performClick()
            return
        }
        val destination = entry.destination ?: return
        val target = Intent(activity, destination).putExtra(SettingsSearchIndex.EXTRA_ITEM, entry.itemId)
        entry.targetView?.let { target.putExtra(SettingsSearchIndex.EXTRA_VIEW, it) }
        entry.dspPage?.let { target.putExtra(AudioEffectModuleActivity.EXTRA_PAGE, it) }
        entry.sheetTarget?.let { target.putExtra(PlayerSettingsActivity.EXTRA_SHEET_TARGET, it) }
        activity.startActivity(target)
        AppActivityTransitions.applyForward(activity)
    }
}
