package cn.partialy.pm.ui.credentialcontribution

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import cn.partialy.pm.R
import cn.partialy.pm.network.api.MusicContributionAccount
import cn.partialy.pm.network.api.MusicContributionSubmission

internal class FireflyMyContributionsPage(
    private val context: Context,
    private val login: () -> Unit,
    private val retry: () -> Unit,
    private val loadMore: () -> Unit,
    private val withdraw: (String) -> Unit,
    private val update: (String, String) -> Unit,
) {
    private val ui = FireflyUi(context)
    private val adapter = FireflyRowsAdapter()
    val view = ui.recycler(adapter)

    fun render(s: FireflyCenterState) {
        adapter.submit(buildList {
            if (s.user == null) {
                add(FireflyRow("guest", Unit) { ui.state("登录后管理已投稿音乐账号", actionText = "去登录", action = login) })
                return@buildList
            }
            add(FireflyRow("stats", Triple(s.summary, s.accounts, s.mineHasMore)) { stats(s) })
            add(FireflyRow("accounts", Unit) { ui.section("已投稿账号", "凭据加密存储 · 随时可撤回") })
            s.accounts.forEach { a -> add(FireflyRow("account:" + a.id, a) { account(a) }) }
            if (s.accounts.isEmpty() && !s.mineLoading) add(FireflyRow("accountsEmpty", Unit) { ui.hint("暂无已授权的音乐账号，点击底部参与萤火贡献") })
            add(FireflyRow("submissions", Unit) { ui.section("审核与提交记录", barColor = 0xFF38BDF8.toInt()) })
            s.submissions.forEach { sub -> add(FireflyRow("submission:" + sub.submissionId, sub) { submission(sub) }) }
            if (s.submissions.isEmpty() && !s.mineLoading) add(FireflyRow("submissionEmpty", Unit) { ui.hint("暂无提交记录") })
            when {
                s.mineLoading -> add(FireflyRow("loading", Unit) { ui.loading() })
                s.mineError -> add(FireflyRow("error", Unit) { ui.state("投稿记录加载失败", true, "重试", retry) })
                s.mineHasMore -> add(FireflyRow("more", Unit) { ui.action("加载更多", click = loadMore) })
            }
        })
    }

    private fun stats(s: FireflyCenterState): View = with(ui) {
        val active = s.summary?.activeAccountCount?.let { number(it) + " 个" } ?: "—"
        val today = s.summary?.todayContributionCount?.let { number(it) + " 次" }
            ?: if (s.summary == null || s.mineHasMore) "—" else number(s.accounts.sumOf { it.todayCount }) + " 次"
        val earned = s.summary?.totalDownloadsEarned?.let { number(it) + " 次" } ?: "—"
        row().apply {
            val values = listOf(
                Triple(active, "有效投稿", R.drawable.bg_mine_card_amber),
                Triple(today, "今日贡献", R.drawable.bg_mine_card_sky),
                Triple(earned, "累计奖励", R.drawable.bg_mine_card_emerald),
            )
            val icons = listOf(R.drawable.ic_firefly_star, R.drawable.ic_firefly_bolt, R.drawable.ic_download_24)
            val fills = listOf(R.drawable.bg_mine_icon_amber, R.drawable.bg_mine_icon_sky, R.drawable.bg_mine_icon_emerald)
            values.forEachIndexed { index, (value, label, bg) ->
                addView(row().apply {
                    setBackgroundResource(bg); setPadding(dp(8), dp(7), dp(6), dp(7))
                    addView(ImageView(context).apply {
                        setImageResource(icons[index]); setBackgroundResource(fills[index])
                        setColorFilter(Color.WHITE); setPadding(dp(5),dp(5),dp(5),dp(5))
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(dp(25), dp(25)).apply { marginEnd = dp(5) })
                    addWeighted(column().apply {
                        addView(text(value, 13f, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                        addView(text(label, 10f, color = secondary))
                    })
                }, LinearLayout.LayoutParams(0, dp(64), 1f).apply { if (index < 2) marginEnd = dp(7) })
            }
        }
    }

    private fun account(a: MusicContributionAccount): View = with(ui) {
        val withdrawn = a.withdrawnAt != null
        val status = when { withdrawn -> "已撤回"; a.enabled == 1 -> "生效中 · 今日 ${number(a.todayCount)} 次"; else -> "已停用" }
        val subtitle = when {
            withdrawn -> "已停止使用并清除服务端凭据"
            a.nextCheckAt != null -> "下次复检：${date(a.nextCheckAt)}"
            a.enabled != 1 -> "更新授权后重新校验"
            else -> "等待下一次复检"
        }
        flatRow(a.source, status, subtitle, a.enabled == 1 && !withdrawn) {
            if (!withdrawn) {
                if (a.enabled == 1) addView(action("撤回", true) { withdraw(a.id) })
                else addView(action("更新") { update(a.source, a.id) })
            }
        }
    }
    private fun submission(s: MusicContributionSubmission): View = with(ui) {
        flatRow(s.source, decision(s.decision), s.reason.orEmpty().ifBlank { "投稿审核记录" }, s.decision == "approved") {
            if (s.decision == "pending") addView(action("撤回", true) { withdraw(s.submissionId) })
        }
    }
    private fun flatRow(source: String, status: String, subtitle: String, active: Boolean, actions: LinearLayout.() -> Unit): View = with(ui) {
        row().apply {
            minimumHeight = dp(72); setPadding(dp(2), dp(9), dp(2), dp(9))
            addView(sourceTag(source))
            addView(column().apply {
                addView(text(sourceName(source), 15f, true))
                addView(text(status, 11f, true, if (active) 0xFF059669.toInt() else secondary))
                addView(text(subtitle, 12f, color = secondary))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            actions()
        }
    }
}
