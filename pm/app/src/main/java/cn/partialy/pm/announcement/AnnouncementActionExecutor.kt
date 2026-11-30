package cn.partialy.pm.announcement

import android.app.Activity
import cn.partialy.pm.R
import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.action.PmActionDispatcher
import cn.partialy.pm.ui.message.PmMessage

object AnnouncementActionExecutor {
    fun execute(context: Activity, action: PmActionBinding?): Boolean {
        val uri = action?.select("android") ?: return false
        val result = PmActionDispatcher.execute(uri, PmActionDispatcher.Context(context))
        if (!result.success) PmMessage.error(context, R.string.common_operation_failed)
        return result.success
    }
}
