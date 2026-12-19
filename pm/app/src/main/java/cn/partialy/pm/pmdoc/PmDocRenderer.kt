package cn.partialy.pm.pmdoc

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.ImageSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import cn.partialy.pm.R
import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.action.PmActionStateResolver
import cn.partialy.pm.action.PmActionUiState
import cn.partialy.pm.ui.widget.PmLoadingAnimationView
import coil.load
import coil.transform.RoundedCornersTransformation
import kotlin.math.roundToInt

/**
 * PMDoc v1 纯原生渲染器（对齐 UI_DESIGN_SPEC.md 秩序语义色与双主题规范）：
 * - 统一渲染公告、联系我们、问答与站内通知正文，零 WebView / 零 HTML
 * - 行内跳转动作带下划线，copy_text 词尾附 ic_copy_24 图标；不支持的动作降级为高亮纯文本
 * - 外部 HTTPS 链接交由调用方或系统浏览器打开
 * - 图片支持 Coil 圆角加载与点击全屏灯箱预览
 */
object PmDocRenderer {

    private data class CardPalette(val bgStart: Int, val bgEnd: Int, val stroke: Int, val accent: Int)

    fun render(
        container: ViewGroup,
        doc: PmDoc,
        onAction: (PmActionBinding) -> Unit,
        onExternalUrl: ((String) -> Unit)? = null,
        onImageClick: (url: String, alt: String) -> Unit = { url, _ -> showImageLightbox(container.context, url) },
        actionStates: Map<String, PmActionUiState> = emptyMap(),
        actionStatus: String? = null,
        actionLabel: String? = null,
    ) {
        container.removeAllViews()
        val ctx = container.context
        val isDark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val primaryText = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary)
        val secondaryText = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary)
        val hairline = ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline)
        val brandColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_brand)

        val openExternal: (String) -> Unit = onExternalUrl ?: { url ->
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(intent)
            }
        }

        doc.blocks.forEachIndexed { idx, block ->
            val topGap = if (idx == 0) 0 else dp(ctx, 10)
            when (block) {
                is PmDocBlock.Paragraph -> {
                    val tv = createTextView(ctx, primaryText, topGap)
                    tv.text = buildInlinesSpannable(
                        ctx = ctx,
                        inlines = block.inlines,
                        isDark = isDark,
                        defaultColor = primaryText,
                        brandColor = brandColor,
                        mutedColor = secondaryText,
                        onAction = onAction,
                        onExternalUrl = openExternal,
                    )
                    container.addView(tv)
                }
                is PmDocBlock.Heading -> {
                    val tv = TextView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            topMargin = if (idx == 0) 0 else dp(ctx, 14)
                        }
                        text = block.text
                        textSize = if (block.level == 2) 16.5f else 15f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(primaryText)
                    }
                    container.addView(tv)
                }
                is PmDocBlock.ListBlock -> {
                    val listLayout = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { topMargin = topGap }
                    }
                    block.items.forEachIndexed { itemIdx, itemInlines ->
                        val row = LinearLayout(ctx).apply {
                            orientation = LinearLayout.HORIZONTAL
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                            ).apply { if (itemIdx > 0) topMargin = dp(ctx, 4) }
                        }
                        val bullet = TextView(ctx).apply {
                            text = if (block.ordered) "${itemIdx + 1}." else "•"
                            textSize = 14f
                            setTextColor(secondaryText)
                            setPadding(0, 0, dp(ctx, 8), 0)
                        }
                        val bodyTv = createTextView(ctx, primaryText, 0).apply {
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            text = buildInlinesSpannable(
                                ctx = ctx,
                                inlines = itemInlines,
                                isDark = isDark,
                                defaultColor = primaryText,
                                brandColor = brandColor,
                                mutedColor = secondaryText,
                                onAction = onAction,
                                onExternalUrl = openExternal,
                            )
                        }
                        row.addView(bullet)
                        row.addView(bodyTv)
                        listLayout.addView(row)
                    }
                    container.addView(listLayout)
                }
                is PmDocBlock.Image -> {
                    container.addView(createImageView(ctx, block, topGap, onImageClick))
                }
                is PmDocBlock.Callout -> {
                    val palette = resolveCardPalette(block.tone, isDark)
                    val card = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
                        background = GradientDrawable(
                            GradientDrawable.Orientation.TL_BR,
                            intArrayOf(palette.bgStart, palette.bgEnd),
                        ).apply {
                            cornerRadius = dp(ctx, 14).toFloat()
                            setStroke(dp(ctx, 1).coerceAtLeast(1), palette.stroke)
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { topMargin = topGap }
                    }
                    card.addView(
                        TextView(ctx).apply {
                            text = block.text
                            textSize = 13.5f
                            setTextColor(primaryText)
                            setLineSpacing(dp(ctx, 4).toFloat(), 1.12f)
                        },
                    )
                    block.action?.let { act ->
                        if (PmDocParser.androidOperation(act.binding) != null) {
                            val state = PmActionStateResolver.resolve(
                                uri = act.binding.select("android"),
                                defaultLabel = act.label,
                                actionStates = actionStates,
                                legacyStatus = actionStatus,
                                legacyLabel = actionLabel,
                            )
                            card.addView(
                                TextView(ctx).apply {
                                    text = if (state.isDisabled) (state.label ?: act.label) else "${state.label ?: act.label} ›"
                                    textSize = 13f
                                    setTypeface(typeface, Typeface.BOLD)
                                    setTextColor(if (state.isDisabled) secondaryText else palette.accent)
                                    isEnabled = !state.isDisabled
                                    alpha = if (state.isDisabled) 0.6f else 1f
                                    setPadding(0, dp(ctx, 8), dp(ctx, 8), 0)
                                    if (!state.isDisabled) {
                                        setOnClickListener { onAction(act.binding) }
                                    }
                                },
                            )
                        }
                    }
                    container.addView(card)
                }
                is PmDocBlock.KvCard -> {
                    val palette = resolveCardPalette(block.tone, isDark)
                    val card = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10))
                        background = GradientDrawable(
                            GradientDrawable.Orientation.TL_BR,
                            intArrayOf(palette.bgStart, palette.bgEnd),
                        ).apply {
                            cornerRadius = dp(ctx, 14).toFloat()
                            setStroke(dp(ctx, 1).coerceAtLeast(1), palette.stroke)
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { topMargin = topGap }
                    }
                    block.items.forEachIndexed { kIdx, item ->
                        if (kIdx > 0) {
                            card.addView(
                                View(ctx).apply {
                                    setBackgroundColor(hairline)
                                    layoutParams = LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams.MATCH_PARENT,
                                        dp(ctx, 1).coerceAtLeast(1),
                                    ).apply {
                                        topMargin = dp(ctx, 7)
                                        bottomMargin = dp(ctx, 7)
                                    }
                                },
                            )
                        }
                        val row = LinearLayout(ctx).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                        }
                        row.addView(
                            TextView(ctx).apply {
                                text = item.label
                                textSize = 12.5f
                                setTextColor(secondaryText)
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            },
                        )
                        row.addView(
                            TextView(ctx).apply {
                                text = item.value
                                textSize = 13f
                                setTypeface(typeface, Typeface.BOLD)
                                setTextColor(if (item.accent) palette.accent else primaryText)
                            },
                        )
                        card.addView(row)
                    }
                    container.addView(card)
                }
                is PmDocBlock.ActionBar -> {
                    val supported = block.actions.filter { PmDocParser.androidOperation(it.binding) != null }
                    if (supported.isNotEmpty()) {
                        val bar = LinearLayout(ctx).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                            ).apply { topMargin = dp(ctx, 12) }
                        }
                        supported.forEachIndexed { aIdx, act ->
                            val state = PmActionStateResolver.resolve(
                                uri = act.binding.select("android"),
                                defaultLabel = act.label,
                                actionStates = actionStates,
                                legacyStatus = actionStatus,
                                legacyLabel = actionLabel,
                            )
                            bar.addView(
                                TextView(ctx).apply {
                                    text = state.label ?: act.label
                                    textSize = 14f
                                    setTypeface(typeface, Typeface.BOLD)
                                    gravity = Gravity.CENTER
                                    isEnabled = !state.isDisabled
                                    alpha = if (state.isDisabled) 0.55f else 1f
                                    if (state.isDisabled) {
                                        setTextColor(secondaryText)
                                        background = GradientDrawable().apply {
                                            cornerRadius = dp(ctx, 14).toFloat()
                                            setColor(hairline)
                                        }
                                    } else {
                                        setTextColor(Color.WHITE)
                                        background = GradientDrawable(
                                            GradientDrawable.Orientation.TL_BR,
                                            intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#0077FF")),
                                        ).apply { cornerRadius = dp(ctx, 14).toFloat() }
                                        setOnClickListener { onAction(act.binding) }
                                    }
                                    layoutParams = LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams.MATCH_PARENT,
                                        dp(ctx, 44),
                                    ).apply { if (aIdx > 0) topMargin = dp(ctx, 8) }
                                },
                            )
                        }
                        container.addView(bar)
                    }
                }
                PmDocBlock.Divider -> {
                    container.addView(
                        View(ctx).apply {
                            setBackgroundColor(hairline)
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                dp(ctx, 1).coerceAtLeast(1),
                            ).apply {
                                topMargin = dp(ctx, 12)
                                bottomMargin = dp(ctx, 4)
                            }
                        },
                    )
                }
            }
        }
    }

    private fun buildInlinesSpannable(
        ctx: Context,
        inlines: List<PmDocInline>,
        isDark: Boolean,
        defaultColor: Int,
        brandColor: Int,
        mutedColor: Int,
        onAction: (PmActionBinding) -> Unit,
        onExternalUrl: (String) -> Unit,
    ): SpannableStringBuilder {
        val builder = SpannableStringBuilder()
        for (inline in inlines) {
            val start = builder.length
            builder.append(inline.text)
            val endText = builder.length
            when (inline) {
                is PmDocInline.Text -> {
                    val style = when {
                        inline.bold && inline.italic -> Typeface.BOLD_ITALIC
                        inline.bold -> Typeface.BOLD
                        inline.italic -> Typeface.ITALIC
                        else -> Typeface.NORMAL
                    }
                    if (style != Typeface.NORMAL) {
                        builder.setSpan(StyleSpan(style), start, endText, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    inline.tone?.let { tone ->
                        val color = resolveToneColor(tone, isDark, defaultColor, brandColor, mutedColor)
                        builder.setSpan(ForegroundColorSpan(color), start, endText, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                is PmDocInline.Link -> {
                    val color = resolveToneColor(inline.tone, isDark, brandColor, brandColor, mutedColor)
                    builder.setSpan(ForegroundColorSpan(color), start, endText, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    builder.setSpan(StyleSpan(Typeface.BOLD), start, endText, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    when (val target = inline.target) {
                        is PmDocLinkTarget.External -> {
                            builder.setSpan(UnderlineSpan(), start, endText, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                            builder.setSpan(
                                object : ClickableSpan() {
                                    override fun onClick(widget: View) = onExternalUrl(target.url)
                                    override fun updateDrawState(ds: TextPaint) {
                                        super.updateDrawState(ds)
                                        ds.color = color
                                        ds.isUnderlineText = true
                                    }
                                },
                                start,
                                endText,
                                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                        }
                        is PmDocLinkTarget.Action -> {
                            val op = PmDocParser.androidOperation(target.binding)
                            if (op != null) {
                                val underline = PmDocParser.shouldUnderlineAction(target.binding)
                                if (underline) {
                                    builder.setSpan(UnderlineSpan(), start, endText, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                                }
                                if (PmDocParser.isCopyAction(target.binding)) {
                                    createCopyIconDrawable(ctx, color)?.let { icon ->
                                        builder.append("  ")
                                        builder.setSpan(
                                            ImageSpan(icon, ImageSpan.ALIGN_BASELINE),
                                            builder.length - 1,
                                            builder.length,
                                            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                                        )
                                    }
                                }
                                builder.setSpan(
                                    object : ClickableSpan() {
                                        override fun onClick(widget: View) = onAction(target.binding)
                                        override fun updateDrawState(ds: TextPaint) {
                                            super.updateDrawState(ds)
                                            ds.color = color
                                            ds.isUnderlineText = underline
                                        }
                                    },
                                    start,
                                    builder.length,
                                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                                )
                            }
                        }
                    }
                }
            }
        }
        return builder
    }

    private fun resolveToneColor(
        tone: String?,
        isDark: Boolean,
        fallback: Int,
        brandColor: Int,
        mutedColor: Int,
    ): Int = when (tone) {
        "brand" -> brandColor
        "emerald" -> Color.parseColor(if (isDark) "#6EE7B7" else "#047857")
        "amber" -> Color.parseColor(if (isDark) "#FDE68A" else "#B45309")
        "violet" -> Color.parseColor(if (isDark) "#C4B5FD" else "#6D28D9")
        "rose" -> Color.parseColor(if (isDark) "#FDA4AF" else "#E11D48")
        "muted" -> mutedColor
        else -> fallback
    }

    private fun resolveCardPalette(tone: String, isDark: Boolean): CardPalette = if (isDark) {
        when (tone) {
            "emerald" -> CardPalette(0x3310B981, 0x14059669, 0x426EE7B7, Color.parseColor("#6EE7B7"))
            "amber" -> CardPalette(0x33F59E0B, 0x14D97706, 0x42FDE68A, Color.parseColor("#FDE68A"))
            "violet" -> CardPalette(0x338B5CF6, 0x146D28D9, 0x42C4B5FD, Color.parseColor("#C4B5FD"))
            "rose" -> CardPalette(0x33F43F5E, 0x14E11D48, 0x42FDA4AF, Color.parseColor("#FDA4AF"))
            else -> CardPalette(0x330EA5E9, 0x140284C7, 0x427DD3FC, Color.parseColor("#38BDF8"))
        }
    } else {
        when (tone) {
            "emerald" -> CardPalette(0xFFF0FDF7.toInt(), 0xFFDCFCE9.toInt(), 0x33059669, Color.parseColor("#047857"))
            "amber" -> CardPalette(0xFFFFFBF0.toInt(), 0xFFFFF2D6.toInt(), 0x33D97706, Color.parseColor("#B45309"))
            "violet" -> CardPalette(0xFFF7F4FF.toInt(), 0xFFEDE6FF.toInt(), 0x337C3AED, Color.parseColor("#6D28D9"))
            "rose" -> CardPalette(0xFFFFF5F7.toInt(), 0xFFFFE8EE.toInt(), 0x33E11D48, Color.parseColor("#E11D48"))
            else -> CardPalette(0xFFF2F9FF.toInt(), 0xFFE1F1FF.toInt(), 0x330284C7, Color.parseColor("#0369A1"))
        }
    }

    private fun createTextView(ctx: Context, textColor: Int, topMarginPx: Int): TextView = TextView(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = topMarginPx }
        setTextColor(textColor)
        textSize = 14f
        setLineSpacing(dp(ctx, 5).toFloat(), 1.12f)
        movementMethod = LinkMovementMethod.getInstance()
        highlightColor = Color.TRANSPARENT
    }

    private fun createImageView(
        ctx: Context,
        block: PmDocBlock.Image,
        topMarginPx: Int,
        onImageClick: (String, String) -> Unit,
    ): View {
        val cornerPx = dp(ctx, 12).toFloat()
        val maxHeightPx = dp(ctx, 280)
        val wrapper = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = topMarginPx
                bottomMargin = dp(ctx, 4)
            }
            minimumHeight = dp(ctx, 52)
        }
        val imageView = ImageView(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            )
            adjustViewBounds = true
            maxHeight = maxHeightPx
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = block.alt.ifEmpty { "图片" }
        }
        val url = block.url
        if (url.isNullOrBlank()) {
            imageView.setImageResource(R.drawable.announcement_image_load_failed)
            wrapper.addView(imageView)
            return wrapper
        }
        val loading = PmLoadingAnimationView(ctx)
        val loadingSize = dp(ctx, 38)
        wrapper.addView(imageView)
        wrapper.addView(loading, FrameLayout.LayoutParams(loadingSize, loadingSize, Gravity.CENTER))
        fun stopLoading() {
            loading.visibility = View.GONE
            wrapper.minimumHeight = 0
        }
        imageView.load(url) {
            crossfade(true)
            transformations(RoundedCornersTransformation(cornerPx))
            error(R.drawable.announcement_image_load_failed)
            listener(
                onCancel = { stopLoading() },
                onError = { _, _ -> stopLoading() },
                onSuccess = { _, _ -> stopLoading() },
            )
        }
        wrapper.setOnClickListener { onImageClick(url, block.alt) }
        return wrapper
    }

    fun showImageLightbox(context: Context, url: String) {
        if (url.isBlank()) return
        val dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.argb(232, 8, 11, 18)))

        val root = FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            val pad = dp(context, 16)
            setPadding(pad, pad, pad, pad)
            setOnClickListener { dialog.dismiss() }
        }
        val imageView = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER,
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
            load(url) {
                crossfade(true)
                error(R.drawable.announcement_image_load_failed)
            }
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(imageView)

        val closeBtn = TextView(context).apply {
            text = "关闭"
            textSize = 13f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(context, 18), dp(context, 8), dp(context, 18), dp(context, 8))
            background = GradientDrawable().apply {
                cornerRadius = dp(context, 999).toFloat()
                setColor(Color.argb(90, 255, 255, 255))
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply { bottomMargin = dp(context, 28) }
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(closeBtn)
        dialog.setContentView(root)
        dialog.show()
    }

    private fun createCopyIconDrawable(ctx: Context, tintColor: Int): Drawable? {
        val base = ContextCompat.getDrawable(ctx, R.drawable.ic_copy_24)?.mutate() ?: return null
        val wrapped = DrawableCompat.wrap(base)
        DrawableCompat.setTint(wrapped, tintColor)
        val size = dp(ctx, 14)
        wrapped.setBounds(0, 0, size, size)
        return wrapped
    }

    private fun dp(ctx: Context, value: Int): Int =
        (value * ctx.resources.displayMetrics.density).roundToInt()
}
