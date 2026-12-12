package cn.partialy.pm.conceptvip.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 每日定时闹钟触发广播接收器：拉起概念会员领取前台服务。 */
class ConceptVipAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == ACTION_FIRE) {
            ConceptVipCheckinService.start(context.applicationContext, trigger = "alarm")
        }
    }

    companion object {
        const val ACTION_FIRE = "cn.partialy.pm.action.CONCEPT_VIP_CHECKIN_ALARM"
    }
}
