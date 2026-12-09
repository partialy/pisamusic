package cn.partialy.pm.ui.credentialcontribution

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.ConcatAdapter
import cn.partialy.pm.R
import cn.partialy.pm.network.api.MusicContributionRank

internal class FireflyLeaderboardPage(
    private val context: Context,
    private val login: () -> Unit,
    private val showMine: () -> Unit,
    private val retry: () -> Unit,
) {
    private val ui = FireflyUi(context)
    private val header = FireflyRowsAdapter()
    private val list = FireflyRowsAdapter()
    val view = ui.recycler(ConcatAdapter(header, list))

    fun render(s: FireflyCenterState) {
        if (s.user == null) {
            header.submit(listOf(FireflyRow("guest", Unit) {
                ui.state("登录后查看萤火贡献榜、个人成长值与奖励明细", actionText = "去登录", action = login)
            }))
            list.submit(emptyList())
            return
        }
        val top = s.ranks.filter { it.rank <= 3 }
        header.submit(buildList {
            add(FireflyRow("growth", Triple(s.user, s.summary, s.mineLoading)) { growth(s) })
            add(FireflyRow("title", Unit) { ui.section("萤火贡献榜", "按累计奖励排名 · 每日结算") })
            when {
                s.leaderboardLoading -> add(FireflyRow("loading", Unit) { ui.loading() })
                s.leaderboardUnavailable -> add(FireflyRow("old", Unit) {
                    ui.state("当前服务端暂未开放贡献榜", actionText = "查看我的投稿", action = showMine)
                })
                s.leaderboardError -> add(FireflyRow("error", Unit) {
                    ui.state("贡献榜加载失败", true, "重试", retry)
                })
                top.isEmpty() -> add(FireflyRow("empty", Unit) { ui.state("暂时没有贡献排名") })
                else -> add(FireflyRow("podium", top) { podium(top) })
            }
        })
        list.submit(buildList {
            s.ranks.filter { it.rank >= 4 }.forEach { rank ->
                add(FireflyRow("rank:" + rank.rank, rank) { rankRow(rank) })
            }
            val last = s.ranks.lastOrNull()
            val earned = s.user.contributorGrowth?.totalDownloadsEarned ?: s.summary?.totalDownloadsEarned
            if (last?.rank == 10 && earned != null && s.ranks.none { it.isSelf } && earned <= last.totalDownloadsEarned) {
                val gap = (last.totalDownloadsEarned - earned).coerceAtLeast(0)
                add(FireflyRow("self", earned to gap) {
                    ui.hint("暂未进入 TOP 10 · 当前累计奖励 ${ui.number(earned)} 次" +
                        if (gap > 0) "\n距第 10 名奖励数差 ${ui.number(gap)} 次" else "\n同奖励数按贡献时间排序")
                })
            }
            if (!s.leaderboardUnavailable && !s.leaderboardLoading && !s.leaderboardError) {
                add(FireflyRow("privacy", Unit) { ui.hint("仅展示累计奖励 TOP 10 · 昵称已脱敏并使用匿名头像\n历史投稿人保留排名，账号失效期间隐藏等级标签") })
            }
        })
    }

    private fun growth(s: FireflyCenterState): View = with(ui) {
        val user = requireNotNull(s.user)
        val g = user.contributorGrowth
        column().apply {
            setBackgroundResource(R.drawable.bg_firefly_growth_card)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            addView(row().apply {
                val emblem = ImageView(context).apply {
                    setImageResource(R.drawable.ic_firefly_star)
                    setBackgroundResource(R.drawable.bg_mine_icon_amber)
                    setPadding(dp(7), dp(7), dp(7), dp(7))
                }
                addView(emblem, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(10) })
                addWeighted(column().apply {
                    addView(row().apply {
                        addView(text(if (g == null) "让每一份热爱发光" else "我的萤火进度", 16f, true))
                        if (user.isContributor && g != null) {
                            addView(pill("${g.levelName.ifBlank { "萤火" }} Lv.${g.level}"),
                                LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5) })
                        }
                    })
                    addView(text(when {
                        g == null && user.isContributor -> "已参与萤火计划，成长值功能暂未开放"
                        g == null -> "授权音乐会员账号，参与贡献并获得奖励"
                        !user.isContributor -> "投稿暂未生效 · 成长值已保留"
                        else -> "贡献音乐账号，让每一份热爱发光"
                    }, 12f, color = secondary))
                })
            })
            if (g != null) {
                val fraction = (g.progress.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0).toFloat()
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
                    addWeighted(text(if (g.isMaxLevel) "成长值 ${number(g.growthValue)} · 已达满级"
                        else "成长值 ${number(g.growthValue)}" + (g.nextLevelGrowth?.let { " / " + number(it) } ?: ""), 11f, true, accent))
                    addView(text(if (g.isMaxLevel) "继续累计" else "还差 ${number(g.remainingGrowth)}", 11f, color = accent))
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            }
            addView(row().apply {
                val active = s.summary?.activeAccountCount
                if (active != null) addWeighted(text("有效账号 ${number(active)}", 11f, color = secondary))
                if (g != null) addWeighted(text("有效请求 ${number(g.totalRequestCount)}", 11f, color = secondary))
                val total = g?.totalDownloadsEarned ?: s.summary?.totalDownloadsEarned
                if (total != null) addView(text("累计奖励 ${number(total)} 次", 11f, true, accent))
                else if (g == null) addView(text("首次审核通过即可参与 · 随时可撤回", 11f, color = accent))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
    }

    private fun podium(items: List<MusicContributionRank>): View = with(ui) {
        row().apply {
            gravity = Gravity.BOTTOM
            for (rank in listOf(2, 1, 3)) {
                val item = items.firstOrNull { it.rank == rank }
                val first = rank == 1
                val c = when(rank) { 1 -> color(R.color.firefly_bright); 2 -> 0xFF94A3B8.toInt(); else -> 0xFFD97706.toInt() }
                val cell = column().apply {
                    gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
                    setPadding(dp(3), dp(4), dp(3), 0)
                    if (first && item != null) addView(ImageView(context).apply {
                        setImageResource(R.drawable.ic_firefly_crown)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(dp(25), dp(18)))
                    if (item != null) {
                        addView(avatar(if (first) 60 else 50).apply {
                            background = round(ColorUtils.setAlphaComponent(c, 32), 50, ColorUtils.setAlphaComponent(c, 120))
                        })
                        addView(pill(rank.toString(), ColorUtils.setAlphaComponent(c, 40), accent))
                    } else addView(text("—", 18f, color = secondary))
                    val pedestal = column().apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        minimumHeight = dp(if(first) 112 else if(rank == 2) 94 else 84)
                        setPadding(dp(4), dp(8), dp(4), dp(8))
                        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                            intArrayOf(ColorUtils.setAlphaComponent(c, if (first) 60 else 40), Color.TRANSPARENT)).apply {
                            cornerRadii = floatArrayOf(dp(14).toFloat(),dp(14).toFloat(),dp(14).toFloat(),dp(14).toFloat(),0f,0f,0f,0f)
                        }
                        if (item != null) {
                            addView(row().apply {
                                gravity = Gravity.CENTER
                                addView(text(item.displayName, 13f, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
                                    LinearLayout.LayoutParams(0, -2, 1f))
                                if (item.isSelf) addView(pill("我"))
                            })
                            addView(text(level(item), 10f, color = accent).apply { gravity = Gravity.CENTER; minHeight = dp(18) })
                            addView(text(number(item.totalDownloadsEarned), if(first) 19f else 16f, true, accent))
                            addView(text("累计奖励次", 10f, color = secondary))
                        } else addView(text("暂无", 12f, color = secondary))
                    }
                    addView(pedestal, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
                }
                addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(2); marginEnd = dp(2) })
            }
        }
    }

    private fun rankRow(item: MusicContributionRank): View = with(ui) {
        row().apply {
            minimumHeight = dp(66); setPadding(dp(9), dp(8), dp(9), dp(8))
            if (item.isSelf) setBackgroundResource(R.drawable.bg_firefly_self_row)
            addView(text(item.rank.toString().padStart(2, '0'), 13f, true, secondary),
                LinearLayout.LayoutParams(dp(28), -2))
            addView(avatar(38))
            addView(column().apply {
                addView(row().apply {
                    addView(text(item.displayName, 14f, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
                        LinearLayout.LayoutParams(0, -2, 1f))
                    if (item.isSelf) addView(pill("我"))
                })
                addView(text(listOf(level(item), if (item.isContributor) "有效投稿人" else "历史投稿人").filter { it.isNotBlank() }.joinToString(" · "), 11f, color = secondary))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(9); marginEnd = dp(8) })
            addView(column().apply {
                gravity = Gravity.END
                addView(text(number(item.totalDownloadsEarned), 16f, true, accent))
                addView(text("次下载", 10f, color = secondary))
            })
        }
    }
    private fun level(item: MusicContributionRank): String =
        if (item.isContributor && item.level != null) "${item.levelName?.takeIf { it.isNotBlank() } ?: "萤火"} Lv.${item.level}" else ""
}
