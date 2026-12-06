package cn.partialy.pm.ui.discover.nativeui.holders

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemDiscoverCheckinBinding
import cn.partialy.pm.ui.discover.nativeui.DiscoverBlockItem
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette

internal class CheckinQuotaHolder(
    private val binding: ItemDiscoverCheckinBinding,
    private val onLoginClick: () -> Unit,
    private val onCheckinClick: () -> Unit,
    private val onHistoryClick: () -> Unit,
) : RecyclerView.ViewHolder(binding.root) {

    fun bind(item: DiscoverBlockItem.CheckinQuota) {
        val ctx = binding.root.context
        val emerald = DiscoverSemanticPalette.tone(ctx, "emerald")
        val density = ctx.resources.displayMetrics.density

        val checkedIn = item.loggedIn && item.status?.checkedInToday == true
        if (checkedIn) {
            binding.checkinExpandedCard.isVisible = false
            binding.checkinCompactBar.isVisible = true
            binding.checkinCompactBar.background = DiscoverSemanticPalette.cardBackground(ctx, "emerald", 12f)
            binding.checkinCompactDot.background = DiscoverSemanticPalette.pillBackground(emerald.accent)
            val streak = (item.status?.currentStreak ?: 1).coerceAtLeast(1)
            binding.checkinCompactText.text = "已签到 $streak 天"
            binding.checkinCompactBar.setOnClickListener { onHistoryClick() }
            return
        }

        binding.checkinExpandedCard.isVisible = true
        binding.checkinCompactBar.isVisible = false
        binding.checkinExpandedCard.background = DiscoverSemanticPalette.cardBackground(ctx, "emerald", 16f)
        binding.checkinIcon.background = DiscoverSemanticPalette.iconBackground(ctx, "emerald", 10f)
        binding.checkinActionButton.background = DiscoverSemanticPalette.pillBackground(emerald.accent)

        if (!item.loggedIn) {
            binding.checkinTitle.text = "每日签到领配额"
            binding.checkinStreakBadge.isVisible = false
            binding.checkinSub.text = "登录账号后即可签到领取每日下载配额加成"
            binding.checkinQuotaProgress.isVisible = false
            binding.checkinActionButton.text = "去登录"
            binding.checkinActionButton.isEnabled = true
            binding.checkinActionButton.setOnClickListener { onLoginClick() }
            binding.checkinExpandedCard.setOnClickListener { onLoginClick() }
            return
        }

        val status = item.status
        val streakDays = status?.currentStreak ?: 0
        binding.checkinTitle.text = "每日签到领配额"
        if (streakDays > 0) {
            binding.checkinStreakBadge.isVisible = true
            binding.checkinStreakBadge.text = "已连签 $streakDays 天"
            binding.checkinStreakBadge.background = DiscoverSemanticPalette.pillBackground(
                Color.argb(36, Color.red(emerald.accent), Color.green(emerald.accent), Color.blue(emerald.accent)),
                emerald.stroke,
                (1f * density).toInt().coerceAtLeast(1),
            )
        } else {
            binding.checkinStreakBadge.isVisible = false
        }

        val quota = item.quota
        if (quota != null) {
            val dailyLimit = quota.daily.limit
            val extra = quota.extraRemaining.coerceAtLeast(0L)
            if (quota.overrideEnabled || dailyLimit == null) {
                binding.checkinSub.text = if (extra > 0L) {
                    "当前账号无每日下载上限 · 额外配额 $extra 首"
                } else {
                    "当前账号无每日下载上限 · 签到可领加成"
                }
                binding.checkinQuotaProgress.isVisible = true
                binding.checkinQuotaProgress.max = 100
                binding.checkinQuotaProgress.progress = 100
            } else {
                val limit = dailyLimit.coerceAtLeast(1L)
                val remaining = (quota.daily.remaining ?: (limit - quota.daily.used)).coerceAtLeast(0L)
                binding.checkinSub.text = if (extra > 0L) {
                    "今日剩余 $remaining/$limit 首 · 额外 +$extra"
                } else {
                    "今日剩余 $remaining/$limit 首下载配额 · 签到可领加成"
                }
                binding.checkinQuotaProgress.isVisible = true
                binding.checkinQuotaProgress.max = limit.toInt().coerceAtLeast(1)
                binding.checkinQuotaProgress.progress = remaining.toInt().coerceIn(0, limit.toInt().coerceAtLeast(1))
            }
            binding.checkinQuotaProgress.progressTintList = ColorStateList.valueOf(emerald.accent)
            binding.checkinQuotaProgress.progressBackgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary) and 0x33FFFFFF,
            )
        } else {
            binding.checkinSub.text = "完成今日签到即可领取下载配额加成"
            binding.checkinQuotaProgress.isVisible = false
        }

        binding.checkinActionButton.text = if (item.submitting) "签到中…" else "立即签到"
        binding.checkinActionButton.isEnabled = !item.submitting
        binding.checkinActionButton.setOnClickListener {
            if (!item.submitting) onCheckinClick()
        }
        binding.checkinExpandedCard.setOnClickListener { onHistoryClick() }
    }
}
