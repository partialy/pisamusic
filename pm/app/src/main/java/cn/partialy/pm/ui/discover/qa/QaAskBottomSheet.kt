package cn.partialy.pm.ui.discover.qa

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import cn.partialy.pm.R
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSheetLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.math.roundToInt

/**
 * 我要提问 BottomSheet：问题标题 + 选填补充说明 + 防重提交，成功后切入「我的提问」。
 */
class QaAskBottomSheet(
    private val activity: Activity,
    private val viewModel: DiscoverFaqViewModel,
    private val onSubmitted: () -> Unit,
    private val onDismissed: () -> Unit,
) {
    private var dialog: BottomSheetDialog? = null
    private var titleInput: EditText? = null
    private var descInput: EditText? = null
    private var titleCountView: TextView? = null
    private var descCountView: TextView? = null
    private var submitBtn: TextView? = null
    private var syncingDraft = false
    private var submitted = false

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
        val tertiaryText = ContextCompat.getColor(activity, R.color.mine_refreshed_text_tertiary)
        val mutedSurface = ContextCompat.getColor(activity, R.color.mine_refreshed_surface_muted)

        val root = PmSheetLayout(activity).apply {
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
        headRow.addView(
            TextView(activity).apply {
                text = "我要提问"
                textSize = 16.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(primaryText)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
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

        val scroll = ScrollView(activity).apply {
            tag = "pm_sheet_body"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(20))
        }

        // 标题
        val titleHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        }
        titleHeader.addView(
            TextView(activity).apply {
                text = "问题标题"
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(secondaryText)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        titleCountView = TextView(activity).apply {
            text = "0/80"
            textSize = 12f
            setTextColor(tertiaryText)
        }
        titleHeader.addView(titleCountView)
        body.addView(titleHeader)

        titleInput = EditText(activity).apply {
            hint = "输入你的问题"
            setHintTextColor(tertiaryText)
            setTextColor(primaryText)
            textSize = 13.5f
            isSingleLine = true
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(13).toFloat()
                setColor(mutedSurface)
                setStroke(dp(1).coerceAtLeast(1), hairlineColor)
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
            doAfterTextChanged { editable ->
                val text = editable?.toString().orEmpty()
                val clipped = if (text.length > 80) text.take(80) else text
                if (clipped != text) {
                    setText(clipped)
                    setSelection(clipped.length)
                    return@doAfterTextChanged
                }
                titleCountView?.text = "${clipped.length}/80"
                if (!syncingDraft) {
                    viewModel.setAskDraft(clipped, descInput?.text?.toString().orEmpty())
                }
            }
        }
        body.addView(titleInput)

        // 补充说明
        val descHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        }
        descHeader.addView(
            TextView(activity).apply {
                text = "补充说明（选填）"
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(secondaryText)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        descCountView = TextView(activity).apply {
            text = "0/400"
            textSize = 12f
            setTextColor(tertiaryText)
        }
        descHeader.addView(descCountView)
        body.addView(descHeader)

        descInput = EditText(activity).apply {
            hint = "可补充具体场景或遇到的问题"
            setHintTextColor(tertiaryText)
            setTextColor(primaryText)
            textSize = 13.5f
            minLines = 4
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(13).toFloat()
                setColor(mutedSurface)
                setStroke(dp(1).coerceAtLeast(1), hairlineColor)
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(16)
            }
            doAfterTextChanged { editable ->
                val text = editable?.toString().orEmpty()
                val clipped = if (text.length > 400) text.take(400) else text
                if (clipped != text) {
                    setText(clipped)
                    setSelection(clipped.length)
                    return@doAfterTextChanged
                }
                descCountView?.text = "${clipped.length}/400"
                if (!syncingDraft) {
                    viewModel.setAskDraft(titleInput?.text?.toString().orEmpty(), clipped)
                }
            }
        }
        body.addView(descInput)

        submitBtn = TextView(activity).apply {
            text = "提交"
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#0077FF")),
            ).apply { cornerRadius = dp(999).toFloat() }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(43))
            setOnClickListener { handleSubmit() }
        }
        body.addView(submitBtn)

        scroll.addView(body)
        root.addView(header)
        root.addView(scroll)

        sheet.setContentView(root)
        PmBottomSheet.bindIme(
            dialog = sheet,
            contentRoot = root,
            mode = PmImeWindowMode.SHEET_INTERNAL_COMPRESS,
            maxHeightFraction = 0.85f,
            alwaysHiddenOnShow = true,
        )
        sheet.setOnShowListener { PmBottomSheet.configureExpanded(sheet, maxHeightFraction = 0.85f) }
        sheet.setOnDismissListener {
            dialog = null
            if (submitted) onSubmitted() else onDismissed()
        }

        render(initialState)
        sheet.show()
        PmMessage.register(sheet)
    }

    fun render(state: DiscoverFaqUiState) {
        val title = titleInput ?: return
        val desc = descInput ?: return
        val btn = submitBtn ?: return

        if (title.text?.toString().orEmpty() != state.askTitleDraft) {
            syncingDraft = true
            title.setText(state.askTitleDraft)
            title.setSelection(title.text?.length ?: 0)
            syncingDraft = false
        }
        if (desc.text?.toString().orEmpty() != state.askDescDraft) {
            syncingDraft = true
            desc.setText(state.askDescDraft)
            desc.setSelection(desc.text?.length ?: 0)
            syncingDraft = false
        }
        titleCountView?.text = "${state.askTitleDraft.length}/80"
        descCountView?.text = "${state.askDescDraft.length}/400"

        title.isEnabled = !state.askSubmitting
        desc.isEnabled = !state.askSubmitting
        btn.isEnabled = !state.askSubmitting
        btn.alpha = if (state.askSubmitting) 0.6f else 1f
        btn.text = if (state.askSubmitting) "提交中…" else "提交"
    }

    private fun handleSubmit() {
        val title = titleInput?.text?.toString()?.trim().orEmpty()
        val desc = descInput?.text?.toString()?.trim().orEmpty()
        if (title.isEmpty()) {
            PmMessage.warning(activity, "请填写问题标题", dialog = dialog)
            return
        }
        viewModel.setAskDraft(title, desc)
        viewModel.submitQuestion(
            onSuccess = {
                submitted = true
                PmMessage.success(activity, "已提交")
                dismiss()
            },
            onError = { message ->
                PmMessage.error(activity, message, dialog = dialog)
            },
        )
    }

    fun dismiss() {
        val sheet = dialog ?: return
        dialog = null
        PmMessage.unregister(sheet)
        sheet.dismiss()
    }
}
