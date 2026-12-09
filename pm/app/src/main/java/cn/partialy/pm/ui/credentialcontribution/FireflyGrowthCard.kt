package cn.partialy.pm.ui.credentialcontribution

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.model.AccountUser
import cn.partialy.pm.network.api.MusicContributionSummary

/** Account badges reuse their original shape; absence of growth preserves the old server presentation. */
internal fun bindContributorBadge(view: TextView, user: AccountUser, loggedIn: Boolean, onPhoto: Boolean = false) {
    view.isVisible = loggedIn && user.isContributor
    val g = user.contributorGrowth
    view.text = if (g == null) "投稿人" else "投稿人 · ${g.levelName.ifBlank { "萤火" }} Lv.${g.level}"
    view.contentDescription = view.text
    if (onPhoto) view.setTextColor(if (g == null) 0xFF8AE3FF.toInt() else 0xFFFFE6A0.toInt())
    else {
        view.setBackgroundResource(R.drawable.bg_firefly_self_pill)
        view.setTextColor(androidx.core.content.ContextCompat.getColor(view.context, R.color.firefly_accent))
    }
}

/** Shared by the Firefly center and both account-detail variants. */
internal fun buildFireflyGrowthCard(context: Context, user: AccountUser, summary: MusicContributionSummary? = null): View = with(FireflyUi(context)) {
    val g = summary?.contributorGrowth ?: user.contributorGrowth
    val activeContributor = summary?.isContributor ?: user.isContributor
    column().apply {
        setBackgroundResource(R.drawable.bg_firefly_growth_card)
        setPadding(dp(14), dp(14), dp(14), dp(14))
        addView(row().apply {
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_firefly_star)
                setBackgroundResource(R.drawable.bg_mine_icon_amber)
                setPadding(dp(7), dp(7), dp(7), dp(7))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(10) })
            addWeighted(column().apply {
                addView(text(if (g == null) "让每一份热爱发光" else "我的萤火进度", 16f, true))
                if (activeContributor && g != null) addView(pill("${g.levelName.ifBlank { "萤火" }} Lv.${g.level}").apply {
                    maxLines = 1
                }, LinearLayout.LayoutParams(-2,-2).apply { topMargin = dp(2) })
                addView(text(when {
                    g == null && activeContributor -> "已参与萤火计划，成长值功能暂未开放"
                    g == null -> "授权音乐会员账号，每日获得额外下载次数与成长值"
                    !activeContributor -> "投稿暂未生效 · 成长值已保留"
                    else -> "贡献音乐账号，让每一份热爱发光"
                }, 12f, color = secondary))
            })
            val hour = summary?.recheckHour ?: g?.recheckHour
            if (hour != null && hour in 0..23) addView(pill(String.format(java.util.Locale.ROOT, "%02d:00 结算", hour)),
                LinearLayout.LayoutParams(-2,-2).apply { marginStart = dp(6) })
        })
        if (g != null) {
            val fraction = if (g.isMaxLevel) 1f else (g.progress.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0).toFloat()
            addView(row().apply {
                background = round(color(R.color.firefly_stroke), 8)
                if (fraction > 0f) addView(View(context).apply {
                    background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(0xFFFBBF24.toInt(), 0xFFD97706.toInt())).apply { cornerRadius = dp(8).toFloat() }
                }, LinearLayout.LayoutParams(0, -1, fraction))
                if (fraction < 1f) addView(View(context), LinearLayout.LayoutParams(0, -1, 1f - fraction))
                contentDescription = "成长进度 ${(fraction * 100).toInt()}%"
            }, LinearLayout.LayoutParams(-1, dp(9)).apply { topMargin = dp(14) })
            addView(row().apply {
                addWeighted(text(if (g.isMaxLevel) "成长值 ${number(g.growthValue)} · 已达满级 Lv.${g.maxLevel}"
                    else "成长值 ${number(g.growthValue)}" + (g.nextLevelGrowth?.let { " / " + number(it) } ?: ""), 11f, true, accent))
                addView(text(if (g.isMaxLevel) "继续累计" else "距 Lv.${g.nextLevel ?: g.level + 1} 还差 ${number(g.remainingGrowth)}", 11f, color = accent))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        }
        addView(row().apply {
            val active = summary?.activeAccountCount
            if (active != null) addWeighted(text("有效账号 ${number(active)}", 11f, color = secondary))
            if (g != null) addWeighted(text("有效请求 ${number(g.totalRequestCount)}", 11f, color = secondary))
            val total = summary?.totalDownloadsEarned ?: g?.totalDownloadsEarned
            if (total != null) addView(text("累计奖励 ${number(total)} 次", 11f, true, accent))
            else if (g == null) addView(text("首次审核通过即获萤火 Lv.1 · 随时可撤回", 11f, color = accent))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
    }
}
