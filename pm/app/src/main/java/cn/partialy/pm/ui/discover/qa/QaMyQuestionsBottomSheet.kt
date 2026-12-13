package cn.partialy.pm.ui.discover.qa

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.network.qa.QaMyQuestionDto
import cn.partialy.pm.network.qa.QaTimeFormatter
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.math.roundToInt

/**
 * 我的提问 BottomSheet：列表与提问详情（含仅本人可见私有回复、已公开直达按钮）在 Sheet 内平滑切换返回。
 */
class QaMyQuestionsBottomSheet(
    private val activity: Activity,
    private val viewModel: DiscoverFaqViewModel,
    private val onOpenPublicFaq: (String) -> Unit,
    private val onDismissed: () -> Unit,
) {
    private var dialog: BottomSheetDialog? = null
    private var titleView: TextView? = null
    private var bodyContainer: LinearLayout? = null
    private var lastRenderKey: String? = null

    fun show(initialState: DiscoverFaqUiState) {
        if (activity.isFinishing || activity.isDestroyed) return
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).roundToInt()

        val sheet = PmBottomSheet.createDialog(activity, cancelable = true, draggable = true)
        dialog = sheet

        val surfaceColor = ContextCompat.getColor(activity, R.color.pm_sheet_surface)
        val hairlineColor = ContextCompat.getColor(activity, R.color.mine_refreshed_hairline)
        val primaryText = ContextCompat.getColor(activity, R.color.mine_refreshed_text_primary)
        val secondaryText = ContextCompat.getColor(activity, R.color.mine_refreshed_text_secondary)
        val mutedSurface = ContextCompat.getColor(activity, R.color.mine_refreshed_surface_muted)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(surfaceColor)
            }
        }

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(12))
        }
        header.addView(
            View(activity).apply {
                setBackgroundResource(R.drawable.bg_pm_sheet_handle)
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(8)
                }
            },
        )
        val headRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleView = TextView(activity).apply {
            text = "我的提问"
            textSize = 16.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primaryText)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        headRow.addView(titleView)
        headRow.addView(
            ImageButton(activity).apply {
                setImageResource(R.drawable.ic_close_24dp)
                setColorFilter(secondaryText)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(mutedSurface)
                }
                setPadding(dp(5), dp(5), dp(5), dp(5))
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                setOnClickListener { sheet.dismiss() }
            },
        )
        header.addView(headRow)

        val divider = View(activity).apply {
            setBackgroundColor(hairlineColor)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1))
        }

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        bodyContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(24))
        }
        scroll.addView(bodyContainer)

        root.addView(header)
        root.addView(divider)
        root.addView(scroll)

        sheet.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        sheet.setOnShowListener { PmBottomSheet.configureExpanded(sheet, maxHeightFraction = 0.85f) }
        sheet.setOnDismissListener {
            dialog = null
            onDismissed()
        }

        render(initialState)
        sheet.show()
        PmMessage.register(sheet)
    }

    fun render(state: DiscoverFaqUiState) {
        val container = bodyContainer ?: return
        val active = state.activeMyQuestion
        val key = if (active != null) {
            "detail:${active.id}:${active.status}:${active.updatedAt}:${state.myQuestionDetailLoading}"
        } else {
            "list:${state.myQuestionsLoading}:${state.myQuestionsHasMore}:${state.myQuestions.hashCode()}:${state.myQuestionsError}"
        }
        if (key == lastRenderKey) return
        lastRenderKey = key

        val ctx = container.context
        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).roundToInt()

        container.removeAllViews()
        if (active != null) {
            titleView?.text = "提问详情"
            renderDetail(container, ctx, ::dp, active, state.myQuestionDetailLoading)
        } else {
            titleView?.text = "我的提问"
            renderList(container, ctx, ::dp, state)
        }
    }

    private fun renderList(
        container: LinearLayout,
        ctx: android.content.Context,
        dp: (Int) -> Int,
        state: DiscoverFaqUiState,
    ) {
        val tertiary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary)
        val primary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary)
        val hairline = ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline)
        val mutedSurface = ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted)
        val brand = ContextCompat.getColor(ctx, R.color.mine_refreshed_brand)

        if (state.myQuestionsLoading && state.myQuestions.isEmpty()) {
            container.addView(
                TextView(ctx).apply {
                    text = "正在加载提问记录…"
                    textSize = 13f
                    setTextColor(tertiary)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(48), 0, dp(48))
                },
            )
            return
        }

        if (state.myQuestions.isEmpty()) {
            container.addView(
                TextView(ctx).apply {
                    text = state.myQuestionsError ?: "暂无提问记录"
                    textSize = 13f
                    setTextColor(tertiary)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(48), 0, dp(48))
                },
            )
            return
        }

        state.myQuestions.forEachIndexed { idx, item ->
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(13), dp(13), dp(13), dp(13))
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(mutedSurface)
                    setStroke(dp(1).coerceAtLeast(1), hairline)
                }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) topMargin = dp(9)
                }
                setOnClickListener { viewModel.openMyQuestionDetail(item.id) }
            }
            card.addView(
                TextView(ctx).apply {
                    text = item.title
                    textSize = 14f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(primary)
                    setLineSpacing(dp(2).toFloat(), 1f)
                },
            )
            val foot = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8)
                }
            }
            foot.addView(buildStatusBadge(ctx, dp, item.status))
            foot.addView(
                TextView(ctx).apply {
                    text = QaTimeFormatter.formatDate(item.askedAt, withTime = true)
                    textSize = 11f
                    setTextColor(tertiary)
                    gravity = Gravity.END
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            card.addView(foot)
            container.addView(card)
        }

        if (state.myQuestionsHasMore) {
            container.addView(
                TextView(ctx).apply {
                    text = if (state.myQuestionsLoadingMore) "正在加载更多…" else "加载更多"
                    textSize = 12.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(brand)
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        cornerRadius = dp(12).toFloat()
                        setColor(mutedSurface)
                    }
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)).apply {
                        topMargin = dp(12)
                    }
                    setOnClickListener { viewModel.loadMyQuestions(reset = false) }
                },
            )
        }
    }

    private fun renderDetail(
        container: LinearLayout,
        ctx: android.content.Context,
        dp: (Int) -> Int,
        item: QaMyQuestionDto,
        loading: Boolean,
    ) {
        val primary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary)
        val secondary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary)
        val tertiary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary)
        val hairline = ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline)
        val mutedSurface = ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted)
        val brand = ContextCompat.getColor(ctx, R.color.mine_refreshed_brand)

        val topBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }
        topBar.addView(
            TextView(ctx).apply {
                text = "‹ 返回"
                textSize = 12.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(brand)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { viewModel.clearActiveMyQuestion() }
            },
        )
        topBar.addView(buildStatusBadge(ctx, dp, item.status))
        container.addView(topBar)

        container.addView(
            TextView(ctx).apply {
                text = item.title
                textSize = 15.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(primary)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            },
        )

        if (item.description.isNotBlank()) {
            container.addView(
                TextView(ctx).apply {
                    text = item.description
                    textSize = 13f
                    setTextColor(secondary)
                    setLineSpacing(dp(3).toFloat(), 1f)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(14)
                    }
                },
            )
        }

        if (item.status == "pending" && item.privateReply.isBlank()) {
            container.addView(
                TextView(ctx).apply {
                    text = if (loading) "正在刷新状态…" else "等待管理员回复"
                    textSize = 12.5f
                    setTextColor(tertiary)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(22), 0, dp(22))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(13).toFloat()
                        setColor(mutedSurface)
                    }
                },
            )
        } else if (item.privateReply.isNotBlank()) {
            val replyBox = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(13), dp(13), dp(13), dp(13))
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(mutedSurface)
                    setStroke(dp(1).coerceAtLeast(1), hairline)
                }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(14)
                }
            }
            val head = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
            }
            head.addView(
                TextView(ctx).apply {
                    text = "回复（仅本人可见）"
                    textSize = 11.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(brand)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            val answeredText = QaTimeFormatter.formatDate(item.answeredAt, withTime = true)
            if (answeredText.isNotBlank()) {
                head.addView(
                    TextView(ctx).apply {
                        text = answeredText
                        textSize = 11.5f
                        setTextColor(tertiary)
                    },
                )
            }
            replyBox.addView(head)
            replyBox.addView(
                TextView(ctx).apply {
                    text = item.privateReply
                    textSize = 13.5f
                    setTextColor(primary)
                    setLineSpacing(dp(3).toFloat(), 1f)
                },
            )
            container.addView(replyBox)
        }

        val publicId = item.publicFaqId?.trim().orEmpty()
        if (item.publicAvailable && publicId.isNotEmpty()) {
            container.addView(
                TextView(ctx).apply {
                    text = "查看公开问答"
                    textSize = 14f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#0077FF")),
                    ).apply { cornerRadius = dp(999).toFloat() }
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(43))
                    setOnClickListener {
                        dismiss()
                        onOpenPublicFaq(publicId)
                    }
                },
            )
        }
    }

    private fun buildStatusBadge(
        ctx: android.content.Context,
        dp: (Int) -> Int,
        status: String,
    ): TextView {
        val (label, bg, fg) = when (status) {
            "pending" -> Triple("待回复", Color.argb(36, 245, 158, 11), Color.parseColor("#D97706"))
            "published" -> Triple(
                "已公开",
                ContextCompat.getColor(ctx, R.color.mine_refreshed_brand_soft),
                ContextCompat.getColor(ctx, R.color.mine_refreshed_brand),
            )
            else -> Triple("已回复", Color.argb(36, 16, 185, 129), Color.parseColor("#059669"))
        }
        return TextView(ctx).apply {
            text = label
            textSize = 10.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(fg)
            setPadding(dp(7), dp(2), dp(7), dp(2))
            background = GradientDrawable().apply {
                cornerRadius = dp(6).toFloat()
                setColor(bg)
            }
        }
    }

    fun dismiss() {
        val sheet = dialog ?: return
        dialog = null
        PmMessage.unregister(sheet)
        sheet.dismiss()
    }
}
