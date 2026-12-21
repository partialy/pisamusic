package cn.partialy.pm.ui.discover.qa

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import cn.partialy.pm.R
import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.network.qa.QaCommentDto
import cn.partialy.pm.network.qa.QaContentParser
import cn.partialy.pm.network.qa.QaReplyDto
import cn.partialy.pm.network.qa.QaTimeFormatter
import cn.partialy.pm.pmdoc.PmDocRenderer
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.message.PmMessage
import kotlin.math.roundToInt

/**
 * 问答详情面板控制器（手机端 QaDetailBottomSheet 与平板 3A 右栏共用）：
 * - 统一承载标题头、PmDoc 解答正文、行内快捷动作、楼中楼评论与固定底部 @回复 输入栏
 * - embedded = false：BottomSheet 形态（含顶部拖拽手柄与关闭按钮）
 * - embedded = true：平板横屏常驻右栏形态（20dp 圆角卡片、无关闭手柄、空选态占位）
 */
internal class QaDetailPanelController(
    private val activity: Activity,
    private val viewModel: DiscoverFaqViewModel,
    private val embedded: Boolean,
    private val onInlineAction: (PmActionBinding) -> Unit,
    private val onCloseClick: (() -> Unit)? = null,
    private val messageDialogProvider: () -> Dialog? = { null },
    private val onScrollChanged: ((Int) -> Unit)? = null,
) {
    val rootView: LinearLayout
    val headerView: LinearLayout
    val scrollView: ScrollView

    private val titleView: TextView
    private val metaView: TextView
    private val contentContainer: LinearLayout
    private val commentsSection: LinearLayout
    private val composerContainer: LinearLayout
    private val replyBanner: LinearLayout
    private val replyBannerText: TextView
    private val commentInput: EditText
    private val sendBtn: TextView

    private var syncingDraft = false
    private var lastDetailKey: String? = null
    private var lastCommentsKey: String? = null

    init {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).roundToInt()

        val surfaceColor = ContextCompat.getColor(activity, R.color.pm_sheet_surface)
        val hairlineColor = ContextCompat.getColor(activity, R.color.mine_refreshed_hairline)
        val primaryTextColor = ContextCompat.getColor(activity, R.color.mine_refreshed_text_primary)
        val secondaryTextColor = ContextCompat.getColor(activity, R.color.mine_refreshed_text_secondary)
        val tertiaryTextColor = ContextCompat.getColor(activity, R.color.mine_refreshed_text_tertiary)
        val brandColor = ContextCompat.getColor(activity, R.color.mine_refreshed_brand)
        val brandSoftColor = ContextCompat.getColor(activity, R.color.mine_refreshed_brand_soft)
        val mutedSurfaceColor = ContextCompat.getColor(activity, R.color.mine_refreshed_surface_muted)

        rootView = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            background = GradientDrawable().apply {
                cornerRadius = dp(if (embedded) 20 else 24).toFloat()
                setColor(surfaceColor)
                if (embedded) {
                    setStroke(dp(1).coerceAtLeast(1), hairlineColor)
                }
            }
            if (embedded) {
                clipToOutline = true
            }
        }

        headerView = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            if (embedded) {
                setPadding(dp(20), dp(16), dp(20), dp(13))
            } else {
                setPadding(dp(16), dp(10), dp(16), dp(12))
                background = GradientDrawable().apply {
                    cornerRadii = floatArrayOf(
                        dp(24).toFloat(), dp(24).toFloat(),
                        dp(24).toFloat(), dp(24).toFloat(),
                        0f, 0f, 0f, 0f,
                    )
                    setColor(surfaceColor)
                }
            }
        }

        if (!embedded) {
            headerView.addView(
                View(activity).apply {
                    setBackgroundResource(R.drawable.bg_pm_sheet_handle)
                    layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        bottomMargin = dp(8)
                    }
                },
            )
        }

        val headRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        titleView = TextView(activity).apply {
            textSize = 16.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primaryTextColor)
            setLineSpacing(dp(2).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (!embedded) marginEnd = dp(10)
            }
        }
        headRow.addView(titleView)

        if (!embedded && onCloseClick != null) {
            headRow.addView(
                ImageButton(activity).apply {
                    setImageResource(R.drawable.ic_close_24dp)
                    setColorFilter(secondaryTextColor)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(mutedSurfaceColor)
                    }
                    setPadding(dp(5), dp(5), dp(5), dp(5))
                    layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                    setOnClickListener { onCloseClick.invoke() }
                },
            )
        }

        metaView = TextView(activity).apply {
            textSize = 11.5f
            setTextColor(tertiaryTextColor)
            isVisible = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(6)
            }
        }
        headerView.addView(headRow)
        headerView.addView(metaView)

        val dividerTop = View(activity).apply {
            setBackgroundColor(hairlineColor)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1))
        }

        scrollView = ScrollView(activity).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            if (onScrollChanged != null) {
                setOnScrollChangeListener { _, _, scrollY, _, _ ->
                    onScrollChanged.invoke(scrollY.coerceAtLeast(0))
                }
            }
        }
        val scrollBody = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val sidePad = dp(if (embedded) 20 else 16)
            setPadding(sidePad, dp(15), sidePad, dp(24))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        contentContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        commentsSection = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isVisible = false
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        scrollBody.addView(contentContainer)
        scrollBody.addView(commentsSection)
        scrollView.addView(scrollBody)

        composerContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(9), dp(14), dp(12))
            setBackgroundColor(surfaceColor)
            isVisible = false
        }
        composerContainer.addView(
            View(activity).apply {
                setBackgroundColor(hairlineColor)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(1).coerceAtLeast(1),
                ).apply {
                    bottomMargin = dp(8)
                }
            },
        )
        replyBanner = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isVisible = false
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(brandSoftColor)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(7)
            }
        }
        replyBannerText = TextView(activity).apply {
            textSize = 11.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(brandColor)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val cancelReplyBtn = TextView(activity).apply {
            text = "取消"
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(brandColor)
            setPadding(dp(6), dp(2), dp(2), dp(2))
            setOnClickListener { viewModel.setReplyTarget(null) }
        }
        replyBanner.addView(replyBannerText)
        replyBanner.addView(cancelReplyBtn)

        val composerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        commentInput = EditText(activity).apply {
            hint = "写评论…"
            setHintTextColor(tertiaryTextColor)
            setTextColor(primaryTextColor)
            textSize = 13f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(14), 0, dp(14), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(mutedSurfaceColor)
                setStroke(dp(1).coerceAtLeast(1), hairlineColor)
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(8) }
            doAfterTextChanged { editable ->
                if (!syncingDraft) {
                    viewModel.setCommentDraft(editable?.toString().orEmpty())
                }
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    submitComment()
                    true
                } else {
                    false
                }
            }
        }
        sendBtn = TextView(activity).apply {
            text = "发送"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(16), 0, dp(16), 0)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#0077FF")),
            ).apply { cornerRadius = dp(999).toFloat() }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38))
            setOnClickListener { submitComment() }
        }
        composerRow.addView(commentInput)
        composerRow.addView(sendBtn)

        composerContainer.addView(replyBanner)
        composerContainer.addView(composerRow)

        rootView.addView(headerView)
        rootView.addView(dividerTop)
        rootView.addView(scrollView)
        rootView.addView(composerContainer)
    }

    fun render(state: DiscoverFaqUiState) {
        when {
            embedded && state.activeQaId == null && state.detail == null -> {
                lastDetailKey = null
                lastCommentsKey = null
                titleView.text = "问答详情"
                metaView.isVisible = false
                composerContainer.isVisible = false
                commentsSection.isVisible = false
                showStateText(if (state.listLoading) "正在加载公开问答…" else "点击左侧问题查看完整解答与讨论")
                return
            }
            state.detailLoading && state.detail == null -> {
                lastDetailKey = null
                lastCommentsKey = null
                titleView.text = "正在加载…"
                metaView.isVisible = false
                composerContainer.isVisible = false
                commentsSection.isVisible = false
                showStateText("正在加载问答详情…")
                return
            }
            state.detailNotFound -> {
                lastDetailKey = null
                lastCommentsKey = null
                titleView.text = "内容已不可访问"
                metaView.isVisible = false
                composerContainer.isVisible = false
                commentsSection.isVisible = false
                showStateText("该问答已撤下，暂不可查看。")
                return
            }
            state.detailError != null && state.detail == null -> {
                lastDetailKey = null
                lastCommentsKey = null
                titleView.text = "加载失败"
                metaView.isVisible = false
                composerContainer.isVisible = false
                commentsSection.isVisible = false
                showStateText(state.detailError)
                return
            }
        }

        val detail = state.detail ?: return
        titleView.text = detail.title
        val dateText = QaTimeFormatter.formatDetailDate(detail.answeredAt.takeIf { it > 0L } ?: detail.updatedAt)
        val metaText = if (detail.isOfficial) {
            if (dateText.isNotEmpty()) "官方解答 · $dateText" else "官方解答"
        } else {
            val asker = detail.askerName.trim()
            if (asker.isNotEmpty() && dateText.isNotEmpty()) "$asker · $dateText" else asker.ifEmpty { dateText }
        }
        metaView.isVisible = metaText.isNotEmpty()
        metaView.text = metaText

        val detailKey = "${detail.id}:${detail.updatedAt}:${detail.content.hashCode()}:${detail.answer}"
        if (detailKey != lastDetailKey) {
            lastDetailKey = detailKey
            scrollView.scrollTo(0, 0)
            val doc = QaContentParser.resolveContentDoc(detail.content, detail.answer)
            PmDocRenderer.render(
                container = contentContainer,
                doc = doc,
                onAction = onInlineAction,
                onImageClick = { url, _ -> PmDocRenderer.showImageLightbox(rootView.context, url) },
            )
        }

        val commentable = detail.isCommentable
        composerContainer.isVisible = commentable
        commentsSection.isVisible = commentable

        if (commentable) {
            val commentsKey = "${detail.id}:${state.commentsTotal}:${state.commentsHasMore}:${state.comments.hashCode()}:${state.loadingReplyIds.hashCode()}"
            if (commentsKey != lastCommentsKey) {
                lastCommentsKey = commentsKey
                renderCommentsSection(commentsSection, detail.commentCount, state)
            }

            val target = state.replyTarget
            replyBanner.isVisible = target != null
            replyBannerText.text = target?.let { "回复 @${it.authorName}" }.orEmpty()

            if (commentInput.text?.toString().orEmpty() != state.commentDraft) {
                syncingDraft = true
                commentInput.setText(state.commentDraft)
                commentInput.setSelection(commentInput.text?.length ?: 0)
                syncingDraft = false
            }
            commentInput.hint = if (!state.loggedIn) {
                "登录后发表评论"
            } else if (target != null) {
                "回复 @${target.authorName}…"
            } else {
                "写评论…"
            }
            commentInput.isEnabled = !state.commentSubmitting
            sendBtn.isEnabled = !state.commentSubmitting
            sendBtn.alpha = if (state.commentSubmitting) 0.6f else 1f
            sendBtn.text = if (state.commentSubmitting) "发送中" else "发送"
        }
    }

    fun hideIme() {
        PmImeActions.hide(commentInput, clearFocus = true)
    }

    private fun submitComment() {
        val state = viewModel.uiState.value
        val detail = state.detail ?: return
        if (!detail.isCommentable || state.commentSubmitting) return
        val draft = commentInput.text?.toString()?.trim().orEmpty()
        if (draft.isEmpty()) return
        viewModel.setCommentDraft(draft)
        viewModel.submitComment(
            onSuccess = {
                commentInput.text?.clear()
                PmMessage.success(activity, "已发送", dialog = messageDialogProvider())
            },
            onError = { message ->
                PmMessage.error(activity, message, dialog = messageDialogProvider())
            },
        )
    }

    private fun renderCommentsSection(
        container: LinearLayout,
        detailCount: Int,
        state: DiscoverFaqUiState,
    ) {
        container.removeAllViews()
        val ctx = container.context
        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).roundToInt()

        val hairline = ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline)
        val primary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary)
        val secondary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary)
        val tertiary = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary)
        val brand = ContextCompat.getColor(ctx, R.color.mine_refreshed_brand)
        val brandSoft = ContextCompat.getColor(ctx, R.color.mine_refreshed_brand_soft)
        val mutedSurface = ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted)

        container.addView(
            View(ctx).apply {
                setBackgroundColor(hairline)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(1).coerceAtLeast(1),
                ).apply {
                    topMargin = dp(4)
                    bottomMargin = dp(14)
                }
            },
        )

        val total = maxOf(detailCount, state.commentsTotal)
        container.addView(
            TextView(ctx).apply {
                text = if (total > 0) "评论 $total" else "评论"
                textSize = 13.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(primary)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = dp(10)
                }
            },
        )

        if (state.commentsLoading && state.comments.isEmpty()) {
            container.addView(
                TextView(ctx).apply {
                    text = "正在加载评论…"
                    textSize = 12.5f
                    setTextColor(tertiary)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(20), 0, dp(20))
                },
            )
            return
        }

        if (state.comments.isEmpty()) {
            container.addView(
                TextView(ctx).apply {
                    text = state.commentsError ?: "暂无评论"
                    textSize = 12.5f
                    setTextColor(tertiary)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(20), 0, dp(20))
                },
            )
            return
        }

        state.comments.forEachIndexed { index, comment ->
            container.addView(
                buildCommentRow(
                    ctx = ctx,
                    dp = ::dp,
                    comment = comment,
                    state = state,
                    showDivider = index < state.comments.lastIndex,
                    hairline = hairline,
                    primary = primary,
                    secondary = secondary,
                    tertiary = tertiary,
                    brand = brand,
                    brandSoft = brandSoft,
                    mutedSurface = mutedSurface,
                ),
            )
        }

        if (state.commentsHasMore) {
            container.addView(
                TextView(ctx).apply {
                    text = if (state.commentsLoadingMore) "正在加载更多评论…" else "加载更多评论"
                    textSize = 12.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(secondary)
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        cornerRadius = dp(12).toFloat()
                        setColor(mutedSurface)
                    }
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)).apply {
                        topMargin = dp(10)
                    }
                    setOnClickListener {
                        val id = state.detail?.id ?: return@setOnClickListener
                        viewModel.loadComments(id, reset = false)
                    }
                },
            )
        }
    }

    private fun buildCommentRow(
        ctx: android.content.Context,
        dp: (Int) -> Int,
        comment: QaCommentDto,
        state: DiscoverFaqUiState,
        showDivider: Boolean,
        hairline: Int,
        primary: Int,
        secondary: Int,
        tertiary: Int,
        brand: Int,
        brandSoft: Int,
        mutedSurface: Int,
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(11), 0, dp(11))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        val avatar = TextView(ctx).apply {
            text = comment.displayAuthorName.take(1).uppercase()
            textSize = 11.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(brand)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(brandSoft)
            }
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(10) }
        }

        val main = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val nameRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        nameRow.addView(
            TextView(ctx).apply {
                text = comment.displayAuthorName
                textSize = 12.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(primary)
            },
        )
        if (comment.isOfficial) {
            nameRow.addView(
                TextView(ctx).apply {
                    text = "官方"
                    textSize = 9.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(brand)
                    setPadding(dp(5), dp(1), dp(5), dp(1))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(4).toFloat()
                        setColor(brandSoft)
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        marginStart = dp(6)
                    }
                },
            )
        }

        val bodyView = TextView(ctx).apply {
            text = if (comment.hidden) "该评论已隐藏" else comment.content
            textSize = if (comment.hidden) 12f else 13f
            setTextColor(if (comment.hidden) tertiary else primary)
            setLineSpacing(dp(2).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(4)
            }
        }

        val metaRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(5)
            }
        }
        metaRow.addView(
            TextView(ctx).apply {
                text = QaTimeFormatter.formatRelative(comment.createdAt)
                textSize = 11f
                setTextColor(tertiary)
            },
        )
        if (!comment.hidden) {
            metaRow.addView(
                TextView(ctx).apply {
                    text = "回复"
                    textSize = 11.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(secondary)
                    setPadding(dp(12), dp(2), dp(4), dp(2))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        marginStart = dp(8)
                    }
                    setOnClickListener {
                        viewModel.setReplyTarget(
                            QaReplyTarget(
                                rootCommentId = comment.id,
                                replyToCommentId = comment.id,
                                authorName = comment.displayAuthorName,
                            ),
                        )
                        PmImeActions.show(commentInput, requestFocus = true)
                    }
                },
            )
        }

        main.addView(nameRow)
        main.addView(bodyView)
        main.addView(metaRow)

        if (comment.replies.isNotEmpty() || comment.effectiveHasMoreReplies) {
            main.addView(
                buildRepliesBox(
                    ctx = ctx,
                    dp = dp,
                    rootCommentId = comment.id,
                    replies = comment.replies,
                    totalCount = comment.effectiveReplyCount,
                    hasMore = comment.effectiveHasMoreReplies,
                    loading = state.loadingReplyIds.contains(comment.id),
                    primary = primary,
                    secondary = secondary,
                    tertiary = tertiary,
                    brand = brand,
                    brandSoft = brandSoft,
                    mutedSurface = mutedSurface,
                ),
            )
        }

        row.addView(avatar)
        row.addView(main)
        addView(row)

        if (showDivider) {
            addView(
                View(ctx).apply {
                    setBackgroundColor(hairline)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(1).coerceAtLeast(1),
                    )
                },
            )
        }
    }

    private fun buildRepliesBox(
        ctx: android.content.Context,
        dp: (Int) -> Int,
        rootCommentId: String,
        replies: List<QaReplyDto>,
        totalCount: Int,
        hasMore: Boolean,
        loading: Boolean,
        primary: Int,
        secondary: Int,
        tertiary: Int,
        brand: Int,
        brandSoft: Int,
        mutedSurface: Int,
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(8))
        background = GradientDrawable().apply {
            cornerRadius = dp(11).toFloat()
            setColor(mutedSurface)
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = dp(8)
        }

        replies.forEachIndexed { idx, reply ->
            val replyBox = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (idx > 0) topMargin = dp(8)
                }
            }
            val lineRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            lineRow.addView(
                TextView(ctx).apply {
                    text = reply.authorName.trim().ifEmpty { "用户" }
                    textSize = 12.2f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(primary)
                },
            )
            if (reply.isOfficial) {
                lineRow.addView(
                    TextView(ctx).apply {
                        text = "官方"
                        textSize = 9.5f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(brand)
                        setPadding(dp(5), dp(1), dp(5), dp(1))
                        background = GradientDrawable().apply {
                            cornerRadius = dp(4).toFloat()
                            setColor(brandSoft)
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            marginStart = dp(5)
                        }
                    },
                )
            }
            val contentText = buildString {
                if (reply.replyToName.isNotBlank()) {
                    append(" 回复 @")
                    append(reply.replyToName.trim())
                }
                append("：")
                append(if (reply.hidden) "该评论已隐藏" else reply.content)
            }
            lineRow.addView(
                TextView(ctx).apply {
                    text = contentText
                    textSize = 12.2f
                    setTextColor(if (reply.hidden) tertiary else primary)
                    maxLines = 4
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            replyBox.addView(lineRow)

            val subMeta = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp(3)
                }
            }
            subMeta.addView(
                TextView(ctx).apply {
                    text = QaTimeFormatter.formatRelative(reply.createdAt)
                    textSize = 10.5f
                    setTextColor(tertiary)
                },
            )
            if (!reply.hidden) {
                val author = reply.authorName.trim().ifEmpty { "用户" }
                subMeta.addView(
                    TextView(ctx).apply {
                        text = "回复"
                        textSize = 11f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(secondary)
                        setPadding(dp(10), dp(1), dp(4), dp(1))
                        setOnClickListener {
                            viewModel.setReplyTarget(
                                QaReplyTarget(
                                    rootCommentId = rootCommentId,
                                    replyToCommentId = reply.id,
                                    authorName = author,
                                ),
                            )
                            PmImeActions.show(commentInput, requestFocus = true)
                        }
                    },
                )
            }
            replyBox.addView(subMeta)
            addView(replyBox)
        }

        if (hasMore) {
            val remain = (totalCount - replies.size).coerceAtLeast(0)
            addView(
                TextView(ctx).apply {
                    text = when {
                        loading -> "正在展开…"
                        remain > 0 -> "展开其余 $remain 条回复 ›"
                        else -> "展开更多回复 ›"
                    }
                    textSize = 11.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(brand)
                    isEnabled = !loading
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = dp(8)
                    }
                    setOnClickListener {
                        viewModel.loadMoreReplies(rootCommentId) { err ->
                            PmMessage.error(activity, err, dialog = messageDialogProvider())
                        }
                    }
                },
            )
        }
    }

    private fun showStateText(message: String) {
        contentContainer.removeAllViews()
        val density = activity.resources.displayMetrics.density
        contentContainer.addView(
            TextView(activity).apply {
                text = message
                textSize = 13f
                setTextColor(ContextCompat.getColor(activity, R.color.mine_refreshed_text_tertiary))
                gravity = Gravity.CENTER
                setPadding(0, (64 * density).roundToInt(), 0, (64 * density).roundToInt())
            },
        )
    }
}
