package cn.partialy.pm.network.auth

import android.content.Context
import android.text.format.DateFormat
import cn.partialy.pm.R
import java.util.Date

fun formatAccountBanMessage(context: Context, banExpiresAt: Long?): String {
    if (banExpiresAt == null) return context.getString(R.string.account_banned_permanent)
    val date = Date(banExpiresAt)
    val day = DateFormat.getDateFormat(context).format(date)
    val time = DateFormat.getTimeFormat(context).format(date)
    return context.getString(R.string.account_banned_until, "$day $time")
}
