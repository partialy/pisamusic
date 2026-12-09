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
    private val resolveAvatarUrl: (String) -> String?,
) {
    private val ui = FireflyUi(context)
    private val header = FireflyRowsAdapter()
    private val list = FireflyRowsAdapter()
    val view = ui.recycler(ConcatAdapter(header, list))

    fun render(s: FireflyCenterState) {
        if (s.user == null) {
            header.submit(listOf(FireflyRow("guest", Unit) {
                ui.state("登录后查看", actionText = "去登录", action = login)
            }))
            list.submit(emptyList())
            return
        }
        val ranks = s.ranks.map { item ->
            item.copy(avatarUrl = item.avatarUrl?.takeIf { it.isNotBlank() }?.let(resolveAvatarUrl))
        }
        val top = ranks.filter { it.rank <= 3 }
        header.submit(buildList {
            add(FireflyRow("growth", Triple(s.user, s.summary, s.mineLoading)) { growth(s) })
            when {
                !s.leaderboardEnabled -> Unit
                s.leaderboardLoading -> add(FireflyRow("loading", Unit) { ui.loading() })
                s.leaderboardUnavailable -> add(FireflyRow("old", Unit) {
                    ui.state("贡献榜暂未开放", actionText = "查看我的", action = showMine)
                })
                s.leaderboardError -> add(FireflyRow("error", Unit) {
                    ui.state("贡献榜加载失败", true, "重试", retry)
                })
                top.isEmpty() -> add(FireflyRow("empty", Unit) { ui.state("暂无排名") })
                else -> add(FireflyRow("podium", top) { podium(top) })
            }
        })
        list.submit(buildList {
            ranks.filter { it.rank >= 4 }.forEach { rank ->
                add(FireflyRow("rank:" + rank.rank, rank) { rankRow(rank) })
            }
            if (s.leaderboardEnabled) s.rankGap?.takeIf { it > 0 }?.let { gap ->
                add(FireflyRow("self", s.leaderboardLimit to gap) { ui.hint("距第 ${s.leaderboardLimit} 名还差 ${ui.number(gap)} 次") })
            }
        })
    }

    private fun growth(s: FireflyCenterState): View = buildFireflyGrowthCard(context, requireNotNull(s.user), s.summary, resolveAvatarUrl)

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
                        addView(avatar(if (first) 60 else 50, item.avatarUrl).apply {
                            setPadding(dp(2), dp(2), dp(2), dp(2))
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
                            addView(text(item.totalDownloadsEarned?.let { number(it) } ?: item.rewardDisplay ?: "****", if(first) 19f else 16f, true, accent))
                            addView(text("次", 10f, color = secondary))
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
            addView(avatar(38, item.avatarUrl))
            addView(column().apply {
                addView(row().apply {
                    addView(text(item.displayName, 14f, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
                        LinearLayout.LayoutParams(0, -2, 1f))
                    if (item.isSelf) addView(pill("我"))
                })
                val detail = if (item.isContributor) level(item) else "历史贡献者"
                if (detail.isNotBlank()) addView(text(detail, 11f, color = secondary))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(9); marginEnd = dp(8) })
            addView(column().apply {
                gravity = Gravity.END
                addView(text(item.totalDownloadsEarned?.let { number(it) } ?: item.rewardDisplay ?: "****", 16f, true, accent))
                addView(text("次", 10f, color = secondary))
            })
        }
    }
    private fun level(item: MusicContributionRank): String =
        if (item.isContributor && item.level != null) "${item.levelName?.takeIf { it.isNotBlank() } ?: "萤火"} Lv.${item.level}" else ""
}
