package cn.partialy.pm.ui.discover.nativeui.holders

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemDiscoverFireflyTop3Binding
import cn.partialy.pm.network.api.MusicContributionRank
import cn.partialy.pm.ui.discover.nativeui.DiscoverBlockItem
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette
import coil.load
import coil.transform.CircleCropTransformation
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 发现流「萤火计划 Top 3」领奖台卡片：
 * 严格对齐完整页 FireflyLeaderboardPage 的 2-1-3 领奖台视觉规范，支持游客态脱敏预览与本人高亮。
 */
internal class FireflyTop3Holder(
    private val binding: ItemDiscoverFireflyTop3Binding,
    private val onOpenFireflyBoard: () -> Unit,
    private val onOpenFireflyAction: () -> Unit,
    private val onLoginClick: () -> Unit,
) : RecyclerView.ViewHolder(binding.root) {

    fun bind(item: DiscoverBlockItem.FireflyTop3, tabletWideMode: Boolean = false, paired: Boolean = false) {
        val ctx = binding.root.context
        val density = ctx.resources.displayMetrics.density
        val sidePad = if (tabletWideMode) 0 else (16 * density).toInt()
        binding.root.setPadding(sidePad, 0, sidePad, (14 * density).toInt())
        binding.fireflyCardRoot.minimumHeight = if (tabletWideMode && paired) (296 * density).toInt() else 0
        val amber = DiscoverSemanticPalette.tone(ctx, "amber")
        val fireflySoft = ContextCompat.getColor(ctx, R.color.firefly_soft)
        val fireflyStroke = ContextCompat.getColor(ctx, R.color.firefly_stroke)

        binding.fireflyCardRoot.background = DiscoverSemanticPalette.cardBackground(ctx, "amber", 16f)
        binding.fireflySparkBadge.background = DiscoverSemanticPalette.iconBackground(ctx, "amber", 8f)
        binding.fireflyLiveTag.background = DiscoverSemanticPalette.pillBackground(
            fill = fireflySoft,
            stroke = fireflyStroke,
            strokePx = (1f * density).roundToInt().coerceAtLeast(1),
        )
        binding.fireflyActionPill.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(amber.iconStart, amber.iconEnd),
        ).apply {
            cornerRadius = 999f * density
        }

        val top3 = item.leaderboard?.list.orEmpty()
            .filter { it.rank in 1..3 }
            .distinctBy { it.rank }
            .sortedBy { it.rank }

        if (top3.isEmpty()) {
            binding.fireflyPodiumContainer.isVisible = false
            binding.fireflyEmptyContainer.isVisible = true
        } else {
            binding.fireflyPodiumContainer.isVisible = true
            binding.fireflyEmptyContainer.isVisible = false
            renderPodium(ctx, top3)
        }

        bindFooter(item, top3.isEmpty())

        binding.fireflyFullBoardBtn.setOnClickListener { onOpenFireflyBoard() }
        binding.fireflyCardRoot.setOnClickListener { onOpenFireflyBoard() }
    }

    private fun renderPodium(ctx: Context, items: List<MusicContributionRank>) {
        val container = binding.fireflyPodiumContainer
        container.removeAllViews()
        val accent = ContextCompat.getColor(ctx, R.color.firefly_accent)
        val bright = ContextCompat.getColor(ctx, R.color.firefly_bright)
        val primary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary)
        val secondary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary)
        val tertiary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary)
        val soft = ContextCompat.getColor(ctx, R.color.firefly_soft)
        val stroke = ContextCompat.getColor(ctx, R.color.firefly_stroke)

        for (rank in listOf(2, 1, 3)) {
            val data = items.firstOrNull { it.rank == rank }
            val isFirst = rank == 1
            val tierColor = when (rank) {
                1 -> bright
                2 -> 0xFF94A3B8.toInt()
                else -> 0xFFD97706.toInt()
            }

            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
                setPadding(dp(ctx, 2), dp(ctx, 2), dp(ctx, 2), 0)
            }

            if (isFirst && data != null) {
                col.addView(
                    ImageView(ctx).apply {
                        setImageResource(R.drawable.ic_firefly_crown)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 16)).apply {
                        bottomMargin = dp(ctx, -2)
                    },
                )
            }

            if (data != null) {
                val avatarSize = dp(ctx, if (isFirst) 56 else 46)
                val avatarWrap = FrameLayout(ctx).apply {
                    clipChildren = false
                    clipToPadding = false
                }
                val avatarView = ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setPadding(dp(ctx, 2), dp(ctx, 2), dp(ctx, 2), dp(ctx, 2))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(ColorUtils.setAlphaComponent(tierColor, 36))
                        setStroke(dp(ctx, 2), ColorUtils.setAlphaComponent(tierColor, 180))
                    }
                    load(data.avatarUrl?.takeIf { it.isNotBlank() } ?: R.drawable.ic_pm_icon) {
                        placeholder(R.drawable.ic_pm_icon)
                        error(R.drawable.ic_pm_icon)
                        transformations(CircleCropTransformation())
                    }
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                avatarWrap.addView(avatarView, FrameLayout.LayoutParams(avatarSize, avatarSize, Gravity.CENTER_HORIZONTAL))

                val rankBadge = TextView(ctx).apply {
                    text = rank.toString()
                    textSize = 9.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(tierColor)
                        setStroke(dp(ctx, 1), ContextCompat.getColor(ctx, R.color.mine_refreshed_canvas_bg))
                    }
                }
                avatarWrap.addView(
                    rankBadge,
                    FrameLayout.LayoutParams(dp(ctx, 17), dp(ctx, 17), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL),
                )
                col.addView(
                    avatarWrap,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, avatarSize + dp(ctx, 6)),
                )
            } else {
                col.addView(
                    TextView(ctx).apply {
                        text = "—"
                        textSize = 16f
                        setTextColor(secondary)
                        gravity = Gravity.CENTER
                    },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(ctx, 48)),
                )
            }

            val pedestal = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                minimumHeight = dp(ctx, if (isFirst) 98 else if (rank == 2) 84 else 76)
                setPadding(dp(ctx, 4), dp(ctx, 8), dp(ctx, 4), dp(ctx, 8))
                val r = dp(ctx, 14).toFloat()
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        ColorUtils.setAlphaComponent(tierColor, if (isFirst) 62 else 42),
                        Color.TRANSPARENT,
                    ),
                ).apply {
                    cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                    if (data?.isSelf == true) {
                        setStroke(dp(ctx, 1), ColorUtils.setAlphaComponent(bright, 140))
                    }
                }
            }

            if (data != null) {
                val nameRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                }
                nameRow.addView(
                    TextView(ctx).apply {
                        text = data.displayName
                        textSize = 12f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(primary)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        weight = 0f
                    },
                )
                if (data.isSelf) {
                    nameRow.addView(
                        TextView(ctx).apply {
                            text = "我"
                            textSize = 9f
                            setTypeface(typeface, Typeface.BOLD)
                            setTextColor(0xFF451A03.toInt())
                            gravity = Gravity.CENTER
                            includeFontPadding = false
                            setPadding(dp(ctx, 4), dp(ctx, 1), dp(ctx, 4), dp(ctx, 1))
                            background = GradientDrawable(
                                GradientDrawable.Orientation.TL_BR,
                                intArrayOf(0xFFFDE047.toInt(), 0xFFD97706.toInt()),
                            ).apply {
                                cornerRadius = 999f
                            }
                        },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            marginStart = dp(ctx, 3)
                        },
                    )
                }
                pedestal.addView(nameRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

                val lvText = if (data.isContributor && data.level != null) {
                    "Lv.${data.level}"
                } else {
                    ""
                }
                if (lvText.isNotEmpty()) {
                    pedestal.addView(
                        TextView(ctx).apply {
                            text = lvText
                            textSize = 9.5f
                            setTypeface(typeface, Typeface.BOLD)
                            setTextColor(accent)
                            includeFontPadding = false
                            setPadding(dp(ctx, 5), dp(ctx, 1), dp(ctx, 5), dp(ctx, 1))
                            background = DiscoverSemanticPalette.pillBackground(soft, stroke, dp(ctx, 1))
                        },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dp(ctx, 3)
                        },
                    )
                }

                val scoreText = data.totalDownloadsEarned?.let { formatNumber(it) }
                    ?: data.rewardDisplay?.takeIf { it.isNotBlank() }
                    ?: "****"
                pedestal.addView(
                    TextView(ctx).apply {
                        text = scoreText
                        textSize = if (isFirst) 16f else 14f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(accent)
                        includeFontPadding = false
                    },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(ctx, 4)
                    },
                )
                pedestal.addView(
                    TextView(ctx).apply {
                        text = "累计获赠次"
                        textSize = 9.5f
                        setTextColor(tertiary)
                        includeFontPadding = false
                    },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(ctx, 1)
                    },
                )
            } else {
                pedestal.addView(
                    TextView(ctx).apply {
                        text = "虚位以待"
                        textSize = 11.5f
                        setTextColor(secondary)
                        gravity = Gravity.CENTER
                    },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(ctx, 14)
                    },
                )
            }

            col.addView(
                pedestal,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(ctx, 4)
                },
            )

            val weight = if (isFirst) 1.14f else 1f
            container.addView(
                col,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight).apply {
                    marginStart = dp(ctx, 2)
                    marginEnd = dp(ctx, 2)
                },
            )
        }
    }

    private fun bindFooter(item: DiscoverBlockItem.FireflyTop3, isEmpty: Boolean) {
        if (!item.loggedIn) {
            binding.fireflyFootText.text = "登录即可参与萤火计划，贡献闲置音源冲榜领下载奖励"
            binding.fireflyActionPill.text = "去登录"
            binding.fireflyActionPill.setOnClickListener { onLoginClick() }
            return
        }

        if (isEmpty) {
            binding.fireflyFootText.text = "成为首位点亮微光的共建者，解锁专属萤火等级"
            binding.fireflyActionPill.text = "抢占榜首"
            binding.fireflyActionPill.setOnClickListener { onOpenFireflyAction() }
            return
        }

        val self = item.leaderboard?.selfSummary
        val text = when {
            self == null -> "托管闲置 KG / WY / QQ 音源，每日自动结算下载奖励"
            self.rank != null && self.rank in 1..3 -> {
                val lvPrefix = self.level?.let { "Lv.$it · " }.orEmpty()
                "我的战绩：${lvPrefix}第 ${self.rank} 名 · 累计 ${formatNumber(self.totalDownloadsEarned)} 次"
            }
            self.rank != null -> {
                val lvPrefix = self.level?.let { "Lv.$it · " }.orEmpty()
                val gapText = self.gapToTop3?.takeIf { it > 0L }?.let { " · 距 Top 3 差 ${formatNumber(it)} 次" }.orEmpty()
                "我的排名：${lvPrefix}第 ${self.rank} 名$gapText"
            }
            self.isContributor || self.totalDownloadsEarned > 0L -> {
                val lvPrefix = self.level?.let { "Lv.$it · " }.orEmpty()
                val gap = item.leaderboard.rankGap?.takeIf { it > 0L }
                    ?: self.gapToTop3?.takeIf { it > 0L }
                if (gap != null) {
                    "${lvPrefix}已获 ${formatNumber(self.totalDownloadsEarned)} 次 · 距上榜差 ${formatNumber(gap)} 次"
                } else {
                    "${lvPrefix}累计已获 ${formatNumber(self.totalDownloadsEarned)} 次下载奖励"
                }
            }
            else -> "暂未贡献凭据 · 托管 KG / WY / QQ 每日自动结算下载奖励"
        }

        binding.fireflyFootText.text = text
        binding.fireflyActionPill.text = if (self?.rank != null && self.rank in 1..3) "查看我的" else "参与贡献"
        binding.fireflyActionPill.setOnClickListener { onOpenFireflyAction() }
    }

    private fun dp(ctx: Context, value: Int): Int = (value * ctx.resources.displayMetrics.density).roundToInt()

    private fun formatNumber(value: Long): String = NumberFormat.getNumberInstance(Locale.CHINA).format(value)
}
