package cn.partialy.pm.notification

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
import cn.partialy.pm.R
import cn.partialy.pm.action.PmActionOverlayCoordinator
import cn.partialy.pm.network.qa.QaTimeFormatter
import cn.partialy.pm.pmdoc.PmDocParser
import cn.partialy.pm.pmdoc.PmDocRenderer
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.math.roundToInt

/**
 * 站内通知详情原生 BottomSheet（复用 [PmDocRenderer] 与 [PmActionOverlayCoordinator]）。
 */
object NotificationDetailBottomSheet {

    fun categoryLabel(category: String): String = when (category) {
        "benefit" -> "权益"
        "interaction" -> "互动"
        else -> "系统"
    }

    fun categoryAccentColor(category: String): Int = when (category) {
        "benefit" -> Color.parseColor("#059669")
        "interaction" -> Color.parseColor("#7C3AED")
        else -> Color.parseColor("#0284C7")
    }

    fun show(
        activity: Activity,
        detail: NotificationDetailDto,
        onDelete: (() -> Unit)? = null,
    ): BottomSheetDialog {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).roundToInt()

        val sheet = PmBottomSheet.createDialog(activity, cancelable = true, draggable = true)

        val surfaceColor = ContextCompat.getColor(activity, R.color.pm_sheet_surface)
        val hairlineColor = ContextCompat.getColor(activity, R.color.mine_refreshed_hairline)
        val primaryText = ContextCompat.getColor(activity, R.color.mine_refreshed_text_primary)
        val secondaryText = ContextCompat.getColor(activity, R.color.mine_refreshed_text_secondary)
        val tertiaryText = ContextCompat.getColor(activity, R.color.mine_refreshed_text_tertiary)
        val mutedSurface = ContextCompat.getColor(activity, R.color.mine_refreshed_surface_muted)
        val accent = categoryAccentColor(detail.category)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(
                    dp(24).toFloat(), dp(24).toFloat(),
                    dp(24).toFloat(), dp(24).toFloat(),
                    0f, 0f, 0f, 0f,
                )
                setColor(surfaceColor)
            }
        }
        PmBottomSheet.applyNavigationBarInsetPadding(root)

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(14))
        }
        val handle = View(activity).apply {
            setBackgroundResource(R.drawable.bg_pm_sheet_handle)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(10)
            }
        }
        val titleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val titleView = TextView(activity).apply {
            text = detail.title.ifBlank { "站内通知" }
            textSize = 16.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primaryText)
            setLineSpacing(dp(2).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        val closeBtn = ImageButton(activity).apply {
            setImageResource(R.drawable.ic_close_24dp)
            setColorFilter(secondaryText)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(mutedSurface)
            }
            setPadding(dp(5), dp(5), dp(5), dp(5))
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            setOnClickListener { sheet.dismiss() }
        }
        titleRow.addView(titleView)
        titleRow.addView(closeBtn)

        val metaRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        val badge = TextView(activity).apply {
            text = categoryLabel(detail.category)
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accent)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = GradientDrawable().apply {
                cornerRadius = dp(6).toFloat()
                setColor(Color.argb(30, Color.red(accent), Color.green(accent), Color.blue(accent)))
            }
        }
        val timeView = TextView(activity).apply {
            text = QaTimeFormatter.formatDate(detail.createdAt, withTime = true)
            textSize = 11.5f
            setTextColor(tertiaryText)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(8) }
        }
        metaRow.addView(badge)
        metaRow.addView(timeView)

        header.addView(handle)
        header.addView(titleRow)
        header.addView(metaRow)

        val divider = View(activity).apply {
            setBackgroundColor(hairlineColor)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(1).coerceAtLeast(1),
            )
        }

        val scrollView = ScrollView(activity).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        val contentContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(20))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        scrollView.addView(contentContainer)

        val footer = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(16))
        }
        if (onDelete != null) {
            val delBtn = TextView(activity).apply {
                text = "删除通知"
                textSize = 13.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.parseColor("#E11D48"))
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(Color.argb(22, 225, 29, 72))
                }
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                    marginEnd = dp(10)
                }
                setOnClickListener {
                    sheet.dismiss()
                    onDelete()
                }
            }
            footer.addView(delBtn)
        }
        val okBtn = TextView(activity).apply {
            text = "知道了"
            textSize = 13.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primaryText)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(mutedSurface)
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            setOnClickListener { sheet.dismiss() }
        }
        footer.addView(okBtn)

        root.addView(header)
        root.addView(divider)
        root.addView(scrollView)
        root.addView(footer)

        sheet.setContentView(root)

        val hostController = PmActionOverlayCoordinator.HostController(
            activity = activity,
            dialog = sheet,
            scrollView = scrollView,
            expandedFraction = 0.85f,
        )
        val doc = detail.body?.takeIf { it.blocks.isNotEmpty() }
            ?: PmDocParser.plainTextDoc(detail.summary.ifBlank { detail.title })

        PmDocRenderer.render(
            container = contentContainer,
            doc = doc,
            onAction = { binding ->
                if (!sheet.isShowing) return@render
                val result = hostController.execute(binding)
                if (!result.success && result.code != "BUSY" && result.code != "LOGIN_REQUIRED") {
                    PmMessage.error(activity, result.message ?: activity.getString(R.string.common_operation_failed))
                } else if (result.success && !PmActionOverlayCoordinator.isOverlayAction(binding)) {
                    val op = cn.partialy.pm.pmdoc.PmDocParser.androidOperation(binding)
                    if (op != "copy_text" && op != "show_message") {
                        hostController.markHostDismissed()
                        sheet.dismiss()
                    }
                }
            },
        )

        sheet.setOnShowListener {
            PmBottomSheet.configureExpanded(sheet, maxHeightFraction = 0.85f)
        }
        sheet.setOnDismissListener {
            hostController.markHostDismissed()
        }
        sheet.show()
        PmMessage.register(sheet)
        return sheet
    }
}
