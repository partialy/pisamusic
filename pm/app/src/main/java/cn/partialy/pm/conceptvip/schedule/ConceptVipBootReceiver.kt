package cn.partialy.pm.conceptvip.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 开机恢复接收器：重建已开启的每日定时闹钟（仅重排闹钟，不直接启动 dataSync 前台服务以兼容 Android 15+）。
 */
class ConceptVipBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                runCatching { ConceptVipAlarmScheduler.ensureArmed(app, allowToday = true) }
            } finally {
                pendingResult?.finish()
            }
        }
    }
}
