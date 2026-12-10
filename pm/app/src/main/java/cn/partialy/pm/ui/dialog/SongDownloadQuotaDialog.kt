package cn.partialy.pm.ui.dialog

import android.app.Dialog
import android.content.Context
import android.view.Gravity
import cn.partialy.pm.R
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.activity.RedemptionCodeActivity
import cn.partialy.pm.download.quota.SongDownloadQuotaSnapshot
import cn.partialy.pm.download.quota.DAILY_DOWNLOAD_LIMIT_EXCEEDED

/** 复用 PmMinimalDialog 提示下载配额不足（仅展示有限制的维度）。 */
object SongDownloadQuotaDialog {
    fun formatMessage(quota: SongDownloadQuotaSnapshot): String {
        val isGuest = quota.isGuest || quota.subjectType == "device"
        val hard = listOfNotNull(quota.dailyHardLimit, quota.deviceQuota?.dailyHardLimit).minByOrNull { it.remaining ?: Long.MAX_VALUE }
        if (quota.reason == DAILY_DOWNLOAD_LIMIT_EXCEEDED && hard != null) {
            return "本次下载超过单日上限。\n今日已下载：${hard.used} / ${hard.limit} 首\n今日剩余：${hard.remaining ?: 0} 首（北京时间0点刷新）\n剩余下载次数不受影响。"
        }
        val lines = mutableListOf("下载配额不足，当前剩余：")
        hard?.limit?.let { lines += "单日下载剩余：${hard.remaining ?: 0} / $it 首（北京时间0点刷新）" }
        quota.daily.limit?.let { limit ->
            lines += "${quota.daily.remaining ?: 0} / $limit（次/天，0点刷新）"
        }
        quota.weekly.limit?.let { limit ->
            lines += "${quota.weekly.remaining ?: 0} / $limit（次/周，周一0点刷新）"
        }
        quota.monthly.limit?.let { limit ->
            lines += "${quota.monthly.remaining ?: 0} / $limit（次/月，1号0点刷新）"
        }
        quota.total.limit?.let { limit ->
            lines += "${quota.total.remaining ?: 0} / $limit（总数）"
        }
        quota.deviceQuota?.let { device ->
            listOf("天" to device.daily, "周" to device.weekly, "月" to device.monthly, "总计" to device.total).forEach { (period, dim) ->
                dim.limit?.let { lines += "设备常规剩余：${dim.remaining ?: 0} / $it（$period）" }
            }
        }
        if (quota.extraRemaining > 0L) {
            lines += "额外可用次数：${quota.extraRemaining} 次（常规配额不足时优先自动抵扣）"
        }
        if (isGuest) {
            lines += ""
            lines += "当前为游客模式，登录账号即可获取更高下载配额及注册赠送次数。"
        }
        return lines.joinToString("\n")
    }

    fun show(context: Context, quota: SongDownloadQuotaSnapshot): Dialog {
        val isGuest = quota.isGuest || quota.subjectType == "device"
        if (isGuest) {
            return PmMinimalDialog.show(
                context = context,
                title = "下载配额不足",
                message = formatMessage(quota),
                cancelText = "使用兑换码",
                onCancel = { RedemptionCodeActivity.start(context) },
                confirmText = "去登录",
                messageGravity = Gravity.START,
                singleButton = false,
                onConfirm = { LoginActivity.start(context) },
            )
        }
        return PmMinimalDialog.show(
            context = context,
            title = if (quota.reason == DAILY_DOWNLOAD_LIMIT_EXCEEDED) "单日下载上限" else "下载配额不足",
            message = formatMessage(quota),
            confirmText = context.getString(R.string.dialog_i_know),
            messageGravity = Gravity.START,
            cancelText = "使用兑换码",
            onCancel = { RedemptionCodeActivity.start(context) },
            singleButton = quota.reason == DAILY_DOWNLOAD_LIMIT_EXCEEDED,
        )
    }
}
