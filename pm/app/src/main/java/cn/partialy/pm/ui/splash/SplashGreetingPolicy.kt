package cn.partialy.pm.ui.splash

import android.content.Context
import cn.partialy.pm.R
import cn.partialy.pm.model.AccountUser
import java.util.Calendar

/**
 * 焕新启动页 5 档时段问候与用户展示昵称解析策略。
 */
object SplashGreetingPolicy {
    enum class TimeSlot {
        Morning,
        Noon,
        Afternoon,
        Evening,
        LateNight,
    }

    fun slotForHour(hourOfDay: Int): TimeSlot {
        val normalized = ((hourOfDay % 24) + 24) % 24
        return when (normalized) {
            in 5..10 -> TimeSlot.Morning
            in 11..13 -> TimeSlot.Noon
            in 14..17 -> TimeSlot.Afternoon
            in 18..22 -> TimeSlot.Evening
            else -> TimeSlot.LateNight
        }
    }

    fun resolveGreetingText(
        context: Context,
        hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
    ): String {
        val resId = when (slotForHour(hourOfDay)) {
            TimeSlot.Morning -> R.string.splash_refreshed_greeting_morning
            TimeSlot.Noon -> R.string.splash_refreshed_greeting_noon
            TimeSlot.Afternoon -> R.string.splash_refreshed_greeting_afternoon
            TimeSlot.Evening -> R.string.splash_refreshed_greeting_evening
            TimeSlot.LateNight -> R.string.splash_refreshed_greeting_late_night
        }
        return context.getString(resId)
    }

    fun resolveDisplayNickname(context: Context, user: AccountUser): String {
        val displayName = user.displayName
        if (displayName.isNotEmpty()) return displayName
        val emailPrefix = user.email.substringBefore('@').trim()
        if (emailPrefix.isNotEmpty()) return emailPrefix
        return context.getString(R.string.splash_refreshed_default_nickname)
    }
}
