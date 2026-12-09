package cn.partialy.pm.ui.credentialcontribution

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.recyclerview.widget.ConcatAdapter
import cn.partialy.pm.R
import cn.partialy.pm.network.api.MusicContributionReward
import cn.partialy.pm.ui.widget.PmCapsuleItem
import cn.partialy.pm.ui.widget.PmCapsuleStripView
import cn.partialy.pm.ui.widget.PmCapsuleStyle

internal class FireflyRewardsPage(
    private val context: Context,
    private val login: () -> Unit,
    private val retry: () -> Unit,
    private val loadMore: () -> Unit,
    private val selectSource: (String) -> Unit,
) {
    private val ui = FireflyUi(context)
    private val header = FireflyRowsAdapter()
    private val adapter = FireflyRowsAdapter()
    val view = ui.recycler(ConcatAdapter(header, adapter))

    fun render(s: FireflyCenterState) {
        if (s.user == null) {
            header.submit(emptyList())
            adapter.submit(listOf(FireflyRow("guest", Unit) { ui.state("登录后查看奖励流水", actionText = "去登录", action = login) }))
            return
        }
        header.submit(listOf(
            FireflyRow("title", Unit) { ui.section("额外下载次数发放流水", barColor = 0xFF10B981.toInt()) },
            FireflyRow("filter", s.rewardFilter) {
                PmCapsuleStripView(context).apply {
                    setStyle(PmCapsuleStyle.DEFAULT.copy(
                        activeBackgroundRes = R.drawable.bg_firefly_self_pill,
                        activeTextColorRes = R.color.firefly_accent,
                    ))
                    submitItems(listOf(PmCapsuleItem("", "全部音源"), PmCapsuleItem("kg", "酷狗音乐"),
                        PmCapsuleItem("wy", "网易云"), PmCapsuleItem("qq", "QQ 音乐")), s.rewardFilter)
                    onItemClick = { selectSource(it.id) }
                }
            }
        ))
        val filtered = s.rewards.filter { s.rewardFilter.isBlank() || it.source == s.rewardFilter }
        adapter.submit(buildList {
            filtered.forEach { item -> add(FireflyRow("reward:" + item.credentialId + ":" + item.dayKey, item) { reward(item) }) }
            when {
                s.rewardsLoading -> add(FireflyRow("loading", Unit) { ui.loading() })
                s.rewardsError -> add(FireflyRow("error", Unit) { ui.state("奖励明细加载失败", true, "重试", retry) })
                s.rewardsHasMore -> add(FireflyRow("more", filtered.isEmpty()) {
                    ui.column().apply {
                        if (filtered.isEmpty()) addView(ui.hint("当前已加载记录中没有该音源奖励"))
                        addView(ui.action("加载更多", click = loadMore))
                    }
                })
                filtered.isEmpty() -> add(FireflyRow("empty", Unit) { ui.state("暂无该音源已发放奖励") })
            }
            add(FireflyRow("hint", Unit) { ui.hint("每日结算前一自然日奖励 · 发放至永久额外下载余额") })
        })
    }

    private fun reward(item: MusicContributionReward): View = with(ui) {
        row().apply {
            minimumHeight = dp(72); setPadding(dp(2), dp(9), dp(2), dp(9))
            addView(sourceTag(item.source))
            addView(column().apply {
                addView(text(sourceName(item.source) + " · " + item.dayKey, 14f, true))
                addView(text("有效请求 ${number(item.eligibleCount)} 次", 12f, color = secondary))
                date(item.updatedAt.takeIf { it > 0 } ?: item.createdAt).takeIf { it.isNotBlank() }?.let {
                    addView(text("发放于 $it", 11f, color = secondary))
                }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            addView(column().apply {
                gravity = Gravity.END
                addView(text((if (item.amount > 0) "+" else "") + number(item.amount) + " 次", 17f, true,
                    if (item.amount > 0) accent else secondary))
                addView(text(decision(item.status), 11f, color = secondary))
            })
        }
    }
}
