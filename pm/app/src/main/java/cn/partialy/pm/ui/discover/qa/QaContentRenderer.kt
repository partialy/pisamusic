package cn.partialy.pm.ui.discover.qa

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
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
import cn.partialy.pm.network.qa.QaContentParser
import cn.partialy.pm.network.qa.QaRenderedBlock
import cn.partialy.pm.ui.widget.PmLoadingAnimationView
import coil.load
import coil.transform.RoundedCornersTransformation
import kotlin.math.roundToInt

/**
 * FAQ V2 正文流式渲染器（对齐 AnnouncementContentRenderer）：
 * - 按 sort 升序流式拼接，支持 end_wrap（0..3）尾部换行
 * - 行内动作块直接高亮可点击（跳转类下划线、copy_text 词尾附 ic_copy_24 图标）
 * - 当前平台不支持的动作降级为普通高亮文字不报错
 * - 图片圆角展示且支持点击全屏大图预览
 */
object QaContentRenderer {

    fun render(
        container: ViewGroup,
        blocks: List<QaRenderedBlock>,
        onAction: (PmActionBinding) -> Unit,
        onImageClick: (url: String, alt: String) -> Unit = { url, _ -> showImageLightbox(container.context, url) },
    ) {
        container.removeAllViews()
        val context = container.context
        val defaultTextColor = ContextCompat.getColor(context, R.color.mine_refreshed_text_primary)
        val primaryColor = ContextCompat.getColor(context, R.color.mine_refreshed_brand)
        val mutedColor = ContextCompat.getColor(context, R.color.mine_refreshed_text_secondary)

        val inlineBuffer = mutableListOf<QaRenderedBlock.Text>()

        fun flushInline() {
            if (inlineBuffer.isEmpty()) return
            val textView = createParagraphTextView(context, defaultTextColor)
            val builder = SpannableStringBuilder()

            for (block in inlineBuffer) {
                val start = builder.length
                builder.append(block.content)
                val endText = builder.length

                if (block.action != null) {
                    val actionBinding = block.action
                    val color = QaContentParser.resolveColorInt(
                        color = block.color,
                        defaultColor = primaryColor,
                        primaryColor = primaryColor,
                        mutedColor = mutedColor,
                    )
                    val underline = QaContentParser.shouldUnderlineAction(actionBinding)
                    builder.setSpan(ForegroundColorSpan(color), start, endText, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    builder.setSpan(
                        StyleSpan(if (block.italic) Typeface.BOLD_ITALIC else Typeface.BOLD),
                        start,
                        endText,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    if (underline) {
                        builder.setSpan(UnderlineSpan(), start, endText, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    if (QaContentParser.isCopyAction(actionBinding)) {
                        val copyIcon = createCopyIconDrawable(context, color)
                        if (copyIcon != null) {
                            builder.append("  ")
                            builder.setSpan(
                                ImageSpan(copyIcon, ImageSpan.ALIGN_BASELINE),
                                builder.length - 1,
                                builder.length,
                                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                        }
                    }
                    val clickableSpan = object : ClickableSpan() {
                        override fun onClick(widget: View) {
                            onAction(actionBinding)
                        }

                        override fun updateDrawState(ds: TextPaint) {
                            super.updateDrawState(ds)
                            ds.color = color
                            ds.isUnderlineText = underline
                        }
                    }
                    builder.setSpan(clickableSpan, start, builder.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                } else if (block.unsupportedAction) {
                    val color = QaContentParser.resolveColorInt(
                        color = block.color,
                        defaultColor = primaryColor,
                        primaryColor = primaryColor,
                        mutedColor = mutedColor,
                    )
                    builder.setSpan(ForegroundColorSpan(color), start, endText, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    builder.setSpan(
                        StyleSpan(if (block.italic) Typeface.BOLD_ITALIC else Typeface.BOLD),
                        start,
                        endText,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                } else {
                    val style = when {
                        block.bold && block.italic -> Typeface.BOLD_ITALIC
                        block.bold -> Typeface.BOLD
                        block.italic -> Typeface.ITALIC
                        else -> Typeface.NORMAL
                    }
                    if (style != Typeface.NORMAL) {
                        builder.setSpan(StyleSpan(style), start, endText, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    if (!block.color.isNullOrBlank()) {
                        val color = QaContentParser.resolveColorInt(
                            color = block.color,
                            defaultColor = defaultTextColor,
                            primaryColor = primaryColor,
                            mutedColor = mutedColor,
                        )
                        builder.setSpan(ForegroundColorSpan(color), start, endText, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }

                repeat(block.endWrap.coerceIn(0, 3)) {
                    builder.append("\n")
                }
            }

            // 去掉末尾多余的纯换行空白，避免与下方组件重叠出过大留白
            while (builder.isNotEmpty() && builder.last() == '\n') {
                val trailingBreaks = builder.length - builder.trimEnd('\n').length
                if (trailingBreaks > 2) {
                    builder.delete(builder.length - 1, builder.length)
                } else {
                    break
                }
            }

            textView.text = builder
            container.addView(textView)
            inlineBuffer.clear()
        }

        for (block in blocks) {
            when (block) {
                is QaRenderedBlock.Text -> inlineBuffer.add(block)
                is QaRenderedBlock.Image -> {
                    flushInline()
                    container.addView(createImageView(context, block, onImageClick))
                }
            }
        }
        flushInline()
    }

    private fun createParagraphTextView(context: Context, textColor: Int): TextView = TextView(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = dp(context, 2)
            bottomMargin = dp(context, 4)
        }
        setTextColor(textColor)
        textSize = 14f
        setLineSpacing(dp(context, 5).toFloat(), 1.12f)
        movementMethod = LinkMovementMethod.getInstance()
        highlightColor = Color.TRANSPARENT
    }

    private fun createImageView(
        context: Context,
        block: QaRenderedBlock.Image,
        onImageClick: (String, String) -> Unit,
    ): View {
        val cornerPx = dp(context, 12).toFloat()
        val maxHeightPx = dp(context, 280)
        val extraBottomDp = (block.endWrap - 1).coerceAtLeast(0) * 8

        val wrapper = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(context, 8)
                bottomMargin = dp(context, 10 + extraBottomDp)
            }
            minimumHeight = dp(context, 52)
        }

        val imageView = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            )
            adjustViewBounds = true
            maxHeight = maxHeightPx
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = block.alt.ifEmpty { "问答图片" }
        }

        if (block.url.isBlank()) {
            imageView.setImageResource(R.drawable.announcement_image_load_failed)
            wrapper.addView(imageView)
            return wrapper
        }

        val loading = PmLoadingAnimationView(context)
        val loadingSize = dp(context, 38)
        wrapper.addView(imageView)
        wrapper.addView(loading, FrameLayout.LayoutParams(loadingSize, loadingSize, Gravity.CENTER))

        fun stopLoading() {
            loading.visibility = View.GONE
            wrapper.minimumHeight = 0
        }

        imageView.load(block.url) {
            crossfade(true)
            transformations(RoundedCornersTransformation(cornerPx))
            error(R.drawable.announcement_image_load_failed)
            listener(
                onCancel = { stopLoading() },
                onError = { _, _ -> stopLoading() },
                onSuccess = { _, _ -> stopLoading() },
            )
        }
        wrapper.setOnClickListener { onImageClick(block.url, block.alt) }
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
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(context, 999).toFloat()
                setColor(Color.argb(90, 255, 255, 255))
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply {
                bottomMargin = dp(context, 28)
            }
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(closeBtn)

        dialog.setContentView(root)
        dialog.show()
    }

    private fun createCopyIconDrawable(context: Context, tintColor: Int): Drawable? {
        val base = ContextCompat.getDrawable(context, R.drawable.ic_copy_24)?.mutate() ?: return null
        val wrapped = DrawableCompat.wrap(base)
        DrawableCompat.setTint(wrapped, tintColor)
        val size = dp(context, 14)
        wrapped.setBounds(0, 0, size, size)
        return wrapped
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()
}
